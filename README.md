# 🐶 다녀올개!

> 외출 중 녹화한 영상을 올리면 AI가 반려동물의 행동과 머문 위치를 분석해, 외출마다 **불안지수(0~100) 리포트**를 만들고 이전 외출과 비교해 주는 웹앱입니다. https://danyeoolgae-front.vercel.app

- 영상을 직접 돌려 보지 않아도 **언제 불안해졌고 어디에 머물렀는지** 그 장면과 함께 확인합니다.
- 외출마다 쌓인 불안지수와 지표를 주·일 단위 그래프로 비교합니다.
- 기간 리포트를 만료되는 링크로 수의사나 훈련사에게 보여 줍니다.

진단·치료·약물 안내는 하지 않습니다. 불안지수는 그 아이의 평소와 비교한 상대 지표입니다.

![홈 화면](docs/images/screen-home.webp)

| 세션 리포트 | 행동 지표 | 머문 곳 | 추세 |
|---|---|---|---|
| ![세션 리포트 화면](docs/images/screen-report.webp) | ![평소와 비교한 행동 지표 화면](docs/images/screen-metrics.webp) | ![구역별로 머문 시간 화면](docs/images/screen-place.webp) | ![불안지수 추세 화면](docs/images/screen-progress.webp) |

<sub>화면의 기록은 지어낸 시연 데이터입니다.</sub>

### ☘️ Tech Stack

<p><img src="https://img.shields.io/badge/Java-007396?style=flat&logo=openjdk&logoColor=white" alt="Java"> <img src="https://img.shields.io/badge/Spring_Boot-6DB33F?style=flat&logo=springboot&logoColor=white" alt="Spring Boot"> <img src="https://img.shields.io/badge/PostgreSQL-4169E1?style=flat&logo=postgresql&logoColor=white" alt="PostgreSQL"> <img src="https://img.shields.io/badge/Docker-2496ED?style=flat&logo=docker&logoColor=white" alt="Docker"><br/><img src="https://img.shields.io/badge/AWS_S3·SQS-FF9900?style=flat&logo=amazonaws&logoColor=white" alt="AWS"> <img src="https://img.shields.io/badge/Python-3776AB?style=flat&logo=python&logoColor=white" alt="Python"> <img src="https://img.shields.io/badge/PyTorch-EE4C2C?style=flat&logo=pytorch&logoColor=white" alt="PyTorch"> <img src="https://img.shields.io/badge/Ultralytics_YOLO-111F68?style=flat&logoColor=white" alt="YOLO"> <img src="https://img.shields.io/badge/Vercel-000000?style=flat&logo=vercel&logoColor=white" alt="Vercel"> <img src="https://img.shields.io/badge/GitHub_Actions-2088FF?style=flat&logo=githubactions&logoColor=white" alt="GitHub Actions"> <img src="https://img.shields.io/badge/Claude_Code-D97757?style=flat&logo=claude&logoColor=white" alt="Claude Code"></p>

## 기능

1. **녹화 영상 업로드**: 외출 한 번을 세션 한 개로 올립니다. 최대 5GB까지 나눠 올리고, 끊기면 이어서 올립니다.
2. **구역 지정**: 영상 화면 위에 현관, 러그 같은 구역을 그리면 구역별로 머문 시간을 계산합니다. 영상을 올릴 때마다 그 화면에 맞는지 확인하고, 분석에 쓴 구역은 외출마다 따로 남깁니다.
3. **행동 분석**: 반려동물을 탐지·추적하고 눕기, 앉기, 서성임 같은 상태를 나눕니다. 분석은 GPU 서버에서 따로 처리합니다.
4. **불안지수와 세션 리포트**: 안정까지 걸린 시간, 불안 신호가 시작된 시점, 문 구역에 머문 비율, 서성인 정도를 그 아이의 평소와 비교해 0~100점으로 보여 줍니다. 판단한 근거 장면은 캡처와 영상으로 확인합니다. 처음 3회는 평소 기록이 부족해 `잠정`으로 표시합니다. 화면에 보인 시간이 짧은 외출은 리포트에서 알립니다.
5. **여러 마리**: 한 영상에 여러 마리가 나오면 추적된 개체를 아이마다 지정해 리포트를 따로 봅니다.
6. **알림**: 분석이 끝났을 때와 평소와 크게 달라졌을 때 앱과 푸시로 알립니다. 조용한 시간에는 푸시를 미루고, 원하면 하루를 요약해 저녁 8시에 알려 줍니다.
7. **전문가 공유**: 기간 리포트를 1~30일 뒤 만료되는 링크로 공유하고, 언제든 폐기합니다.
8. **영상 보관과 탈퇴**: 원본 영상과 캡처는 30일 뒤 지우고 분석 결과만 남깁니다. 탈퇴하면 영상과 사진을 바로 지웁니다.

