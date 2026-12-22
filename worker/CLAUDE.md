# worker/ 규칙
- SQS를 폴링하고(나가는 통신만) 결과는 내부 API 콜백으로 보낸다. 결과 JSON은 `docs/analysis-result.md`가 계약이다.
- `analyzer.py`는 모델이 연결되기 전까지 `NotImplementedError`를 유지한다. 가짜 결과를 만들지 않는다.
- 영상·가중치·AI Hub 데이터는 커밋하지 않는다(AI Hub 데이터는 학습용 한정, 재배포 금지).
- 테스트: `pytest`. 외부 호출은 테스트에서 가짜 객체로 대체한다.
