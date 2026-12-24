#!/bin/bash
# 찾기 모델 네 개를 차례로 학습하고 judge로 비교한다. 네모를 확인했다는 ok 파일이 있어야 시작한다.
cd ~/work/danyeoolgae/night/det || exit 1
. ./env.sh
PY=$W/service/venv/bin/python; T=code/detector_train.py; U=$(date -d "$1" +%s)
say() { echo "$(date '+%F %T') $*"; }
[ -e ok ] || { say "건너뜀: 네모 확인(ok)이 없음"; exit 2; }
one() { # 이름, 확대·축소 폭, 시드
  local o=$W/runs/$1 k; mkdir -p $o
  [ -e $o/eval.json ] && { say "$1 이미 끝남"; return; }
  [ $(date +%s) -gt $U ] && { say "$1 안 함: 정한 시각이 지남"; return; }
  for k in 1 2 3; do
    say "$1 시도 $k"
    $PY $T train det $o --scale $2 --seed $3 >> $o/train.log 2>&1 && $PY $T eval det $o/weights/best.pt --out $o/eval.json > $o/eval.log 2>&1 && { say "$1 끝남"; return; }
    say "$1 실패: $(tail -n 1 $o/train.log | tail -c 200)"; [ $k -lt 3 ] && sleep 600
  done
}
one det-base-13 0.5 13; one det-far-13 0.9 13; one det-base-17 0.5 17; one det-far-17 0.9 17
