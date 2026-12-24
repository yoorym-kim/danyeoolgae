#!/bin/bash
# plan0(재평가) -> plan1 -> 찾기 모델 4개 -> plan2 -> 비교표. 끊겨도 다시 실행하면 이어서 한다.
cd ~/work/danyeoolgae || exit 1
. night/env.sh
exec 9> night/run2.lock; flock -n 9 || { echo "이미 실행 중"; exit 1; }
PY=venv/bin/python; Q=night/code/worker/scripts/behavior_queue.py; UNTIL="2026-12-29 21:00"   # UTC. 한국 시각 12/30 06:00
say() { echo "$(date '+%F %T') $*"; }
plan() { say "시작 $1"; $PY $Q night/$1.json runs/night --until "$UNTIL" 9>&-; say "끝 $1 (코드 $?)"; }
det() { say "시작 찾기 모델"; bash night/det/det.sh "$UNTIL" 9>&-; say "끝 찾기 모델 (코드 $?)"; }
while pgrep -f "python night/code/worker/scripts/behavior_queue.py" > /dev/null; do sleep 5; done
plan plan1
det
plan plan2
det   # 앞에서 네모 확인(ok 파일)이 없어 건너뛰었거나 실패한 것이 있으면 여기서 다시 한다. 끝난 것은 건너뛴다
say "비교표"; $PY night/compare_all.py > night/logs/compare.log 2>&1 9>&-; say "비교표 끝 (코드 $?)"
say "모두 끝"
