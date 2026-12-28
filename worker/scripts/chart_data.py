"""발표 그림에 쓸 숫자를 저장된 로그와 결과에서 모은다. 새로 학습하거나 평가하지 않는다.

  python chart_data.py ~/work/danyeoolgae docs/chart-data.json     # 학습 서버에서. 결과에는 숫자만 있다
"""
import csv
import glob
import io
import json
import os
import re
import sys
import zipfile
from collections import Counter, defaultdict

ROOT, OUT = sys.argv[1], sys.argv[2]
at = lambda *p: os.path.join(ROOT, *p)
NONE = "없음"
FRAME = re.compile(r"([^/]+)/frame_(\d+)_timestamp_(\d+)\.jpg$", re.I)
CLASSES = {"강아지": ["걷기·뛰기", "눕기", "앉기", "돌기", "긁기", "기타"], "고양이": ["걷기·뛰기", "눕기", "앉기", "그루밍", "기타"]}
RUNS = [("강아지", "지금 설정", 13, "v1", "logs/train_v1.log", "dog-base-13"), ("강아지", "지금 설정", 17, "v1-s17", "augment/logs/v1-s17.log", "dog-base-17"),
        ("강아지", "증강", 13, "v1-cam-s13", "augment/logs/v1-cam-s13.log", "dog-aug-13"), ("강아지", "증강", 17, "v1-cam-s17", "augment/logs/v1-cam-s17.log", "dog-aug-17"),
        *[("강아지", name, seed, f"dog-{kind}-{seed}", f"runs/night/dog-{kind}-{seed}/queue.log", f"dog-{kind}-{seed}") for seed in (23, 29) for name, kind in (("지금 설정", "base"), ("증강", "aug"))],
        ("고양이", "지금 설정", 13, "cat-v1", "logs/train_cat_v1.log", "cat-base-13"), ("고양이", "지금 설정", 17, "cat-v1-s17", "logs/train_cat_v1_s17.log", "cat-base-17"),
        ("고양이", "증강", 13, "cat-v1-cam-s13", "augment/logs/cat-v1-cam-s13.log", "cat-aug-13"), ("고양이", "증강", 17, "cat-v1-cam-s17", "augment/logs/cat-v1-cam-s17.log", "cat-aug-17")]


def load(*p):
    with open(at(*p), encoding="utf-8") as f:
        return json.load(f)


def training():
    runs = []
    for species, setting, seed, run, log, _ in RUNS:
        by = {}
        with open(at(log), encoding="utf-8") as f:
            for line in f:
                if line.startswith('{"epoch"'):
                    r = json.loads(line)
                    by[r["epoch"]] = {"epoch": r["epoch"], "train_loss": round(r["train_loss"], 4), "val_macro_f1": round(r["val_window_macro_f1"], 4), "val_clip_macro_f1": round(r["val_clip_macro_f1"], 4)}
        rows = [by[k] for k in sorted(by)]
        runs.append({"species": species, "setting": setting, "seed": seed, "run": run, "service_model": run in ("v1", "cat-v1"), "best_epoch": max(rows, key=lambda r: r["val_macro_f1"])["epoch"],
                     "epochs": rows, "source": log})
    return {"title": "행동 분류: 에폭별 학습 손실과 val macro F1", "data": "학습 손실은 train, macro F1은 val(2초 구간)", "val_loss": NONE,
            "note": "val 손실은 학습할 때 기록하지 않아 없다. 증강은 학습 사진을 일부러 어렵게 바꾸므로 학습 손실을 지금 설정과 바로 비교할 수 없다", "runs": runs}


def one_eval(species, run, split, window, source, extra=None):
    names = CLASSES[species]
    return {"species": species, "run": run, "data": split, "source": source, "macro_f1": round(window["macro_f1"], 4), "windows": window["n"],
            "classes": [{"name": n, **{k: round(window["per_class"][n][k], 4) for k in ("precision", "recall", "f1")}, "count": window["per_class"][n]["support"]} for n in names],
            "confusion": {"labels": names, "rows_true_cols_predicted": window["confusion"]}, **(extra or {})}


