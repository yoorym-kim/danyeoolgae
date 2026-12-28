"""V002 V003 종에 따라 탐지와 행동 분류를 고르는지, 강아지 결과가 그대로인지 확인한다."""
import sys
import types

import pytest

from app import analyzer, behavior, detector
from app.analyzer import Segments
from app.detector import Box
from app.summarize import join_tracks, rename, summarize

DOG_LYING, CAT_LYING, GROOMING = [0, .8, .1, 0, 0, .1], [0, .8, .1, 0, .1], [0, .1, .2, .6, .1]


def box(track, species, x=0.5):
    return Box(track, .9, x - .05, .4, x + .05, .6, species)


def test_v003_posture_uses_the_class_list_of_the_species():
    assert behavior.posture(CAT_LYING, "CAT") == "LYING"
    assert behavior.posture([0, .1, .8, 0, .1], "CAT") == "SITTING"
    assert behavior.posture(GROOMING, "CAT") == "GROOMING"
    assert behavior.posture(DOG_LYING) == "LYING"


def test_v002_mixed_session_uses_each_species_model():
    segments = Segments({"DOG": lambda seen: DOG_LYING, "CAT": lambda seen: CAT_LYING}, 2)
    frames = []
    for i in range(300):  # 60초. 2번 아이는 한 구간 동안 종이 잘못 잡힌다
        boxes = [box(1, "DOG", .2), box(2, "DOG" if 100 <= i < 110 else "CAT", .8)]
        frames.append((i / 5, boxes))
        segments.add(i / 5, "frame", boxes)
    probs = segments.finish()
    assert {len(p) for p in probs[1].values()} == {6} and {len(p) for p in probs[2].values()} == {5}
    assert 10 not in probs[2]
    assert [(e["trackId"], e["label"]) for e in summarize(60, frames, [], 2, probs)["events"]] == [(1, "LYING"), (2, "LYING")]


def test_v003_species_without_weights_stays_still():
    segments = Segments({"DOG": lambda seen: DOG_LYING}, 1)
    frames = [(i / 5, [box(1, "CAT")]) for i in range(100)]
    for t, boxes in frames:
        segments.add(t, "frame", boxes)
    probs = segments.finish()
    assert probs == {}  # 강아지 모델로 고양이를 분류하지 않는다
    assert [e["label"] for e in summarize(20, frames, [], 1, probs)["events"]] == ["STILL"]


@pytest.mark.parametrize("weights, species, expected", [
    ({"DOG": "d", "CAT": None}, ["DOG"], "yolo11s-move2-behavior1"),
    ({"DOG": None, "CAT": "c"}, ["DOG"], "yolo11s-move2"),
    ({"DOG": "d", "CAT": None}, ["CAT"], "yolo11s-move2-cat"),
    ({"DOG": "d", "CAT": "c"}, ["CAT", "DOG"], "yolo11s-move2-mixed-behavior1"),
])
def test_v003_model_version(monkeypatch, weights, species, expected):
    monkeypatch.setattr(behavior, "WEIGHTS", weights)
    assert analyzer.model_version(species) == expected
    assert len(expected) <= 30  # sessions.model_version 열의 길이


