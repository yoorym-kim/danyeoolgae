# api/ 규칙
- 패키지는 파일 유형별: `controller` `service`(+`service.analysis`) `repository` `entity` `config` `global`(exception·response·jwt·scheduler) `infra`(storage·queue). 새 클래스는 유형에 맞는 패키지에 둔다.
- 응답은 `ApiResponse` 봉투, 예외는 `ApiException`. 새 엔드포인트는 통합 테스트(MockMvc)를 같이 쓴다.
- 스키마 변경은 Flyway 마이그레이션 새 파일로만 한다(기존 V*.sql 수정 금지).
- 세션 상태 전이는 `SessionStatus`에 정의된 것만 허용한다. 워커 결과는 멱등 키로 중복을 막는다.
- 테스트: `./gradlew test`. Maven Central이 429를 반환하면 잠시 뒤 재시도한다.
- 지표·불안지수 상수는 제안값이다. 값을 바꿀 때는 근거(자체 영상 보정)를 커밋 메시지나 이슈에 남긴다.
