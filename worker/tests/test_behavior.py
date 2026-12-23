"""워커의 분류 입력·구조가 학습 스크립트와 같은지 확인한다. 다르면 점수가 조용히 나빠진다."""
import importlib.util
import pathlib

import pytest

from app import behavior
from app.analyzer import Segments
from app.detector import Box

SCRIPTS = pathlib.Path(__file__).parent.parent / "scripts"


def script(name):
    spec = importlib.util.spec_from_file_location(name, SCRIPTS / f"{name}.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def test_crop_and_frame_choice_match_training():
    pytest.importorskip("PIL")
    prep = script("behavior_prep")
    px = [(100, 200, 300, 420), (150, 180, 380, 400)]  # 1280x720에서 본 박스 두 개
    boxes = [Box(1, .9, a / 1280, b / 720, c / 1280, d / 720) for a, b, c, d in px]
    assert behavior.crop_square(boxes, 1280, 720) == prep.crop_box([{"x": a, "y": b, "width": c - a, "height": d - b} for a, b, c, d in px])
    times = [i * .2 for i in range(10)]
    assert behavior.pick(times) == prep.pick_frames(list(enumerate(times)))
    assert (behavior.FRAMES, behavior.SIZE, behavior.MARGIN) == (prep.FRAMES, prep.SIZE, prep.MARGIN)


@pytest.mark.parametrize("species", ["DOG", "CAT"])
def test_model_loads_training_checkpoint_and_gives_same_output(tmp_path, species):
    torch = pytest.importorskip("torch")
    pytest.importorskip("torchvision")
    np = pytest.importorskip("numpy")
    from PIL import Image
    train = script("behavior_train")
    model = train.Model(pretrained=False, classes=behavior.CLASSES[species]).eval()
    torch.save({"model": model.state_dict(), "state": {"best_epoch": 9}, "config": {"seed": 13}}, tmp_path / "best.pt")
    frame = np.random.default_rng(0).integers(0, 255, (224, 224, 3), dtype=np.uint8)
    # 자를 정사각형이 화면과 꼭 맞는 박스라 띠 이미지로 저장했을 때와 같은 화소가 들어간다
    edge = .5 - 1 / (2 * (1 + 2 * behavior.MARGIN))
    seen = [(i * .25, frame, Box(1, .9, edge, edge, 1 - edge, 1 - edge)) for i in range(8)]
    probs = behavior.BehaviorClassifier(str(tmp_path / "best.pt"), species)(seen)
    Image.fromarray(np.concatenate([frame[:, :, ::-1]] * 8, axis=1)).save(tmp_path / "s.png")
    x, _ = train.Strips(str(tmp_path), [{"path": "s.png", "class": "눕기"}], classes=behavior.CLASSES[species])[0]
    with torch.no_grad():
        assert probs == pytest.approx(model(x[None])[0].softmax(-1).tolist(), abs=1e-4)


def test_class_order_matches_training():
    assert behavior.CLASSES == script("behavior_classes").ORDER


def test_segments_classify_every_two_seconds_and_keep_one_pet_together():
    sizes = []
    s = Segments({"DOG": lambda seen: sizes.append(len(seen)) or [0, 1, 0, 0, 0, 0]}, 1)
    for i in range(25):  # 5초, 중간에 추적 번호가 바뀐다
        s.add(i / 5, f"frame{i}", [Box(1 if i < 7 else 4, .9, 0, 0, 1, 1)])
    assert sorted(s.finish()[1]) == [0, 1, 2]
    assert sizes == [10, 10, 5]
