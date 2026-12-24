# 문제 해결 모음

개발하며 겪은 문제를 한눈에 보도록 모았다. 버린 방법과 확인 과정은 각 이슈에 있다. 남은 한계도 함께 적는다.

## 배포와 운영

| 문제 | 원인 | 해결 | 기록 |
|---|---|---|---|
| 새로 배포해도 예전 화면이 떠서 회원가입이 405로 실패 | PWA가 저장해 둔 첫 배포본(API 주소가 없던 화면)을 먼저 보여 줌 | 화면을 연 지 10초 안에 새 버전을 받으면 한 번 다시 불러온다. 10초가 지나면 다음에 열 때 바뀐다 | [프론트 20](https://github.com/yoorym-kim/danyeoolgae-front/issues/20) |
| 배포별 확인용 주소에서 CORS 오류 | API는 정식 주소의 요청만 받음 | 정식 주소로 접속. 허용 범위를 `*.vercel.app`으로 넓히면 누구나 만든 주소까지 열려 넓히지 않음 | [프론트 22](https://github.com/yoorym-kim/danyeoolgae-front/issues/22) |
| PR을 잇달아 머지하면 옛 버전이 나중에 배포됨 | 배포는 한 번에 하나만 돌지만 순서는 테스트가 끝난 차례였음 | 배포를 시작할 때 자기 커밋이 `main`의 최신인지 확인하고 아니면 건너뜀 | [72](https://github.com/yoorym-kim/danyeoolgae/issues/72) |
| CI의 배포 검사가 실패해 배포까지 건너뜀 | 검사가 GitHub 실행 서버에서 이미 쓰는 443 포트를 엶 | 검사에서만 18080, 18443 사용 | [43](https://github.com/yoorym-kim/danyeoolgae/issues/43) |
| CI가 이미지를 받다가 429로 실패 | PR을 연달아 머지해 기본 이미지 저장소가 요청을 거절 | Docker Hub의 같은 공식 이미지로 다시 받음 | 커밋 b9e040e |
| AWS 예산 알림이 울리지 않는 설정 | 예산이 크레딧을 뺀 금액(0달러)을 봄 | 크레딧을 빼지 않은 사용액으로 계산. 실제 메일 수신은 확인 전 | [44](https://github.com/yoorym-kim/danyeoolgae/issues/44) |
| 테스트가 CI에서는 통과하고 PC에서는 컴파일 실패 | 빌드는 Java 17, CI와 배포는 21 | 21로 통일하고 toolchain으로 고정 | [42](https://github.com/yoorym-kim/danyeoolgae/issues/42) |

## 서버와 데이터

| 문제 | 원인 | 해결 | 기록 |
|---|---|---|---|
| 외출 시작 시각이 9시간 어긋날 수 있음 | 시간대 표기(`Z`)가 조용히 버려지고, 서버 기본 시간대를 쓰는 코드가 섞임 | 표기가 붙은 시각은 거절하고, 현재 시각은 `Clock` 하나로 모음. 시간대 셋에서 테스트 | [45](https://github.com/yoorym-kim/danyeoolgae/issues/45) |
| 두 번째 아이의 지표가 중복으로 거절됨(H2) | H2는 외래 키가 유일 제약의 인덱스를 함께 쓰면 제약을 지워도 유일성이 남음 | 외래 키를 지우고 제약을 지운 뒤 다시 검 | [46](https://github.com/yoorym-kim/danyeoolgae/issues/46) |
| 쿼리 수(N+1) 테스트가 가끔 실패 | 전체 통계로 세어 스케줄러의 쿼리까지 포함됨 | 요청을 처리하는 스레드의 쿼리만 셈 | [47](https://github.com/yoorym-kim/danyeoolgae/issues/47) |
| 불안했던 외출에서 근거 장면이 빠짐 | 진정한 시각은 자세를 모르는 `STILL`도 안정으로 보는데, 장면을 고를 때는 눕기·앉기만 봄 | 두 곳이 같은 함수를 쓰게 함 | [70](https://github.com/yoorym-kim/danyeoolgae/issues/70) |
| 같은 장면이라도 카메라가 움직이면 구역이 어긋남 | 구역이 장면(카메라 자리)에만 묶여 있었음 | 외출마다 분석에 쓴 구역을 따로 저장하고, 올릴 때 확인 | [70](https://github.com/yoorym-kim/danyeoolgae/issues/70) |

## 분석 워커와 학습

| 문제 | 원인 | 해결 | 기록 |
|---|---|---|---|
| GPU 서버에서 OpenCV를 불러오지 못함 | 화면이 없는 서버에 `libGL.so.1`이 없음 | 가상환경만 화면 없는 판으로 교체. 여럿이 쓰는 서버라 시스템에는 설치하지 않음 | [51](https://github.com/yoorym-kim/danyeoolgae/issues/51) |
| 진행률 전송이 한 번 실패하면 분석 전체가 취소됨 | 진행률 보고와 분석의 실패를 구분하지 않음 | 진행률 실패는 넘기고 결과는 약 1분 동안 다시 보냄. 긴 영상 경로를 점검하다 찾음 | [PR 61](https://github.com/yoorym-kim/danyeoolgae/pull/61) |
| 이름에 대괄호가 든 파일을 전송하지 못함 | sftp가 `[라벨]`을 이름 찾기 기호로 해석 | ssh 표준 입력으로 보내고 SHA-256으로 대조 | [48](https://github.com/yoorym-kim/danyeoolgae/issues/48) |
| 멈춘 학습을 GPU에서 이어 가지 못함 | 체크포인트의 난수 상태까지 GPU로 옮겨짐 | 난수 상태만 CPU로 되돌림 | [48](https://github.com/yoorym-kim/danyeoolgae/issues/48) |

## 화면

| 문제 | 원인 | 해결 | 기록 |
|---|---|---|---|
| 분석 대기가 끝나지 않고 콘솔에 401이 보임 | 서로 다른 두 현상. 대기는 워커를 켜기 전이었고, 401은 15분이 지난 토큰 | 만료 30초 전에 미리 새로 받고, 대기 화면에 창을 닫아도 된다는 안내를 넣음 | [프론트 23](https://github.com/yoorym-kim/danyeoolgae-front/issues/23) |
| 탭을 여러 개 연 사용자가 토큰 도용으로 잡힐 수 있음 | 탭마다 따로 재발급해 이미 바꾼 토큰을 다시 보냄 | 탭끼리 순서를 맞추고(Web Locks), 10초 안의 재전송은 거절만 함 | [33](https://github.com/yoorym-kim/danyeoolgae/issues/33) |
| 직접 올린 프로필 사진 위에 하늘색 띠가 남음 | 캐릭터 귀를 위한 위쪽 여백이 사진에도 들어감 | 사진에는 여백을 주지 않음. README 캡처를 새로 찍다가 찾음 | [프론트 34](https://github.com/yoorym-kim/danyeoolgae-front/issues/34) |

## 재현되지 않은 신고

| 신고 | 확인한 것 | 상태 |
|---|---|---|
| 12/23 17시경 조건을 맞춰도 회원가입이 안 됨 | 배포와 비슷한 조건(PostgreSQL 16, 배포용 설정)에서 가입 201. 같은 이메일로 다시 가입하거나 탈퇴 후 30일이 안 지난 이메일이면 409와 안내 문구. 신고에 오류 문구가 없어 원인은 정하지 못함 | 12/24 배포한 사이트에서 가입되는 것을 확인해 닫음([75](https://github.com/yoorym-kim/danyeoolgae/issues/75)) |

## 되풀이된 원인

- **환경마다 다른 값**: Java 버전, 시간대, 테스트 DB, 포트. 한 곳에 고정하고, 다른 환경에서도 테스트한다.
- **같은 기준을 두 곳에 적음**: 안정 판단, 구역. 한 함수나 한 값을 함께 쓴다.
- **조용한 실패**: 버려진 `Z`, 울리지 않는 알림. 잘못된 입력은 거절하고, 알림은 실제로 울리는지 확인한다.
