<p align="center"><img src="docs/images/logo.webp" alt="다녀올개!" width="420"></p>

# 다녀올개!

> 외출 중 녹화한 영상을 올리면 AI가 반려동물의 행동과 머문 위치를 분석해, 외출마다 **불안지수(0~100) 리포트**를 만들고 이전 외출과 비교해 주는 웹앱입니다. https://danyeoolgae-front.vercel.app

- 영상을 직접 돌려 보지 않아도 **언제 불안해졌고 어디에 머물렀는지** 그 장면과 함께 확인합니다.
- 외출마다 쌓인 불안지수와 지표를 주·일 단위 그래프로 비교합니다.
- 기간 리포트를 만료되는 링크로 수의사나 훈련사에게 보여 줍니다.

진단·치료·약물 안내는 하지 않습니다. 불안지수는 그 아이의 평소와 비교한 상대 지표입니다.

![홈 화면](docs/images/screen-home.webp)

<sub>화면의 기록은 지어낸 시연 데이터입니다.</sub>

### ☘️ Tech Stack

<p><img src="https://img.shields.io/badge/Java-007396?style=flat&logo=openjdk&logoColor=white" alt="Java"> <img src="https://img.shields.io/badge/Spring_Boot-6DB33F?style=flat&logo=springboot&logoColor=white" alt="Spring Boot"> <img src="https://img.shields.io/badge/PostgreSQL-4169E1?style=flat&logo=postgresql&logoColor=white" alt="PostgreSQL"> <img src="https://img.shields.io/badge/Flyway-CC0200?style=flat&logo=flyway&logoColor=white" alt="Flyway"> <img src="https://img.shields.io/badge/Docker-2496ED?style=flat&logo=docker&logoColor=white" alt="Docker"><br/><img src="https://img.shields.io/badge/AWS_EC2·S3·SQS-FF9900?style=flat&logo=amazonaws&logoColor=white" alt="AWS"> <img src="https://img.shields.io/badge/Python-3776AB?style=flat&logo=python&logoColor=white" alt="Python"> <img src="https://img.shields.io/badge/PyTorch-EE4C2C?style=flat&logo=pytorch&logoColor=white" alt="PyTorch"> <img src="https://img.shields.io/badge/Ultralytics_YOLO-111F68?style=flat&logoColor=white" alt="YOLO"> <img src="https://img.shields.io/badge/Claude_API-D97757?style=flat&logo=anthropic&logoColor=white" alt="Claude API"> <img src="https://img.shields.io/badge/Vercel-000000?style=flat&logo=vercel&logoColor=white" alt="Vercel"> <img src="https://img.shields.io/badge/GitHub_Actions-2088FF?style=flat&logo=githubactions&logoColor=white" alt="GitHub Actions"> <img src="https://img.shields.io/badge/Claude_Code-D97757?style=flat&logo=claude&logoColor=white" alt="Claude Code"></p>

| 영역 | 쓴 것 |
|---|---|
| API | Java 21, Spring Boot 3.3, Spring Data JPA, Spring Security, Flyway, PostgreSQL 16 |
| 분석 | Python, PyTorch, Ultralytics YOLO11s, ByteTrack, ResNet18 + 1D CNN |
| 언어 모델 | Claude API (쉬운 설명, 기간 요약, 대화) |
| 연동 | 카카오 로그인, 메일(SMTP) 인증코드, Web Push, SSE |
| 배포 | AWS EC2·S3·SQS(CloudFormation), Docker Compose, Caddy, GitHub Actions, Vercel |

## 기능

### 영상 올리기와 구역 지정

| 영상 올리기 | 카메라/구역 관리 |
|---|---|
| <img src="docs/images/screen-upload.webp" alt="영상 올리기 화면" width="230"> | <img src="docs/images/screen-zones.webp" alt="구역을 그리는 화면" width="230"> |

- 외출 한 번을 기록 한 개로 올립니다. 최대 5GB까지 나눠 올리고, 끊기면 빠진 부분만 이어서 올립니다.
- 영상 화면 위에 현관, 러그 같은 구역을 그립니다. 침대, 소파, 의자, 식탁, 밥그릇은 AI가 찾아 제안합니다.
- 분석 진행률은 새로고침 없이 바뀝니다. 실패했거나 결과가 이상하면 다시 분석합니다.

### 세션 리포트

