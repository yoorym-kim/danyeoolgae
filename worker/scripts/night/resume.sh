#!/bin/bash
# 서버가 꺼졌다 켜진 뒤 밤 학습과 분석 워커를 이어서 켠다. 이미 돌고 있거나 모두 끝났으면 아무것도 하지 않는다. 여러 번 실행해도 된다.
R=~/work/danyeoolgae; mountpoint -q ~/work && cd $R 2>/dev/null || { echo "NIGHT notready: work 디스크"; exit 0; }
exec 8> night/resume.lock; flock -n 8 || { echo "NIGHT busy: 다른 resume.sh가 실행 중"; exit 0; }
. night/env.sh
# 아래 값은 시험할 때만 바꾼다
: ${RUN:=night/run_night2.sh} ${LOCK:=night/run2.lock} ${LOG:=night/night.log} ${ROOT:=runs/night} ${DETS:=runs/det-base-13 runs/det-far-13 runs/det-base-17 runs/det-far-17} ${ORPHAN:=(behavior_queue|behavior_train|detector_train|det)\.(py|sh) .*(night|det)}
echo "BOOT $(stat -c %Y /proc/1)"
if ! timeout 60 nvidia-smi > /dev/null 2>&1 || ! timeout 100 venv/bin/python -c "import torch; torch.zeros(1).cuda()" > /dev/null 2>&1; then echo "NIGHT notready: GPU"; exit 0; fi
if tail -n 1 $LOG | grep -q "모두 끝"; then echo "NIGHT finished"
elif ! flock -n $LOCK true; then echo "NIGHT running"
elif ps -eo args | grep -E "$ORPHAN" | grep -vE "grep|bash -c" | grep -q .; then echo "NIGHT leftover: 묶음 스크립트는 꺼졌지만 학습 프로세스가 남아 있음"
elif service/venv/bin/python night/repair.py $ROOT $DETS 2>&1; then
  echo "$(date '+%F %T') resume.sh가 다시 시작함" >> $LOG
  nohup setsid bash $RUN >> $LOG 2>&1 < /dev/null 8>&- &
  sleep 5; flock -n $LOCK true && echo "NIGHT failed: 켜지지 않음" || echo "NIGHT resumed"
else echo "NIGHT failed: 점검 스크립트 오류"; fi
if [ -z "$NOWORKER" ]; then
  if ps -eo args | grep "[a]pp\.main" | grep -qv "bash -c"; then echo "WORKER running"
  else bash service/run-worker.sh 8>&- 2>&1 | tail -n 1 && ps -eo args | grep "[a]pp\.main" | grep -qv "bash -c" && echo "WORKER resumed" || echo "WORKER failed"; fi
fi
for f in $ROOT/*/done.json; do [ -e $f ] && echo "DONE $(basename $(dirname $f)) $(tr -d '{}"' < $f)"; done
for d in $DETS; do [ -e $d/eval.json ] && echo "DONE $(basename $d)"; done
grep -E "실패|안 함" $LOG | sort -u | sed 's/^/FAIL /' | cut -c1-250
echo "ERRS $(cat $ROOT/*/queue.log $(for d in $DETS; do echo $d/train.log $d/eval.log; done) 2>/dev/null | grep -cE '^Traceback')"
echo "NOW $(grep -E "하는 중|시도" $LOG | tail -n 1)"; for d in $DETS; do [ -e $d/results.csv ] && [ ! -e $d/eval.json ] && echo "DETEPOCH $(basename $d) $(tail -n 1 $d/results.csv | cut -d, -f1,2)"; done
echo "OK"
