# 데이터 점검 (라벨·프레임 짝)

압축을 풀지 않고 zip 안의 파일 이름과 라벨 JSON의 frame_number만 읽어 집계했다.

- 클립: 원천 zip 안의 프레임 폴더
- 짝: 라벨 JSON과 프레임 폴더가 둘 다 있는 클립
- 프레임 중앙값: 클립당 실제 jpg 수의 중앙값
- 라벨 프레임 중앙값: 라벨 JSON 하나에 적힌 프레임 수의 중앙값
- 있는 비율: 짝 클립에서 라벨에 적힌 프레임 중 jpg가 실제로 있는 비율
- 사전순 앞부분: 있는 프레임이 라벨 프레임 일부이고, 파일 이름을 문자열로 정렬했을 때의 앞부분과 정확히 같은 클립 수

## Training

| 행동 | 라벨 | 클립 | 짝 | 라벨만 | 프레임만 | 프레임 중앙값 | 라벨 프레임 중앙값 | 있는 비율 | 사전순 앞부분 | 읽기 실패 |
|---|---|---|---|---|---|---|---|---|---|---|
| BODYLOWER | 6392 | 6392 | 6392 | 0 | 0 | 14 | 97 | 14.0% | 6359 | 0 |
| BODYSCRATCH | 1228 | 1228 | 1228 | 0 | 0 | 14 | 99 | 13.7% | 1228 | 0 |
| BODYSHAKE | 1327 | 1327 | 1327 | 0 | 0 | 14 | 93 | 14.7% | 1327 | 0 |
| FEETUP | 2748 | 2748 | 2748 | 0 | 0 | 14 | 97 | 14.0% | 2733 | 0 |
| FOOTUP | 4154 | 4154 | 4154 | 0 | 0 | 14 | 97 | 13.6% | 4153 | 0 |
| HEADING | 1450 | 1450 | 1450 | 0 | 0 | 14 | 99 | 13.7% | 1449 | 0 |
| LYING | 2552 | 2552 | 2552 | 0 | 0 | 13 | 98 | 12.7% | 2546 | 0 |
| MOUNTING | 416 | 416 | 416 | 0 | 0 | 13 | 98 | 12.9% | 416 | 0 |
| SIT | 6366 | 6366 | 6366 | 0 | 0 | 13 | 97 | 13.1% | 6358 | 0 |
| TAILING | 2924 | 2924 | 2924 | 0 | 0 | 13 | 95 | 13.3% | 2901 | 0 |
| TAILLOW | 681 | 681 | 681 | 0 | 0 | 13 | 97 | 13.3% | 677 | 0 |
| TURN | 1733 | 1733 | 1733 | 0 | 0 | 13 | 98 | 13.0% | 1731 | 0 |
| WALKRUN | 7566 | 7566 | 7566 | 0 | 0 | 13 | 95 | 13.5% | 7552 | 0 |
| **합계** | 39537 | 39537 | 39537 | 0 | 0 | 13 | 96 | 13.5% | 39430 | 0 |

## Validation

| 행동 | 라벨 | 클립 | 짝 | 라벨만 | 프레임만 | 프레임 중앙값 | 라벨 프레임 중앙값 | 있는 비율 | 사전순 앞부분 | 읽기 실패 |
|---|---|---|---|---|---|---|---|---|---|---|
| BODYLOWER | 800 | 800 | 800 | 0 | 0 | 96 | 96 | 100.0% | 0 | 0 |
| BODYSCRATCH | 154 | 154 | 154 | 0 | 0 | 98 | 98 | 100.0% | 0 | 0 |
| BODYSHAKE | 166 | 166 | 166 | 0 | 0 | 91 | 91 | 100.0% | 0 | 0 |
| FEETUP | 344 | 344 | 344 | 0 | 0 | 96 | 96 | 100.0% | 0 | 0 |
| FOOTUP | 520 | 520 | 520 | 0 | 0 | 97.5 | 97.5 | 100.0% | 0 | 0 |
| HEADING | 182 | 182 | 182 | 0 | 0 | 99.5 | 99.5 | 100.0% | 0 | 0 |
| LYING | 320 | 320 | 320 | 0 | 0 | 98 | 98 | 100.0% | 0 | 0 |
| MOUNTING | 52 | 52 | 52 | 0 | 0 | 97.5 | 97.5 | 100.0% | 0 | 0 |
| SIT | 796 | 796 | 796 | 0 | 0 | 97 | 97 | 100.0% | 0 | 0 |
| TAILING | 366 | 366 | 366 | 0 | 0 | 94 | 94 | 100.0% | 0 | 0 |
| TAILLOW | 86 | 86 | 86 | 0 | 0 | 96 | 96 | 100.0% | 0 | 0 |
| TURN | 217 | 217 | 217 | 0 | 0 | 96 | 96 | 100.0% | 0 | 0 |
| WALKRUN | 946 | 946 | 946 | 0 | 0 | 93 | 93 | 100.0% | 0 | 0 |
| **합계** | 4949 | 4949 | 4949 | 0 | 0 | 96 | 96 | 100.0% | 0 | 0 |

