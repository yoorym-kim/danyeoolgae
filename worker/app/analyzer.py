"""영상 분석: 탐지·추적(V001) → 이동·구역 체류(Z003) → 캡처. 결과 형식은 docs/analysis-result.md.

자세·행동 분류(V003)는 학습 결과가 나오면 연결한다. 그 전에는 눕기·앉기를 만들지 않고 움직임으로만 나눈다.
"""
import json
import sys

from . import detector
from .summarize import by_track, single_dog, summarize

# 탐지 모델이나 규칙을 바꾸면 함께 올린다. 멱등 키에 들어가 같은 버전의 결과만 중복으로 본다
MODEL_VERSION = "yolo11s-move1"


def analyze(video_path: str, zones: list[dict], pet_count: int, report_progress, save_image) -> dict:
    """save_image(이름, JPEG)는 저장하고 키를 돌려준다."""
    reported = 0.0

    def progress(v: float) -> None:
        nonlocal reported
        v = v * 0.9  # 남은 10%는 캡처와 저장
        if v - reported >= 0.05:
            reported = v
            report_progress(round(v, 2))

    duration, frames = detector.track_dogs(video_path, progress)
    result = summarize(duration, frames, zones, pet_count)
    _attach_images(video_path, frames, result, pet_count, save_image)
    return result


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
