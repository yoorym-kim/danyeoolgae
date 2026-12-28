"""영상 분석: 탐지·추적(V002) → 행동 분류(V003) → 이동·구역 체류(Z003) → 캡처. 결과 형식은 docs/analysis-result.md."""
import json
import sys

from . import behavior, detector
from .summarize import SEGMENT_SEC, by_track, join_tracks, rename, single_pet, species_of, summarize

# 탐지 모델이나 규칙을 바꾸면 함께 올린다. 멱등 키에 들어가 같은 버전의 결과만 중복으로 본다
MODEL_VERSION = "yolo11s-move2"


def model_version(species: list[str]) -> str:
    """강아지만 있는 세션은 고양이를 더하기 전과 같은 이름이다. DB 열이 30자라 짧게 쓴다."""
    kind = "" if species == ["DOG"] else "-cat" if species == ["CAT"] else "-mixed"
    return MODEL_VERSION + kind + ("-behavior1" if any(behavior.WEIGHTS[s] for s in species) else "")


def analyze(video_path: str, zones: list[dict], pet_count: int, report_progress, save_image, species=("DOG",)) -> dict:
    """save_image(이름, JPEG)는 저장하고 키를 돌려준다."""
    reported = 0.0

    def progress(v: float) -> None:
        nonlocal reported
        v = v * 0.9  # 남은 10%는 캡처와 저장
        if v - reported >= 0.05:
            reported = v
            report_progress(round(v, 2))

    classifiers = {s: behavior.BehaviorClassifier(behavior.WEIGHTS[s], s) for s in species if behavior.WEIGHTS[s]}
    segments = Segments(classifiers, pet_count) if classifiers else None
    on_frame = segments.add if segments else lambda t, frame, boxes: None
    duration, frames = detector.track_pets(video_path, progress, on_frame, species)
    joined = join_tracks(frames, pet_count, species) if pet_count > 1 else None
    probs = segments.finish(joined) if segments else None
    if joined:
        frames = rename(frames, joined)
    result = summarize(duration, frames, zones, pet_count, probs)
    _attach_images(video_path, frames, result, pet_count, save_image)
    return result


class Segments:
    """2초 구간의 프레임만 들고 있다가 구간이 끝나면 아이마다 그 종의 모델로 분류한다(긴 영상의 프레임을 모두 쌓지 않는다)."""

    def __init__(self, classifiers: dict, pet_count: int):
        self.classifiers, self.split = classifiers, single_pet if pet_count == 1 else by_track
        self.index, self.buffer, self.out, self.seen = 0, [], {}, {}

    def add(self, t, frame, boxes) -> None:
        if int(t // SEGMENT_SEC) != self.index:
            self._flush()
            self.index = int(t // SEGMENT_SEC)
        self.buffer.append((t, frame, boxes))

    def finish(self, joined: dict[int, int] | None = None) -> dict[int, dict[int, list[float]]]:
        """{트랙 번호: {구간 번호: 확률}}. 종이 잠깐 다르게 잡힌 구간은 분류 목록이 달라 뺀다.
        joined가 있으면 이은 번호로 모은다. 한 구간에 둘이 겹치면 더 오래 보인 번호의 확률을 쓴다."""
        self._flush()
        joined = joined or {i: i for i in self.seen}
        whole = {}
        for i, seen in self.seen.items():
            whole.setdefault(joined[i], []).extend(seen)
        kinds = {k: species_of(seen) for k, seen in whole.items()}
        probs = {}
        for i in sorted(self.out, key=lambda i: len(self.seen[i])):
            k = joined[i]
            probs.setdefault(k, {}).update({n: p for n, (kind, p) in self.out[i].items() if kind == kinds[k]})
        return probs

    def _flush(self) -> None:
        images = {t: frame for t, frame, _ in self.buffer}
        for track_id, seen in self.split([(t, boxes) for t, _, boxes in self.buffer]).items():
            if not seen:
                continue
            self.seen.setdefault(track_id, []).extend(seen)
            kind = species_of(seen)
            if kind in self.classifiers:
                probs = self.classifiers[kind]([(t, images[t], b) for t, b in seen])
                self.out.setdefault(track_id, {})[self.index] = kind, probs
        self.buffer = []


def _attach_images(video_path, frames, result, pet_count, save_image) -> None:
    seen = (single_pet if pet_count == 1 else by_track)(frames)
    shots, owners = {}, {}
    for t in result["tracks"]:
        at, box = max(seen[t["trackId"]], key=lambda s: s[1].conf)
        name = f"tracks/{t['trackId']}.jpg"
        shots[name], owners[name] = (at, box), (t, "thumbnailKey")
    for e in result["events"]:
        name = f"evidence/{e['trackId']}-{e['startSec']}.jpg"
        shots[name], owners[name] = ((e["startSec"] + e["endSec"]) / 2, None), (e, "snapshotKey")
    for name, jpg in detector.capture(video_path, shots).items():
        target, field = owners[name]
        target[field] = save_image(name, jpg)


if __name__ == "__main__":  # AWS 없이 영상 하나를 확인할 때: python -m app.analyzer 영상.mp4 [구역.json] [CAT]
    zones_arg = json.load(open(sys.argv[2], encoding="utf-8")) if len(sys.argv) > 2 else []
    print(json.dumps(analyze(sys.argv[1], zones_arg, 1, lambda v: print(f"{v:.0%}", file=sys.stderr), lambda n, _: n, sys.argv[3:] or ["DOG"]),
                     ensure_ascii=False, indent=2))
