from app.detector import Box
from app.summarize import STEP, in_polygon, summarize

DOOR = {"name": "현관", "polygon": [[0, 0], [0.3, 0], [0.3, 1], [0, 1]]}
RUG = {"name": "러그", "polygon": [[0.5, 0], [1, 0], [1, 1], [0.5, 1]]}


def box(x, track=1, conf=0.9, y=0.8):
    return Box(track, conf, x - 0.05, y - 0.2, x + 0.05, y)


def video(seconds, x_at, fps=5):
    """x_at(t)는 그 시각의 박스 목록."""
    return [(i / fps, x_at(i / fps)) for i in range(seconds * fps)]


def back_and_forth(t, lo=0.1, hi=0.4, period=8):
    p = (t % period) / period
    return lo + (hi - lo) * (2 * p if p < 0.5 else 2 - 2 * p)


def test_polygon():
    assert in_polygon((0.1, 0.5), DOOR["polygon"]) and not in_polygon((0.4, 0.5), DOOR["polygon"])


def test_z003_pacing_then_still_with_zone_seconds():
    frames = video(600, lambda t: [box(back_and_forth(t) if t < 120 else 0.7)])
    r = summarize(600, frames, [DOOR, RUG], 1)
    assert [(e["label"], e["zone"]) for e in r["events"]] == [("PACING", "현관"), ("STILL", "러그")]
    assert abs(r["events"][0]["endSec"] - 120) <= 4
    assert r["events"][-1]["endSec"] == 600
    stay = {p["zone"]: p["seconds"] for p in r["placeStats"]}
    assert abs(stay["러그"] - 480) <= 1 and 70 <= stay["현관"] <= 90   # 왕복 폭의 2/3가 현관
    assert 25 <= r["tracks"][0]["turns"] <= 31                        # 8초 주기로 2번씩 방향을 바꾼다
    assert 6.5 <= r["tracks"][0]["distance"] <= 9                     # 실제 9. 1초 단위로 재서 왕복 끝이 조금 잘린다


def test_box_jitter_is_not_movement():
    frames = video(300, lambda t: [box(0.7 + (0.4 * STEP if int(t * 5) % 2 else -0.4 * STEP))])
    r = summarize(300, frames, [], 1)
    assert r["tracks"][0]["distance"] == 0
    assert [(e["label"], e["startSec"], e["endSec"]) for e in r["events"]] == [("STILL", 0, 300)]


def test_v001_single_dog_survives_id_switch_and_short_miss():
    frames = video(300, lambda t: [] if 100 <= t < 130 else [box(0.7, track=1 if t < 100 else 8)])
    r = summarize(300, frames, [RUG], 1)
    assert [t["trackId"] for t in r["tracks"]] == [1]
    assert [(e["startSec"], e["endSec"]) for e in r["events"]] == [(0, 300)]  # 제자리에서 놓친 30초는 이어 본다


def test_leaving_the_frame_is_a_gap_not_movement():
    frames = video(300, lambda t: [box(0.2)] if t < 100 else [] if t < 200 else [box(0.8)])
    r = summarize(300, frames, [DOOR, RUG], 1)
    assert [(e["startSec"], e["endSec"], e["zone"]) for e in r["events"]] == [(0, 100, "현관"), (200, 300, "러그")]
    assert r["tracks"][0]["distance"] == 0


def test_p004_two_dogs_are_kept_apart_and_blips_dropped():
    frames = video(60, lambda t: [box(0.2, 1), box(0.8, 2)] + ([box(0.5, 9)] if t < 1 else []))
    r = summarize(60, frames, [DOOR, RUG], 2)
    assert [t["trackId"] for t in r["tracks"]] == [1, 2]
    assert {(p["trackId"], p["zone"]) for p in r["placeStats"]} == {(1, "현관"), (2, "러그")}


def test_one_stir_does_not_break_rest():
    frames = video(400, lambda t: [box(0.7 if t < 200 else 0.78)])
    assert [e["label"] for e in summarize(400, frames, [], 1)["events"]] == ["STILL"]


def test_no_dog_gives_empty_result():
    assert summarize(60, video(60, lambda t: []), [DOOR], 1) == {"durationSec": 60, "tracks": [], "events": [], "placeStats": []}


def test_v003_posture_only_for_still_segments_and_weak_classes_stay_unknown():
    lying, scratching = [0, .7, .2, 0, 0, .1], [0, .1, .1, 0, .7, .1]
    frames = video(600, lambda t: [box(back_and_forth(t) if t < 120 else 0.7)])
    probs = {i: lying if i < 180 else scratching for i in range(300)}
    events = summarize(600, frames, [DOOR, RUG], 1, {1: probs})["events"]
    # 서성이는 동안은 분류 결과가 눕기여도 이동으로 보고, 긁기는 신호로 쓰지 않는다
    assert [e["label"] for e in events] == ["PACING", "LYING", "STILL"]
    assert {e["type"] for e in events} == {"STATE"}


def test_v003_one_wrong_segment_does_not_break_rest():
    lying, other = [0, .7, .2, 0, 0, .1], [0, .3, 0, 0, 0, .7]
    probs = {i: other if i % 5 == 0 else lying for i in range(200)}
    events = summarize(400, video(400, lambda t: [box(0.7)]), [], 1, {1: probs})["events"]
    assert [(e["label"], e["startSec"], e["endSec"]) for e in events] == [("LYING", 0, 400)]
