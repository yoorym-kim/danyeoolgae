import csv
import importlib.util
import json
import pathlib
import zipfile

path = pathlib.Path(__file__).parent.parent / "scripts" / "build_dataset.py"
spec = importlib.util.spec_from_file_location("build_dataset", path)
bd = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bd)

TRAIN_FRAMES = [0, 12] + list(range(102, 163, 6))  # Training 원천처럼 0·12번과 102~162번만 있다
ALL_FRAMES = list(range(0, 300, 6))  # 0~294번, 약 10초
ms = lambda n: n * 1000 // 30


def make(root, split, clips, species="DOG"):
    """clips: (폴더, 클립, 프로필 dict, 라벨 프레임, 있는 프레임, 박스 없는 프레임)"""
    folder = root / split / species
    folder.mkdir(parents=True)
    by_folder = {f: [] for f in bd.FOLDERS[species]}
    for c in clips:
        by_folder[c[0]].append(c)
    for name, items in by_folder.items():
        with zipfile.ZipFile(folder / f"[라벨]{name}.zip", "w") as lab, zipfile.ZipFile(folder / f"[원천]{name}.zip", "w") as src:
            for _, clip, animal, labeled, present, nobox in items:
                anns = [{"frame_number": n, "timestamp": ms(n),
                         "bounding_box": {} if n in nobox else {"x": 1, "y": 1, "width": 10, "height": 10}} for n in labeled]
                lab.writestr(f"{name}/{clip}.json", json.dumps({"metadata": {"animal": animal}, "annotations": anns}))
                for n in present:
                    src.writestr(f"{name}/{clip}/frame_{n}_timestamp_{ms(n)}.jpg", b"0")


def dog(i):
    return {"breed": f"견종{i}", "age": i, "gender": "MALE", "neuter": "Y"}


def read(out, name):
    with open(out / f"{name}.csv", encoding="utf-8") as f:
        return list(csv.DictReader(f))


def test_V003_Training은_이어지는_구간의_2초만_쓴다():
    frames = [(n, ms(n)) for n in TRAIN_FRAMES]
    wins = bd.windows(frames, first_only=True)
    assert len(wins) == 1
    assert wins[0][1] == list(range(102, 163, 6))  # 0번·12번은 빠진다


def test_V003_Validation은_2초씩_겹치지_않게_자른다():
    wins = bd.windows([(n, ms(n)) for n in ALL_FRAMES], first_only=False)
    starts = [w[0] for w in wins]
    assert len(wins) == 4  # 약 9.8초 -> 2초 구간 4개(남은 끝은 버림)
    assert all(b - a > bd.WINDOW_MS for a, b in zip(starts, starts[1:]))
    assert not set(wins[0][1]) & set(wins[1][1])