## Training·Validation 겹침

| 기준 | 겹치는 수 |
|---|---|
| 클립 이름(날짜 포함) | 0 |
| 영상 ID(날짜 뺀 종-행동-번호) | 0 |

## 압축 파일

| 파일 | 크기(GB) | 상태 |
|---|---|---|
| Training/[라벨]BODYLOWER.zip | 0.09 | 정상 |
| Training/[라벨]BODYSCRATCH.zip | 0.02 | 정상 |
| Training/[라벨]BODYSHAKE.zip | 0.02 | 정상 |
| Training/[라벨]FEETUP.zip | 0.04 | 정상 |
| Training/[라벨]FOOTUP.zip | 0.06 | 정상 |
| Training/[라벨]HEADING.zip | 0.02 | 정상 |
| Training/[라벨]LYING.zip | 0.04 | 정상 |
| Training/[라벨]MOUNTING.zip | 0.01 | 정상 |
| Training/[라벨]SIT.zip | 0.09 | 정상 |
| Training/[라벨]TAILING.zip | 0.04 | 정상 |
| Training/[라벨]TAILLOW.zip | 0.01 | 정상 |
| Training/[라벨]TURN.zip | 0.03 | 정상 |
| Training/[라벨]WALKRUN.zip | 0.11 | 정상 |
| Training/[원천]BODYLOWER.zip | 3.74 | 정상 |
| Training/[원천]BODYSCRATCH.zip | 0.78 | 정상 |
| Training/[원천]BODYSHAKE.zip | 0.88 | 정상 |
| Training/[원천]FEETUP.zip | 1.55 | 정상 |
| Training/[원천]FOOTUP.zip | 2.18 | 정상 |
| Training/[원천]HEADING.zip | 0.87 | 정상 |
| Training/[원천]LYING.zip | 1.50 | 정상 |
| Training/[원천]MOUNTING.zip | 0.22 | 정상 |
| Training/[원천]SIT.zip | 3.25 | 정상 |
| Training/[원천]TAILING.zip | 1.68 | 정상 |
| Training/[원천]TAILLOW.zip | 0.45 | 정상 |
| Training/[원천]TURN.zip | 0.94 | 정상 |
| Training/[원천]WALKRUN.zip | 5.81 | 정상 |
| Validation/[라벨]BODYLOWER.zip | 0.01 | 정상 |
| Validation/[라벨]BODYSCRATCH.zip | 0.00 | 정상 |
| Validation/[라벨]BODYSHAKE.zip | 0.00 | 정상 |
| Validation/[라벨]FEETUP.zip | 0.01 | 정상 |
| Validation/[라벨]FOOTUP.zip | 0.01 | 정상 |
| Validation/[라벨]HEADING.zip | 0.00 | 정상 |
| Validation/[라벨]LYING.zip | 0.00 | 정상 |
| Validation/[라벨]MOUNTING.zip | 0.00 | 정상 |
| Validation/[라벨]SIT.zip | 0.01 | 정상 |
| Validation/[라벨]TAILING.zip | 0.01 | 정상 |
| Validation/[라벨]TAILLOW.zip | 0.00 | 정상 |
| Validation/[라벨]TURN.zip | 0.00 | 정상 |
| Validation/[라벨]WALKRUN.zip | 0.01 | 정상 |
| Validation/[원천]BODYLOWER.zip | 3.24 | 정상 |
| Validation/[원천]BODYSCRATCH.zip | 0.74 | 정상 |
| Validation/[원천]BODYSHAKE.zip | 0.70 | 정상 |
| Validation/[원천]FEETUP.zip | 1.32 | 정상 |
| Validation/[원천]FOOTUP.zip | 1.89 | 정상 |
| Validation/[원천]HEADING.zip | 0.80 | 정상 |
| Validation/[원천]LYING.zip | 1.40 | 정상 |
| Validation/[원천]MOUNTING.zip | 0.21 | 정상 |
| Validation/[원천]SIT.zip | 2.96 | 정상 |
| Validation/[원천]TAILING.zip | 1.50 | 정상 |
| Validation/[원천]TAILLOW.zip | 0.38 | 정상 |
| Validation/[원천]TURN.zip | 0.86 | 정상 |
| Validation/[원천]WALKRUN.zip | 4.91 | 정상 |
