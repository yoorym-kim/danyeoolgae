"""AI Hub 반려동물 영상(dataSetSn=59)의 라벨·프레임 짝 점검 (V003, D001).

압축을 풀지 않고 zip 안의 파일 이름과 라벨 JSON만 읽는다. 원본은 읽기만 한다.
출력은 집계표뿐이다. 개별 라벨 값이나 URL은 적지 않는다.

  python data_check.py <데이터 폴더> --out <결과.md> [--species CAT] [--crc]

폴더 구조: <split>/<종>/[라벨]<행동>.zip 안에 <행동>/<클립>.json,
          <split>/<종>/[원천]<행동>.zip 안에 <행동>/<클립>/frame_<번호>_timestamp_<ms>.jpg
"""
import argparse
import json
import os
import re
import statistics
import zipfile
from collections import defaultdict

from behavior_classes import add_species

ZIP = re.compile(r"^\[(라벨|원천)\](.+)\.zip$")
FRAME = re.compile(r"([^/]+)/frame_(\d+)_timestamp_\d+\.jpg$", re.I)
VIDEO_ID = re.compile(r"([a-z]+-[a-z]+-\d+)\.mp4", re.I)


def lex_key(number):
    """파일 이름(frame_<번호>_...)을 문자열로 정렬했을 때의 순서."""
    return f"{number}_"


class Group:
    def __init__(self):
        self.labels = {}  # 클립 -> 라벨에 적힌 프레임 번호
        self.frames = defaultdict(set)  # 클립 -> 실제 있는 프레임 번호
        self.bad = 0


def read_labels(path, group):
    with zipfile.ZipFile(path) as z:
        for info in z.infolist():
            if info.is_dir() or not info.filename.lower().endswith(".json"):
                continue
            clip = info.filename.rsplit("/", 1)[-1][:-5]
            try:
                data = json.loads(z.read(info).decode("utf-8-sig"))
                group.labels[clip] = [int(a["frame_number"]) for a in data.get("annotations", [])]
            except (ValueError, KeyError, TypeError):
                group.bad += 1


def read_frames(path, group):
    with zipfile.ZipFile(path) as z:
        for name in z.namelist():
            m = FRAME.search(name)
            if m:
                group.frames[m.group(1)].add(int(m.group(2)))


def crc_check(path):
    try:
        with zipfile.ZipFile(path) as z:
            first_bad = z.testzip()
        return "정상" if first_bad is None else "CRC 오류"
    except Exception as error:
        return f"열 수 없음: {type(error).__name__}"


def scan(root, crc=False, species="DOG"):
    groups, archives = defaultdict(Group), []
    for split in sorted(os.listdir(root)):
        folder = os.path.join(root, split, species)
        if not os.path.isdir(folder):
            continue
        for file in sorted(os.listdir(folder)):
            m = ZIP.match(file)
            if not m:
                continue
            kind, action = m.groups()
            path = os.path.join(folder, file)
            print(f"읽는 중: {split}/{file}", flush=True)
            note = "-"
            try:
                (read_labels if kind == "라벨" else read_frames)(path, groups[split, action])
            except Exception as error:
                note = f"열 수 없음: {type(error).__name__}"
            if crc and note == "-":
                note = crc_check(path)
            archives.append((f"{split}/{file}", os.path.getsize(path), note))
    return groups, archives


def summarize(group):
    labels, frames = group.labels, group.frames
    paired = labels.keys() & frames.keys()
    want = sum(len(labels[c]) for c in paired)
    have = sum(len(set(labels[c]) & frames[c]) for c in paired)
    lex_prefix = 0
    for c in paired:
        order = sorted(set(labels[c]), key=lex_key)
        if frames[c] and frames[c] != set(labels[c]) and frames[c] == set(order[:len(frames[c])]):
            lex_prefix += 1
    counts = [len(f) for f in frames.values()]
    return {
        "라벨": len(labels), "클립": len(frames), "짝": len(paired),
        "라벨만": len(labels.keys() - frames.keys()), "프레임만": len(frames.keys() - labels.keys()),
        "프레임 중앙값": statistics.median(counts) if counts else 0,
        "라벨 프레임 중앙값": statistics.median(len(v) for v in labels.values()) if labels else 0,
        "있는 비율": have / want if want else 0, "사전순 앞부분": lex_prefix, "읽기 실패": group.bad,
    }


