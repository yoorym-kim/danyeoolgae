# 워커 분석 결과 형식

워커가 `POST /api/v1/internal/sessions/{id}/analysis-result`로 보내는 본문. API가 이 값으로 세션 지표와 불안지수를 계산한다(`api/.../metrics/MetricsCalculator`).

```json
{
  "idempotencyKey": "100:v1:sessions/100/abc.mp4",
  "modelVersion": "v1",
  "durationSec": 1800,
  "tracks":  [{"trackId": 1, "distance": 30.0, "turns": 60}],
  "events":  [
    {"trackId": 1, "type": "STATE", "label": "PACING", "startSec": 0, "endSec": 120, "zone": "현관"},
    {"trackId": 1, "type": "ABNORMAL", "startSec": 300, "endSec": 330}
  ],
  "placeStats": [{"trackId": 1, "zone": "현관", "seconds": 180}]
}
```

| 필드 | 설명 |
|---|---|
| `durationSec` | 영상 길이(초) |
| `tracks[].distance` | 이동 총거리. 프레임 크기를 1로 정규화한 단위 |
| `tracks[].turns` | 방향 전환 횟수 |
| `events[]` | `type`은 `STATE`(행동 구간) 또는 `ABNORMAL`(이상행동 신호) |
| `events[].label` | `STATE`일 때 `LYING` `SITTING` `STANDING` `WALKING` `PACING` |
| `events[].zone` | 그 구간의 구역 이름(장면에 지정한 구역). 없으면 생략 |
| `placeStats[]` | 개체별 구역 체류 시간(초) |

- 한 마리 영상은 상태 구간이 가장 긴 트랙을 그 개체로 본다. 개체 지정(P004)은 이후 단계에서 추가한다.
- `events`가 비어 있으면 점수를 만들지 않고 등급 `UNKNOWN`으로 저장한다.
- 같은 `idempotencyKey`로 다시 보내면 서버가 무시한다.
- 안정 판정(눕기·앉기 5분 이상), 문 구역(이름에 "현관" 또는 "문"), 가중치와 일반 기준값은 제안값이며 자체 영상으로 보정한다.