| 불안지수 | 평소와 비교 | 판단한 장면 | 머문 곳 |
|---|---|---|---|
| <img src="docs/images/screen-report.webp" alt="불안지수 화면" width="230"> | <img src="docs/images/screen-metrics.webp" alt="평소와 비교한 지표 화면" width="230"> | <img src="docs/images/screen-moments.webp" alt="판단한 장면 화면" width="230"> | <img src="docs/images/screen-place.webp" alt="구역별로 머문 시간 화면" width="230"> |

- 안정까지 걸린 시간, 불안 신호가 시작된 시점, 문 앞에 머문 비율, 서성인 정도를 그 아이의 평소와 비교해 0~100점으로 보여 줍니다. 처음 3회는 평소 기록이 부족해 `학습 중`으로 표시합니다.
- 그렇게 판단한 장면을 영상에서 바로 재생합니다. 카메라에서 사라진 동안은 마지막으로 보인 곳을 추정으로 표시합니다.
- 결과에 맞춰 다음 외출에 해 볼 일을 체크리스트로 제안합니다.
- 한 영상에 여러 마리가 나오면 아이마다 사진 한 장을 골라 주세요. 나머지는 자동으로 나누고 리포트를 따로 보여 줍니다.

### AI 도우미와 분석 고치기

| 쉬운 설명과 대화 | 추세 | 알림 |
|---|---|---|
| <img src="docs/images/screen-chat.webp" alt="AI 도우미 화면" width="230"> | <img src="docs/images/screen-progress.webp" alt="추세 화면" width="230"> | <img src="docs/images/screen-alert.webp" alt="알림 화면" width="230"> |

- 리포트의 숫자를 Claude가 서너 문장으로 풀어 줍니다.
- 실제와 다른 구간은 직접 고치거나 AI에게 말로 알려 줍니다. AI는 고칠 구간을 제안만 하고, 보호자가 확인하면 정해진 규칙으로 점수를 다시 계산합니다.
- 불안지수, 안정 비율, 불안 시작 시점, 자주 있는 장소를 주·일 단위로 비교합니다.
- 분석이 끝났을 때와 평소와 크게 달라졌을 때 앱과 푸시로 알립니다. 조용한 시간에는 미루고, 원하면 하루를 요약해 저녁 8시에 알립니다.

### 함께 보기

| 전문가 공유 | 우리집 초대 |
|---|---|
| <img src="docs/images/screen-share.webp" alt="받은 사람이 보는 공유 리포트" width="230"> | <img src="docs/images/screen-family.webp" alt="우리집 초대 화면" width="230"> |

- 기간 리포트를 1~30일 뒤 만료되는 링크로 공유하고 언제든 폐기합니다. 장면 사진은 보호자가 고른 것만 넣습니다.
- 가족을 초대해 같은 반려동물의 기록을 함께 봅니다.
- 원본 영상과 캡처는 30일 뒤 지우고 분석 결과만 남깁니다. 탈퇴하면 영상과 사진을 바로 지웁니다.

> 고양이는 시험 기능입니다. 쉰 시간, 숨은 시간, 활동량, 그루밍을 보여 주지만 고정 카메라에서 놓치는 시간이 많고 실제 외출 영상으로 검증하기 전입니다. 이탈 알림, 쉬운 설명, AI 대화는 강아지 기록에서만 동작합니다. 실시간 모드는 확장 예정입니다.

## 시스템 구조

![시스템 구조](docs/images/architecture.png)

## 핵심 기술

자세한 원리, 비교한 방법, 측정값과 한계는 [기술 보고서](docs/tech-report.md)에 있습니다.

### 분석 AI

| 기술 | 하는 일 |
|---|---|
| 탐지와 추적 | YOLO11s로 반려동물을 찾고 ByteTrack으로 같은 아이를 이어 갑니다. 발 위치로 어느 구역에 있는지 정합니다 |
| 행동 분류 | 2초에서 고른 8장을 ResNet18과 1D CNN이 보고 눕기와 앉기를 가립니다. 걷기와 서성임은 움직인 위치로 판단합니다 |
| 불안지수 | 네 지표가 그 아이의 지난 외출 평균에서 벗어난 정도를 더합니다. 정답 라벨이 없어 AI가 점수를 배우게 하지 않고 읽고 따질 수 있는 규칙으로 두었습니다 |

