"""강아지·고양이를 찾는 모델을 추가 학습하고 지금 모델과 비교한다 (V002, 이슈 #26 #68). 기준은 docs/accuracy-plan.md.

  python detector_train.py data det --hub DOG:raw:lists --hub CAT:raw:lists-cat   # 사진과 라벨을 모은다. 다시 실행하면 이어서 한다
  python detector_train.py train det runs/det-far-13 --scale 0.9 --seed 13
  python detector_train.py eval det runs/det-far-13/weights/best.pt --out eval.json [--base yolo11s.pt]

사진:
- Open Images V7의 강아지·고양이(사진 CC BY 2.0, 라벨 CC BY 4.0)와, 둘 다 없다고 사람이 확인한 사진(헛것을 찾지 않게)
- AI Hub는 클립마다 프레임 한 장. test 목록은 쓰지 않는다
나누는 법: train은 학습, pick은 에폭 고르기, judge는 비교. AI Hub val 클립은 pick과 judge 중 한쪽에만 둔다.
judge-far는 judge 사진을 집 안 사진 위에 작게 붙여 멀리 있는 아이를 흉내 낸 것이다. 학습에는 이렇게 만든 사진을 넣지 않는다.
사진과 라벨은 학습 서버에만 둔다.
"""
import argparse
import csv
import hashlib
import io
import json
import os
import random
import re
import urllib.request
import zipfile
import zlib
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor

CLASSES = ["cat", "dog"]
LABELS = {"/m/01yrx": 0, "/m/0bt9lr": 1}
SPECIES = {"CAT": 0, "DOG": 1}
HOME = {"/m/02crq1", "/m/03ssj5"}  # 소파, 침대가 있다고 확인된 사진을 집 안으로 본다
CSV = "https://storage.googleapis.com/openimages/"
BOXES = {"train": "2018_04/train/train-annotations-bbox.csv", "validation": "v5/validation-annotations-bbox.csv", "test": "v5/test-annotations-bbox.csv"}
VERIFIED = "v5/{}-annotations-human-imagelabels-boxable.csv"
IMAGE = "https://open-images-dataset.s3.amazonaws.com/{}/{}.jpg"
USE = {"train": "train", "validation": "pick", "test": "judge"}
FRAME = re.compile(r"([^/]+)/frame_(\d+)_timestamp_(\d+)\.jpg$", re.I)
SEED, CONF, IOU = 13, 0.25, 0.5
FAR_HEIGHT = (0.07, 0.24)  # 고정 카메라에서 잰 고양이 크기의 10~90% 범위(docs/cat-camera-check.md)


def _rows(url, cache, keep):
    """큰 CSV에서 필요한 줄만 받아 저장해 두고 읽는다."""
    if not os.path.exists(cache):
        os.makedirs(os.path.dirname(cache), exist_ok=True)
        with urllib.request.urlopen(url, timeout=120) as r, open(cache + ".tmp", "w", encoding="utf-8") as f:
            for i, line in enumerate(io.TextIOWrapper(r, "utf-8")):
                if i == 0 or keep(line):
                    f.write(line)
        os.replace(cache + ".tmp", cache)
    with open(cache, encoding="utf-8") as f:
        return list(csv.DictReader(f))


def _pets(line):
    return any(m in line for m in LABELS)


def _pets_or_home(line):
    return _pets(line) or any(m in line for m in HOME)