def behaviors():
    out = []
    for species, run in (("강아지", "v1"), ("고양이", "cat-v1")):
        for split in ("val", "test"):
            source = f"runs/{run}/eval_{split}.json"
            out.append(one_eval(species, run, split, load(source)["window"], source, {"setting": "지금 설정", "seed": 13, "service_model": True}))
    for species, setting, seed, run, _, night in RUNS:
        if seed == 13 and setting == "지금 설정":
            continue
        source = f"runs/night/{night}/val_best_original.json"
        d = load(source)
        out.append(one_eval(species, run, "val", d["window"], source, {"setting": setting, "seed": seed, "service_model": False}))
    return {"title": "행동별 정밀도, 재현율, F1과 혼동행렬", "note": "모두 2초 구간 하나씩 잰 값(앞뒤 평균 전). test는 모델을 확정할 때 한 번 잰 저장값이고 다시 재지 않았다", "evaluations": out}


def counts():
    out = []
    for species, folder in (("강아지", "lists"), ("고양이", "cat/lists")):
        clips, windows, folders = defaultdict(set), Counter(), defaultdict(Counter)
        for split in ("train", "val", "test"):
            with open(at(folder, split + ".csv"), encoding="utf-8") as f:
                for r in csv.DictReader(f):
                    clips[split, r["class"]].add((r["folder"], r["clip"]))
                    windows[split, r["class"]] += 1
                    folders[r["class"]][r["folder"]] += split == "train"
        out.append({"species": species, "source": [f"{folder}/{s}.csv" for s in ("train", "val", "test")],
                    "classes": [{"name": c, "folders_train_windows": dict(folders[c]), **{f"{s}_{k}": v for s in ("train", "val", "test") for k, v in (("clips", len(clips[s, c])), ("windows", windows[s, c]))}} for c in CLASSES[species]]})
    return {"title": "행동별 라벨(클립) 수와 2초 구간 수", "data": "train, val, test 목록", "note": "라벨은 클립마다 행동 하나다. 2초가 안 되는 클립은 빠져 있다. 학습은 강아지가 클립마다 구간 1개, 고양이가 최대 3개를 쓴다", "species": out}


