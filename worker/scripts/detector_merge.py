"""640과 1280에서 따로 찾은 네모를 합치면 나은지 잰다 (V002, 이슈 #26 #68). 기준은 docs/accuracy-plan.md의 7번.

  python detector_merge.py judge det --out judge.json                    # 비교용 사진(judge, judge-far)
  python detector_merge.py dogs raw/Validation/DOG lists/val.csv --out dogs.json   # 강아지 val 300클립(detect-size.md와 같은 표본)

학습은 하지 않는다. 프레임마다 따로 찾고 추적은 쓰지 않는다.
"""
import argparse
import csv
import json
import os
import random
import zipfile
from concurrent.futures import ThreadPoolExecutor

import detector_train as dt

SIZES = (640, 1280)


def merge(*found):
    """여러 크기에서 찾은 네모를 종마다 NMS로 합친다. 겹치면 신뢰도가 높은 것만 남긴다."""
    kept = []
    for f in sorted((f for boxes in found for f in boxes), key=lambda f: -f[1]):
        if all(k[0] != f[0] or dt.iou(k[2:], f[2:]) < dt.IOU for k in kept):
            kept.append(f)
    return kept


def find(model, images, device=None):
    """사진마다 {방법: 찾은 네모}와 크기마다 걸린 시간(ms)의 합."""
    kinds = {i: dt.CLASSES.index(n) for i, n in model.names.items() if n in dt.CLASSES}
    out, ms = [{} for _ in images], {}
    for size in SIZES:
        results = model.predict(images, imgsz=size, conf=dt.CONF, classes=list(kinds), device=device, verbose=False)
        ms[size] = sum(sum(r.speed.values()) for r in results)
        for o, r in zip(out, results):
            o[str(size)] = [(kinds[int(k)], float(c), *map(float, xy)) for k, c, xy in zip(r.boxes.cls.tolist(), r.boxes.conf.tolist(), r.boxes.xyxyn.tolist())]
    for o in out:
        o["merged"] = merge(o["640"], o["1280"])
    return out, ms


def score(truth, found):
    hit = dt.match(truth, found)
    row = {"extra": len(found) - sum(hit)}
    for k, name in enumerate(dt.CLASSES):
        row[name] = sum(t[0] == k for t in truth)
        row[name + "_hit"] = sum(h for h, t in zip(hit, truth) if t[0] == k)
    return row


def against_640(rows):
    """rows: {방법: 줄}. 640과 견준 값."""
    return {way: dt.compare(rows["640"], rows[way]) for way in ("1280", "merged")}


def judge(a):
    from ultralytics import YOLO

    model = YOLO(a.weights)
    images, home = list(dt.image_list(a.root, "judge")), dt.home_images(a.root)
    name = lambda x: os.path.basename(x[0])
    sets = {"hub": [x for x in images if name(x).startswith("hub_")], "open_images": [x for x in images if name(x).startswith("oi_") and x[1]],
            "home": [x for x in images if x[0] in home], "alike": [x for x in images if not x[1] and x[0] not in home], "far": list(dt.image_list(a.root, "judge-far"))}
    result = {}
    for key, part in sets.items():
        rows, spent = {w: [] for w in ("640", "1280", "merged")}, dict.fromkeys(SIZES, 0.0)
        for s in range(0, len(part), 32):  # 묶는 순서와 크기를 detector_train.py의 measure와 같게 한다
            batch = part[s:s + 32]
            found, ms = find(model, [p for p, _ in batch], a.device)
            for (_, truth), f in zip(batch, found):
                for way in rows:
                    rows[way].append(score(truth, f[way]))
            for size in SIZES:
                spent[size] += ms[size]
        result[key] = {"images": len(part), "ms_per_image": {str(s): round(v / len(part), 2) for s, v in spent.items()}, **against_640(rows)}
        print(key, json.dumps(result[key]), flush=True)
    return result


def frames(raw, clips, pool):
    """(클립, [(라벨 네모, 프레임)]). 라벨 네모가 있는 프레임만."""
    import cv2
    import numpy as np

    opened = {}
    for folder, _, clip in clips:
        if folder not in opened:
            lab, src = (zipfile.ZipFile(os.path.join(raw, f"[{kind}]{folder}.zip")) for kind in ("라벨", "원천"))
            members = {}
            for n in src.namelist():
                m = dt.FRAME.search(n)
                if m:
                    members.setdefault(m[1], {})[int(m[2])] = n
            opened[folder] = lab, src, members
        lab, src, members = opened[folder]
        out, jobs = [], []
        for ann in json.loads(lab.read(f"{folder}/{clip}.json").decode("utf-8-sig"))["annotations"]:
            b, n = ann.get("bounding_box"), int(ann["frame_number"])
            if b and b.get("width") and b.get("height") and n in members[clip]:
                jobs.append((b, pool.submit(cv2.imdecode, np.frombuffer(src.read(members[clip][n]), np.uint8), cv2.IMREAD_COLOR)))
        for b, job in jobs:
            image = job.result()
            h, w = image.shape[:2]
            out.append(((b["x"] / w, b["y"] / h, (b["x"] + b["width"]) / w, (b["y"] + b["height"]) / h), image))
        yield folder + "/" + clip, out


def dogs(a):
    from ultralytics import YOLO

    with open(a.list, encoding="utf-8") as f:
        clips = sorted({(r["folder"], r["class"], r["clip"]) for r in csv.DictReader(f) if r["split"] == "val"})
    clips = random.Random(dt.SEED).sample(clips, 300)
    model, rows, spent, count = YOLO(a.weights), {w: [] for w in ("640", "1280", "merged")}, dict.fromkeys(SIZES, 0.0), 0
    with ThreadPoolExecutor(4) as pool:
        for i, (_, part) in enumerate(frames(a.raw, clips, pool), 1):
            clip = {w: {"cat": 0, "cat_hit": 0, "dog": 0, "dog_hit": 0, "extra": 0} for w in rows}
            for s in range(0, len(part), 16):
                batch = part[s:s + 16]
                found, ms = find(model, [im for _, im in batch], a.device)
                for (box, _), f in zip(batch, found):
                    for way in rows:
                        for k, v in score([(1, *box)], f[way]).items():
                            clip[way][k] += v
                for size in SIZES:
                    spent[size] += ms[size]
            count += len(part)
            for way in rows:
                rows[way].append(clip[way])
            if i % 25 == 0:
                print(i, count, flush=True)
    return {"clips": len(clips), "frames": count, "ms_per_image": {str(s): round(v / count, 2) for s, v in spent.items()},
            "note": "95% 구간은 클립을 다시 뽑아 구했다. extra_per_image는 클립 하나당 값이다", **against_640(rows)}


def main():
    p = argparse.ArgumentParser(description="두 크기로 찾아 합치기")
    sub = p.add_subparsers(dest="command", required=True)
    j, d = sub.add_parser("judge"), sub.add_parser("dogs")
    j.add_argument("root")
    d.add_argument("raw")
    d.add_argument("list")
    for q in (j, d):
        q.add_argument("--weights", default="yolo11s.pt")
        q.add_argument("--out", required=True)
        q.add_argument("--device")
    a = p.parse_args()
    result = {"judge": judge, "dogs": dogs}[a.command](a)
    with open(a.out, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=1)
    print("DONE", flush=True)


if __name__ == "__main__":
    main()
