# 고양이 행동 분류 준비 (V003, 이슈 #26)

강아지에 쓴 스크립트에 `--species CAT`을 붙여 같은 순서로 진행한다. 종을 적지 않으면 예전처럼 강아지로 동작한다. 서비스(API·워커·화면)는 아직 강아지만 받는다.

## 순서

학습 서버에서는 `~/work/danyeoolgae` 아래만 쓰고, 고양이 결과는 강아지와 섞이지 않게 폴더를 따로 둔다(`cat/raw`, `cat/lists`, `cat/strips`, `runs/cat-v1`).

1. 데이터가 있는 곳에서 집계와 점검
   ```
   python worker/scripts/label_stats.py <데이터 폴더> --out docs/label-stats-cat.md
   python worker/scripts/data_check.py <데이터 폴더> --species CAT --crc --out docs/data-check-cat.md
   ```
2. 확인할 것(아래 표를 보고 정한 뒤 다음으로 간다)
3. 목록, 입력, 학습
   ```
   python code/worker/scripts/build_dataset.py cat/raw --species CAT --train-windows <N> --out-dir cat/lists --report cat/dataset.md
   python code/worker/scripts/behavior_prep.py cat/raw cat/lists cat/strips --species CAT --workers 12
   python code/worker/scripts/behavior_train.py train cat/strips runs/cat-v1 --species CAT --workers 12
   python code/worker/scripts/behavior_train.py eval cat/strips runs/cat-v1/best.pt --split val --out runs/cat-v1/eval_val.json
   ```
   test 평가는 설정을 모두 정한 뒤 한 번만 한다.

## 학습 전에 정할 것

| 확인 | 왜 | 정하는 것 |
|---|---|---|
| 라벨 집계의 "종 × 폴더 × 행동" 표 | 폴더 이름만으로는 `LYING`, `LAYDOWN`, `GETDOWN`의 차이를 확정할 수 없다 | `behavior_classes.py`의 묶음 |
| 점검 결과의 Training "있는 비율" | 강아지 Training에는 프레임이 13.5%만 있었다. 고양이는 원천이 약 60GB로 더 커서 다를 수 있다 | `--train-windows`. 프레임이 온전하면 클립당 여러 구간을 쓰고, 강아지와 같으면 1 |
| 표본 이미지 | 강아지는 라벨 행동이 2초 안에 보인 표본이 130개 중 47개였다 | 분류를 유지할지 |

## 분류 초안

| 분류 | 폴더 |
|---|---|
| 걷기·뛰기 | WALKRUN |
| 눕기 | LYING, LAYDOWN, GETDOWN |
| 앉기 | SITDOWN |
| 그루밍 | GROOMING |
| 기타 | ARCH, ARMSTRETCH, FOOTPUSH, HEADING, ROLL, TAILING |

- 강아지의 돌기·긁기에 해당하는 폴더가 고양이에는 없다. 대신 따로 큰 묶음으로 있는 그루밍을 분류로 둔다.
- 등을 세우는 동작으로 보이는 `ARCH`는 원천이 약 0.2GB뿐이라 따로 두지 않았다. 건수를 본 뒤 다시 정한다.
- 분류는 자세와 동작만 뜻하고 감정을 뜻하지 않는다.