9. **쉬운 설명**(선택): 리포트의 숫자를 Claude API로 서너 문장으로 풀어 줍니다. 점수와 등급은 정하지 않고, 영상과 이름은 보내지 않습니다.
10. **분석 고치기와 AI 대화**: 결과가 실제와 다르면 구간을 직접 고치거나 AI에게 말로 알려 줍니다. AI는 고칠 구간을 제안만 하고, 보호자가 확인하면 정해진 규칙으로 점수를 다시 계산합니다.

> 지금은 강아지만 등록할 수 있습니다. 고양이는 학습과 평가를 마쳤지만 고정 카메라에서 놓치는 시간이 많아, 정확도를 높이고 실제 영상으로 검증한 뒤 엽니다. 가입 이메일 확인과 카카오 로그인은 구현했고 설정을 넣기 전이라 꺼져 있습니다. 실시간 모드는 확장 예정입니다.

## 시스템 구조

![시스템 구조](docs/images/architecture.png)

## 폴더 구성

| 폴더 | 역할 |
|---|---|
| `api/` | Spring Boot API 서버 (세션 상태머신, 업로드, 지표·불안지수, 알림) |
| `worker/` | Python 분석 워커 (YOLO 탐지·추적·행동 분류) |
| `infra/` | AWS 구성(CloudFormation), 배포 스크립트, 시연 데이터 |
| `docs/` | [기술 보고서](docs/tech-report.md), 데이터 분석과 학습 기록, 문제 해결, 분석 결과 형식, 배포 방법 |
| `CLAUDE.md` | Claude Code 작업 규칙 |

프론트엔드는 별도 레포 [danyeoolgae-front](https://github.com/yoorym-kim/danyeoolgae-front)에서 관리합니다.

`api/`는 파일 유형별 패키지(`controller`, `service`, `repository`, `entity`, `config`, `global`, `infra`)로 구성합니다.

## 동작 흐름도 (Flowchart)

```mermaid
flowchart TD
    A[외출 영상 업로드] --> B[S3 멀티파트 업로드]
    B --> C[업로드 완료 → SQS 분석 요청]
    C --> D[GPU 워커: 탐지·추적·행동 분류]
    D -- 실패 반복 --> X[세션을 실패로 표시하고 알림]
    D --> E[결과 전달 → 세션 지표 계산]
    E --> F[개체 기준선 대비 불안지수]
    F --> G[세션 리포트]
    G --> H[추세 그래프, 이탈 알림]
    G --> I[전문가 공유 링크]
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
| 서비스 사용 | 눕기와 앉기만 | 아직 쓰지 않음 |

- 라벨에 이상행동 "있음"이 한 건도 없어 이상행동은 학습하지 않았습니다.
- 정밀도가 낮은 돌기와 긁기는 서비스에 쓰지 않고, 걷기와 서성임은 추적한 위치로 판단합니다.
- 공개된 고정 카메라 영상으로 고양이를 확인하니 눕기·앉기라는 답은 95.9% 맞았지만, 고양이를 24.4%만 찾았습니다. 입력 크기를 키우면 고양이는 더 찾지만 강아지 탐지율이 65.5%에서 12.9%로 떨어져 640을 유지했습니다. 고양이 등록은 미루고 증강 학습으로 개선하고 있습니다.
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
| 완료 | 업로드부터 리포트까지의 화면과 API, 쉬운 설명, 알림, 전문가 공유, 여러 마리 지정, AWS·Vercel 배포와 자동 배포, GPU 워커 연결과 첫 실제 분석, 강아지·고양이 행동 분류 1차 학습과 평가, 사이트 피드백 2회 반영, 디자인 전면 수정 |
| 구현했고 확인 전 | 가입 이메일 확인, 카카오 로그인 |
| 진행 중 | 고정 카메라를 흉내 낸 증강 학습 |
| 예정 | 실제 외출 영상으로 검증과 기준값 보정, 고양이의 안정·불안 기준과 등록 |

기능별 결정과 진행 내용은 [이슈](https://github.com/yoorym-kim/danyeoolgae/issues?q=is%3Aissue)에 정리합니다.
