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


def fake_strips(root, colors=COLORS):
    """분류마다 색이 다른 띠 이미지. 클립마다 구간 2개."""
    rows = []
    for split, n in (("train", 4), ("val", 2), ("test", 2)):
        for cls, color in colors.items():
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


def test_V003_시드를_적지_않으면_13이고_이어서_학습할_때_시드가_다르면_멈춘다(tmp_path):
    strips = tmp_path / "strips"
    fake_strips(strips)
    base = bt.main(train_args(strips, tmp_path / "base"))
    same = bt.main(train_args(strips, tmp_path / "s13", "--seed", "13"))
    full = bt.main(train_args(strips, tmp_path / "s17", "--seed", "17"))
    losses = [[h["train_loss"] for h in s["history"]] for s in (base, same, full)]
    assert losses[0] == pytest.approx(losses[1], rel=1e-3) and losses[0] != pytest.approx(losses[2], rel=1e-3)
    assert [json.loads((tmp_path / d / "config.json").read_text(encoding="utf-8"))["seed"] for d in ("base", "s17")] == [13, 17]

    first = str(tmp_path / "s17" / "epoch_01.pt")
    with pytest.raises(SystemExit):
        bt.main(train_args(strips, tmp_path / "x", "--resume", first))
    resumed = bt.main(train_args(strips, tmp_path / "r17", "--seed", "17", "--resume", first))
    assert resumed["history"][1]["train_loss"] == pytest.approx(full["history"][1]["train_loss"], rel=1e-3)


def test_V003_조기_종료(tmp_path):
    fake_strips(tmp_path / "strips")
    state = bt.main(train_args(tmp_path / "strips", tmp_path / "c", "--epochs", "10", "--patience", "1"))
    assert state["epoch"] < 10 and state["bad_epochs"] == 1


def test_V003_고양이_분류로_학습하고_평가는_체크포인트의_종을_따른다(tmp_path):
    fake_strips(tmp_path / "strips", {"그루밍": (220, 40, 40), "눕기": (40, 220, 40)})
    with pytest.raises(SystemExit):  # 종을 빠뜨리면 개 분류로 학습하지 않고 멈춘다
        bt.main(train_args(tmp_path / "strips", tmp_path / "x"))
    bt.main(train_args(tmp_path / "strips", tmp_path / "cat", "--species", "CAT", "--epochs", "1"))
    with pytest.raises(SystemExit):
        bt.main(train_args(tmp_path / "strips", tmp_path / "x", "--resume", str(tmp_path / "cat" / "epoch_01.pt")))
    result = bt.main(["eval", str(tmp_path / "strips"), str(tmp_path / "cat" / "best.pt"), "--split", "val",
                      "--out", str(tmp_path / "val.json"), "--workers", "0"])
    assert result["species"] == "CAT"
    assert list(result["window"]["per_class"]) == bt.ORDER["CAT"] and len(result["window"]["confusion"]) == 5


def test_V003_종이_적히지_않은_예전_개_가중치도_평가한다(tmp_path):
    fake_strips(tmp_path / "strips")
    bt.main(train_args(tmp_path / "strips", tmp_path / "dog", "--epochs", "1"))
    ck = torch.load(tmp_path / "dog" / "best.pt", weights_only=False)
    del ck["config"]["species"]
    torch.save(ck, tmp_path / "old.pt")
    result = bt.main(["eval", str(tmp_path / "strips"), str(tmp_path / "old.pt"), "--split", "val",
                      "--out", str(tmp_path / "val.json"), "--workers", "0"])
    assert result["species"] == "DOG" and len(result["window"]["confusion"]) == 6


def moving_strip(path):
    """프레임마다 다른 무늬의 띠 이미지."""
    g = torch.Generator().manual_seed(1)
    blocks = torch.randint(0, 255, (14, 14 * 8, 3), generator=g, dtype=torch.uint8)
    Image.fromarray(blocks.numpy()).resize((224 * 8, 224), Image.NEAREST).save(path, quality=95)


def test_V003_증강은_8장에_똑같이_적용되고_시드가_같으면_같다(tmp_path):
    frame = torch.rand(1, 3, 224, 224, generator=torch.Generator().manual_seed(1))
    same = frame.expand(8, -1, -1, -1)
    changed = 0
    for seed in range(30):
        out = bt.camera(same, bt.random.Random(seed))
        assert out.shape == same.shape and 0 <= out.min() and out.max() <= 1.0001
        spread = (out - out[:1]).abs().max()
        assert spread < 0.4  # 잡음 말고는 프레임마다 다르지 않다
        assert torch.equal(out, bt.camera(same, bt.random.Random(seed)))
        changed += not torch.equal(out, same)
    assert changed > 20


def test_V003_증강을_적지_않으면_입력이_예전과_같고_평가용_변형은_늘_같다(tmp_path):
    moving_strip(tmp_path / "s.jpg")
    row = {"path": "s.jpg", "class": "눕기"}
    get = lambda **k: bt.Strips(str(tmp_path), [row], **k)[0][0]
    im = torch.from_numpy(bt.np.asarray(Image.open(tmp_path / "s.jpg")).copy())
    old = (im.view(224, 8, 224, 3).permute(1, 3, 0, 2).float() / 255 - bt.MEAN) / bt.STD
    assert torch.equal(get(), old)
    for view in bt.VIEWS:
        assert torch.equal(get(view=view), get(view=view)) and not torch.equal(get(view=view), old)


