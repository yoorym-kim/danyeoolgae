import csv
import importlib.util
import io
import json
import pathlib
import zipfile

from PIL import Image

path = pathlib.Path(__file__).parent.parent / "scripts" / "behavior_prep.py"
spec = importlib.util.spec_from_file_location("behavior_prep", path)
prep = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prep)

FIELDS = ["split", "folder", "class", "clip", "profile", "in_train_profile", "window_start_ms", "frames"]
ms = lambda n: n * 1000 // 30


def jpg(size, color, box=None, bars=False):
    im = Image.new("RGB", size, color)
    if bars:  # 세로 영상을 가로 화면에 넣은 것처럼 양옆을 검게
        w, h = size
        im.paste((0, 0, 0), (0, 0, w // 3, h))
        im.paste((0, 0, 0), (w - w // 3, 0, w, h))
    if box:
        im.paste((255, 255, 255), (box["x"], box["y"], box["x"] + box["width"], box["y"] + box["height"]))
    buf = io.BytesIO()
    im.save(buf, "JPEG")
    return buf.getvalue()


def make(root, frames, bars=False, species="DOG"):
    folder = root / "raw" / "Training" / species
    folder.mkdir(parents=True)
    box = {"x": 100, "y": 60, "width": 40, "height": 80}
    with zipfile.ZipFile(folder / "[라벨]SIT.zip", "w") as lab, zipfile.ZipFile(folder / "[원천]SIT.zip", "w") as src:
        for clip in ("c1", "c2"):
            anns = [{"frame_number": n, "timestamp": ms(n), "bounding_box": dict(box, x=box["x"] + n % 7)} for n in frames]
            lab.writestr(f"SIT/{clip}.json", json.dumps({"annotations": anns}))
            for n in frames:
                src.writestr(f"SIT/{clip}/frame_{n}_timestamp_{ms(n)}.jpg", jpg((320, 240), (0, 0, 200), anns[0]["bounding_box"], bars and clip == "c2"))
    lists = root / "lists"
    lists.mkdir()
    for split in ("train", "val", "test"):
        with open(lists / f"{split}.csv", "w", encoding="utf-8", newline="") as f:
            w = csv.DictWriter(f, FIELDS)
            w.writeheader()
            if split == "train":
                for clip in ("c1", "c2"):
                    w.writerow({"split": "train", "folder": "SIT", "class": "앉기", "clip": clip, "profile": "p", "in_train_profile": "",
                                "window_start_ms": ms(frames[0]), "frames": ";".join(map(str, frames))})
    return root / "raw", lists


def test_V003_시간이_고른_8장을_고른다():
    frames = [(n, ms(n)) for n in range(102, 163, 6)]  # 11장
    picked = prep.pick_frames(frames)
    assert len(picked) == 8 and picked[0] == 102 and picked[-1] == 162
    assert picked == sorted(picked)


def test_V003_박스를_모두_감싸고_여백_15퍼센트의_정사각형():
    box = prep.crop_box([{"x": 10, "y": 20, "width": 40, "height": 100}, {"x": 30, "y": 0, "width": 40, "height": 50}])
    x0, y0, x1, y1 = box
    assert x1 - x0 == y1 - y0 == 156  # 긴 변 120 x 1.3
    assert (x0 + x1) / 2 == 40 and (y0 + y1) / 2 == 60  # 감싼 영역(10~70, 0~120)의 가운데


def test_V003_띠_이미지를_한_번만_만들고_다시_쓴다(tmp_path):
    raw, lists = make(tmp_path, list(range(102, 163, 6)), bars=True)
    before = sorted((p.name, p.stat().st_size) for p in raw.rglob("*"))
    out = tmp_path / "strips"

    total, barred = prep.prepare(str(raw), str(lists), str(out), workers=1)
    assert total["made"] == 2 and total["errors"] == 0
    assert {c for _, _, c in barred} == {"c2"}  # 필러박스 클립을 센다
    with open(out / "index.csv", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    assert len(rows) == 2 and rows[0]["class"] == "앉기"
    im = Image.open(out / rows[0]["path"])
    assert im.size == (224 * 8, 224)
    first = out / rows[0]["path"]
    mtime = first.stat().st_mtime_ns

    again, _ = prep.prepare(str(raw), str(lists), str(out), workers=1)
    assert again["made"] == 0 and again["skipped"] == 2
    assert first.stat().st_mtime_ns == mtime
    assert sorted((p.name, p.stat().st_size) for p in raw.rglob("*")) == before  # 원본은 그대로


def test_V003_고양이_폴더에서도_만든다(tmp_path):
    raw, lists = make(tmp_path, list(range(102, 163, 6)), species="CAT")
    total, _ = prep.prepare(raw, lists, tmp_path / "out", workers=1, species="CAT")
    assert total["made"] == 2 and total["errors"] == 0
