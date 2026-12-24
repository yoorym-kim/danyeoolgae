"""사람 없이 학습과 val 평가를 차례로 돌린다 (V003, 이슈 #68).

  python behavior_queue.py 계획.json runs/ --until "2026-12-25 12:00"

계획.json: [{"name": "dog-smooth-13", "strips": "strips", "args": ["--species", "DOG", "--seed", "13"], "needs": "파일(선택)"}]
  evaluate에 가중치 경로를 적으면 학습하지 않고 그 가중치를 평가만 한다.

- 한 번에 하나만 돌린다. 끝난 것(done.json)은 건너뛰고, 하던 것은 마지막 에폭부터 잇는다. 다시 실행해도 안전하다.
- 실패하면 10분 뒤 다시 하고(다른 사용자가 GPU 메모리를 쓰는 경우), 세 번 실패하면 다음으로 넘어간다.
- 끝날 때마다 원본 val과 변형 val 세 가지를 재고 확률을 저장한다. test는 쓰지 않는다.
- 진행 상황은 runs/queue.json. --until을 지나면 새로 시작하지 않고, 하던 것은 끝까지 한다.
"""
import argparse
import glob
import json
import os
import shutil
import subprocess
import sys
import time

TRAIN = os.path.join(os.path.dirname(os.path.abspath(__file__)), "behavior_train.py")
VIEWS = (None, "small", "dark", "covered")
TRIES, WAIT_SEC, MIN_FREE_GB = 3, 600, 20


def command(*args):
    return [sys.executable, TRAIN, *map(str, args)]


def steps(job, out):
    """아직 남은 명령을 하나씩 준다. 앞 명령의 결과를 보고 다음을 정하므로 제너레이터로 둔다."""
    weights = job.get("evaluate")
    if weights is None:
        if not os.path.exists(os.path.join(out, "trained")):
            saved = sorted(glob.glob(os.path.join(out, "epoch_*.pt")))
            yield command("train", job["strips"], out, "--keep-last", *job.get("args", []), *(["--resume", saved[-1]] if saved else []))
            open(os.path.join(out, "trained"), "w").close()
        found = [os.path.join(out, f) for f in ("best.pt", "best_ema.pt") if os.path.exists(os.path.join(out, f))]
    else:
        found = [weights]
    for path in found:
        for view in VIEWS:
            name = f"{os.path.splitext(os.path.basename(path))[0] if weights is None else 'best'}_{view or 'original'}"
            result = os.path.join(out, f"val_{name}.json")
            if not os.path.exists(result):  # 결과 파일은 확률을 저장한 뒤에 쓰인다
                yield command("eval", job["strips"], path, "--split", "val", "--out", result,
                              "--probs", os.path.join(out, f"val_{name}.npz"), *(["--view", view] if view else []))


def run_job(job, root, run=subprocess.run, sleep=time.sleep):
    out = os.path.join(root, job["name"])
    if os.path.exists(os.path.join(out, "done.json")):
        return "끝남"
    if job.get("needs") and not os.path.exists(job["needs"]):
        return "건너뜀: 필요한 파일이 없음"
    os.makedirs(out, exist_ok=True)
    start = time.time()
    for attempt in range(1, TRIES + 1):
        with open(os.path.join(out, "queue.log"), "a", encoding="utf-8") as log:
            code = 0
            for cmd in steps(job, out):
                log.write(f"\n$ {' '.join(cmd)}\n")
                log.flush()
                code = run(cmd, stdout=log, stderr=subprocess.STDOUT).returncode
                if code:
                    break
        if not code:
            with open(os.path.join(out, "done.json"), "w", encoding="utf-8") as f:
                json.dump({"minutes": round((time.time() - start) / 60), "tries": attempt}, f)
            return "끝남"
        if attempt < TRIES:
            sleep(WAIT_SEC)
    return f"실패: 종료 코드 {code}, {out}/queue.log 확인"


def main(argv=None):
    p = argparse.ArgumentParser(description="학습 예약 실행")
    p.add_argument("plan")
    p.add_argument("root")
    p.add_argument("--until", help='이 시각("2026-12-25 12:00", 서버 시각)이 지나면 새로 시작하지 않는다')
    a = p.parse_args(argv)
    with open(a.plan, encoding="utf-8") as f:
        jobs = json.load(f)
    if len({j["name"] for j in jobs}) != len(jobs):
        raise SystemExit("이름이 같은 작업이 있습니다.")
    until = time.mktime(time.strptime(a.until, "%Y-%m-%d %H:%M")) if a.until else None
    os.makedirs(a.root, exist_ok=True)
    status = {}

    def write(name, text):
        status[name] = text
        print(time.strftime("%m-%d %H:%M"), name, text, flush=True)
        with open(os.path.join(a.root, "queue.json"), "w", encoding="utf-8") as f:
            json.dump(status, f, ensure_ascii=False, indent=1)

    for job in jobs:
        if until and time.time() > until:
            write(job["name"], "안 함: 정한 시각이 지남")
        elif shutil.disk_usage(a.root).free < MIN_FREE_GB * 1e9:
            write(job["name"], f"안 함: 남은 디스크가 {MIN_FREE_GB}GB보다 적음")
        else:
            write(job["name"], "하는 중")
            write(job["name"], run_job(job, a.root))
    return status


if __name__ == "__main__":
    main()