def spread(heights):
    n, bins = len(heights), Counter(min(int(h * 20 + 1e-9), 19) for h in heights)
    s = sorted(heights)
    return {"boxes": n, "p10": round(s[int(n * .1)], 4), "median": round(s[n // 2], 4), "p90": round(s[int(n * .9)], 4),
            "bins": [{"from": i * 5, "to": (i + 1) * 5, "count": bins[i], "percent": round(100 * bins[i] / n, 2)} for i in range(20)]}


def hub_heights(species, lists):
    from PIL import Image

    with open(at(lists, "val.csv"), encoding="utf-8") as f:
        wanted = defaultdict(set)
        for r in csv.DictReader(f):
            wanted[r["folder"]].add(r["clip"])
    base = at("raw/Validation/DOG") if species == "강아지" else at("cat/raw/Validation/CAT")
    heights, clips = [], 0
    for folder, names in wanted.items():
        with zipfile.ZipFile(os.path.join(base, f"[라벨]{folder}.zip")) as lab, zipfile.ZipFile(os.path.join(base, f"[원천]{folder}.zip")) as src:
            first = {}
            for n in src.namelist():
                m = FRAME.search(n)
                if m and m[1] in names:
                    first.setdefault(m[1], n)
            for clip in names:
                with src.open(first[clip]) as f:
                    H = Image.open(io.BytesIO(f.read(200000))).size[1]
                clips += 1
                for a in json.loads(lab.read(f"{folder}/{clip}.json").decode("utf-8-sig"))["annotations"]:
                    b = a.get("bounding_box")
                    if b and b.get("height"):
                        heights.append(min(b["height"] / H, 1.0))
    return {"name": f"AI Hub {species} val", "clips": clips, "unit": "라벨 프레임의 네모", "source": f"AI Hub Validation 라벨, {lists}/val.csv", **spread(heights)}


def royale(size):
    folder = {640: "cat/royale/o640", 960: "detsize/o960", 1280: "cat/royale/o1280"}[size]
    return [d for d in (json.load(open(f, encoding="utf-8")) for f in sorted(glob.glob(at(folder, "*.json")))) if d["gt"]]


def sizes():
    cats = royale(640)
    heights = [g[3] - g[1] for d in cats for f in d["frames"] for g in f[3].values()]
    return {"title": "아이가 화면에서 차지하는 높이 비율의 분포(5%p 간격)", "data": "val (Cat Royale은 확인용 val 영상)",
            "sets": [hub_heights("강아지", "lists"), hub_heights("고양이", "cat/lists"),
                     {"name": "고정 카메라(Cat Royale)", "clips": len(cats), "unit": "초당 5장 표본 프레임의 고양이 네모", "source": "cat/royale/o640 (라벨 네모만 씀)", **spread(heights)}]}


def iou(a, b):
    w, h = min(a[2], b[2]) - max(a[0], b[0]), min(a[3], b[3]) - max(a[1], b[1])
    return 0.0 if w <= 0 or h <= 0 else w * h / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - w * h)


def table(name, edges, hits, total, source, data):
    rows = [{"from": round(lo * 100), "to": round(hi * 100), "count": total[i], **{f"found_{z}": round(hits[z][i] / total[i], 4) for z in hits}} for i, (lo, hi) in enumerate(edges) if total[i]]
    n = sum(total.values())
    return {"name": name, "data": data, "source": source, "count": n, **{f"found_{z}": round(sum(hits[z].values()) / n, 4) for z in hits}, "bins": rows}


def found_by_size():
    Z = (640, 960, 1280)
    edges = [(0, .2), (.2, .3), (.3, .4), (.4, .5), (.5, .6), (.6, .8), (.8, 1)]
    which = lambda h, e: next(i for i, (lo, hi) in enumerate(e) if lo <= h < hi or i == len(e) - 1)
    hits, total = {z: Counter() for z in Z}, Counter()
    for f in sorted(glob.glob(at("detsize/dogout/*.json"))):
        with open(f, encoding="utf-8") as g:
            d = json.load(g)
        for i, (_, box) in enumerate(d["gt"]):
            if box:
                k = which(box[3] - box[1], edges)
                total[k] += 1
                for z in Z:
                    hits[z][k] += any(iou(b[2:], box) >= .5 for b in d["out"][str(z)]["boxes"][i])
    dog = table("AI Hub 강아지 val 300클립", edges, hits, total, "detsize/dogout, docs/detect-size.md", "val")
    edges = [(0, .08), (.08, .12), (.12, .18), (.18, .3), (.3, 1)]
    hits, totals = {z: Counter() for z in Z}, {}
    for z in Z:
        totals[z] = Counter()
        for d in royale(z):
            for f in d["frames"]:
                used, taken = set(), set()
                for v, k, t in sorted(((iou(b[2:], g), k, b[0]) for b in f[2] for k, g in f[3].items()), reverse=True):
                    if v >= .5 and k not in used and t not in taken:
                        used.add(k)
                        taken.add(t)
                for k, g in f[3].items():
                    b = which(g[3] - g[1], edges)
                    totals[z][b] += 1
                    hits[z][b] += k in used
    assert totals[640] == totals[960] == totals[1280]
    cat = table("고정 카메라 고양이(Cat Royale)", edges, hits, totals[640], "cat/royale/o640, detsize/o960, cat/royale/o1280, docs/cat-camera-check.md", "확인용 val 영상, 이미 잰 결과")
    return {"title": "높이 구간별 탐지율(지금 모델 yolo11s, IoU 0.5, 추적 포함)", "note": "두 데이터는 높이 구간이 다르다. 크기를 1280으로 키우면 고정 카메라 고양이는 더 찾지만 가까운 강아지는 놓친다", "sets": [dog, cat]}


def detectors():
    runs = []
    for name, scale, seed in (("det-base-13", .5, 13), ("det-base-17", .5, 17), ("det-far-13", .9, 13), ("det-far-17", .9, 17)):
        path = at("runs", name, "results.csv")
        one = {"run": name, "scale": scale, "seed": seed, "source": f"runs/{name}/results.csv", "finished": os.path.exists(at("runs", name, "eval.json"))}
        one["status"] = "시드 하나의 중간값" if one["finished"] else "미완료(GPU 시간 부족)"
        if os.path.exists(path):
            with open(path, encoding="utf-8") as f:
                rows = [{k.strip(): float(v) for k, v in r.items()} for r in csv.DictReader(f)]
            one["epochs"] = [{"epoch": int(r["epoch"]), "map50": round(r["metrics/mAP50(B)"], 4), "map50_95": round(r["metrics/mAP50-95(B)"], 4),
                              "train_loss": round(sum(r[f"train/{k}_loss"] for k in ("box", "cls", "dfl")), 4), "val_loss": round(sum(r[f"val/{k}_loss"] for k in ("box", "cls", "dfl")), 4)} for r in rows]
        else:
            one["epochs"] = NONE
        runs.append(one)
    with open(at("night/det/data.log"), encoding="utf-8") as f:
        log = f.read()
    parts = {}
    for use, n, alike, home in re.findall(r"Open Images (\w+): 사진 (\d+)/\d+장\(닮은 동물 (\d+)장, 집 안 (\d+)장\)", log):
        n, alike, home = int(n), int(alike), int(home)
        parts[use] = {"open_images_pets": n - alike - home, "open_images_look_alike": alike, "open_images_home_without_pets": home}
    for use in parts:
        names = os.listdir(at("night/det/det/images", use))
        parts[use].update({"ai_hub_dog": sum(x.startswith("hub_DOG") for x in names), "ai_hub_cat": sum(x.startswith("hub_CAT") for x in names), "total": sum(x.endswith(".jpg") for x in names)})
        assert parts[use]["total"] == sum(v for k, v in parts[use].items() if k != "total")
    return {"title": "찾기 모델: 에폭별 mAP50과 학습 데이터 구성", "data": "mAP50과 val 손실은 pick(에폭 고르기용, Open Images validation과 AI Hub val 절반)에서 잰 값. test는 쓰지 않음",
            "note": "손실은 네모, 분류, 분포 손실의 합이다. mAP50이 높아도 멀리 있는 아이를 잘 찾는다는 뜻은 아니다(docs/night-result.md)", "runs": runs,
            "photos": {**parts, "judge_far": len(os.listdir(at("night/det/det/images/judge-far"))), "source": "night/det/data.log와 사진 폴더의 파일 수"}}


def merged():
    names = {"dogs": "강아지 val 300클립", "far": "멀리 있는 것처럼 만든 사진(judge-far)", "home": "반려동물 없는 집 안 사진", "alike": "닮은 동물 사진", "hub": "AI Hub 비교용 사진", "open_images": "Open Images 비교용 사진"}
    results = {**load("night/merge/judge.json"), "dogs": load("night/merge/dogs.json")}
    return {"title": "두 크기(640, 1280)로 찾아 합치기", "data": "강아지는 AI Hub val, 나머지는 비교용 사진(judge). diff는 640과의 차이, range는 95% 구간", "decision": "기준 3(집 안 사진의 헛것이 장당 0.01 넘게 늘지 않음) 미달. 후보로 삼지 않음",
            "note": "base는 640만, new는 그 방법. dogs의 extra_per_image는 클립 하나당 값", "sets": [{"key": k, "name": n, "source": "night/merge/" + ("dogs.json" if k == "dogs" else "judge.json"), **{x: v for x, v in results[k].items() if x != "note"}} for k, n in names.items()]}



def raised():
    tuned, last = load("night/merge/tune.json"), load("night/merge/final.json")
    return {"title": "합치기에서 1280에서만 찾은 네모의 신뢰도 기준값 올리기", "decision": "통과" if last["passes"] else "기준 3(집 안 사진의 헛것이 장당 0.01 넘게 늘지 않음) 미달. 후보로 삼지 않음",
            "note": "base는 640만, new는 합치기. 고르는 사진과 마지막에 재는 사진이 다르다. test와 Cat Royale은 쓰지 않음",
            "choosing": {"data": "비교용 사진(judge)", "source": "night/merge/tune.json", "chosen": tuned["chosen"], "cuts": [{"cut": float(c), **v} for c, v in tuned["cuts"].items()]},
            "final": {"data": "Open Images train 집 안 사진, pick-far, AI Hub 강아지 val(pick)", "source": "night/merge/final.json", **last}}



def decisions():
    names = {"dog_aug": "강아지 증강", "dog_augcut": "강아지 증강 + 문턱값", "dog_smooth": "강아지 라벨 완화", "cat_aug": "고양이 증강", "cat_augcut": "고양이 증강 + 문턱값", "cat_smooth": "고양이 라벨 완화"}
    rows = []
    for x in load("night/compare/summary.json")["summary"]:
        if x["tag"] in names:
            views = {v: load(f"night/compare/{x['tag']}_{v}.json") for v in ("original", "small", "dark", "covered")}
            rows.append({"name": names[x["tag"]], "seeds": x["n"], "source": f"night/compare/{x['tag']}_*.json", "criterion_1": x["crit1"], "criterion_2": x["crit2"], "candidate": x["tag"] == "dog_aug",
                         "views_f1_mean": {"base": round(x["view_f1_base"], 4), "new": round(x["view_f1_new"], 4)},
                         "views": {v: {k: {"base": round(d["base"][k], 4), "new": round(d["new"][k], 4), "diff": round(d["diff"][k]["value"], 4), "range": [round(d["diff"][k]["low"], 4), round(d["diff"][k]["high"], 4)]} for k in ("precision", "recall", "f1")} for v, d in views.items()},
                         "by_seed_original": {w: [{k: round(s[k], 4) for k in ("precision", "recall")} for s in views["original"][w]["seeds"]] for w in ("base", "new")}})
    return {"title": "행동 분류 시험의 판정(눕기+앉기, 앞뒤 평균)", "data": "val. small, dark, covered는 val을 작게, 어둡게, 가리게 바꾼 것", "note": "기준 1: 원본 정밀도와 재현율이 0.01 넘게 떨어지지 않음. 기준 2: 변형 세 가지의 F1 평균이 0.03 이상 오름. range가 0을 포함하면 좋아졌다거나 나빠졌다고 할 수 없다. 서비스 모델은 바꾸지 않았다", "tests": rows}


result = {"made_from": "저장된 로그와 결과. 새로 학습하거나 평가하지 않음", "a_training": training(), "b_behaviors": behaviors(), "c_counts": counts(), "d_box_height": sizes(), "e_found_by_height": found_by_size(), "f_detector": detectors(), "g_two_sizes_merged": merged(), "h_merged_higher_confidence": raised(), "i_behavior_decisions": decisions()}
text = json.dumps(result, ensure_ascii=False, indent=1)
text = re.sub(r"\[\s+(-?[\d.]+(?:,\s+-?[\d.]+)*)\s+\]", lambda m: "[" + re.sub(r"\s+", " ", m[1]) + "]", text)  # 혼동행렬 한 줄에 한 행
text = re.sub(r"\{\s+(\"(?:epoch|from|name)\": [^{}\[\]]*?)\s+\}", lambda m: "{" + re.sub(r"\s*\n\s*", " ", m[1]) + "}", text)
assert json.loads(text) == result
with open(OUT, "w", encoding="utf-8", newline="\n") as f:
    f.write(text + "\n")
print(len(text))
