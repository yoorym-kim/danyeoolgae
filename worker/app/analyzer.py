"""영상 분석: 탐지·추적(V002) → 행동 분류(V003) → 이동·구역 체류(Z003) → 캡처. 결과 형식은 docs/analysis-result.md."""
import json
import sys

from . import behavior, detector
from .summarize import SEGMENT_SEC, by_track, single_dog, summarize

# 탐지 모델이나 규칙을 바꾸면 함께 올린다. 멱등 키에 들어가 같은 버전의 결과만 중복으로 본다
MODEL_VERSION = "yolo11s-move1" + ("-behavior1" if behavior.WEIGHTS else "")


def analyze(video_path: str, zones: list[dict], pet_count: int, report_progress, save_image) -> dict:
    """save_image(이름, JPEG)는 저장하고 키를 돌려준다."""
    reported = 0.0

    def progress(v: float) -> None:
        nonlocal reported
        v = v * 0.9  # 남은 10%는 캡처와 저장
        if v - reported >= 0.05:
            reported = v
            report_progress(round(v, 2))

    segments = Segments(behavior.BehaviorClassifier(behavior.WEIGHTS), pet_count) if behavior.WEIGHTS else None
    duration, frames = detector.track_dogs(video_path, progress, *([segments.add] if segments else []))
    result = summarize(duration, frames, zones, pet_count, segments.finish() if segments else None)
    _attach_images(video_path, frames, result, pet_count, save_image)
    return result


class Segments:
    """2초 구간의 프레임만 들고 있다가 구간이 끝나면 개마다 분류한다(긴 영상의 프레임을 모두 쌓지 않는다)."""

    def __init__(self, classify, pet_count: int):
        self.classify, self.split = classify, single_dog if pet_count == 1 else by_track
        self.index, self.buffer, self.out = 0, [], {}

    def add(self, t, frame, boxes) -> None:
        if int(t // SEGMENT_SEC) != self.index:
            self._flush()
            self.index = int(t // SEGMENT_SEC)
        self.buffer.append((t, frame, boxes))

    def finish(self) -> dict[int, dict[int, list[float]]]:
        self._flush()
        return self.out

    def _flush(self) -> None:
        images = {t: frame for t, frame, _ in self.buffer}
        for track_id, seen in self.split([(t, boxes) for t, _, boxes in self.buffer]).items():
            if seen:
                self.out.setdefault(track_id, {})[self.index] = self.classify([(t, images[t], b) for t, b in seen])
        self.buffer = []


def _attach_images(video_path, frames, result, pet_count, save_image) -> None:
    seen = (single_dog if pet_count == 1 else by_track)(frames)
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


if __name__ == "__main__":  # AWS 없이 영상 하나를 확인할 때: python -m app.analyzer 영상.mp4 [구역.json]
    zones_arg = json.load(open(sys.argv[2], encoding="utf-8")) if len(sys.argv) > 2 else []
    print(json.dumps(analyze(sys.argv[1], zones_arg, 1, lambda v: print(f"{v:.0%}", file=sys.stderr), lambda n, _: n),
                     ensure_ascii=False, indent=2))
