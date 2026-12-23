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
| ARCH | 180 | 180 | 180 | 0 | 0 | 25 | 92 | 25.9% | 180 | 0 |
| ARMSTRETCH | 2948 | 2948 | 2948 | 0 | 0 | 88 | 99 | 77.8% | 847 | 0 |
| FOOTPUSH | 770 | 770 | 770 | 0 | 0 | 94 | 96 | 94.5% | 55 | 0 |
| GETDOWN | 1105 | 1105 | 1105 | 0 | 0 | 93 | 94 | 94.5% | 89 | 0 |
| GROOMING | 5184 | 5184 | 5184 | 0 | 0 | 24 | 98 | 23.8% | 5171 | 0 |
| HEADING | 865 | 865 | 865 | 0 | 0 | 97 | 98 | 96.2% | 42 | 0 |
| LAYDOWN | 1734 | 1734 | 1734 | 0 | 0 | 92 | 94 | 93.7% | 156 | 0 |
| LYING | 940 | 940 | 940 | 0 | 0 | 94 | 96 | 93.8% | 85 | 0 |
| ROLL | 666 | 666 | 666 | 0 | 0 | 103 | 104 | 96.2% | 33 | 0 |
| SITDOWN | 1470 | 1470 | 1470 | 0 | 0 | 93 | 95 | 94.0% | 125 | 0 |
| TAILING | 3106 | 3106 | 3106 | 0 | 0 | 90 | 91 | 96.6% | 138 | 0 |
| WALKRUN | 2576 | 2576 | 2576 | 0 | 0 | 90 | 91 | 96.8% | 112 | 0 |
| **합계** | 21544 | 21544 | 21544 | 0 | 0 | 84 | 95 | 74.8% | 7033 | 0 |

## Validation

| 행동 | 라벨 | 클립 | 짝 | 라벨만 | 프레임만 | 프레임 중앙값 | 라벨 프레임 중앙값 | 있는 비율 | 사전순 앞부분 | 읽기 실패 |
|---|---|---|---|---|---|---|---|---|---|---|
| ARCH | 23 | 23 | 23 | 0 | 0 | 101 | 101 | 100.0% | 0 | 0 |
| ARMSTRETCH | 369 | 369 | 369 | 0 | 0 | 101 | 101 | 100.0% | 0 | 0 |
| FOOTPUSH | 97 | 97 | 97 | 0 | 0 | 94 | 94 | 100.0% | 0 | 0 |
| GETDOWN | 139 | 139 | 139 | 0 | 0 | 93 | 93 | 100.0% | 0 | 0 |
| GROOMING | 648 | 648 | 648 | 0 | 0 | 97 | 97 | 100.0% | 0 | 0 |
| HEADING | 109 | 109 | 109 | 0 | 0 | 98 | 98 | 100.0% | 0 | 0 |
| LAYDOWN | 217 | 217 | 217 | 0 | 0 | 94 | 94 | 100.0% | 0 | 0 |
| LYING | 118 | 118 | 118 | 0 | 0 | 99 | 99 | 100.0% | 0 | 0 |
| ROLL | 84 | 84 | 84 | 0 | 0 | 98.5 | 98.5 | 100.0% | 0 | 0 |
| SITDOWN | 184 | 184 | 184 | 0 | 0 | 94.5 | 94.5 | 100.0% | 0 | 0 |
| TAILING | 389 | 389 | 389 | 0 | 0 | 90 | 90 | 100.0% | 0 | 0 |
| WALKRUN | 323 | 323 | 323 | 0 | 0 | 91 | 91 | 100.0% | 0 | 0 |
| **합계** | 2700 | 2700 | 2700 | 0 | 0 | 95 | 95 | 100.0% | 0 | 0 |

## Training·Validation 겹침

| 기준 | 겹치는 수 |
|---|---|
| 클립 이름(날짜 포함) | 0 |
| 영상 ID(날짜 뺀 종-행동-번호) | 0 |

## 압축 파일

| 파일 | 크기(GB) | 상태 |
|---|---|---|
| Training/[라벨]ARCH.zip | 0.00 | 정상 |
| Training/[라벨]ARMSTRETCH.zip | 0.04 | 정상 |
| Training/[라벨]FOOTPUSH.zip | 0.01 | 정상 |
| Training/[라벨]GETDOWN.zip | 0.01 | 정상 |
| Training/[라벨]GROOMING.zip | 0.07 | 정상 |
| Training/[라벨]HEADING.zip | 0.01 | 정상 |
| Training/[라벨]LAYDOWN.zip | 0.02 | 정상 |
| Training/[라벨]LYING.zip | 0.01 | 정상 |
| Training/[라벨]ROLL.zip | 0.01 | 정상 |
| Training/[라벨]SITDOWN.zip | 0.02 | 정상 |
| Training/[라벨]TAILING.zip | 0.04 | 정상 |
| Training/[라벨]WALKRUN.zip | 0.04 | 정상 |
| Training/[원천]ARCH.zip | 0.17 | 정상 |
| Training/[원천]ARMSTRETCH.zip | 8.92 | 정상 |
| Training/[원천]FOOTPUSH.zip | 2.85 | 정상 |
| Training/[원천]GETDOWN.zip | 3.87 | 정상 |
| Training/[원천]GROOMING.zip | 4.98 | 정상 |
| Training/[원천]HEADING.zip | 3.00 | 정상 |
| Training/[원천]LAYDOWN.zip | 6.15 | 정상 |
| Training/[원천]LYING.zip | 3.48 | 정상 |
| Training/[원천]ROLL.zip | 2.74 | 정상 |
| Training/[원천]SITDOWN.zip | 5.05 | 정상 |
| Training/[원천]TAILING.zip | 11.53 | 정상 |
| Training/[원천]WALKRUN.zip | 8.36 | 정상 |
| Validation/[라벨]ARCH.zip | 0.00 | 정상 |
| Validation/[라벨]ARMSTRETCH.zip | 0.01 | 정상 |
| Validation/[라벨]FOOTPUSH.zip | 0.00 | 정상 |
| Validation/[라벨]GETDOWN.zip | 0.00 | 정상 |
| Validation/[라벨]GROOMING.zip | 0.01 | 정상 |
| Validation/[라벨]HEADING.zip | 0.00 | 정상 |
| Validation/[라벨]LAYDOWN.zip | 0.00 | 정상 |
| Validation/[라벨]LYING.zip | 0.00 | 정상 |
| Validation/[라벨]ROLL.zip | 0.00 | 정상 |
| Validation/[라벨]SITDOWN.zip | 0.00 | 정상 |
| Validation/[라벨]TAILING.zip | 0.01 | 정상 |
| Validation/[라벨]WALKRUN.zip | 0.00 | 정상 |
| Validation/[원천]ARCH.zip | 0.09 | 정상 |
| Validation/[원천]ARMSTRETCH.zip | 1.44 | 정상 |
| Validation/[원천]FOOTPUSH.zip | 0.34 | 정상 |
| Validation/[원천]GETDOWN.zip | 0.52 | 정상 |
| Validation/[원천]GROOMING.zip | 2.48 | 정상 |
| Validation/[원천]HEADING.zip | 0.40 | 정상 |
| Validation/[원천]LAYDOWN.zip | 0.76 | 정상 |
| Validation/[원천]LYING.zip | 0.46 | 정상 |
| Validation/[원천]ROLL.zip | 0.34 | 정상 |
| Validation/[원천]SITDOWN.zip | 0.66 | 정상 |
| Validation/[원천]TAILING.zip | 1.52 | 정상 |
| Validation/[원천]WALKRUN.zip | 1.09 | 정상 |
