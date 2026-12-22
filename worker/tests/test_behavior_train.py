import csv
import importlib.util
import json
import pathlib

import pytest

torch = pytest.importorskip("torch")
pytest.importorskip("torchvision")
from PIL import Image  # noqa: E402

path = pathlib.Path(__file__).parent.parent / "scripts" / "behavior_train.py"
spec = importlib.util.spec_from_file_location("behavior_train", path)
bt = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bt)

COLORS = {"걷기·뛰기": (220, 40, 40), "눕기": (40, 220, 40), "기타": (40, 40, 220)}


def fake_strips(root):
    """분류마다 색이 다른 띠 이미지. 클립마다 구간 2개."""
    rows = []
    for split, n in (("train", 4), ("val", 2), ("test", 2)):
        for cls, color in COLORS.items():
            for i in range(n):
                for start in (0, 2100):
                    rel = f"{split}/{cls}_{i}_{start}.jpg"
                    (root / split).mkdir(parents=True, exist_ok=True)
                    Image.new("RGB", (224 * 8, 224), color).save(root / rel)
                    rows.append({"split": split, "folder": "F", "class": cls, "clip": f"{cls}_{i}", "window_start_ms": start,
                                 "in_train_profile": "N" if split == "test" and i == 0 else "Y", "path": rel})
    with open(root / "index.csv", "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, rows[0].keys())
        w.writeheader()
        w.writerows(rows)


def train_args(strips, out, *extra):
    return ["train", str(strips), str(out), "--epochs", "2", "--batch", "4", "--workers", "0",
            "--no-pretrained", "--max-gpu-gb", "0", "--log-every", "1000", *extra]


def test_V003_지표와_혼동행렬():
    m = bt.metrics([0, 0, 1, 1, 5], [0, 1, 1, 1, 0])
    assert m["confusion"][0] == [1, 1, 0, 0, 0, 0] and m["confusion"][5][0] == 1
    assert m["per_class"]["눕기"]["precision"] == pytest.approx(2 / 3)
    assert m["per_class"]["걷기·뛰기"]["recall"] == pytest.approx(0.5)
    assert m["macro_f1"] == pytest.approx((0.5 + 0.8 + 0.0) / 3)  # 실제로 있는 분류만 평균


def test_V003_반전은_8장에_똑같이_적용된다(tmp_path):
    im = Image.new("RGB", (224 * 8, 224))
    for i in range(8):
        im.paste((i * 30, 0, 0), (224 * i, 0, 224 * i + 112, 224))  # 프레임마다 왼쪽 절반만 칠함
    im.save(tmp_path / "s.jpg")
    row = {"path": "s.jpg", "class": "눕기"}
    plain, _ = bt.Strips(str(tmp_path), [row])[0]
    bt.random.seed(0)
    flips = [bt.Strips(str(tmp_path), [row], flip=True)[0][0] for _ in range(8)]
    flipped = next(x for x in flips if not torch.equal(x, plain))
    assert torch.allclose(flipped, plain.flip(-1))  # 프레임 순서는 그대로, 8장 모두 좌우만 뒤집힘


def test_V003_학습하고_저장한_지점부터_이어서_학습한다(tmp_path):
    fake_strips(tmp_path / "strips")
    full = bt.main(train_args(tmp_path / "strips", tmp_path / "a"))
    assert (tmp_path / "a" / "epoch_01.pt").exists() and (tmp_path / "a" / "best.pt").exists()
    assert [h["epoch"] for h in full["history"]] == [1, 2]

    one = bt.main(train_args(tmp_path / "strips", tmp_path / "b", "--epochs", "1"))
    assert one["epoch"] == 1
    resumed = bt.main(train_args(tmp_path / "strips", tmp_path / "b", "--resume", str(tmp_path / "b" / "epoch_01.pt")))
    assert [h["epoch"] for h in resumed["history"]] == [1, 2]
    # 이어서 한 2에폭이 처음부터 한 2에폭과 같다
    assert resumed["history"][1]["train_loss"] == pytest.approx(full["history"][1]["train_loss"], rel=1e-3)

    out = tmp_path / "test.json"
    result = bt.main(["eval", str(tmp_path / "strips"), str(tmp_path / "a" / "best.pt"), "--split", "test",
                      "--out", str(out), "--workers", "0", "--batch", "4"])
    saved = json.loads(out.read_text(encoding="utf-8"))
    assert saved["window"]["n"] == 12 and saved["clip"]["n"] == 6
    assert saved["majority_class"] in COLORS and "unseen_profile" in saved
    assert result["clip"]["confusion"] == saved["clip"]["confusion"]


def test_V003_조기_종료(tmp_path):
    fake_strips(tmp_path / "strips")
    state = bt.main(train_args(tmp_path / "strips", tmp_path / "c", "--epochs", "10", "--patience", "1"))
    assert state["epoch"] < 10 and state["bad_epochs"] == 1