def choose(boxes, verified, limit, negatives):
    """({사진: [(분류, x0, y0, x1, y1)]}, [닮은 동물 사진], [집 안 사진]). 무리나 그림이 섞인 사진은 라벨이 완전하지 않아 뺀다."""
    found, bad = defaultdict(list), set()
    for r in boxes:
        if r["LabelName"] in LABELS:
            if r["IsGroupOf"] == "1" or r["IsDepiction"] == "1":
                bad.add(r["ImageID"])
            found[r["ImageID"]].append((LABELS[r["LabelName"]], *(float(r[k]) for k in ("XMin", "YMin", "XMax", "YMax"))))
    good = {i: b for i, b in found.items() if i not in bad}
    rng = random.Random(SEED)
    picked = set()
    for kind in (0, 1):
        ids = sorted(i for i, b in good.items() if any(x[0] == kind for x in b))
        picked |= set(rng.sample(ids, min(limit, len(ids))))
    yes, no, home = set(found), set(), set()
    for r in verified:
        is_pet, there = r["LabelName"] in LABELS, float(r["Confidence"]) > 0
        if is_pet:
            (yes if there else no).add(r["ImageID"])
        elif there:
            home.add(r["ImageID"])
    some = lambda ids: rng.sample(sorted(ids), min(negatives, len(ids)))
    alike = some(no - yes)
    return {i: good[i] for i in sorted(picked)}, alike, some(home - yes - set(alike))


def to_yolo(boxes):
    """(분류, x0, y0, x1, y1) 0~1 → YOLO 라벨 줄."""
    lines = []
    for k, x0, y0, x1, y1 in boxes:
        x0, y0, x1, y1 = (min(max(v, 0.0), 1.0) for v in (x0, y0, x1, y1))
        if x1 > x0 and y1 > y0:
            lines.append(f"{k} {(x0 + x1) / 2:.6f} {(y0 + y1) / 2:.6f} {x1 - x0:.6f} {y1 - y0:.6f}")
    return "\n".join(lines)


def save(root, use, name, jpg, boxes):
    """라벨을 먼저 쓴다. 사진이 있으면 끝난 것이다."""
    image, label = (os.path.join(root, d, use, name + ext) for d, ext in (("images", ".jpg"), ("labels", ".txt")))
    for path in (image, label):
        os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(label, "w", encoding="utf-8") as f:
        f.write(to_yolo(boxes))
    with open(image + ".tmp", "wb") as f:
        f.write(jpg)
    os.replace(image + ".tmp", image)


def open_images(root, limits, negatives, workers):
    from PIL import Image

    def one(job):
        split, use, name, boxes = job
        if os.path.exists(os.path.join(root, "images", use, f"oi_{name}.jpg")):
            return True
        for _ in range(3):
            try:
                with urllib.request.urlopen(IMAGE.format(split, name), timeout=60) as r:
                    jpg = r.read()
                Image.open(io.BytesIO(jpg)).verify()
                save(root, use, f"oi_{name}", jpg, boxes)
                return True
            except OSError:
                continue
        return False

    for split, use in USE.items():
        cache = os.path.join(root, "csv")
        boxes = _rows(CSV + BOXES[split], os.path.join(cache, f"{split}-boxes.csv"), _pets)
        verified = _rows(CSV + VERIFIED.format(split), os.path.join(cache, f"{split}-verified.csv"), _pets_or_home)
        picked, alike, home = choose(boxes, verified, limits[use], negatives[use])
        jobs = [(split, use, i, b) for i, b in picked.items()] + [(split, use, i, []) for i in alike + home]
        with ThreadPoolExecutor(workers) as pool:
            ok = sum(pool.map(one, jobs))
        print(f"Open Images {use}: 사진 {ok}/{len(jobs)}장(닮은 동물 {len(alike)}장, 집 안 {len(home)}장)", flush=True)
        with open(os.path.join(root, f"home-{use}.txt"), "w", encoding="utf-8") as f:
            f.write("\n".join(home))