def video_ids(groups, split):
    ids = set()
    for (s, _), g in groups.items():
        if s == split:
            for clip in g.labels.keys() | g.frames.keys():
                m = VIDEO_ID.search(clip)
                ids.add(m.group(1).lower() if m else clip)
    return ids


def clips(groups, split):
    return {c for (s, _), g in groups.items() if s == split for c in g.labels.keys() | g.frames.keys()}


def report(groups, archives):
    cols = ["라벨", "클립", "짝", "라벨만", "프레임만", "프레임 중앙값", "라벨 프레임 중앙값", "있는 비율",
            "사전순 앞부분", "읽기 실패"]
    fmt = lambda k, v: f"{v:.1%}" if k == "있는 비율" else (f"{v:g}" if isinstance(v, float) else str(v))
    out = ["# 데이터 점검 (라벨·프레임 짝)", "",
           "압축을 풀지 않고 zip 안의 파일 이름과 라벨 JSON의 frame_number만 읽어 집계했다.", "",
           "- 클립: 원천 zip 안의 프레임 폴더",
           "- 짝: 라벨 JSON과 프레임 폴더가 둘 다 있는 클립",
           "- 프레임 중앙값: 클립당 실제 jpg 수의 중앙값",
           "- 라벨 프레임 중앙값: 라벨 JSON 하나에 적힌 프레임 수의 중앙값",
           "- 있는 비율: 짝 클립에서 라벨에 적힌 프레임 중 jpg가 실제로 있는 비율",
           "- 사전순 앞부분: 있는 프레임이 라벨 프레임 일부이고, 파일 이름을 문자열로 정렬했을 때의 앞부분과 정확히 같은 클립 수"]
    splits = sorted({s for s, _ in groups})
    for split in splits:
        out += ["", f"## {split}", "", "| 행동 | " + " | ".join(cols) + " |", "|" + "---|" * (len(cols) + 1)]
        total = Group()
        for (s, action), g in sorted(groups.items()):
            if s != split:
                continue
            row = summarize(g)
            out.append(f"| {action} | " + " | ".join(fmt(k, row[k]) for k in cols) + " |")
            for clip, v in g.labels.items():
                total.labels[f"{action}/{clip}"] = v
            for clip, v in g.frames.items():
                total.frames[f"{action}/{clip}"] = v
            total.bad += g.bad
        row = summarize(total)
        out.append("| **합계** | " + " | ".join(fmt(k, row[k]) for k in cols) + " |")
    if len(splits) == 2:
        a, b = splits
        out += ["", "## Training·Validation 겹침", "", "| 기준 | 겹치는 수 |", "|---|---|",
                f"| 클립 이름(날짜 포함) | {len(clips(groups, a) & clips(groups, b))} |",
                f"| 영상 ID(날짜 뺀 종-행동-번호) | {len(video_ids(groups, a) & video_ids(groups, b))} |"]
    out += ["", "## 압축 파일", "", "| 파일 | 크기(GB) | 상태 |", "|---|---|---|"]
    out += [f"| {name} | {size / 1e9:.2f} | {note} |" for name, size, note in archives]
    return "\n".join(out) + "\n"


def main():
    parser = argparse.ArgumentParser(description="AI Hub 라벨·프레임 짝 점검")
    parser.add_argument("root")
    parser.add_argument("--out", required=True)
    parser.add_argument("--crc", action="store_true", help="zip 안의 모든 파일 CRC를 검사한다(전체를 읽어 느림)")
    add_species(parser)
    args = parser.parse_args()
    if not os.path.isdir(args.root):
        parser.error(f"폴더가 없습니다: {args.root}")
    groups, archives = scan(args.root, args.crc, args.species)
    with open(args.out, "w", encoding="utf-8") as f:
        f.write(report(groups, archives))
    print(f"점검 끝 -> {args.out}")


if __name__ == "__main__":
    main()
