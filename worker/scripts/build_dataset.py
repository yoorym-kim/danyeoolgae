"""AI Hub 반려동물 행동 데이터의 학습용 목록 만들기 (V003, 이슈 #13 정제 기준).

압축을 풀지 않고 zip 안의 파일 이름과 라벨 JSON만 읽는다. 원본은 읽기만 한다.
표준 라이브러리만 쓴다(학습 서버의 python3.10에서 그대로 돈다).

  python build_dataset.py <데이터 폴더> --out-dir <목록 폴더> --report <건수.md> [--species CAT] [--train-windows N]

기준
- 행동 이름은 라벨 글자 대신 폴더 이름을 쓰고, behavior_classes.py의 분류로 묶는다. 목록에는 둘 다 남긴다.
- 프레임은 jpg가 실제로 있고 바운딩박스가 비어 있지 않은 것만 쓴다.
- Training: 0번·12번처럼 떨어진 프레임은 빼고, 이어지는 구간(102~162번 등)의 앞 2초만 쓴다.
  원천 프레임이 온전한 종은 --train-windows로 클립당 구간 수를 늘린다(클립 전체에서 고르게 고른다).
- Validation: 클립을 2초 구간으로 겹치지 않게 자른다. 클립 단위로 검증(val)/평가(test)를 나눈다.
  같은 개일 수 있는 클립(견종·나이·성별·중성화가 같은 프로필)은 같은 쪽에 두고,
  분류의 비율이 양쪽에서 비슷하도록 묶음을 배정한다. 난수 시드는 고정한다.
- 목록(CSV)에는 클립 이름과 프레임 번호만 있다. 라벨 원본이나 이미지는 없다.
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

from behavior_classes import FOLDERS, ORDER, add_species

WINDOW_MS = 2000
MIN_FRAMES = 8  # 2초 구간에 쓸 수 있는 프레임이 이보다 적으면 버린다
GAP_MS = 1000  # 프레임 사이가 이보다 벌어지면 다른 구간으로 본다
SEED = 13
MAX_SHARE_GAP = 0.10  # 분류마다 val 비율이 50%에서 이만큼 넘게 벗어나면 멈춘다
FRAME = re.compile(r"([^/]+)/frame_(\d+)_timestamp_(\d+)\.jpg$", re.I)
FIELDS = ["split", "folder", "class", "clip", "profile", "in_train_profile", "window_start_ms", "frames"]


class Clip:
    def __init__(self, split, folder, name, profile, boxed):
        self.split, self.folder, self.name, self.profile = split, folder, name, profile
        self.boxed = boxed  # 바운딩박스가 있는 프레임 번호
        self.frames = {}  # 실제 있는 프레임 번호 -> 시각(ms)


def has_box(box):
    return isinstance(box, dict) and bool(box.get("width")) and bool(box.get("height"))


def profile_of(meta):
    a = meta.get("animal") or {}
    return "|".join(str(a.get(k, "")).strip() for k in ("breed", "age", "gender", "neuter"))


def read_split(root, split, stats, species="DOG"):
    clips = {}
    folder_dir = os.path.join(root, split, species)
    for folder in FOLDERS[species]:
        with zipfile.ZipFile(os.path.join(folder_dir, f"[라벨]{folder}.zip")) as z:
            for info in z.infolist():
                if info.is_dir() or not info.filename.lower().endswith(".json"):
                    continue
                name = info.filename.rsplit("/", 1)[-1][:-5]
                try:
                    data = json.loads(z.read(info).decode("utf-8-sig"))
                    anns = data.get("annotations") or []
                    boxed = {int(a["frame_number"]) for a in anns if has_box(a.get("bounding_box"))}
                    stats[split, "라벨 프레임"] += len(anns)
                    stats[split, "바운딩박스 없는 프레임"] += len(anns) - len(boxed)
                    clips[folder, name] = Clip(split, folder, name, profile_of(data.get("metadata") or {}), boxed)
                except (ValueError, KeyError, TypeError):
                    stats[split, "읽기 실패 라벨"] += 1
        with zipfile.ZipFile(os.path.join(folder_dir, f"[원천]{folder}.zip")) as z:
            for member in z.namelist():
                m = FRAME.search(member)
                if m and (folder, m.group(1)) in clips:
                    clips[folder, m.group(1)].frames[int(m.group(2))] = int(m.group(3))
    return list(clips.values())


def usable(clip):
    """(프레임 번호, 시각) 목록: jpg가 있고 바운딩박스가 있는 프레임만, 시각순."""
    return sorted(((n, t) for n, t in clip.frames.items() if n in clip.boxed), key=lambda x: x[1])


def runs(frames):
    """시각 간격이 GAP_MS보다 크면 끊어서 이어지는 구간들로 나눈다."""
    out = []
    for f in frames:
        if out and f[1] - out[-1][-1][1] <= GAP_MS:
            out[-1].append(f)
        else:
            out.append([f])
    return out


def windows(frames, first_only):
    """이어지는 구간마다 2초씩 겹치지 않게 자른다. Training은 가장 긴 구간의 첫 2초만 쓴다."""
    parts = runs(frames)
    if first_only:
        parts = [max(parts, key=len)] if parts else []
    out = []
    for part in parts:
        i = 0
        while i < len(part):
            start = part[i][1]
            win = [f for f in part[i:] if f[1] - start <= WINDOW_MS]
            if len(win) >= MIN_FRAMES and win[-1][1] - start >= WINDOW_MS * 0.9:
                out.append((start, [n for n, _ in win]))
                if first_only:
                    return out
            i += len(win)
    return out


def spread(items, n):
    """순서를 지키며 처음부터 끝까지 고르게 n개를 고른다."""
    if len(items) <= n:
        return items
    return [items[(2 * i + 1) * len(items) // (2 * n)] for i in range(n)]


def split_val(clips, seed=SEED, species="DOG"):
    """프로필 묶음을 val/test에 배정한다. 큰 묶음부터, 분류별 목표(절반)와의 차이가 작아지는 쪽에 넣는다."""
    groups = defaultdict(Counter)
    for c in clips:
        groups[c.profile][FOLDERS[species][c.folder]] += 1
    target = Counter()
    for counts in groups.values():
        target.update(counts)
    order = sorted(groups)
    random.Random(seed).shuffle(order)
    order.sort(key=lambda p: -sum(groups[p].values()))  # 같은 크기 안에서는 섞인 순서를 유지
    sides = {"val": Counter(), "test": Counter()}
    assign = {}
    for p in order:
        def cost(side):
            trial = sides[side] + groups[p]
            other = sides["test" if side == "val" else "val"]
            return sum(abs(trial[k] - other[k]) / max(target[k], 1) for k in ORDER[species])
        side = min(("val", "test"), key=lambda s: (cost(s), sum(sides[s].values())))
        sides[side].update(groups[p])
        assign[p] = side
    return assign, sides, target


def share_problems(sides, target, species="DOG"):
    bad = []
    for k in ORDER[species]:
        if target[k]:
            share = sides["val"][k] / target[k]
            if abs(share - 0.5) > MAX_SHARE_GAP:
                bad.append(f"{k}: val {sides['val'][k]} / test {sides['test'][k]} (val {share:.1%})")
    return bad


def build(root, out_dir, seed=SEED, species="DOG", train_windows=1):
    stats = Counter()
    train = read_split(root, "Training", stats, species)
    val = read_split(root, "Validation", stats, species)
    train_profiles = {c.profile for c in train}

    rows, kept = [], defaultdict(list)
    for split, clips in (("train", train), ("valtest", val)):
        for c in clips:
            if not c.frames:
                stats[c.split, "프레임 없는 클립"] += 1
                continue
            stats[c.split, "있는데 바운딩박스 없는 프레임"] += sum(1 for n in c.frames if n not in c.boxed)
            wins = windows(usable(c), split == "train" and train_windows == 1)
            if split == "train":
                wins = spread(wins, train_windows)
            if not wins:
                stats[c.split, "2초 구간이 안 나오는 클립"] += 1
                continue
            kept[split].append((c, wins))

    assign, sides, target = split_val([c for c, _ in kept["valtest"]], seed, species)
    problems = share_problems(sides, target, species)
    if problems:
        return None, stats, assign, sides, target, problems, train_profiles, val

    for split, items in kept.items():
        for c, wins in items:
            name = "train" if split == "train" else assign[c.profile]
            for start, frames in wins:
                rows.append({"split": name, "folder": c.folder, "class": FOLDERS[species][c.folder], "clip": c.name,
                             "profile": c.profile, "in_train_profile": "" if name == "train" else
                             ("Y" if c.profile in train_profiles else "N"),
                             "window_start_ms": start, "frames": ";".join(map(str, frames))})
    os.makedirs(out_dir, exist_ok=True)
    for name in ("train", "val", "test"):
        with open(os.path.join(out_dir, f"{name}.csv"), "w", encoding="utf-8", newline="") as f:
            w = csv.DictWriter(f, FIELDS)
            w.writeheader()
            w.writerows(r for r in rows if r["split"] == name)
    return rows, stats, assign, sides, target, problems, train_profiles, val


def table(title, keys, rows, label, species):
    out = ["", f"## {title}", "", f"| {label} | train 클립 | train 구간 | val 클립 | val 구간 | test 클립 | test 구간 |",
           "|---|---|---|---|---|---|---|"]
    clips, wins = Counter(), Counter()
    seen = set()
    for r in rows:
        k = r[keys]
        wins[r["split"], k] += 1
        if (r["split"], r["folder"], r["clip"]) not in seen:
            seen.add((r["split"], r["folder"], r["clip"]))
            clips[r["split"], k] += 1
    order = ORDER[species] if keys == "class" else sorted({r[keys] for r in rows})
    for k in order + ["합계"]:
        cells = []
        for s in ("train", "val", "test"):
            c = sum(v for (sp, kk), v in clips.items() if sp == s) if k == "합계" else clips[s, k]
            w = sum(v for (sp, kk), v in wins.items() if sp == s) if k == "합계" else wins[s, k]
            cells += [str(c), str(w)]
        out.append(f"| {k} | " + " | ".join(cells) + " |")
    return out


def report(rows, stats, train_profiles, val_clips, species="DOG", train_windows=1):
    out = ["# 학습용 목록 건수 (V003)", "",
           f"종: {species}. 기준: 이슈 #13. 2초 구간({WINDOW_MS}ms), 구간당 프레임 {MIN_FRAMES}장 이상, "
           f"프레임 간격 {GAP_MS}ms 넘으면 끊음, 시드 {SEED}.",
           f"건수는 클립 수와 2초 구간 수다. Training은 클립당 구간 최대 {train_windows}개, Validation은 클립을 2초씩 잘라 여러 개다."]
    out += table(f"{len(ORDER[species])}개 분류별", "class", rows, "분류", species)
    out += table(f"{len(FOLDERS[species])}종 폴더별", "folder", rows, "폴더", species)
    val_profiles = {c.profile for c in val_clips}
    shared = val_profiles & train_profiles
    test = [r for r in rows if r["split"] == "test"]
    test_clips = {(r["folder"], r["clip"], r["in_train_profile"]) for r in test}
    out += ["", "## 프로필 (견종·나이·성별·중성화)", "", "| 항목 | 수 |", "|---|---|",
            f"| Training 프로필 | {len(train_profiles)} |",
            f"| Validation 프로필 | {len(val_profiles)} |",
            f"| Validation 프로필 중 Training에도 있는 프로필 | {len(shared)} |",
            f"| 그 프로필의 Validation 클립 | {sum(1 for c in val_clips if c.profile in shared)} / {len(val_clips)} |",
            f"| test 클립 중 Training에 있는 프로필 (Y) | {sum(1 for t in test_clips if t[2] == 'Y')} |",
            f"| test 클립 중 처음 보는 프로필 (N) | {sum(1 for t in test_clips if t[2] == 'N')} |",
            f"| val·test 양쪽에 걸친 프로필 | "
            f"{len({r['profile'] for r in rows if r['split'] == 'val'} & {r['profile'] for r in test})} |"]
    out += ["", "## 제외", "", "| 항목 | Training | Validation |", "|---|---|---|"]
    for k in ("라벨 프레임", "바운딩박스 없는 프레임", "있는데 바운딩박스 없는 프레임", "읽기 실패 라벨",
              "프레임 없는 클립", "2초 구간이 안 나오는 클립"):
        out.append(f"| {k} | {stats['Training', k]} | {stats['Validation', k]} |")
    return "\n".join(out) + "\n"


def main():
    parser = argparse.ArgumentParser(description="학습용 목록 만들기")
    parser.add_argument("root")
    parser.add_argument("--out-dir", required=True, help="train/val/test.csv를 쓸 폴더(레포 밖)")
    parser.add_argument("--report", required=True, help="건수 표를 쓸 .md")
    parser.add_argument("--train-windows", type=int, default=1, help="Training 클립당 2초 구간 수(기본 1)")
    add_species(parser)
    args = parser.parse_args()
    if args.train_windows < 1:
        parser.error("--train-windows는 1 이상")
    rows, stats, assign, sides, target, problems, train_profiles, val = build(
        args.root, args.out_dir, species=args.species, train_windows=args.train_windows)
    if problems:
        print("멈춤: 프로필 묶음 때문에 val/test 분류 비율이 크게 어긋남", *problems, sep="\n  ", file=sys.stderr)
        sys.exit(2)
    with open(args.report, "w", encoding="utf-8") as f:
        f.write(report(rows, stats, train_profiles, val, args.species, args.train_windows))
    print(f"구간 {len(rows)}개 -> {args.out_dir}, 건수 -> {args.report}")


if __name__ == "__main__":
    main()