def ai_hub(root, species, raw, lists, limit):
    """클립마다 첫 구간의 가운데 프레임 한 장. 목록에 없는 프레임은 쓰지 않는다."""
    from PIL import Image

    for split, folder_name in (("train", "Training"), ("val", "Validation")):
        with open(os.path.join(lists, f"{split}.csv"), encoding="utf-8") as f:
            clips = {(r["folder"], r["clip"]): r for r in reversed(list(csv.DictReader(f)))}
        keys = sorted(clips)
        keys = sorted(random.Random(SEED).sample(keys, min(limit, len(keys))))
        by_folder = defaultdict(list)
        for folder, clip in keys:
            by_folder[folder].append(clip)
        made = failed = 0
        for folder, names in by_folder.items():
            base = os.path.join(raw, folder_name, species)
            with zipfile.ZipFile(os.path.join(base, f"[라벨]{folder}.zip")) as lab, zipfile.ZipFile(os.path.join(base, f"[원천]{folder}.zip")) as src:
                wanted, members = set(names), {}
                for name in src.namelist():
                    m = FRAME.search(name)
                    if m and m.group(1) in wanted:
                        members[m.group(1), int(m.group(2))] = name
                for clip in names:
                    use = "train" if split == "train" else ("pick", "judge")[hashlib.md5(clip.encode()).digest()[0] % 2]
                    key = f"hub_{species}_{zlib.crc32(folder.encode()):08x}_{zlib.crc32(clip.encode()):08x}"
                    if os.path.exists(os.path.join(root, "images", use, key + ".jpg")):
                        made += 1
                        continue
                    try:
                        numbers = [int(n) for n in clips[folder, clip]["frames"].split(";")]
                        number = numbers[len(numbers) // 2]
                        anns = json.loads(lab.read(f"{folder}/{clip}.json").decode("utf-8-sig"))["annotations"]
                        b = next(a for a in anns if int(a["frame_number"]) == number)["bounding_box"]
                        jpg = src.read(members[clip, number])
                        w, h = Image.open(io.BytesIO(jpg)).size
                        save(root, use, key, jpg, [(SPECIES[species], b["x"] / w, b["y"] / h, (b["x"] + b["width"]) / w, (b["y"] + b["height"]) / h)])
                        made += 1
                    except (KeyError, StopIteration, ValueError, OSError):
                        failed += 1
        print(f"AI Hub {species} {split}: {made}장, 읽지 못함 {failed}장", flush=True)


def read_label(path):
    out = []
    with open(path, encoding="utf-8") as f:
        for line in f:
            k, cx, cy, w, h = line.split()
            cx, cy, w, h = map(float, (cx, cy, w, h))
            out.append((int(k), cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2))
    return out


def image_list(root, use):
    folder = os.path.join(root, "images", use)
    for name in sorted(os.listdir(folder)):
        if name.endswith(".jpg"):
            yield os.path.join(folder, name), read_label(os.path.join(root, "labels", use, name[:-4] + ".txt"))


def home_images(root, use="judge"):
    with open(os.path.join(root, f"home-{use}.txt"), encoding="utf-8") as f:
        return {os.path.join(root, "images", use, f"oi_{i}.jpg") for i in f.read().split()}


def make_far(root, use="judge"):
    """judge(또는 pick)에서 한 마리만 있는 사진을, 아이의 높이가 화면의 7~24%가 되게 줄여 집 안 사진 위에 붙인다."""
    from PIL import Image, ImageOps

    images = list(image_list(root, use))
    home = home_images(root, use)
    empty = [p for p, _ in images if p in home]
    made = 0
    for path, boxes in images:
        if len(boxes) != 1 or not empty:
            continue
        name = os.path.basename(path)[:-4]
        if os.path.exists(os.path.join(root, "images", use + "-far", name + ".jpg")):
            made += 1
            continue
        rng = random.Random(zlib.crc32(name.encode()))
        W, H = 1280, 720
        pet, back = Image.open(path).convert("RGB"), ImageOps.fit(Image.open(rng.choice(empty)).convert("RGB"), (W, H))
        k, x0, y0, x1, y1 = boxes[0]
        scale = rng.uniform(*FAR_HEIGHT) * H / ((y1 - y0) * pet.height)
        w, h = round(pet.width * scale), round(pet.height * scale)
        if w < 8 or h < 8 or w > W or h > H:  # 아이가 원래 작아 줄일 수 없는 사진
            continue
        left, top = rng.randint(0, W - w), rng.randint(0, H - h)
        back.paste(pet.resize((w, h), Image.LANCZOS), (left, top))
        buffer = io.BytesIO()
        back.save(buffer, "JPEG", quality=90)
        save(root, use + "-far", name, buffer.getvalue(),
             [(k, (left + x0 * w) / W, (top + y0 * h) / H, (left + x1 * w) / W, (top + y1 * h) / H)])
        made += 1
    print(f"{use}-far: {made}장", flush=True)


def data(a):
    limits = {"train": a.per_species, "pick": a.per_species // 10, "judge": a.per_species // 10}
    open_images(a.root, limits, {"train": a.per_species // 4, "pick": a.per_species // 40, "judge": a.per_species // 20}, a.workers)
    for hub in a.hub:
        species, raw, lists = hub.split(":")
        ai_hub(a.root, species, raw, lists, a.per_species // 2)
    make_far(a.root)
    with open(os.path.join(a.root, "data.yaml"), "w", encoding="utf-8") as f:
        f.write(f"path: {os.path.abspath(a.root)}\ntrain: images/train\nval: images/pick\nnames: {{0: cat, 1: dog}}\n")


def train(a):
    from ultralytics import YOLO

    out = os.path.abspath(a.out)
    last = os.path.join(out, "weights", "last.pt")
    if os.path.exists(os.path.join(out, "done")):
        return
    if os.path.exists(last):
        import torch

        # 다 끝난 가중치에는 에폭이 -1로 적힌다. 그대로 이어서 하면 예제 데이터로 새 학습을 시작하므로 가른다
        if torch.load(last, map_location="cpu", weights_only=False).get("epoch", -1) >= 0:
            YOLO(last).train(resume=True)
    else:
        YOLO(a.base).train(data=os.path.abspath(os.path.join(a.root, "data.yaml")), epochs=a.epochs, patience=8, imgsz=640, batch=a.batch,
                           seed=a.seed, scale=a.scale, workers=a.workers, device=a.device, project=os.path.dirname(out), name=os.path.basename(out),
                           exist_ok=True, plots=False)
    open(os.path.join(out, "done"), "w").close()


def iou(a, b):
    w = min(a[2], b[2]) - max(a[0], b[0])
    h = min(a[3], b[3]) - max(a[1], b[1])
    if w <= 0 or h <= 0:
        return 0.0
    both = w * h
    return both / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - both)


def match(truth, found):
    """찾은 라벨마다 True. found: [(분류, 신뢰도, x0, y0, x1, y1)]. 확실한 것부터 짝짓고 한 번만 쓴다."""
    hit = [False] * len(truth)
    for f in sorted(found, key=lambda f: -f[1]):
        best = max((i for i, t in enumerate(truth) if not hit[i] and t[0] == f[0]), key=lambda i: iou(truth[i][1:], f[2:]), default=None)
        if best is not None and iou(truth[best][1:], f[2:]) >= IOU:
            hit[best] = True
    return hit


def measure(weights, images, device=None, batch=32):
    """사진마다 {분류별 라벨 수, 찾은 수, 헛것 수}."""
    from ultralytics import YOLO

    model = YOLO(weights)
    kinds = {i: CLASSES.index(n) for i, n in model.names.items() if n in CLASSES}
    rows = []
    for s in range(0, len(images), batch):
        part = images[s:s + batch]
        results = model.predict([p for p, _ in part], imgsz=640, conf=CONF, classes=list(kinds), device=device, verbose=False)
        for (_, truth), r in zip(part, results):
            found = [(kinds[int(k)], float(c), *map(float, xy)) for k, c, xy in zip(r.boxes.cls.tolist(), r.boxes.conf.tolist(), r.boxes.xyxyn.tolist())]
            hit = match(truth, found)
            row = {"extra": len(found) - sum(hit)}
            for k, name in enumerate(CLASSES):
                row[name] = sum(t[0] == k for t in truth)
                row[name + "_hit"] = sum(h for h, t in zip(hit, truth) if t[0] == k)
            rows.append(row)
    return rows


def compare(base, new, times=1000):
    """탐지율, 정밀도, 사진 한 장당 헛것과 그 차이의 95% 범위. 같은 사진끼리 짝지어 다시 뽑는다."""
    import numpy as np

    keys = [k for name in CLASSES for k in (name, name + "_hit")] + ["extra"]
    A, B = (np.array([[r[k] for k in keys] for r in rows], float) for rows in (base, new))

    def rates(M):
        s = M.sum(0)
        hits = s[1] + s[3]
        out = [s[1] / s[0] if s[0] else np.nan, s[3] / s[2] if s[2] else np.nan, hits / (hits + s[4]) if hits + s[4] else np.nan, s[4] / len(M)]
        return np.array(out)

    rng = np.random.default_rng(SEED)
    picks = [rng.integers(0, len(A), len(A)) for _ in range(times)]
    diffs = np.array([rates(B[i]) - rates(A[i]) for i in picks])
    a, b = rates(A), rates(B)
    number = lambda v: None if np.isnan(v) else round(float(v), 4)
    return {name: None if np.isnan(a[i]) and np.isnan(b[i]) else
            {"base": number(a[i]), "new": number(b[i]), "diff": number(b[i] - a[i]), "range": [number(v) for v in np.nanpercentile(diffs[:, i], [2.5, 97.5])]}
            for i, name in enumerate(["cat_found", "dog_found", "precision", "extra_per_image"])}


def evaluate(a):
    judge, home = list(image_list(a.root, "judge")), home_images(a.root)
    name = lambda x: os.path.basename(x[0])
    sets = {"hub": [x for x in judge if name(x).startswith("hub_")], "open_images": [x for x in judge if name(x).startswith("oi_") and x[1]],
            "home": [x for x in judge if x[0] in home], "alike": [x for x in judge if not x[1] and x[0] not in home], "far": list(image_list(a.root, "judge-far"))}
    result = {"weights": a.weights, "base": a.base, "conf": CONF}
    for key, images in sets.items():
        if images:
            result[key] = {"images": len(images), **compare(measure(a.base, images, a.device), measure(a.weights, images, a.device))}
    with open(a.out, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=1)
    print(json.dumps(result, ensure_ascii=False, indent=1))
    return result


def main(argv=None):
    p = argparse.ArgumentParser(description="강아지·고양이 탐지 추가 학습")
    sub = p.add_subparsers(dest="command", required=True)
    d = sub.add_parser("data")
    d.add_argument("root")
    d.add_argument("--hub", action="append", default=[], metavar="종:raw폴더:목록폴더")
    d.add_argument("--per-species", type=int, default=12000, help="학습에 쓸 Open Images 사진 수(종마다). 나머지는 이 수에 비례한다")
    d.add_argument("--workers", type=int, default=16)
    t = sub.add_parser("train")
    t.add_argument("root")
    t.add_argument("out")
    t.add_argument("--base", default="yolo11s.pt")
    t.add_argument("--epochs", type=int, default=40)
    t.add_argument("--batch", type=int, default=32)
    t.add_argument("--seed", type=int, default=SEED)
    t.add_argument("--scale", type=float, default=0.5, help="확대·축소 폭. 0.9면 원래의 0.1~1.9배")
    t.add_argument("--workers", type=int, default=8)
    t.add_argument("--device")
    e = sub.add_parser("eval")
    e.add_argument("root")
    e.add_argument("weights")
    e.add_argument("--base", default="yolo11s.pt")
    e.add_argument("--out", required=True)
    e.add_argument("--device")
    a = p.parse_args(argv)
    return {"data": data, "train": train, "eval": evaluate}[a.command](a)


if __name__ == "__main__":
    main()
