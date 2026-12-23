"""행동 분류 학습용 입력 만들기 (V003, 이슈 #12 #13).

build_dataset.py가 만든 목록(train/val/test.csv)의 2초 구간마다
- 시간 간격이 고른 프레임 8장을 고르고,
- 구간 안 바운딩박스를 모두 감싸는 영역에 여백 15%를 주어 정사각형으로 잘라 224로 맞춘 뒤,
- 8장을 가로로 이어 붙인 JPEG 한 장(1792x224)으로 한 번만 저장한다. 이미 있으면 건너뛴다.

원본 zip은 읽기만 한다. 영역이 화면 밖으로 나가면 검은색으로 채운다(늘이거나 줄이지 않음).

  python behavior_prep.py <raw 폴더> <목록 폴더> <저장 폴더> [--species CAT] [--workers 8] [--limit N]
"""
import argparse
import csv
import json
import os
import random
import re
import sys
import zipfile
from collections import Counter, defaultdict
from multiprocessing import Pool

from PIL import Image

from behavior_classes import add_species

FRAMES = 8
SIZE = 224
MARGIN = 0.15
QUALITY = 90
SEED = 13
SPLIT_DIR = {"train": "Training", "val": "Validation", "test": "Validation"}
FRAME = re.compile(r"([^/]+)/frame_(\d+)_timestamp_(\d+)\.jpg$", re.I)
INDEX_FIELDS = ["split", "folder", "class", "clip", "window_start_ms", "in_train_profile", "path"]


def pick_frames(frames, n=FRAMES):
    """frames: (번호, 시각) 시각순. 구간 처음부터 끝까지 고른 시각 n개에 가장 가까운 프레임을 고른다."""
    t0, t1 = frames[0][1], frames[-1][1]
    targets = [t0 + (t1 - t0) * i / (n - 1) for i in range(n)]
    return [min(frames, key=lambda f: abs(f[1] - t))[0] for t in targets]


def crop_box(boxes, margin=MARGIN):
    """바운딩박스들을 모두 감싸는 영역에 여백을 주고, 긴 변에 맞춘 정사각형으로 만든다."""
    x0 = min(b["x"] for b in boxes)
    y0 = min(b["y"] for b in boxes)
    x1 = max(b["x"] + b["width"] for b in boxes)
    y1 = max(b["y"] + b["height"] for b in boxes)
    w, h = x1 - x0, y1 - y0
    side = max(w, h) * (1 + 2 * margin)
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
    return tuple(round(v) for v in (cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2))


def side_bars(im, dark=8):
    """왼쪽·오른쪽 끝 열이 거의 검으면 True(세로 영상을 가로 화면에 넣은 필러박스)."""
    g = im.convert("L").resize((64, 16))
    col = lambda x: sum(g.getpixel((x, y)) for y in range(16)) / 16
    return col(0) < dark and col(63) < dark


def out_path(out_dir, row):
    return os.path.join(out_dir, row["split"], row["folder"], f"{row['clip']}_{row['window_start_ms']}.jpg")