def test_V003_눕기와_앉기는_하나로_보고_앞뒤_두_구간까지_평균한다():
    rows = [{"folder": "F", "clip": c, "window_start_ms": str(s)} for c, s in [("a", 10000), ("a", 0), ("a", 2000), ("b", 0)]]
    probs = torch.tensor([[0., 0, 1, 0, 0, 0], [0, 1, 0, 0, 0, 0], [1, 0, 0, 0, 0, 0], [0, 0, 0, 0, 0, 1]])
    s = bt.smoothed(probs, rows)
    assert torch.allclose(s[0], torch.tensor([1 / 3, 1 / 3, 1 / 3, 0, 0, 0])) and torch.equal(s[3], probs[3])
    assert bt.rest(probs, torch.tensor([1, 2, 1, 5])) == {"precision": 1.0, "recall": pytest.approx(2 / 3)}


def test_V003_증강과_라벨_완화로_학습하고_다른_설정으로는_이어_학습하지_않는다(tmp_path):
    strips = tmp_path / "strips"
    fake_strips(strips)
    options = ("--augment", "camera", "--label-smoothing", "0.1")
    full = bt.main(train_args(strips, tmp_path / "a", *options))
    first = str(tmp_path / "a" / "epoch_01.pt")
    with pytest.raises(SystemExit):
        bt.main(train_args(strips, tmp_path / "x", "--resume", first))
    resumed = bt.main(train_args(strips, tmp_path / "b", "--resume", first, *options))
    assert resumed["history"][1]["train_loss"] == pytest.approx(full["history"][1]["train_loss"], rel=1e-3)
    result = bt.main(["eval", str(strips), str(tmp_path / "a" / "best.pt"), "--split", "val", "--view", "dark",
                      "--out", str(tmp_path / "v.json"), "--workers", "0"])
    assert result["view"] == "dark" and set(result["rest"]) == {"window", "smoothed"}


def test_V003_가중치_평균은_학습을_바꾸지_않고_이어서_해도_같다(tmp_path):
    fake_strips(tmp_path / "s")
    plain = bt.main(train_args(tmp_path / "s", tmp_path / "a"))
    ema = bt.main(train_args(tmp_path / "s", tmp_path / "b", "--ema", "0.9"))
    assert [h["train_loss"] for h in plain["history"]] == [h["train_loss"] for h in ema["history"]]
    first = [*train_args(tmp_path / "s", tmp_path / "c", "--ema", "0.9", "--keep-last"), "--epochs", "1"]
    bt.main(first)
    resumed = bt.main(train_args(tmp_path / "s", tmp_path / "c", "--ema", "0.9", "--keep-last", "--resume", str(tmp_path / "c" / "epoch_01.pt")))
    assert resumed["history"][1]["val_window_macro_f1_ema"] == pytest.approx(ema["history"][1]["val_window_macro_f1_ema"])
    assert not (tmp_path / "c" / "epoch_01.pt").exists() and (tmp_path / "c" / "best_ema.pt").exists()
    out, probs = tmp_path / "v.json", tmp_path / "v.npz"
    bt.main(["eval", str(tmp_path / "s"), str(tmp_path / "c" / "best_ema.pt"), "--split", "val", "--out", str(out), "--probs", str(probs), "--workers", "0"])
    import numpy as np
    assert len(np.load(probs)["path"]) == json.loads(out.read_text(encoding="utf-8"))["window"]["n"]


def test_V003_증강은_일부만_켤_수_있고_학습에서만_폴더를_뺀다(tmp_path):
    x = torch.rand(8, 3, 32, 32)
    import behavior_augment as ba
    assert all(torch.equal(ba.camera(x, bt.random.Random(s), parts=()), x) for s in range(20))
    fake_strips(tmp_path)
    with pytest.raises(SystemExit):
        bt.main(train_args(tmp_path, tmp_path / "a", "--exclude-folders", "없는폴더"))
    with pytest.raises(SystemExit):
        bt.main(train_args(tmp_path, tmp_path / "a", "--augment-parts", "없는증강"))


def test_V003_기타_폴더_하나를_따로_배우고_평가도_같은_분류로_한다(tmp_path):
    fake_strips(tmp_path / "s")
    index = tmp_path / "s" / "index.csv"
    with open(index, encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    for r in rows:  # 기타의 절반을 꼬리 흔들기 폴더로
        r["folder"] = "TAILING" if r["class"] == "기타" and r["clip"].endswith("_0") else r["folder"]
    with open(index, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, rows[0].keys())
        w.writeheader()
        w.writerows(rows)
    bt.main([*train_args(tmp_path / "s", tmp_path / "a", "--species", "CAT", "--separate", "TAILING"), "--epochs", "1"])
    out = tmp_path / "v.json"
    r = bt.main(["eval", str(tmp_path / "s"), str(tmp_path / "a" / "best.pt"), "--split", "val", "--out", str(out), "--workers", "0"])
    assert r["window"]["per_class"]["TAILING"]["support"] == 2 and r["window"]["per_class"]["기타"]["support"] == 2
    with pytest.raises(SystemExit):
        bt.with_separate("CAT", "WALKRUN")
