# 🐶 다녀올개!

> **"다녀올게!" 하고 나선 그 시간, 우리 집 강아지는 어땠을까요?**
>
> 외출 중 녹화한 영상을 올리면 AI가 반려견의 행동을 읽어, 외출 한 번마다 **불안지수 리포트**로 정리해 주는 반려견 케어 기록 서비스입니다.

펫캠은 "지금 무슨 일이 있나"는 보여 주지만 "나아지고 있나"는 알려 주지 않습니다.
다녀올개!는 영상을 계속 들여다보지 않아도 **외출한 시간을 읽어 주고**, 그 기록을 쌓아 평소와 달라진 점과 변화 추세를 보여 줍니다.
집을 비울 때의 걱정과 미안함을 덜어 주는 것이 목표입니다. (진단·치료·약물 안내는 하지 않습니다.)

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
| `web/` | 프론트엔드 (Vercel PWA) |
| `infra/` | 배포·인프라 설정 |
| `docs/` | 기획서, 요구사항정의서, API 명세 링크, 이미지 |
| `CLAUDE.md` | Claude Code 작업 규칙 |
| `.env.example` | 환경 변수 입력 양식 |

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

## 환경 변수 설정

`.env.example`을 복사해 `.env`를 만들고 본인 값을 넣습니다. `.env`는 `.gitignore`에 등록되어 깃에 올라가지 않습니다.

## 문서

- [요구사항정의서](https://docs.google.com/spreadsheets/d/14Nt0v3HdXiRe-4vA4V4LJ8yzr6R45eijW0jqufP5Uus/edit)
- [API 명세](https://docs.google.com/spreadsheets/d/1HkFbaGCGOjpNEW6-WDLzZWnUjOmqm9cSjHCtHFkMOdA/edit)

## 개발 현황

기획 단계(2026-12). MVP부터 순서대로 구현 중입니다.