### 언어 모델(LLM)

| 기술 | 하는 일 |
|---|---|
| 역할 나누기 | 점수와 등급은 서버의 규칙이 계산하고, Claude는 계산이 끝난 숫자를 문장으로 옮깁니다 |
| 문장 검사 | 받은 문장의 숫자, 단위, 변화 방향, 등급이 보낸 값과 다르거나 진단 표현이 있으면 버리고 한 번 더 받습니다 |
| 대화 | 답을 정해진 JSON 모양으로 받아 고칠 구간만 제안합니다. 보호자의 글은 지시가 아니라 자료로 보냅니다 |
| 개인정보 | 영상은 보내지 않고, 이름과 구역 이름은 기호로 바꿔 보냅니다. 하루 호출 횟수를 제한합니다 |

### 로그인과 알림

| 기술 | 하는 일 |
|---|---|
| 이메일 인증 | 가입과 비밀번호 변경 때 6자리 코드를 메일로 보냅니다. 10분 동안 쓸 수 있고 5번 틀리면 새로 받아야 합니다 |
| 카카오 로그인 | 인가 코드를 서버가 토큰으로 바꿔 확인합니다. 토큰은 저장하지 않고, `state` 값으로 남이 만든 로그인 요청을 거릅니다 |
| 토큰 | 액세스 토큰 15분, 리프레시 토큰 14일. 쓸 때마다 새것으로 바꾸고 이미 바꾼 토큰이 다시 오면 모든 기기를 로그아웃합니다 |
| Web Push | 표준 Web Push를 외부 서비스나 라이브러리 없이 JDK 암호화로 구현했습니다. 알림은 앱 안에 먼저 저장하고 푸시는 따로 보냅니다 |
| SSE | 분석 진행률과 새 알림을 서버가 화면으로 바로 보냅니다 |

### 업로드와 분석 요청

| 기술 | 하는 일 |
|---|---|
| 멀티파트 직접 업로드 | 브라우저가 S3로 나눠 올려 5GB 영상도 API 서버를 거치지 않습니다 |
| 아웃박스 | 업로드 완료와 분석 요청을 DB에 함께 저장한 뒤 큐로 보내, 서버가 꺼져도 요청이 사라지지 않습니다 |
| 멱등 키 | 같은 결과가 두 번 와도 한 번만 반영합니다 |

## 폴더 구성

| 폴더 | 역할 |
|---|---|
| `api/` | Spring Boot API 서버 (세션 상태머신, 업로드, 지표·불안지수, 알림) |
| `worker/` | Python 분석 워커 (YOLO 탐지·추적·행동 분류) |
| `infra/` | AWS 구성(CloudFormation), 배포 스크립트, 시연 데이터 |
| `docs/` | [기술 보고서](docs/tech-report.md), [ERD](docs/erd.md), 데이터 분석과 학습 기록, 문제 해결, 분석 결과 형식, 배포 방법 |
| `CLAUDE.md` | Claude Code 작업 규칙 |

