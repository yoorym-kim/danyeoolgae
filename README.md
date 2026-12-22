# 🐶 다녀올개!

> 외출 중 녹화한 영상을 올리면 AI가 반려견의 행동과 머문 위치를 분석해, 외출마다 **불안지수(0~100) 리포트**를 만들고 이전 외출과 비교해 주는 웹앱입니다.

- 영상을 직접 돌려 보지 않아도 **언제 불안해졌고 어디에 머물렀는지** 그 장면과 함께 확인합니다.
- 외출마다 쌓인 불안지수와 지표를 주·일 단위 그래프로 비교합니다.
- 기간 리포트를 만료되는 링크로 수의사나 훈련사에게 보여 줍니다.

진단·치료·약물 안내는 하지 않습니다. 불안지수는 그 아이의 평소와 비교한 상대 지표입니다.

![홈 화면](docs/images/screen-home.png)

| 세션 리포트 | 행동 지표 | 진척 |
|---|---|---|
| ![세션 리포트 화면](docs/images/screen-report.png) | ![평소와 비교한 행동 지표 화면](docs/images/screen-metrics.png) | ![불안지수 추이 화면](docs/images/screen-progress.png) |

<sub>화면의 기록은 지어낸 시연 데이터입니다.</sub>

### ☘️ Tech Stack

<p><img src="https://img.shields.io/badge/Java-007396?style=flat&logo=openjdk&logoColor=white" alt="Java"> <img src="https://img.shields.io/badge/Spring_Boot-6DB33F?style=flat&logo=springboot&logoColor=white" alt="Spring Boot"> <img src="https://img.shields.io/badge/PostgreSQL-4169E1?style=flat&logo=postgresql&logoColor=white" alt="PostgreSQL"> <img src="https://img.shields.io/badge/Docker-2496ED?style=flat&logo=docker&logoColor=white" alt="Docker"><br/><img src="https://img.shields.io/badge/AWS_S3·SQS-FF9900?style=flat&logo=amazonaws&logoColor=white" alt="AWS"> <img src="https://img.shields.io/badge/Python-3776AB?style=flat&logo=python&logoColor=white" alt="Python"> <img src="https://img.shields.io/badge/PyTorch-EE4C2C?style=flat&logo=pytorch&logoColor=white" alt="PyTorch"> <img src="https://img.shields.io/badge/Ultralytics_YOLO-111F68?style=flat&logoColor=white" alt="YOLO"> <img src="https://img.shields.io/badge/Vercel-000000?style=flat&logo=vercel&logoColor=white" alt="Vercel"> <img src="https://img.shields.io/badge/GitHub_Actions-2088FF?style=flat&logo=githubactions&logoColor=white" alt="GitHub Actions"> <img src="https://img.shields.io/badge/Claude_Code-D97757?style=flat&logo=claude&logoColor=white" alt="Claude Code"></p>

## 기능

1. **녹화 영상 업로드**: 외출 한 번을 세션 한 개로 올립니다. 최대 5GB까지 나눠 올리고, 끊기면 이어서 올립니다.
2. **구역 지정**: 영상 화면 위에 현관, 러그 같은 구역을 그리면 구역별로 머문 시간을 계산합니다.
3. **행동 분석**: 반려견을 탐지·추적하고 눕기, 앉기, 서성임 같은 상태를 나눕니다. 분석은 GPU 서버에서 따로 처리합니다.
4. **불안지수와 세션 리포트**: 안정까지 걸린 시간, 불안 신호가 시작된 시점, 문 구역에 머문 비율, 서성인 정도를 그 아이의 평소와 비교해 0~100점으로 보여 줍니다. 판단한 근거 장면은 캡처와 영상으로 확인합니다. 처음 3회는 평소 기록이 부족해 `잠정`으로 표시합니다.
5. **여러 마리**: 한 영상에 여러 마리가 나오면 추적된 개체를 아이마다 지정해 리포트를 따로 봅니다.
6. **알림**: 분석이 끝났을 때와 평소와 크게 달라졌을 때 앱 안에서 알립니다.
7. **전문가 공유**: 기간 리포트를 1~30일 뒤 만료되는 링크로 공유하고, 언제든 폐기합니다.
8. **영상 보관과 탈퇴**: 원본 영상과 캡처는 30일 뒤 지우고 분석 결과만 남깁니다. 탈퇴하면 영상과 사진을 바로 지웁니다.

> 고양이 지원은 강아지 분석을 마친 뒤 이어서 진행합니다. 실시간 모드는 확장 예정입니다.

## 시스템 구조

![시스템 구조](docs/images/architecture.png)

## 폴더 구성

| 폴더 | 역할 |
|---|---|
| `api/` | Spring Boot API 서버 (세션 상태머신, 업로드, 지표·불안지수, 알림) |
| `worker/` | Python 분석 워커 (YOLO 탐지·추적·행동 분류) |
| `infra/` | AWS 구성(CloudFormation), 배포 스크립트, 시연 데이터 |
| `docs/` | 분석 결과 형식, 행동 분류 학습 기록, 배포 방법 |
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

## 행동 분류 모델

AI Hub 반려동물 영상의 개 라벨 44,486건을 행동 6가지로 묶어 1차 학습했습니다(ResNet18 + 1D CNN). 학습에 쓰지 않은 클립(test) 2,467개에서 macro F1은 0.651입니다. 다만 test의 개 대부분이 학습 데이터와 견종·나이·성별이 같아서, 처음 보는 개에 대한 성능은 실제 영상으로 따로 확인해야 합니다. 서비스에는 눕기와 앉기만 쓰고, 나머지 상태는 움직임으로 판단합니다. 데이터와 가중치는 이용 조건에 따라 레포에 올리지 않습니다. 자세한 과정은 [docs/behavior-model.md](docs/behavior-model.md)에 있습니다.

## 개발 현황

| 상태 | 내용 |
|---|---|
| 완료 | 업로드부터 리포트까지의 MVP 화면과 API, 알림, 전문가 공유, 여러 마리 지정, 1차 학습, 자동 배포 설정 |
| 진행 중 | 학습한 모델 연결, 실제 외출 영상으로 검증과 기준값 보정 |
| 예정 | AWS·Vercel 첫 배포, 고양이 지원 |

기능별 결정과 진행 내용은 [이슈](https://github.com/yoorym-kim/danyeoolgae/issues?q=is%3Aissue)에 정리합니다.
