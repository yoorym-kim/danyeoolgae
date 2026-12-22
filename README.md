# 🐶 다녀올개!

> **"다녀올게!" 하고 나선 그 시간, 우리 집 강아지는 어땠을까요?**
>
> 외출 중 녹화한 영상을 올리면 AI가 반려견의 행동과 머문 위치를 분석해, 외출마다 **불안지수(0~100) 리포트**를 만들고 이전 외출과 비교해 주는 웹앱입니다.

펫캠은 "지금 무슨 일이 있나"는 보여 주지만 "나아지고 있나"는 알려 주지 않습니다.
다녀올개!는 긴 영상을 직접 돌려 보지 않아도 **언제 불안해졌고 어디에 머물렀는지** 장면과 함께 보여 주고, 평소와 달라진 점과 훈련 경과를 그래프로 비교합니다.
기간 리포트는 만료형 링크로 수의사·훈련사에게 보여 줄 수 있습니다. (진단·치료·약물 안내는 하지 않습니다.)

<!-- 대표 화면 -->

### ☘️ Tech Stack

<p><img src="https://img.shields.io/badge/Java-007396?style=flat&logo=openjdk&logoColor=white" alt="Java"> <img src="https://img.shields.io/badge/Spring_Boot-6DB33F?style=flat&logo=springboot&logoColor=white" alt="Spring Boot"> <img src="https://img.shields.io/badge/PostgreSQL-4169E1?style=flat&logo=postgresql&logoColor=white" alt="PostgreSQL"> <img src="https://img.shields.io/badge/Redis-DC382D?style=flat&logo=redis&logoColor=white" alt="Redis"><br/><img src="https://img.shields.io/badge/AWS_S3·SQS-FF9900?style=flat&logo=amazonaws&logoColor=white" alt="AWS"> <img src="https://img.shields.io/badge/Python-3776AB?style=flat&logo=python&logoColor=white" alt="Python"> <img src="https://img.shields.io/badge/Ultralytics_YOLO-111F68?style=flat&logoColor=white" alt="YOLO"> <img src="https://img.shields.io/badge/Vercel-000000?style=flat&logo=vercel&logoColor=white" alt="Vercel"> <img src="https://img.shields.io/badge/GitHub_Actions-2088FF?style=flat&logo=githubactions&logoColor=white" alt="GitHub Actions"> <img src="https://img.shields.io/badge/Claude_Code-D97757?style=flat&logo=claude&logoColor=white" alt="Claude Code"></p>

## 기능

1. **녹화 영상 업로드**: 외출 한 번을 세션 한 개로 올립니다. 큰 영상도 파트 단위로 올리고, 끊기면 이어서 올립니다.
2. **구역 지정**: 현관·러그 같은 구역을 지정하면 구역별 체류 시간과 비율을 계산합니다.
3. **행동 분석**: 개체 탐지·추적, 자세 추정, 행동 분류를 GPU 워커가 비동기로 처리합니다.
4. **불안지수 · 세션 리포트**: 안정까지 걸린 시간, 불안 시작 시점 등을 반려견 본인의 평소(기준선)와 비교해 0~100점으로 보여 줍니다.<br/>
   차트, 이전 외출과의 비교, 권고가 함께 나오고 기록이 쌓입니다. 처음 3회는 학습 기간으로 오차가 클 수 있습니다.
5. **다견 가정**: 여러 마리를 등록하고, 영상에서 추적된 개체를 반려동물에 지정합니다.
6. **이탈 알림 · 전문가 공유**: 평소와 다를 때만 알리고, 수의사·훈련사에게는 만료형 링크로 요약을 공유합니다.

> 고양이 지원과 실시간(LIVE) 모드는 확장 예정입니다.

## 시스템 구조

![시스템 구조](docs/images/architecture.png)

## 폴더 구성

| 폴더 | 역할 |
|---|---|
| `api/` | Spring Boot API 서버 (세션 상태머신, 업로드, 지표·불안지수, 알림) |
| `worker/` | Python 분석 워커 (YOLO 탐지·추적·행동 분류) |
| `infra/` | 배포·인프라 설정 |
| `docs/` | 분석 결과 형식, 이미지 |
| `CLAUDE.md` | Claude Code 작업 규칙 |

프론트엔드는 별도 레포 `danyeoolgae-front`에서 관리합니다.

`api/`는 파일 유형별 패키지(`controller`, `service`, `repository`, `entity`, `config`, `global`, `infra`)로 구성합니다.

> 개발 진행에 따라 갱신됩니다.

## 동작 흐름도 (Flowchart)

```mermaid
flowchart TD
    A[외출 영상 업로드] --> B[S3 멀티파트 업로드]
    B --> C[업로드 완료 → SQS 분석 요청]
    C --> D[GPU 워커: 탐지·추적·행동 분류]
    D -- 실패 반복 --> X[DLQ → FAILED, 재처리]
    D --> E[결과 전달 → 세션 지표 계산]
    E --> F[개체 기준선 대비 불안지수]
    F --> G[세션 리포트]
    G --> H[추세 · 이탈 알림]
    G --> I[전문가 공유 링크]
```

## 개발 현황

- **구현**: 회원·반려견, 구역, 영상 업로드, 분석 요청 큐, 지표·불안지수·리포트·추세, 앱 내 알림, 전문가 공유, 다견 지정
- **진행 중**: 행동 분류 모델 학습과 워커 연동
- **예정**: AWS·Vercel 배포, 자체 영상 검증

구현 내용은 [이슈](https://github.com/yoorym-kim/danyeoolgae/issues?q=is%3Aissue)에 기능별로 정리합니다.