def work(job):
    """한 (원본 폴더, 행동) 묶음의 구간을 처리한다. 결과: (만든 수, 건너뛴 수, 필러박스 클립 집합, 오류 수)"""
    raw, species, split_dir, folder, rows, out_dir = job
    made = skipped = errors = 0
    barred = set()
    lab = zipfile.ZipFile(os.path.join(raw, split_dir, species, f"[라벨]{folder}.zip"))
    src = zipfile.ZipFile(os.path.join(raw, split_dir, species, f"[원천]{folder}.zip"))
    members = {}
    for name in src.namelist():
        m = FRAME.search(name)
        if m:
            members[m.group(1), int(m.group(2))] = name
    labels = {}
    for row in rows:
        path = out_path(out_dir, row)
        if os.path.exists(path):
            skipped += 1
            continue
        try:
            clip = row["clip"]
            if clip not in labels:
                anns = json.loads(lab.read(f"{folder}/{clip}.json").decode("utf-8-sig"))["annotations"]
                labels = {clip: {int(a["frame_number"]): a for a in anns}}
            anns = labels[clip]
            numbers = [int(n) for n in row["frames"].split(";")]
            frames = sorted(((n, int(anns[n]["timestamp"])) for n in numbers), key=lambda f: f[1])
            box = crop_box([anns[n]["bounding_box"] for n in numbers])
            strip = Image.new("RGB", (SIZE * FRAMES, SIZE))
            for i, n in enumerate(pick_frames(frames)):
                im = Image.open(src.open(members[clip, n])).convert("RGB")
                if i == 0 and side_bars(im):
                    barred.add((row["split"], folder, clip))
                strip.paste(im.crop(box).resize((SIZE, SIZE), Image.BILINEAR), (SIZE * i, 0))
            os.makedirs(os.path.dirname(path), exist_ok=True)
            tmp = path + ".tmp"
            strip.save(tmp, "JPEG", quality=QUALITY)
            os.replace(tmp, path)  # 중간에 끊겨도 반쯤 쓴 파일이 남지 않는다
            made += 1
        except (KeyError, ValueError, OSError) as error:
            errors += 1
            print(f"오류 {row['split']} {folder} {row['clip']}: {type(error).__name__}", file=sys.stderr, flush=True)
    return made, skipped, barred, errors


class _Serial:
    """workers=1이면 프로세스를 띄우지 않는다(테스트·Windows용)."""
    def __enter__(self):
        return self

    def __exit__(self, *_):
        return False


def read_lists(lists_dir, limit=None):
    rows = []
    for split in ("train", "val", "test"):
        with open(os.path.join(lists_dir, f"{split}.csv"), encoding="utf-8") as f:
            part = list(csv.DictReader(f))
        if limit:
            clips = sorted({(r["folder"], r["clip"]) for r in part})
            keep = set(random.Random(SEED).sample(clips, min(limit, len(clips))))
            part = [r for r in part if (r["folder"], r["clip"]) in keep]
        rows += part
    return rows


def prepare(raw, lists_dir, out_dir, workers=8, limit=None, species="DOG"):
    rows = read_lists(lists_dir, limit)
    groups = defaultdict(list)
    for r in rows:
        groups[SPLIT_DIR[r["split"]], r["folder"]].append(r)
    jobs = [(raw, species, s, f, sorted(g, key=lambda r: r["clip"]), out_dir) for (s, f), g in sorted(groups.items())]
    total, barred = Counter(), set()
    pool = Pool(workers) if workers > 1 else None
    with pool or _Serial():
        for made, skipped, bars, errors in (pool.imap_unordered(work, jobs) if pool else map(work, jobs)):
            total["made"] += made
            total["skipped"] += skipped
            total["errors"] += errors
            barred |= bars
            print(f"진행: 만듦 {total['made']} 건너뜀 {total['skipped']} 오류 {total['errors']}", flush=True)
    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, "index.csv"), "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, INDEX_FIELDS)
        w.writeheader()
        for r in rows:
            path = out_path(out_dir, r)
            if os.path.exists(path):
                w.writerow({k: r.get(k, "") for k in INDEX_FIELDS[:-1]} | {"path": os.path.relpath(path, out_dir)})
    bars = Counter(s for s, _, _ in barred)
    print(f"끝: {dict(total)}, 필러박스 클립 {dict(bars)}", flush=True)
    return total, barred


def main():
    parser = argparse.ArgumentParser(description="행동 분류 입력(8프레임 띠 이미지) 만들기")
    parser.add_argument("raw")
    parser.add_argument("lists")
    parser.add_argument("out")
    parser.add_argument("--workers", type=int, default=8)
    parser.add_argument("--limit", type=int, help="split마다 클립 N개만(짧은 시험용)")
    add_species(parser)
    args = parser.parse_args()
    total, _ = prepare(args.raw, args.lists, args.out, args.workers, args.limit, args.species)
    sys.exit(1 if total["errors"] else 0)


if __name__ == "__main__":
    main()
