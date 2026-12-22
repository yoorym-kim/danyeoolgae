# 계약·인프라 보완 목록

프론트 세션의 업로드 화면 작업(12/22)에서 나온 항목. 우선순위 순.

1. **OpenAPI 응답 DTO화** — 세션 생성·상세, 업로드 start/part-urls/complete가 `Map`을 반환해 OpenAPI에 필드가 없다. 프론트가 `src/types/upload.ts`에 수기로 정의했다. record DTO로 바꿔 `npm run gen:api`로 생성되게 한다(계약 변경 없음, 문서화만).
2. **S3 버킷 CORS** — 브라우저 직접 업로드에 `PUT` 허용과 `ExposeHeaders: ETag`가 필요하다. `infra/`에 설정이 없으므로 추가한다.
3. **이어 올리기** — 업로드된 파트 조회 API(`GET /sessions/{id}/upload/parts`)가 없어 새로고침 후 이어 올릴 수 없다.
4. **취소한 PLANNED 세션 정리** — 삭제 API나 정리 배치가 없어 남는다.
5. **요구사항 ID 연결** — 서브세션 프롬프트에 ID를 넘기지 않아 커밋·테스트 이름에 연결하지 못했다(이벤트 타임라인 등). 다음 위임부터 ID를 함께 넘긴다.

미검증: 실제 S3 PUT·CORS, presigned URL 만료, 5GB 대용량, 모바일 실기기, `PART_MISSING` 분기.

## 백엔드

- **지표의 '이전 세션'이 세션 ID 순** — 기준선(`MetricsService.compute`)과 리포트의 직전 세션 비교는 등록 순으로 찾는다. 지난 외출을 나중에 올리면 외출 시각 순과 어긋난다(S006 목록 정렬은 `startedAt` 순으로 바꿈). 기준선 계산에 영향을 주므로 별도 작업으로 설계한다.
