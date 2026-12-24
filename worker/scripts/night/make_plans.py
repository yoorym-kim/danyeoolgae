"""plan1.json, plan2.json을 만든다. python make_plans.py [--dog A,B] [--cat C]  (라벨 확인에서 나온 뺄 폴더)"""
import argparse, json, os
p = argparse.ArgumentParser(); p.add_argument("--dog", default=""); p.add_argument("--cat", default=""); a = p.parse_args()
AUG, SM = ["--augment", "camera"], ["--label-smoothing", "0.1"]
def job(sp, kind, seed, extra):
    dog = sp == "dog"
    return {"name": f"{sp}-{kind}-{seed}", "strips": "strips" if dog else "cat/strips",
            "args": ["--species", sp.upper(), "--seed", str(seed), "--ema", "0.999", "--workers", "12", "--log-every", "200" if dog else "100", *extra]}
plan1 = [job(sp, "smooth", s, SM) for sp in ("dog", "cat") for s in (13, 17)]
plan2 = [job(sp, "exclude", s, ["--exclude-folders", f]) for sp, f in (("dog", a.dog), ("cat", a.cat)) if f for s in (13, 17)]
for seed in (23, 29):
    plan2 += [job(sp, k, seed, x) for sp in ("dog", "cat") for k, x in (("base", []), ("aug", AUG))]
    if seed == 23:
        plan2 += [job("cat", "tail", s, ["--separate", "TAILING"]) for s in (13, 17)]
plan2 += [job(sp, "augsmooth", s, AUG + SM) for sp in ("dog", "cat") for s in (13, 17)]
for n, x in (("plan1", plan1), ("plan2", plan2)):
    f = f"night/{n}.json"; json.dump(x, open(f + ".tmp", "w"), indent=1); os.replace(f + ".tmp", f); print(n, len(x), [j["name"] for j in x])
