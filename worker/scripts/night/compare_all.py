"""runs/night의 확률로 비교표를 모두 만든다. 결과: night/compare/*.json, night/compare/tables.md. 다시 실행해도 된다."""
import json, os, subprocess, sys, traceback
ROOT, OUT = sys.argv[1] if len(sys.argv) > 1 else "runs/night", sys.argv[2] if len(sys.argv) > 2 else "night/compare"
CMP = "night/code/worker/scripts/behavior_compare.py"
VIEWS = ("original", "small", "dark", "covered")
os.makedirs(OUT, exist_ok=True)
md, summary = [], []
def f(run, view, w="best"): return f"{ROOT}/{run}/val_{w}_{view}.npz"
def ready(run, w="best"): return all(os.path.exists(f(run, v, w)) and os.path.exists(f(run, v, w)[:-3] + "json") for v in VIEWS)
def compare(tag, base, new, extra=()):
    r = subprocess.run([sys.executable, CMP, "--base", *base, "--new", *new, "--out", f"{OUT}/{tag}.json", *extra], capture_output=True, text=True)
    if r.returncode: md.append(f"### {tag}\n\n실패: {(r.stderr or r.stdout)[-500:]}\n"); return None
    md.append(f"### {tag}\n\n{r.stdout}"); return json.load(open(f"{OUT}/{tag}.json", encoding="utf-8"))
def group(tag, pairs, extra=(), extra_of=None):
    """pairs: (기준 파일 틀, 새 파일 틀) 목록. 변형마다 비교하고 바꾸는 기준 1, 2의 값을 모은다."""
    res = {}
    for v in VIEWS:
        res[v] = compare(f"{tag}_{v}", [b(v) for b, _ in pairs], [n(v) for _, n in pairs], extra)
    if all(res.values()):
        o = res["original"]["diff"]; f1 = sum(res[v]["diff"]["f1"]["value"] for v in VIEWS[1:]) / 3
        summary.append({"tag": tag, "n": len(pairs), "dP": o["precision"], "dR": o["recall"], "dF1": o["f1"], "view_f1_base": sum(res[v]["base"]["f1"] for v in VIEWS[1:]) / 3,
                        "view_f1_new": sum(res[v]["new"]["f1"] for v in VIEWS[1:]) / 3, "crit1": res["original"]["keeps_original"], "crit2": f1 >= 0.03})
    return res
def runs(sp, kind, seeds):
    s = [x for x in seeds if ready(f"{sp}-base-{x}") and ready(f"{sp}-{kind}-{x}")]
    md.append(f"## {sp} base / {kind}: 시드 {s} (원래 계획 {list(seeds)})\n")
    return [(lambda v, x=x: f(f"{sp}-base-{x}", v), lambda v, x=x: f(f"{sp}-{kind}-{x}", v)) for x in s]
def step(fn):
    try: fn()
    except Exception: md.append("실패:\n```\n" + traceback.format_exc() + "```\n")
def species(sp):
    def aug():
        p = runs(sp, "aug", (13, 17, 23, 29))
        if not p: return
        r = group(f"{sp}_aug", p)
        cut = r["original"]["new"]["same_recall"]["cut"]
        md.append(f"## {sp} aug 문턱값 {cut:.6f}\n")
        group(f"{sp}_augcut", p, ["--new-cut", repr(cut)])
    step(aug)
    for kind in ("smooth", "exclude", "augsmooth"):
        def one(kind=kind):
            p = runs(sp, kind, (13, 17))
            if not p: return
            group(f"{sp}_{kind}", p)
            if kind == "exclude":
                ex = json.load(open(f"{ROOT}/{sp}-exclude-13/config.json" if os.path.exists(f"{ROOT}/{sp}-exclude-13/config.json") else f"{ROOT}/{sp}-exclude-17/config.json", encoding="utf-8"))["exclude_folders"]
                md.append(f"## {sp} exclude, 채점에서도 {ex} 뺌\n")
                group(f"{sp}_exclude_scoredout", p, ["--exclude-folders", ex])
        step(one)
for sp in ("dog", "cat"): species(sp)
for name in sorted(os.listdir(ROOT)):
    if os.path.isdir(f"{ROOT}/{name}") and ready(name) and ready(name, "best_ema"):
        step(lambda: group(f"ema_{name}", [(lambda v: f(name, v), lambda v: f(name, v, "best_ema"))]))
tail = []
for s in (13, 17):
    for w in ("best", "best_ema"):
        path = f"{ROOT}/cat-tail-{s}/val_{w}_original.json"
        if not os.path.exists(path): continue
        d = json.load(open(path, encoding="utf-8"))["window"]; c = list(d["per_class"]); i = c.index("TAILING")
        tail.append({"seed": s, "weights": w, **d["per_class"]["TAILING"], "true_went_to": dict(zip(c, d["confusion"][i])), "predicted_came_from": {c[j]: row[i] for j, row in enumerate(d["confusion"])}})
json.dump({"summary": summary, "tail": tail}, open(f"{OUT}/summary.json", "w", encoding="utf-8"), ensure_ascii=False, indent=1)
open(f"{OUT}/tables.md", "w", encoding="utf-8").write("\n".join(md))
fmt = lambda d: f"{d['value']:+.3f} ({d['low']:+.3f}~{d['high']:+.3f})"
for x in summary: print(x["tag"], x["n"], "dP", fmt(x["dP"]), "dR", fmt(x["dR"]), "dF1", fmt(x["dF1"]), f"변형F1 {x['view_f1_base']:.3f}->{x['view_f1_new']:.3f}", "기준1", x["crit1"], "기준2", x["crit2"])
print(json.dumps(tail, ensure_ascii=False))
