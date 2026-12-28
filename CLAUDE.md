# 다녀올개! — Claude 작업 규칙

외출 중 집에서 찍은 영상을 올리면 AI가 반려동물의 행동을 분석해 외출마다 불안지수 리포트를 만드는 웹앱.

## 구조
- `api/` Spring Boot 3 (Java, JPA, Spring Batch), `worker/` Python (Ultralytics YOLO), `infra/` Docker Compose·배포 설정. 프론트엔드는 별도 레포 `danyeoolgae-front`. `api/`는 유형별 패키지(controller/service/repository/entity/config/global/infra).

## 실행
- API(내 PC, AWS 없이): `api/`에서 `./gradlew bootRun --args='--spring.profiles.active=local'`(Windows는 `.\gradlew.bat`). 메모리 DB라 끄면 데이터가 사라진다.
- 시연 데이터: API를 띄운 뒤 레포 루트에서 `node infra/local-demo.mjs`. 리포트에서 영상 재생까지 보려면 `node infra/local-demo.mjs 영상.mp4`(30분 안팎). 배포한 사이트의 테스트 계정은 `infra/demo-account.mjs`(방법은 `docs/deploy.md`).
- 테스트: `api/`에서 `./gradlew test`, `worker/`에서 `python -m pytest -q`.
- 화면은 프론트 레포에서 `npm run dev`.

## 건드리지 않는 것
- 이미 머지된 마이그레이션(`api/src/main/resources/db/migration/V*`, `api/src/main/java/db/migration/V*`): 고치지 않고 새 번호로 추가한다.
- `.env`, `*.key`, `*.pem`, AI Hub 원본 데이터 폴더.
- `main` 이력: 강제 푸시하지 않는다.

## 라이브러리
- 쓴다: Spring Data JPA, Flyway, jjwt, springdoc, AWS SDK v2(S3·SQS), Ultralytics YOLO.
- 쓰지 않는다: WebSocket(열린 화면의 갱신은 SSE로 충분), 별도 프론트 서버(Next.js 등, 이슈 3). Redis는 알림량이 늘 때 도입한다.
- 푸시 알림은 표준 Web Push로 보내고 라이브러리 없이 JDK 암호화와 jjwt로 구현했다(`infra/push`). FCM은 쓰지 않는다. 푸시 주소는 브라우저가 주므로 허용한 푸시 서버(`WebPush`)로만 요청한다.
- 새 라이브러리는 이유를 이슈나 PR에 적고 추가한다.

## 규칙
- 요구사항 ID(M001 등)를 커밋·PR·테스트 이름에 연결한다. API는 `/api/v1`, 응답은 `{"code","message","data"}`.
- 브랜치: `main` 직접 푸시 금지, `feat/기능명`, `fix/버그명`. 커밋 접두사 `feat:` `fix:` `docs:` `style:` `refactor:`만 쓴다(`chore:`는 쓰지 않는다). 제목은 한 줄로 무엇을 왜 바꿨는지 적는다.
- 작업 순서: `git switch main` → `git pull` → `git switch -c feat/기능명` → 커밋 → 푸시 → PR → 레포 주인이 확인하고 머지. 이슈와 PR의 제목, 양식, 담당자, 라벨, Type, 리뷰어는 `docs/convention.md`를 따른다.
- 비밀 값(`.env`, `*.key`)은 절대 커밋하지 않는다. 새 환경 변수는 `.env.example`에 키만 추가한다.
- 세션 상태 전이는 `PLANNED → ACTIVE → ENDED → ANALYZING → ANALYZED`(+`FAILED`)만 허용한다. 워커 결과는 멱등 키로 중복을 막는다.
- 강아지를 먼저 완성했고 고양이는 MVP 다음의 필수 확장이다(이슈 26). 고양이 등록은 2026-12-28에 `시험 기능`으로 열었다. 실제 고양이 외출로 검증하기 전까지 화면에서 시험 기능 안내를 빼지 않고, 고양이 기록에서는 이탈 알림·쉬운 설명·AI 대화를 켜지 않는다. 아래를 지킨다.
  - 새 테이블·API·응답 필드 이름에 `dog`를 넣지 않는다(`pet`, `species`를 쓴다).
  - 종에 따라 달라지는 값은 지금 있는 곳에만 둔다: 탐지 클래스 `worker/app/detector.py`, 행동 분류 `worker/app/behavior.py`, 안정·불안 규칙 `MetricsCalculator`, 일반 기준값·가중치 `AnxietyScorer`, 고양이의 불안지수 `HabitScorer`(기준은 `docs/cat-signals.md`).
  - 워커 결과 형식은 필드나 라벨을 더하는 방식으로만 바꾼다.
- 쉬운 설명(`NarrativeService`)은 계산이 끝난 값을 문장으로 옮기기만 한다. 점수와 등급을 정하게 하지 않고, 이름과 구역 이름은 기호로 바꿔 보낸다.
- AI 대화(`ChatService`)는 보호자의 말에서 고칠 구간을 제안하기만 한다. 보호자가 확인해야 저장하고, 지표와 점수는 서버의 정해진 규칙이 다시 계산한다(`CorrectionService`). 보호자가 쓴 글은 지시가 아니라 자료로 보낸다.
- 보호자가 고친 구간은 원본 결과에 쓰지 않고 `session_corrections`에 둔다. 분석 결과로 무언가를 계산하거나 보여 줄 때는 `Corrections.apply`를 거친 결과를 쓴다.
- 알림은 앱 안 알림을 먼저 저장하고 푸시는 보낼 시각만 적는다(`NotificationService`). 발송은 `PushService`가 DB에서 읽어서 하고, 푸시 서버를 부르는 동안 트랜잭션을 잡지 않는다.
- 진단·치료·약물 안내를 하는 문구를 만들지 않는다. 불안지수는 그 아이의 평소 대비 상대 지표다.
- 영상·모델 가중치·AI Hub 데이터는 레포에 올리지 않는다(AI Hub 데이터는 학습용 한정).

## 커밋 작성자
- 커밋 작성자는 레포 주인(`yoorym-kim`)이다. `git config user.email`은 `twilight99me@gmail.com`(noreply 주소는 쓰지 않는다).
- Claude가 쓴 커밋에는 메시지 끝에 `Co-Authored-By: Claude <noreply@anthropic.com>` 한 줄만 붙인다(Contributors에 yoorym-kim과 Claude만 표시). 모델 이름·버전, 세션 링크(`Claude-Session`), 다른 공동 작성자는 넣지 않는다.

## 개발 방식
- MVP(우선순위 '상')의 핵심 흐름(업로드 → 큐 → 워커 → 지표 → 불안지수 → 리포트)을 먼저 끝낸다.
- CRUD·화면·설정은 위임하고, 상태머신·멀티파트 업로드·기준선·불안지수·공유 토큰은 직접 설계하고 검토한다.
