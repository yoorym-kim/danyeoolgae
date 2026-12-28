"""추적 결과를 docs/analysis-result.md 형식으로 요약한다. 순수 계산이라 모델 없이 테스트한다.

이동 여부는 추적 위치로 정한다: 걷기(WALKING), 서성임(PACING), 움직임 적음(STILL).
움직임이 적은 구간에 행동 분류 결과가 있으면 눕기(LYING)·앉기(SITTING), 고양이는 그루밍(GROOMING)으로도 바꾼다. 모르면 STILL로 둔다.
이동 거리는 1초 단위 위치로 재서 급히 왕복하면 실제보다 짧다(같은 아이의 평소와 비교하는 값이라 그대로 쓴다).
아래 상수는 제안값이며 자체 영상으로 보정한다.
"""
from collections import Counter, defaultdict
from dataclasses import replace
from math import hypot
from statistics import median

from .behavior import posture
from .detector import Box

SEGMENT_SEC = 2          # 상태를 정하는 단위(행동 분류 모델의 구간 길이와 같다)
STEP = 0.03              # 이보다 작은 위치 변화는 박스 떨림으로 보고 이동에 넣지 않는다
MOVING = 0.05            # 한 구간에서 이만큼 움직이면 이동
FILL_GAP_SEC = 60        # 제자리에서 이만큼까지 놓친 것은 계속 있던 것으로 본다(웅크려 자는 아이는 자주 놓친다)
FILL_DISTANCE = 0.08
PACING_WINDOW = 15       # 서성임을 보는 폭(구간 수, 30초)
PACING_MOVING_RATIO = 0.6
PACING_TURNS = 3
MIN_TRACK_SEC = 3        # 이보다 짧게 보인 트랙은 잘못 찾은 것으로 보고 버린다

Point = tuple[float, float]


def in_polygon(p: Point, polygon: list[list[float]]) -> bool:
    x, y = p
    inside = False
    for (x1, y1), (x2, y2) in zip(polygon, polygon[1:] + polygon[:1]):
        if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
            inside = not inside
    return inside


def zone_of(p: Point, zones: list[dict]) -> str | None:
    """구역이 겹치면 먼저 등록한 구역으로 본다."""
    return next((z["name"] for z in zones if in_polygon(p, z["polygon"])), None)


def single_pet(frames: list[tuple[float, list[Box]]]) -> dict[int, list[tuple[float, Box]]]:
    """한 마리 세션: 추적 번호가 끊겨도 한 아이로 잇는다. 한 화면에 둘 이상 잡히면 신뢰도가 높은 것을 쓴다."""
    return {1: [(t, max(boxes, key=lambda b: b.conf)) for t, boxes in frames if boxes]}


def by_track(frames: list[tuple[float, list[Box]]]) -> dict[int, list[tuple[float, Box]]]:
    """여러 마리 세션: 추적 번호별로 나눈다. 누구인지는 보호자가 지정한다(P004)."""
    tracks = defaultdict(list)
    for t, boxes in frames:
        for b in boxes:
            tracks[b.track_id].append((t, b))
    return dict(tracks)


def join_tracks(frames: list[tuple[float, list[Box]]], pet_count: int, species) -> dict[int, int]:
    """여러 마리 세션에서 끊긴 추적 번호를 잇는다. {추적 번호: 이은 번호}. 보호자가 고를 개체 수를 줄이려는 것이다(P004).
    잘못 이으면 보호자가 나눌 수 없으므로 확실할 때만 잇는다.
    - 종마다 한 마리면 같은 종은 모두 그 아이다.
    - 같은 종이 여럿이면, 놓친 자리에서 곧 다시 보인 번호만 잇는다. 이을 수 있는 아이가 둘 이상이면 잇지 않는다."""
    tracks = sorted(by_track(frames).items(), key=lambda t: t[1][0][0])
    if pet_count == len(species):
        first = {}
        return {i: first.setdefault(species_of(seen), i) for i, seen in tracks}
    joined, last = {}, {}  # last: {이은 번호: (종, 마지막 시각, 마지막 위치)}
    for i, seen in tracks:
        kind, (start, box) = species_of(seen), seen[0]
        near = [k for k, (sp, end, foot) in last.items()
                if sp == kind and 0 < start - end <= FILL_GAP_SEC and _dist(foot, box.foot) <= FILL_DISTANCE]
        joined[i] = near[0] if len(near) == 1 else i
        last[joined[i]] = kind, seen[-1][0], seen[-1][1].foot
    return joined


def rename(frames: list[tuple[float, list[Box]]], joined: dict[int, int]) -> list[tuple[float, list[Box]]]:
    """이은 번호로 바꾼다. 한 화면에서 같은 번호가 둘이 되면 신뢰도가 높은 것을 쓴다."""
    out = []
    for t, boxes in frames:
        best = {}
        for b in sorted(boxes, key=lambda b: b.conf):
            best[joined[b.track_id]] = replace(b, track_id=joined[b.track_id])
        out.append((t, list(best.values())))
    return out


def species_of(seen: list[tuple[float, Box]]) -> str:
    """트랙의 종. 프레임마다 다르게 잡히면 많이 나온 쪽으로 본다."""
    return Counter(b.species for _, b in seen).most_common(1)[0][0]


def positions(seen: list[tuple[float, Box]], duration: int) -> list[Point | None]:
    """1초마다의 위치(중앙값으로 떨림을 줄임). 제자리에서 잠깐 놓친 구간은 채운다."""
    buckets = defaultdict(list)
    for t, b in seen:
        buckets[min(int(t), duration - 1)].append(b.foot)
    out: list[Point | None] = [None] * duration
    for sec, pts in buckets.items():
        out[sec] = (median(p[0] for p in pts), median(p[1] for p in pts))
    last = None
    for sec, p in enumerate(out):
        if p is None:
            continue
        if last is not None and 1 < sec - last <= FILL_GAP_SEC and _dist(out[last], p) <= FILL_DISTANCE:
            for i in range(last + 1, sec):
                out[i] = out[last]
        last = sec
    return out