def test_V003_목록을_만들고_같은_프로필은_한쪽에만_둔다(tmp_path):
    train = [("LYING", "t1", dog(1), ALL_FRAMES, TRAIN_FRAMES, {108}),
             ("BODYLOWER", "t2", dog(2), ALL_FRAMES, TRAIN_FRAMES, set()),
             ("SIT", "t3", dog(3), ALL_FRAMES, [0, 12], set())]  # 2초 구간이 안 나온다
    val = []
    for i in range(8):  # 프로필 8개, 분류마다 같은 수
        for folder in ("WALKRUN", "LYING", "SIT", "TURN", "BODYSCRATCH", "MOUNTING"):
            val.append((folder, f"v{i}{folder}", dog(i), ALL_FRAMES, ALL_FRAMES, set()))
    make(tmp_path / "data", "Training", train)
    make(tmp_path / "data", "Validation", val)
    before = sorted(p.name for p in (tmp_path / "data").rglob("*"))

    out = tmp_path / "lists"
    rows, stats, assign, sides, target, problems, train_profiles, val_clips = bd.build(tmp_path / "data", out)
    tr, va, te = read(out, "train"), read(out, "val"), read(out, "test")

    assert problems == []
    assert {(r["folder"], r["class"]) for r in tr} == {("LYING", "눕기"), ("BODYLOWER", "눕기")}
    # 박스 없는 108번은 빠진다
    assert [r for r in tr if r["clip"] == "t1"][0]["frames"].split(";") == ["102", "114", "120", "126", "132", "138", "144", "150", "156", "162"]
    assert stats["Training", "2초 구간이 안 나오는 클립"] == 1
    assert not {r["profile"] for r in va} & {r["profile"] for r in te}
    assert {r["in_train_profile"] for r in te} <= {"Y", "N"}
    for r in te:
        assert (r["in_train_profile"] == "Y") == (r["profile"] in {bd.profile_of({"animal": dog(i)}) for i in (1, 2, 3)})
    assert len({(r["clip"]) for r in va}) == len({(r["clip"]) for r in te}) == 24  # 프로필 4개씩
    text = bd.report(rows, stats, train_profiles, val_clips)
    assert "| val·test 양쪽에 걸친 프로필 | 0 |" in text
    assert "| Validation 프로필 중 Training에도 있는 프로필 | 3 |" in text
    assert sorted(p.name for p in (tmp_path / "data").rglob("*")) == before

    again = tmp_path / "again"
    bd.build(tmp_path / "data", again)
    assert read(again, "test") == te  # 시드가 고정돼 같은 결과


def test_V003_한_묶음이_너무_커서_비율이_깨지면_멈춘다(tmp_path):
    val = [("WALKRUN", f"big{i}", dog(0), ALL_FRAMES, ALL_FRAMES, set()) for i in range(10)]
    val += [("WALKRUN", "small", dog(1), ALL_FRAMES, ALL_FRAMES, set())]
    make(tmp_path / "data", "Training", [])
    make(tmp_path / "data", "Validation", val)
    rows, *_, problems, _, _ = bd.build(tmp_path / "data", tmp_path / "lists")
    assert rows is None and problems and problems[0].startswith("걷기·뛰기")
    assert not (tmp_path / "lists").exists()


def test_V003_고양이는_고양이_폴더와_분류로_만들고_구간을_더_쓸_수_있다(tmp_path):
    long = list(range(0, 900, 6))  # 약 30초, 2초 구간 14개
    train = [("GROOMING", "g", dog(1), long, long, set()), ("GETDOWN", "d", dog(2), ALL_FRAMES, TRAIN_FRAMES, set())]
    val = [(f, f"v{i}{f}", dog(i), ALL_FRAMES, ALL_FRAMES, set()) for i in range(4)
           for f in ("WALKRUN", "LYING", "SITDOWN", "GROOMING", "ARCH")]
    make(tmp_path / "data", "Training", train, "CAT")
    make(tmp_path / "data", "Validation", val, "CAT")

    one, *_ = bd.build(tmp_path / "data", tmp_path / "one", species="CAT")
    rows, stats, *_, profiles, clips = bd.build(tmp_path / "data", tmp_path / "three", species="CAT", train_windows=3)
    tr = read(tmp_path / "three", "train")

    assert [r["clip"] for r in one if r["split"] == "train"].count("g") == 1
    starts = [int(r["window_start_ms"]) for r in tr if r["clip"] == "g"]
    assert len(starts) == 3 and starts == sorted(starts) and starts[-1] - starts[0] > 15000  # 클립 전체에서 고르게
    assert [r["class"] for r in tr if r["clip"] == "d"] == ["눕기"]
    text = bd.report(rows, stats, profiles, clips, "CAT", 3)
    assert "## 5개 분류별" in text and "| 그루밍 |" in text and "긁기" not in text


def test_V003_모든_폴더가_그_종의_분류로_묶인다():
    for species, folders in bd.FOLDERS.items():
        assert set(folders.values()) == set(bd.ORDER[species])
