"""영상 분석(탐지·추적·자세·행동 분류). 아직 구현 전이다.

모델을 연결하면 이 함수가 아래 형식의 dict를 돌려준다.
  {"durationSec": int, "tracks": [...], "events": [...], "placeStats": [...]}
형식의 상세는 docs/analysis-result.md. 결과를 꾸며내지 않기 위해, 구현 전에는 NotImplementedError를 내고 워커는 실패로 보고한다.
"""

MODEL_VERSION = "unimplemented"


def analyze(video_path: str, report_progress) -> dict:
    raise NotImplementedError("분석 모델이 아직 연결되지 않았습니다.")
