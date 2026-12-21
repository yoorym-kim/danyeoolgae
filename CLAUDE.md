# 다녀올개! — Claude 작업 규칙

외출한 시간을 읽어 주는 반려견 케어 기록 서비스. 

## 구조
- `api/` Spring Boot 3 (Java, JPA, Spring Batch), `worker/` Python (Ultralytics YOLO), `infra/` Docker Compose·배포 설정. 프론트엔드는 별도 레포 `danyeoolgae-front`. `api/`는 유형별 패키지(controller/service/repository/entity/config/global/infra).

## 규칙
- 요구사항 ID(M001 등)를 커밋·PR·테스트 이름에 연결한다. API는 `/api/v1`, 응답은 `{"code","message","data"}`.
- 브랜치: `main` 직접 푸시 금지, `feat/기능명`, `fix/버그명`. 커밋 접두사 `feat:` `fix:` `docs:` `style:` `refactor:`.
- 비밀 값(`.env`, `*.key`)은 절대 커밋하지 않는다. 새 환경 변수는 `.env.example`에 키만 추가한다.
- 세션 상태 전이는 `PLANNED → ACTIVE → ENDED → ANALYZING → ANALYZED`(+`FAILED`)만 허용한다. 워커 결과는 멱등 키로 중복을 막는다.
- 진단·치료·약물 안내를 하는 문구를 만들지 않는다. 불안지수는 그 아이의 평소 대비 상대 지표다.
- 영상·모델 가중치·AI Hub 데이터는 레포에 올리지 않는다(AI Hub 데이터는 학습용 한정).

## 커밋 작성자
- 커밋 작성자는 레포 주인(`yoorym-kim`)뿐이다. `git config user.email`은 `187170198+yoorym-kim@users.noreply.github.com`.
- 커밋 메시지와 PR 본문에 `Co-Authored-By`, 세션 링크, AI 도구·모델 표기를 넣지 않는다(공동 기여자로 표시됨).

## 개발 방식
- MVP(우선순위 '상')의 핵심 흐름(업로드 → 큐 → 워커 → 지표 → 불안지수 → 리포트)을 먼저 끝낸다.
- CRUD·화면·설정은 위임하고, 상태머신·멀티파트 업로드·기준선·불안지수·공유 토큰은 직접 설계하고 검토한다.