프론트엔드는 별도 레포 [danyeoolgae-front](https://github.com/yoorym-kim/danyeoolgae-front)에서 관리합니다.

`api/`는 파일 유형별 패키지(`controller`, `service`, `repository`, `entity`, `config`, `global`, `infra`)로 구성합니다.

내 PC에서 실행하는 방법은 [이슈 21](https://github.com/yoorym-kim/danyeoolgae/issues/21)에 있습니다.

## 동작 흐름도 (Flowchart)

```mermaid
flowchart TD
    A[이메일 인증 또는 카카오로 가입] --> B[반려동물 등록, 구역 지정]
    B --> C[외출 영상을 S3로 나눠 올리기]
    C --> D[업로드 완료와 분석 요청을 함께 저장]
    D -- 아웃박스 → SQS --> E[GPU 워커: 탐지, 추적, 행동 분류]
    E -- 세 번 실패 --> X[실패로 표시하고 알림]
    X -- 다시 분석 --> D
    E --> F{한 영상에 여러 마리?}
    F -- 예 --> G[보호자가 아이 지정]
    F -- 아니요 --> H[세션 지표 계산]
    G --> H
    H --> I[그 아이의 평소와 비교한 불안지수]
    I --> J[세션 리포트]
    J --> K[쉬운 설명, 다음 외출 제안]
    J -- 실제와 다르면 고치기 --> H
    J --> L[추세 그래프, 이탈 알림]
    J --> M[기간 리포트, 전문가 공유 링크]
```

외출 기록의 상태는 `PLANNED → ACTIVE → ENDED → ANALYZING → ANALYZED` 순서로만 바뀌고, 실패하면 `FAILED`가 됩니다.

## ERD

핵심 테이블만 그렸습니다. 모든 테이블과 열은 [ERD 문서](docs/erd.md)에 있습니다.

```mermaid
erDiagram
    households ||--o{ household_members : ""
    users ||--o| household_members : ""
    households ||--o{ pets : ""
    households ||--o{ scenes : ""
    scenes ||--o{ zones : ""
    scenes ||--o{ sessions : ""
    sessions ||--|{ session_pets : ""
    pets ||--o{ session_pets : ""
    sessions ||--o| analysis_results : ""
    sessions ||--o{ session_metrics : ""
    pets ||--o{ session_metrics : ""
    pets ||--o{ share_reports : ""
    share_reports ||--o{ share_links : ""
    users ||--o{ notifications : ""
```

## 보안

집 안을 찍은 영상을 다루므로 계정, 영상, 서버로 나눠 보호합니다. 결정한 이유와 남은 한계는 [이슈 33](https://github.com/yoorym-kim/danyeoolgae/issues/33)에 있습니다.

| 문제 | 조치 | 확인한 결과 |
|---|---|---|
| 비밀번호 반복 대입 | 같은 이메일로 5번 틀리면 10분 동안 거절. 없는 이메일도 똑같이 응답 | 6번째부터 맞는 비밀번호도 429 |
| 리프레시 토큰 탈취 | 쓸 때마다 새 토큰으로 바꾸고 해시만 저장. 이미 바꾼 토큰이 다시 오면 그 계정의 모든 기기를 로그아웃 | 훔친 토큰, 새 토큰, 다른 기기의 토큰이 모두 거절됨 |
| 정상 사용자를 도용으로 오해 | 브라우저 탭끼리 재발급 순서를 맞추고, 10초 안의 재전송은 거절만 함 | 탭 6개를 동시에 열어도 로그인 유지. 같은 토큰을 동시에 8번 보내면 1번만 성공 |
| 다른 가구의 영상 접근 | 가구 단위 권한 확인, 남의 자원은 404, 영상 주소는 1시간 뒤 만료 | 통합 테스트로 확인 |
| 탈퇴한 뒤 남는 영상 | 영상·사진·공유 링크는 바로, 계정과 기록은 30일 뒤 삭제(soft delete → hard delete). 삭제에 실패하면 한 시간마다 재시도 | PostgreSQL에서 30일 뒤 행이 모두 지워짐 |
| 전송 도청과 키 유출 | S3는 HTTPS만 허용하고 공개 차단·암호화. 워커 키로는 원본 영상을 덮어쓸 수 없음. SSH 포트와 GitHub의 AWS 비밀 키 없음 | 실제 AWS에 적용한 상태에서 영상 업로드 확인. HTTPS가 아닌 요청이 거절되는지는 확인 전 |

회원 인증은 개발에 참여했던 [Earned-it](https://github.com/EarnedIt-team/Earned-it)의 구조에서 출발해 이 서비스에 맞게 바꿨습니다.

| 항목 | Earned-it | 다녀올개! | 바꾼 이유 |
|---|---|---|---|
| 리프레시 토큰 | Redis에 사용자당 1개 | PostgreSQL에 기기별 1개, 해시 저장 | PC와 휴대폰을 함께 쓰고, 토큰만을 위해 Redis를 운영하지 않기 위해 |
| 탈퇴 | 30일 안에 로그인하면 복구, 3년 뒤 삭제 | 영상은 바로, 나머지는 30일 뒤 삭제 | 집 안 영상을 오래 남기지 않기 위해 |
| 액세스 토큰 차단 | 로그아웃한 토큰을 Redis 블랙리스트에 저장 | 요청마다 탈퇴 여부 확인, 수명 15분 | 저장소를 늘리지 않고 탈퇴한 계정을 바로 막기 위해 |

## 데이터 분석과 행동 분류 모델

AI Hub 반려동물 영상의 라벨을 집계하고 정제한 뒤, 종마다 행동 분류 모델을 학습했습니다(ResNet18 + 1D CNN).

| | 강아지 | 고양이 |
|---|---|---|
| 집계한 라벨 | 44,486건 | 24,244건 |
| 분류 | 6가지 | 5가지 |
| 학습에 쓰지 않은 클립(test)의 macro F1 | 0.651 | 0.699 |
| 서비스 사용 | 눕기와 앉기만 | 눕기, 앉기, 그루밍(시험 기능) |

- 라벨에 이상행동 "있음"이 한 건도 없어 이상행동은 학습하지 않았습니다.
- 정밀도가 낮은 돌기와 긁기는 서비스에 쓰지 않고, 걷기와 서성임은 추적한 위치로 판단합니다.
- 공개된 고정 카메라 영상으로 고양이를 확인하니 눕기·앉기라는 답은 95.9% 맞았지만, 고양이를 24.4%만 찾았습니다. 입력 크기를 키우면 고양이는 더 찾지만 강아지 탐지율이 65.5%에서 12.9%로 떨어져 640을 유지했습니다. 그래서 고양이는 시험 기능으로만 열고, 화면에 절반 넘게 보이지 않으면 점수를 내지 않습니다.
- 고정 카메라를 흉내 낸 증강 학습은 강아지에서 원본의 정밀도를 지키면서(0.725 → 0.723) 작고 어둡고 가려진 화면의 평균 F1을 0.257에서 0.701로 올렸습니다. 시드 4개로 확인해 결과를 보기 전에 정한 기준을 만족했지만, 실제 카메라 영상으로 확인하기 전이라 아직 서비스에 쓰지 않습니다. 고양이는 정밀도가 0.028 떨어져 지금 모델을 유지했습니다.
- 멀리 있는 고양이는 두 크기(640, 1280)로 찾아 합치면 탐지율이 0.648에서 0.880으로 올랐지만, 반려동물이 없는 집 안 사진에서 잘못 찾는 수가 기준보다 늘어 쓰지 않았습니다. 시험한 것과 판단은 [정확도 시험 결과](docs/night-result.md)에 있습니다.
- test의 개와 고양이는 대부분 학습 데이터와 품종·나이·성별이 같습니다. 처음 보는 아이에 대한 성능은 실제 외출 영상으로 따로 확인해야 합니다.

데이터와 가중치는 이용 조건에 따라 레포에 올리지 않습니다. 분석에서 정한 것과 근거는 [데이터 분석 요약](docs/data-analysis.md)에, 개선 순서와 모델 교체 기준은 [정확도 개선 계획](docs/accuracy-plan.md)에 있습니다.

## 문제 해결

| 문제 | 원인과 해결 |
|---|---|
| 새로 배포해도 예전 화면이 떠서 가입이 405로 실패 | 설치형 웹앱이 저장해 둔 첫 배포본을 먼저 보여 줬습니다. 화면을 연 직후에만 새 버전으로 바꿔, 올리던 영상이 끊기지 않게 했습니다 |
| PR을 잇달아 머지하면 옛 버전이 나중에 배포됨 | 배포를 한 번에 하나로 제한했지만 순서는 정하지 않았습니다. 최신 커밋이 아니면 배포하지 않습니다 |
| 불안했던 외출에서 근거 장면이 빠짐 | 안정으로 보는 기준이 계산할 때와 장면을 고를 때 달랐습니다. 같은 함수를 쓰게 했습니다 |

나머지 기록은 [문제 해결 모음](docs/troubleshooting.md)에 있습니다.

## 개발 현황

| 상태 | 내용 |
|---|---|
| 완료 | 업로드부터 리포트까지의 화면과 API, 이메일 인증과 카카오 로그인, 쉬운 설명과 AI 대화, 분석 고치기, 푸시 알림, 전문가 공유, 우리집 초대, 구역 자동 제안, AWS·Vercel 배포와 자동 배포, GPU 워커 연결, 강아지·고양이 행동 분류 1차 학습과 평가, 사이트 피드백 7차 반영 |
| 진행 중 | 라벨 정제와 탐지 모델 추가 학습 |
| 예정 | 실제 외출 영상으로 검증과 기준값 보정, 고양이 탐지 개선과 검증, 실시간 모드 |

기능별 결정과 진행 내용은 [이슈](https://github.com/yoorym-kim/danyeoolgae/issues?q=is%3Aissue)에 정리합니다.
