# 워커 분석 결과 형식

워커가 `POST /api/v1/internal/sessions/{id}/analysis-result`로 보내는 본문. API가 이 값으로 세션 지표와 불안지수를 계산한다(`api/.../metrics/MetricsCalculator`).

```json
{
  "idempotencyKey": "100:v1:sessions/100/abc.mp4",
  "modelVersion": "v1",
  "durationSec": 1800,
  "tracks":  [{"trackId": 1, "distance": 30.0, "turns": 60, "thumbnailKey": "sessions/100/tracks/1.jpg"}],
  "events":  [
    {"trackId": 1, "type": "STATE", "label": "PACING", "startSec": 0, "endSec": 120, "zone": "현관", "snapshotKey": "sessions/100/evidence/1-0.jpg"},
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
| `tracks[].thumbnailKey` | 선택. 트랙 썸네일의 S3 키. 그 세션의 접두사 `sessions/{id}/` 아래만 쓰며, 밖이거나 `..`이 있으면 무시한다 |
| `events[]` | `type`은 `STATE`(행동 구간) 또는 `ABNORMAL`(이상행동 신호) |
| `events[].label` | `STATE`일 때 `LYING` `SITTING` `STANDING` `STILL` `WALKING` `PACING`. `STILL`은 자세를 모르고 움직임만 적은 상태 |
| `events[].zone` | 그 구간의 구역 이름(장면에 지정한 구역). 없으면 생략 |
| `events[].snapshotKey` | 선택. 그 구간을 보여 주는 캡처의 S3 키. 접두사 규칙은 `thumbnailKey`와 같다. 리포트의 근거 장면(`GET /sessions/{id}/evidence`)에 쓰고, 없으면 화면이 영상의 그 시각을 보여 준다 |
| `placeStats[]` | 개체별 구역 체류 시간(초) |

- 구역 좌표, 마릿수, 종은 `analysis-start` 응답의 `zones[{name, polygon}]`, `petCount`, `species`로 받는다. `species`는 세션에 등록한 종(`DOG`, `CAT`)을 겹치지 않게 담고, 워커는 그 종만 찾는다. 좌표는 0~1이고, 구역이 겹치면 먼저 온 것으로 본다.
- 구역은 그 외출을 올릴 때 영상 화면에 맞춰 정한 값(`sessions.zones_json`)이다. 정하지 않은 예전 기록은 장면의 구역을 쓴다.
- 한 마리 세션은 추적 번호가 끊겨도 워커가 트랙 하나(1번)로 이어서 보낸다.
- `STILL`은 문 구역 밖에서만 안정으로 본다. 문 앞에서는 서서 기다리는 것일 수 있어 1분 이상이면 불안 신호로 본다.
- 한 마리 세션은 상태 구간이 가장 긴 트랙을 그 개체로 본다.
- 여러 마리 세션은 결과만 저장하고, 보호자가 트랙을 지정하면(P004) 아이마다 지정된 트랙의 `events`·이동·체류를 모아 한 개체로 계산한다. 추적 ID가 바뀌어 한 아이에게 여러 트랙이 있어도 된다.
- 여러 마리 세션에 트랙이 하나도 없으면 지정 없이 아이마다 점수 없는 `UNKNOWN`으로 저장한다(기준선·이탈 알림에 쓰지 않는다).
- 지정 화면의 `visibleSec`는 그 트랙 `STATE` 구간의 합, `firstSeenSec`는 첫 이벤트 시작 시각이다. 그래서 워커는 보이는 모든 구간을 `STATE`로 보내야 한다.
- 리포트의 `visibleSec`(아이가 화면에 보인 시간)도 분석할 개체의 `STATE` 구간 합이다. 워커가 제자리에서 60초까지 놓친 것을 계속 있던 것으로 채우므로, 실제로 찾은 시간보다 조금 길 수 있다. 화면은 영상의 절반보다 적으면 결과가 실제와 다를 수 있다고 알린다(제안값).
- 다시 지정하면 그 세션의 지표만 새로 계산한다. 뒤 세션에 이미 저장된 기준선은 다시 계산하지 않고, 이미 나간 이탈 알림도 남는다.
- 근거 장면은 지표와 같은 규칙으로 서버가 고른다: 불안 신호 시작, 문 앞에 가장 오래 머문 구간, 가장 오래 서성인 구간, 첫 이상행동 신호, 진정 시작.
- `events`가 비어 있으면 점수를 만들지 않고 등급 `UNKNOWN`으로 저장한다.
- 같은 `idempotencyKey`로 다시 보내면 서버가 무시한다.
- 다시 분석(S007)을 요청한 세션은 같은 키라도 새 결과로 바꾼다. 지표, 아이 지정, 쉬운 설명을 새로 만들고, 다시 분석하다 세 번 실패하면 이전 결과를 그대로 둔다. 뒤 세션에 저장된 기준선은 다시 계산하지 않는다.
- 안정 판정(눕기·앉기·움직임 적음 5분 이상), 문 구역(이름에 "현관" 또는 "문"), 가중치와 일반 기준값은 제안값이며 자체 영상으로 보정한다.
