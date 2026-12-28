"""꺼진 뒤 다시 시작하기 전에 저장 파일을 점검한다. 지우지 않고 이름만 바꾼다(.broken-시각).
python repair.py <행동 분류 결과 폴더> <찾기 모델 폴더들...>   학습이 돌고 있지 않을 때만 부른다."""
import glob, json, os, sys, time
import numpy as np, torch
TAG = time.strftime(".broken-%m%d%H%M%S")
def say(*a): print("점검:", *a, flush=True)
def aside(p, why):
    if os.path.exists(p): os.rename(p, p + TAG); say(p, "->", os.path.basename(p) + TAG, why)
def load(p):
    try: return torch.load(p, map_location="cpu", weights_only=False)
    except Exception as e: say("열리지 않음", p, type(e).__name__); return None
def save(obj, p): torch.save(obj, p + ".tmp"); os.replace(p + ".tmp", p)
def good_json(p):
    try: json.load(open(p, encoding="utf-8")); return True
    except Exception: return False
def scratch(d, why):
    say(d, "처음부터 다시:", why)
    for p in glob.glob(d + "/epoch_*.pt") + [d + "/best.pt", d + "/best_ema.pt", d + "/trained"] + glob.glob(d + "/val_*.json"): aside(p, why)
def behavior(d):
    if os.path.exists(d + "/done.json"): return
    ck = None
    for p in sorted(glob.glob(d + "/epoch_*.pt"), reverse=True):
        ck = load(p)
        if ck is not None: break
        aside(p, "깨짐")
    if ck is None:
        if os.path.exists(d + "/trained") or os.path.exists(d + "/best.pt"): scratch(d, "열리는 에폭 파일이 없음")
        return
    s, now = ck["state"], ck["state"]["epoch"]
    say(d, f"{now}에폭까지 저장됨")
    for name, key, weights in (("best.pt", "best_epoch", ck["model"]), ("best_ema.pt", "best_ema_epoch", (ck.get("ema") or {}).get("state"))):
        if weights is None or not s.get(key): continue
        p = f"{d}/{name}"; b = load(p) if os.path.exists(p) else None
        if b is not None and (b["state"]["best_epoch"] == s[key] or b["state"]["best_epoch"] > now): continue
        if s[key] == now:   # 에폭 파일은 저장됐는데 best를 쓰기 전이나 쓰는 중에 꺼진 경우: 같은 가중치로 다시 만든다
            aside(p, "예전 것이거나 깨짐"); save({"model": weights, "state": s | {"best_epoch": now}, "config": ck["config"]}, p); say(p, "에폭 파일로 다시 만듦")
        else: return scratch(d, f"{name}을 되살릴 수 없음")
    for p in glob.glob(d + "/val_*.json"):
        ok = good_json(p)
        if ok:
            try: z = np.load(p[:-5] + ".npz"); [z[k] for k in z.files]
            except Exception: ok = False
        if not ok: aside(p, "평가 결과가 깨짐")
def detector(d):
    if os.path.exists(d + "/eval.json"):
        if good_json(d + "/eval.json"): return
        aside(d + "/eval.json", "깨짐")
    last, best, done = d + "/weights/last.pt", d + "/weights/best.pt", d + "/done"
    if not os.path.isdir(d + "/weights"): return
    L, B = (load(p) if os.path.exists(p) else None for p in (last, best))
    def restart(why): say(d, "처음부터 다시:", why); aside(done, why); aside(d + "/weights", why)
    if os.path.exists(done): return None if B is not None else restart("best.pt가 깨짐")
    if L is None:
        if B is None: return restart("last.pt와 best.pt가 모두 없거나 깨짐") if glob.glob(d + "/weights/*.pt") else None
        aside(last, "깨짐"); save(B, last); L = B; say(last, "best.pt로 되살림", B.get("epoch"))   # best.pt도 이어서 할 수 있는 저장 파일이다
    e = L.get("epoch", -1)
    if e < 0: return None if B is not None else restart("best.pt가 깨짐")
    newest_is_best = L["train_metrics"].get("fitness") is not None and L["train_metrics"]["fitness"] == L["best_fitness"]
    if B is None or (newest_is_best and B.get("epoch", -1) != e):
        if not newest_is_best: return restart("best.pt를 되살릴 수 없음")
        aside(best, "예전 것이거나 깨짐"); save(L, best); say(best, "last.pt로 다시 만듦")
    say(d, f"{e + 1}에폭까지 저장됨")
    if e + 1 >= L["train_args"]["epochs"]: open(done, "w").close(); say(d, "학습은 끝나 있어 평가만 남음")
for d in sorted(glob.glob(sys.argv[1] + "/*/")): behavior(d.rstrip("/"))
for d in sys.argv[2:]:
    if os.path.isdir(d): detector(d.rstrip("/"))
