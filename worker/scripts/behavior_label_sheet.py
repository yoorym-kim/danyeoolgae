"""'기타' 라벨 구간에 실제로 눕거나 앉은 자세가 얼마나 있는지 사람이 확인한다 (V003, 이슈 #68).

  만들기: python behavior_label_sheet.py make <띠 폴더> <새 폴더> --species DOG --probs a13.npz b13.npz
  집계:   python behavior_label_sheet.py score <새 폴더> <answers.csv> [--out 결과.json]

- make는 val에서 구간을 뽑아 sheet.html(보는 사람용)과 key.csv(정답지)를 만든다. 답에 영향을 주지 않게 화면에는 라벨도 예측도 보이지 않는다.
  1) 기타 폴더마다 무작위 10개: 폴더별로 실제 자세의 비율을 본다
  2) 기타인데 모든 모델이 눕기+앉기라고 답한 30개: 틀렸다고 센 것 가운데 실제로 맞은 비율을 본다
  3) 눕기·앉기 폴더에서 10개씩: 보는 사람이 자세를 알아볼 수 있는지 확인한다
- sheet.html은 파일 하나로 열린다. 1~4 키로 답하고 끝나면 answers.csv를 내려받는다. 답은 브라우저에도 남아 닫았다 열어도 이어진다.
- 데이터 이미지가 들어 있으므로 결과 폴더는 레포, 드라이브, 외부에 올리지 않는다.
"""
import argparse
import base64
import csv
import io
import json
import math
import os
import random
from collections import defaultdict

import numpy as np
from PIL import Image

from behavior_classes import FOLDERS, add_species

SEED = 13
PER_FOLDER, WRONG, CONTROL = 10, 30, 10
ANSWERS = {"1": "누움", "2": "앉음", "3": "서거나 움직임", "4": "모르겠음"}
RESTING, RESTING_CLASSES = ("누움", "앉음"), ("눕기", "앉기")
# 학습에서 뺄 폴더를 정하는 규칙. 결과를 보기 전에 정했다
MIN_CLEAR, MIN_SHARE, MAX_FOLDERS = 5, 0.3, 3

PAGE = """<!doctype html><html lang="ko"><meta charset="utf-8"><title>자세 확인</title>
<style>body{font:18px sans-serif;margin:24px auto;max-width:1320px;text-align:center}img{width:100%;border-radius:8px}
button{font-size:20px;padding:14px 22px;margin:8px;cursor:pointer}.on{background:#333;color:#fff}p{color:#555}</style>
<h1>아이가 어떤 자세인가요?</h1><p>왼쪽에서 오른쪽으로 2초 동안의 8장이에요. 대부분의 장면에서 보이는 자세를 고르세요. 엎드림도 누움이에요. 키보드 1~4, 뒤로는 ←</p>
<h2 id="n"></h2><img id="im"><div id="b"></div><button id="save">answers.csv 내려받기</button>
<script>const D=__DATA__,A=__ANSWERS__,K='posture-__ID__';let a=JSON.parse(localStorage[K]||'{}'),i=0;
const next=()=>{const k=D.findIndex(d=>!a[d.id]);return k<0?D.length-1:k};i=next();
const show=()=>{const left=D.filter(d=>!a[d.id]).length;n.textContent=(i+1)+' / '+D.length+(left?' (남은 것 '+left+')':' 모두 끝났어요. 내려받으세요');im.src=D[i].src;b.innerHTML='';
for(const k in A){const e=document.createElement('button');e.textContent=k+'. '+A[k];e.className=a[D[i].id]===A[k]?'on':'';e.onclick=()=>pick(k);b.append(e)}};
const pick=k=>{a[D[i].id]=A[k];localStorage[K]=JSON.stringify(a);if(i<D.length-1)i++;show()};
onkeydown=e=>{if(A[e.key])pick(e.key);if(e.key==='ArrowLeft'&&i)i--,show();if(e.key==='ArrowRight'&&i<D.length-1)i++,show()};
save.onclick=()=>{const l=document.createElement('a');l.href=URL.createObjectURL(new Blob(['\\ufeffid,answer\\n'+D.filter(d=>a[d.id]).map(d=>d.id+','+a[d.id]).join('\\n')],{type:'text/csv'}));l.download='answers.csv';l.click()};show()</script></html>"""