@pytest.mark.parametrize("species, classes", [(("DOG",), [16]), (["CAT"], [15]), (["CAT", "DOG"], [15, 16])])
def test_v002_detector_looks_only_for_registered_species(monkeypatch, species, classes):
    class Values(list):
        def tolist(self): return list(self)

    asked = []

    class Model:
        def __init__(self, weights): pass

        def track(self, frame, **options):
            asked.append(options["classes"])
            n = len(classes)
            return [types.SimpleNamespace(boxes=types.SimpleNamespace(
                id=Values(range(n)), conf=Values([.9] * n), xyxyn=Values([[0, 0, 1, 1]] * n), cls=Values(map(float, classes))))]

    class Capture:
        left = 3
        def __init__(self, path): pass
        def isOpened(self): return True
        def get(self, key): return {"fps": 5, "count": 3}.get(key, 0)
        def grab(self): self.left -= 1; return self.left >= 0
        def retrieve(self): return True, "frame"
        def release(self): pass

    monkeypatch.setitem(sys.modules, "ultralytics", types.SimpleNamespace(YOLO=Model))
    monkeypatch.setitem(sys.modules, "cv2", types.SimpleNamespace(
        VideoCapture=Capture, CAP_PROP_FPS="fps", CAP_PROP_FRAME_COUNT="count", CAP_PROP_POS_MSEC="ms"))
    _, frames = detector.track_pets("a.mp4", species=species)
    assert asked == [classes] * 3
    assert [b.species for b in frames[0][1]] == [{16: "DOG", 15: "CAT"}[c] for c in classes]


def test_p004_one_of_each_species_becomes_one_track_each():
    """화면에서 사라졌다 나타나 번호가 80개가 되어도 강아지 하나, 고양이 하나로 모은다."""
    segments = Segments({"DOG": lambda seen: DOG_LYING, "CAT": lambda seen: CAT_LYING}, 2)
    frames = []
    for i in range(2000):  # 400초. 10초마다 번호가 바뀐다
        boxes = [box(100 + i // 50, "DOG", .2), box(200 + i // 50, "CAT", .8)]
        frames.append((i / 5, boxes))
        segments.add(i / 5, "frame", boxes)
    joined = join_tracks(frames, 2, ["CAT", "DOG"])
    result = summarize(400, rename(frames, joined), [], 2, segments.finish(joined))
    assert len(joined) == 80 and [t["trackId"] for t in result["tracks"]] == [100, 200]
    assert {(e["trackId"], e["label"], e["startSec"], e["endSec"]) for e in result["events"]} == {(100, "LYING", 0, 400), (200, "LYING", 0, 400)}


def test_p004_same_species_is_joined_only_when_sure():
    def seen(track, start, end, x):
        return [(t / 5, [box(track, "DOG", x)]) for t in range(start * 5, end * 5)]
    same_place = seen(1, 0, 10, .2) + seen(2, 40, 50, .21)
    assert join_tracks(same_place, 2, ["DOG"]) == {1: 1, 2: 1}
    elsewhere = seen(1, 0, 10, .2) + seen(2, 12, 20, .6)
    assert join_tracks(elsewhere, 2, ["DOG"]) == {1: 1, 2: 2}
    much_later = seen(1, 0, 10, .2) + seen(2, 100, 110, .2)
    assert join_tracks(much_later, 2, ["DOG"]) == {1: 1, 2: 2}
    # 둘이 붙어 있다가 함께 사라지면 누구인지 알 수 없다
    cuddling = [(t, boxes + [box(2, "DOG", .22)]) for t, boxes in seen(1, 0, 10, .2)] + seen(3, 12, 20, .21)
    assert join_tracks(cuddling, 2, ["DOG"]) == {1: 1, 2: 2, 3: 3}
    # 함께 보인 적이 있는 번호는 잇지 않는다
    together = [(t, boxes + [box(2, "DOG", .22)]) for t, boxes in seen(1, 0, 10, .2)]
    assert join_tracks(together, 2, ["DOG"]) == {1: 1, 2: 2}


def test_p004_three_pets_with_two_species_are_not_forced_into_two():
    frames = [(t / 5, [box(1, "DOG", .2), box(2, "DOG", .5), box(3, "CAT", .8)]) for t in range(50)]
    assert join_tracks(frames, 3, ["CAT", "DOG"]) == {1: 1, 2: 2, 3: 3}


def test_p004_two_boxes_of_one_pet_keep_the_surer_one():
    sure, weak = Box(1, .9, 0, 0, .1, .1, "DOG"), Box(2, .3, .5, .5, .6, .6, "DOG")
    assert rename([(0, [sure, weak])], {1: 1, 2: 1}) == [(0, [sure])]
