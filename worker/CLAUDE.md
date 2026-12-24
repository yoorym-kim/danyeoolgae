# worker/ 규칙
- SQS를 폴링하고(나가는 통신만) 결과는 내부 API 콜백으로 보낸다. 결과 JSON은 `docs/analysis-result.md`가 계약이다.
- 흐름: `detector.py`(탐지·추적·캡처) → `behavior.py`(2초 구간 행동 분류) → `summarize.py`(이동·구역·상태, 순수 계산) → `analyzer.py`(묶음).
- 행동 분류는 종마다 따로 학습한 모델을 쓴다. `BEHAVIOR_WEIGHTS`(강아지), `BEHAVIOR_WEIGHTS_CAT`(고양이)에 `best.pt` 경로가 있을 때만 쓰고, 다른 종의 모델로 대신하지 않는다. 구조·자르는 방식은 학습 스크립트와 같아야 하고 `tests/test_behavior.py`가 확인한다.
- 구역 제안(Z001)은 `zones.py`. 화면 한 장에서 COCO 물건을 찾아 구역으로 돌려준다. 분석 결과와는 관계없다. 로컬 확인은 `python -m app.local zones 제안번호`.
- 모르는 것은 만들지 않는다. 자세를 모르면 `LYING`·`SITTING` 대신 `STILL`로 보낸다. 규칙이나 모델을 바꾸면 `MODEL_VERSION`을 올린다.
- 분석 서버는 `pip install -r requirements.txt -r requirements-model.txt`. CI는 모델 없이 `requirements.txt`만 설치하므로 모델 라이브러리는 함수 안에서 불러온다.
- 영상 하나만 확인(AWS 불필요): `python -m app.analyzer 영상.mp4 [구역.json] [CAT]`은 결과만 출력, `python -m app.local 세션번호 영상.mp4`는 내 PC 백엔드(local 프로필)로 보내 화면에서 본다.
- 영상·가중치·AI Hub 데이터는 커밋하지 않는다(AI Hub 데이터는 학습용 한정, 재배포 금지).
- 테스트: `pytest`. 외부 호출은 테스트에서 가짜 객체로 대체한다.
