# 이슈와 PR 컨벤션

백엔드(`danyeoolgae`)와 프론트(`danyeoolgae-front`)가 함께 쓴다. 정한 이유와 비교한 대안은 이슈 #57.

## 이슈
| 양식 | 제목 | Type | 라벨 |
|---|---|---|---|
| 이슈 템플릿 | `[작업] 내용 (요구사항 ID)` | 기능은 Feature, 나머지는 Task | 기능은 `✨feature`, 나머지는 내용에 맞게 |
| 트러블 슈팅 양식 | `[트러블슈팅] 내용 (요구사항 ID)` | Bug | `🔫Trouble Shooting` + `🐛bug`(설정 문제면 `🔧configuration`) |
| 결정 기록 양식 | `[결정] 내용` | Task | `📝documentation` |
| 가이드 양식 | `[가이드] 내용` | Task | `📝documentation` |

- 버그와 설정 문제는 해결한 뒤에도 트러블슈팅 양식으로 남긴다. 확인하지 못한 원인은 그렇게 적는다.
- 라이브러리, 구조, 디자인을 정하면 결정 기록 양식으로 이유와 고르지 않은 대안을 남긴다.

## PR
- 제목: `접두사: 요구사항ID 내용` (예: `feat: P003 반려견 정보 수정 API`)
- 본문: `docs/pull_request_template.md`. 해당 없는 항목은 지우고, 확인하지 못한 항목은 체크하지 않은 채로 둔다.
- 관련 이슈는 `close #번호`로 연결한다. 이슈를 닫지 않으면 번호만 적는다.

| 접두사 | 브랜치 | Type | 라벨 |
|---|---|---|---|
| `feat` | `feat/기능명` | Feature | `✨feature` |
| `fix` | `fix/버그명` | Bug | `🐛bug` |
| `docs` | `docs/문서명` | Task | `📝documentation` |
| `style` | `style/화면명` | Task | `✨feature` |
| `refactor` | `refactor/대상` | Task | `♻️refactored` |

동작이나 정확도를 확인하는 작업은 `✅test`, 배포와 설정 작업은 `🔧configuration` 라벨을 쓴다. 두 가지에 걸치면 둘 다 붙인다.

## 담당자와 리뷰어
- 담당자(Assignees)는 `yoorym-kim`이다.
- 레포 주인이 PR을 확인하고 머지한다. GitHub은 PR을 올린 계정을 그 PR의 리뷰어로 지정할 수 없어 리뷰어 칸에는 넣지 않는다.
- GitHub Copilot에 리뷰를 요청한다.

## 적용 기록 (2026-12-23)
| 항목 | 이전 | 이후 |
|---|---|---|
| 이슈 제목 | 앞에 붙는 말 13가지, 없는 것도 있음 | 4가지 |
| 본문 | 글마다 순서가 다름 | 이슈 양식 4개, PR 양식 1개 |
| 라벨 | 이슈 일부에만 있고 PR에는 없음 | 이슈와 PR 83개 모두 |
| 담당자, Type | 없음 | 이슈와 PR 83개 모두 |

- 템플릿과 라벨은 이전 팀 프로젝트 [even-zaro-back](https://github.com/code-is-evenly-cooked/even-zaro-back)의 것을 가져왔다. 결정 기록과 가이드 양식은 새로 만들었고, 프론트 PR 양식은 API 항목을 화면 항목으로 바꿨다.
- 기존 글은 섹션만 옮기고 내용은 그대로 뒀다. 바꾸기 전후의 낱말을 대조해 빠진 내용이 없는지 확인했다.
- 기존 PR에는 기록이 남은 확인만 체크했다. 당시에 확인했는지 알 수 없는 항목은 넣지 않았다.
