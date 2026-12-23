"""AI Hub 반려동물 영상(dataSetSn=59)의 라벨 분포 집계 (V003, D001).

압축을 풀지 않고 zip·tar 안의 JSON만 읽는다. 원본은 읽기만 하고 고치지 않는다.
출력은 파일 목록과 집계표뿐이다. 개별 라벨의 내용은 적지 않는다.

  python label_stats.py <데이터 폴더> --out <결과.md>
"""
import argparse
import json
import os
import re
import tarfile
import zipfile
from collections import Counter

ARCHIVES = (".zip", ".tar", ".tar.gz", ".tgz")
SPLIT = re.compile(r"(\.part\d+|\.z\d\d|\.\d{3})$", re.I)
FIELDS = {
    "종": ("species",),
    "행동": ("inspect.action", "action"),
    "행동이상": ("inspect.abnormalAction",),
    "질병·통증": ("inspect.painDisease",),
    "감정(검수)": ("inspect.emotion",),
    "감정(보호자)": ("owner.emotion",),
    "촬영 상황(보호자)": ("owner.situation",),
}
CROSS = [("종", "폴더"), ("종", "폴더", "행동"), ("종", "행동"), ("종", "행동이상"), ("종", "행동이상", "행동"), ("종", "행동이상", "감정(검수)"),
         ("종", "행동이상", "촬영 상황(보호자)")]


def pick(meta, paths):
    for path in paths:
        value = meta
        for key in path.split("."):
            value = value.get(key) if isinstance(value, dict) else None
        if value not in (None, ""):
            return str(value).strip()
    return "(없음)"


def keys_of(value, prefix="", depth=4):
    """값은 빼고 키 이름만 모은다. 필드 이름이 문서와 다른지 확인하는 데 쓴다."""
    if isinstance(value, list):
        value, prefix = (value[0] if value else None), prefix + "[]"
    if not isinstance(value, dict) or not depth:
        return {prefix} if prefix else set()
    found = set()
    for key, child in value.items():
        found |= keys_of(child, f"{prefix}.{key}" if prefix else key, depth - 1)
    return found


class Stats:
    def __init__(self):
        self.total = 0
        self.counts = Counter()
        self.schema = Counter()
        self.sources = []
        self.errors = []
        self.folder = "(없음)"  # 지금 읽는 zip의 행동 폴더

    def add(self, raw):
        data = json.loads(raw.decode("utf-8-sig"))
        meta = data.get("metadata") if isinstance(data, dict) else None
        if not isinstance(meta, dict):
            raise ValueError("metadata가 없는 JSON")
        self.total += 1
        if self.total <= 200:
            self.schema.update(keys_of(data))
        row = {name: pick(meta, paths) for name, paths in FIELDS.items()} | {"폴더": self.folder}
        for group in [(name,) for name in FIELDS] + CROSS:
            self.counts[group, tuple(row[name] for name in group)] += 1


def scan_members(stats, members, inner):
    """members: (이름, 여는 함수)의 반복. 압축 안의 압축은 한 단계까지 읽는다."""
    exts, used, bad = Counter(), 0, Counter()
    for name, opener in members:
        lower = name.lower()
        exts[os.path.splitext(lower)[1] or "(없음)"] += 1
        try:
            if lower.endswith(".json"):
                with opener() as f:
                    stats.add(f.read())
                used += 1
            elif inner and lower.endswith(".zip"):
                with opener() as f, zipfile.ZipFile(f) as z:
                    e, u, b = scan_members(stats, zip_members(z), False)
                exts, used, bad = exts + e, used + u, bad + b
        except Exception as error:  # 한 파일이 깨져도 나머지는 집계한다
            bad[type(error).__name__] += 1
    return exts, used, bad


def zip_members(z):
    for info in z.infolist():
        if not info.is_dir():
            yield info.filename, lambda info=info: z.open(info)


def tar_members(t):
    for member in t:
        if member.isfile():
            yield member.name, lambda member=member: t.extractfile(member)


def scan(root):
    stats, loose = Stats(), []
    for folder, _, files in os.walk(root):
        for file in sorted(files):
            path = os.path.join(folder, file)
            name, size, lower = os.path.relpath(path, root), os.path.getsize(path), file.lower()
            result, note = (Counter(), 0, Counter()), ""
            stats.folder = "(없음)"
            if lower.endswith(ARCHIVES):
                stats.folder = re.sub(r"^\[[^\]]*\]", "", file.split(".")[0])
                print(f"읽는 중: {name} ({size / 1e9:.2f}GB)", flush=True)
                try:
                    if lower.endswith(".zip"):
                        with zipfile.ZipFile(path) as z:
                            result = scan_members(stats, zip_members(z), True)
                    else:
                        with tarfile.open(path) as t:
                            result = scan_members(stats, tar_members(t), True)
                except Exception as error:
                    note = f"열 수 없음: {type(error).__name__}"
            elif SPLIT.search(lower):
                note = "분할 파일: 합친 뒤 읽을 수 있음"
            else:
                loose.append((path, size))
                continue
            stats.sources.append((name, size, *result, note))
    stats.folder = "(없음)"
    if loose:
        members = ((p, lambda p=p: open(p, "rb")) for p, _ in loose)
        stats.sources.append(("(압축되지 않은 파일)", sum(s for _, s in loose), *scan_members(stats, members, False), ""))
    return stats


def report(stats):
    out = ["# 라벨 집계", "", f"집계한 라벨 JSON: {stats.total}개", "", "## 파일 목록", "",
           "| 파일 | 크기(GB) | 안에 든 파일 | 읽은 JSON | 읽기 실패 | 비고 |", "|---|---|---|---|---|---|"]
    show = lambda c: ", ".join(f"{k} {v}" for k, v in c.most_common(8)) or "-"
    for name, size, exts, used, bad, note in stats.sources:
        out.append(f"| {name} | {size / 1e9:.2f} | {show(exts)} | {used} | {show(bad)} | {note} |")
    out += ["", "## JSON 필드 이름 (앞 200개 기준)", "", *(f"- `{k}` ({v})" for k, v in sorted(stats.schema.items()))]
    groups = [(name,) for name in FIELDS] + CROSS
    for group in groups:
        rows = Counter({v: n for (g, v), n in stats.counts.items() if g == group})
        out += ["", f"## {' × '.join(group)}", "", f"| {' | '.join(group)} | 건수 | 비율 |", "|" + "---|" * (len(group) + 2)]
        for values, n in rows.most_common(80):
            cells = " | ".join(v.replace("|", "/").replace("\n", " ") for v in values)
            out.append(f"| {cells} | {n} | {n / stats.total:.1%} |")
        if len(rows) > 80:
            out.append(f"\n(그 밖에 {len(rows) - 80}가지)")
    return "\n".join(out) + "\n"


def main():
    parser = argparse.ArgumentParser(description="AI Hub 라벨 분포 집계")
    parser.add_argument("root")
    parser.add_argument("--out", required=True)
    args = parser.parse_args()
    if not os.path.isdir(args.root):
        parser.error(f"폴더가 없습니다: {args.root}")
    stats = scan(args.root)
    with open(args.out, "w", encoding="utf-8") as f:
        f.write(report(stats))
    print(f"라벨 {stats.total}개 집계 -> {args.out}")


if __name__ == "__main__":
    main()