def choose(rows, wrong, species, rng):
    """(이유, 구간) 목록. 한 클립에서 한 구간만 뽑고 같은 구간을 두 번 넣지 않는다."""
    folders, picked, used = FOLDERS[species], [], set()

    def take(pool, n, why):
        pool = pool[:]
        rng.shuffle(pool)
        for r in pool:
            if n == 0:
                break
            if (r["folder"], r["clip"]) not in used:
                used.add((r["folder"], r["clip"]))
                picked.append((why, r))
                n -= 1

    by_folder = defaultdict(list)
    for r in rows:
        by_folder[r["folder"]].append(r)
    for f in sorted(by_folder):
        if folders[f] == "기타":
            take(by_folder[f], PER_FOLDER, "random")
    take([r for r in rows if r["path"] in wrong], WRONG, "wrong")
    for c in RESTING_CLASSES:
        take([r for r in rows if folders[r["folder"]] == c], CONTROL, "control")
    rng.shuffle(picked)
    return picked


def called_rest(path):
    """그 모델이 눕기+앉기라고 답했지만 라벨은 기타인 구간(구간 하나 기준)."""
    d = np.load(path)
    rest = np.isin(d["classes"], RESTING_CLASSES)
    other = d["classes"][d["labels"]] == "기타"
    return set(d["path"][rest[d["probs"].argmax(1)] & other].tolist())


def make(a):
    with open(os.path.join(a.strips, "index.csv"), encoding="utf-8") as f:
        rows = [r for r in csv.DictReader(f) if r["split"] == "val"]
    wrong = set.intersection(*(called_rest(p) for p in a.probs))
    picked = choose(rows, wrong, a.species, random.Random(SEED))
    os.makedirs(a.out)
    items = []
    with open(os.path.join(a.out, "key.csv"), "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f)
        w.writerow(["id", "why", "folder", "class", "called_rest", "path"])
        for n, (why, r) in enumerate(picked, 1):
            im = Image.open(os.path.join(a.strips, r["path"])).convert("RGB").resize((1280, 160))
            buf = io.BytesIO()
            im.save(buf, "JPEG", quality=80)
            items.append({"id": n, "src": "data:image/jpeg;base64," + base64.b64encode(buf.getvalue()).decode()})
            w.writerow([n, why, r["folder"], r["class"], int(r["path"] in wrong), r["path"]])
    page = PAGE.replace("__DATA__", json.dumps(items)).replace("__ANSWERS__", json.dumps(ANSWERS, ensure_ascii=False)).replace("__ID__", a.species)
    with open(os.path.join(a.out, "sheet.html"), "w", encoding="utf-8") as f:
        f.write(page)
    print(f"{len(items)}개: {a.out}/sheet.html")
    return picked


def wilson(hit, n, z=1.96):
    if not n:
        return [0.0, 1.0]
    p, d = hit / n, 1 + z * z / n
    mid, half = p + z * z / (2 * n), z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n))
    return [(mid - half) / d, (mid + half) / d]


def share(rows):
    clear = [r for r in rows if r["answer"] != "모르겠음"]
    rest = sum(r["answer"] in RESTING for r in clear)
    return {"shown": len(rows), "clear": len(clear), "rest": rest, "share": rest / len(clear) if clear else None, "ci": wilson(rest, len(clear))}


def score(a):
    with open(os.path.join(a.sheet, "key.csv"), encoding="utf-8") as f:
        key = {r["id"]: r for r in csv.DictReader(f)}
    with open(a.answers, encoding="utf-8-sig") as f:
        rows = [key[r["id"]] | {"answer": r["answer"]} for r in csv.DictReader(f)]
    folders = {f: share([r for r in rows if r["why"] == "random" and r["folder"] == f])
               for f in sorted({r["folder"] for r in rows if r["why"] == "random"})}
    vague = sorted((f for f, s in folders.items() if s["clear"] >= MIN_CLEAR and s["share"] >= MIN_SHARE), key=lambda f: -folders[f]["share"])
    result = {"answered": len(rows), "asked": len(key), "folders": folders,
              "wrong": share([r for r in rows if r["why"] == "wrong"]), "control": share([r for r in rows if r["why"] == "control"]),
              "exclude": vague[:MAX_FOLDERS]}
    text = json.dumps(result, ensure_ascii=False, indent=1)
    print(text)
    if a.out:
        with open(a.out, "w", encoding="utf-8") as f:
            f.write(text)
    return result


def main(argv=None):
    p = argparse.ArgumentParser(description="기타 라벨의 실제 자세 확인")
    sub = p.add_subparsers(required=True)
    m = sub.add_parser("make")
    m.add_argument("strips")
    m.add_argument("out")
    m.add_argument("--probs", nargs="+", required=True)
    add_species(m)
    m.set_defaults(func=make)
    s = sub.add_parser("score")
    s.add_argument("sheet")
    s.add_argument("answers")
    s.add_argument("--out")
    s.set_defaults(func=score)
    a = p.parse_args(argv)
    return a.func(a)


if __name__ == "__main__":
    main()
