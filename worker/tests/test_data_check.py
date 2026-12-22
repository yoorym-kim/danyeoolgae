import importlib.util
import json
import pathlib
import zipfile

path = pathlib.Path(__file__).parent.parent / "scripts" / "data_check.py"
spec = importlib.util.spec_from_file_location("data_check", path)
data_check = importlib.util.module_from_spec(spec)
spec.loader.exec_module(data_check)


def label(frames):
    anns = [{"frame_number": n, "frame_url": "https://example.invalid/secret-77123.jpg"} for n in frames]
    return json.dumps({"metadata": {"species": "DOG"}, "annotations": anns})


def make(root, split, labels, frames):
    folder = root / split / "DOG"
    folder.mkdir(parents=True)
    with zipfile.ZipFile(folder / "[라벨]SIT.zip", "w") as z:
        for clip, numbers in labels.items():
            z.writestr(f"SIT/{clip}.json", label(numbers))
        z.writestr("SIT/깨짐.json", "{")
    with zipfile.ZipFile(folder / "[원천]SIT.zip", "w") as z:
        for clip, numbers in frames.items():
            for n in numbers:
                z.writestr(f"SIT/{clip}/frame_{n}_timestamp_{n * 33}.jpg", b"0")


def test_V003_라벨과_프레임의_짝을_센다(tmp_path):
    want = list(range(0, 168, 6))  # 0, 6, ..., 162 (28장)
    lex13 = sorted(want, key=data_check.lex_key)[:13]  # 0, 102, 108, ..., 12, ...
    assert lex13[:3] == [0, 102, 108]
    make(tmp_path, "Training",
         {"20201023_dog-sit-000001.mp4": want, "20201023_dog-sit-000002.mp4": want, "20201023_dog-sit-000003.mp4": want},
         {"20201023_dog-sit-000001.mp4": lex13, "20201023_dog-sit-000002.mp4": lex13, "20201023_dog-sit-000009.mp4": [0]})
    make(tmp_path, "Validation",
         {"20201029_dog-sit-000002.mp4": want, "20201029_dog-sit-000010.mp4": want},
         {"20201029_dog-sit-000002.mp4": want, "20201029_dog-sit-000010.mp4": want})
    before = sorted(p.name for p in tmp_path.rglob("*"))

    groups, archives = data_check.scan(tmp_path, crc=True)
    train = data_check.summarize(groups["Training", "SIT"])
    val = data_check.summarize(groups["Validation", "SIT"])
    text = data_check.report(groups, archives)

    assert (train["라벨"], train["클립"], train["짝"], train["라벨만"], train["프레임만"]) == (3, 3, 2, 1, 1)
    assert train["프레임 중앙값"] == 13 and train["라벨 프레임 중앙값"] == 28
    assert abs(train["있는 비율"] - 13 / 28) < 1e-9 and train["사전순 앞부분"] == 2 and train["읽기 실패"] == 1
    assert val["있는 비율"] == 1 and val["사전순 앞부분"] == 0
    assert "| 클립 이름(날짜 포함) | 0 |" in text
    assert "| 영상 ID(날짜 뺀 종-행동-번호) | 1 |" in text  # dog-sit-000002
    assert "| 정상 |" in text
    assert "77123" not in text and "example.invalid" not in text
    assert sorted(p.name for p in tmp_path.rglob("*")) == before


def test_V003_깨진_압축은_열_수_없음으로_적는다(tmp_path):
    folder = tmp_path / "Training" / "DOG"
    folder.mkdir(parents=True)
    (folder / "[원천]SIT.zip").write_bytes(b"not a zip")
    groups, archives = data_check.scan(tmp_path, crc=True)
    assert archives[0][2] == "열 수 없음: BadZipFile"