def movement(path: list[Point | None]) -> tuple[list[float], list[int]]:
    """초마다의 이동 거리와 방향 전환 횟수. 안 보인 사이의 이동은 넣지 않는다."""
    dist, turns = [0.0] * len(path), [0] * len(path)
    anchor, heading = None, None
    for i, p in enumerate(path):
        if p is None:
            anchor = heading = None
            continue
        if anchor is None:
            anchor = p
            continue
        d = _dist(anchor, p)
        if d < STEP:
            continue
        step = (p[0] - anchor[0], p[1] - anchor[1])
        dist[i] = d
        if heading and heading[0] * step[0] + heading[1] * step[1] < 0:
            turns[i] = 1
        anchor, heading = p, step
    return dist, turns


def summarize_track(track_id: int, seen: list[tuple[float, Box]], zones: list[dict], duration: int, probs: dict[int, list[float]]):
    """(track, events, placeStats). 너무 짧게 보인 트랙이면 None. probs는 {구간 번호: 행동 분류 확률}."""
    path = positions(seen, duration)
    if sum(p is not None for p in path) < MIN_TRACK_SEC:
        return None
    species = species_of(seen)
    dist, turns = movement(path)
    zone_by_sec = [zone_of(p, zones) if p else None for p in path]
    segs = [range(i, min(i + SEGMENT_SEC, duration)) for i in range(0, duration, SEGMENT_SEC)]
    visible = [any(path[s] for s in seg) for seg in segs]
    moving = [visible[i] and sum(dist[s] for s in seg) >= MOVING for i, seg in enumerate(segs)]
    turned = [sum(turns[s] for s in seg) for seg in segs]

    labels: list[str | None] = [None if not v else "WALKING" if m else _still_label(i, probs, species) for i, (v, m) in enumerate(zip(visible, moving))]
    labels = _smooth(labels)
    for i in range(len(segs) - PACING_WINDOW + 1):
        w = range(i, i + PACING_WINDOW)
        if sum(moving[k] for k in w) >= PACING_MOVING_RATIO * PACING_WINDOW and sum(turned[k] for k in w) >= PACING_TURNS:
            active = [k for k in w if moving[k]]
            for k in range(active[0], active[-1] + 1):  # 창 끝에 걸친 쉬는 구간은 넣지 않는다
                if visible[k]:
                    labels[k] = "PACING"
    zones_seg = [Counter(zone_by_sec[s] for s in seg if path[s]).most_common(1)[0][0] if v else None for seg, v in zip(segs, visible)]
    # 서성임은 구역을 넘나들므로 구역이 바뀌어도 나누지 않고 가장 오래 있던 구역을 적는다
    events = []
    start = 0
    for i in range(1, len(segs) + 1):
        same = i < len(segs) and labels[i] == labels[start] and (labels[i] == "PACING" or zones_seg[i] == zones_seg[start])
        if same:
            continue
        if labels[start]:
            e = {"trackId": track_id, "type": "STATE", "label": labels[start],
                 "startSec": segs[start].start, "endSec": segs[i - 1].stop}
            zone = Counter(zones_seg[start:i]).most_common(1)[0][0]
            if zone:
                e["zone"] = zone
            events.append(e)
        start = i
    stay = Counter(z for z in zone_by_sec if z)
    return ({"trackId": track_id, "distance": round(sum(dist), 3), "turns": sum(turns)}, events,
            [{"trackId": track_id, "zone": z, "seconds": n} for z, n in stay.items()])


def summarize(duration_sec: float, frames: list[tuple[float, list[Box]]], zones: list[dict], pet_count: int,
              behavior: dict[int, dict[int, list[float]]] | None = None) -> dict:
    """behavior: {트랙 번호: {구간 번호: 행동 분류 확률}}. 없으면 움직임으로만 나눈다."""
    duration = max(1, round(duration_sec))
    tracks, events, places = [], [], []
    for track_id, seen in sorted((single_pet if pet_count == 1 else by_track)(frames).items()):
        one = summarize_track(track_id, seen, zones, duration, (behavior or {}).get(track_id, {}))
        if one:
            tracks.append(one[0])
            events += one[1]
            places += one[2]
    return {"durationSec": duration, "tracks": tracks, "events": events, "placeStats": places}


def _still_label(i: int, probs: dict[int, list[float]], species: str) -> str:
    """앞뒤 두 구간까지 확률을 평균해 정한다. 학습 평가에서도 구간 하나보다 여러 구간의 평균이 정확했다."""
    near = [probs[k] for k in range(i - 2, i + 3) if k in probs]
    return (near and posture([sum(c) / len(near) for c in zip(*near)], species)) or "STILL"


def _smooth(labels: list[str | None]) -> list[str | None]:
    """앞뒤로 같은 상태가 이어지는데 한두 구간만 다르면 앞뒤 상태로 본다(뒤척임 한 번에 안정이 끊기지 않게)."""
    out = labels[:]
    for i in range(2, len(labels) - 2):
        around = Counter(v for v in labels[i - 2:i + 3] if v)
        if labels[i] and around.most_common(1)[0][1] >= 3:
            out[i] = around.most_common(1)[0][0]
    return out


def _dist(a: Point, b: Point) -> float:
    return hypot(a[0] - b[0], a[1] - b[1])
