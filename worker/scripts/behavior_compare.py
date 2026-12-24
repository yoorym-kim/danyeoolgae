"""저장한 val 확률로 두 설정을 비교한다 (V003, 이슈 #68). GPU도 데이터도 필요 없다.

  python behavior_compare.py --base a13.npz a17.npz --new b13.npz b17.npz --out 비교.json [--exclude-folders FEETUP] [--new-cut 0.62]

입력은 behavior_train.py eval --probs가 만든 파일이다. 서비스처럼 앞뒤 두 구간까지 확률을 평균한 뒤 눕기+앉기를 본다.

- 차이의 95% 구간: 클립을 복원추출로 다시 뽑는 짝지은 부트스트랩. 한 클립의 구간들은 서로 닮아 구간이 아니라 클립을 뽑는다.
  val 표본이 바뀔 때의 흔들림이고, 시드가 바뀔 때의 흔들림은 들어 있지 않아 시드별 값을 함께 낸다.
- 같은 재현율에서의 정밀도: 더 자주 "눕기+앉기"라고 답해 재현율만 오른 것인지 가른다. 문턱값은 클립의 절반에서 정해 나머지 절반에서 잰다.
  --new-cut은 그렇게 정한 문턱값을 새 설정에 적용해, 변형 val에서도 같은 값으로 잰다. 없으면 확률이 가장 큰 분류로 답한다(지금 서비스).
- AP: 문턱값에 상관없이 눕기+앉기를 얼마나 잘 줄 세우는지. ECE: 말한 확률과 실제로 맞은 비율의 차이.
"""
import argparse
import json
import random

import numpy as np

REST = ("눕기", "앉기")
DRAWS = 2000


class Run:
    """모델 하나의 val 결과. 구간을 (폴더, 클립, 시작 시각) 순서로 맞춘다."""

    def __init__(self, path, excluded=(), cut=None):
        d = np.load(path)
        order = np.lexsort((d["start"], d["clip"], d["folder"]))
        order = order[~np.isin(d["folder"][order], list(excluded))]
        self.key = [str(p) for p in d["path"][order]]
        clip = [f"{f}/{c}" for f, c in zip(d["folder"][order], d["clip"][order])]
        self.clip = np.unique(clip, return_inverse=True)[1]
        probs, rest = d["probs"][order], np.isin(d["classes"], REST)
        smooth = np.empty_like(probs)
        ends = np.cumsum(np.bincount(self.clip))[:-1]
        for idx in np.split(np.argsort(self.clip, kind="stable"), ends):  # 클립마다 시각 순서로
            for k, i in enumerate(idx):
                smooth[i] = probs[idx[max(0, k - 2):k + 3]].mean(0)
        self.true = rest[d["labels"][order]]
        self.score = smooth[:, rest].sum(1)
        self.pred = rest[smooth.argmax(1)] if cut is None else self.score >= cut


def rates(hit, pred, true):
    precision, recall = hit / np.maximum(pred, 1), hit / np.maximum(true, 1)
    return {"precision": precision, "recall": recall,
            "f1": 2 * precision * recall / np.maximum(precision + recall, 1e-12)}


def counts(run, weights):
    """부트스트랩 표본마다의 (맞힘, 예측, 정답) 수. weights: (표본 수, 클립 수)."""
    per_clip = [np.bincount(run.clip, x, weights.shape[1]) for x in (run.pred & run.true, run.pred, run.true)]
    return [weights @ c for c in per_clip]


def mean_rates(runs, weights):
    each = [rates(*counts(r, weights)) for r in runs]
    return {k: np.mean([e[k] for e in each], axis=0) for k in each[0]}


def average_precision(run):
    hit = run.true[np.argsort(-run.score, kind="stable")]
    return float((np.cumsum(hit) / np.arange(1, len(hit) + 1))[hit].mean()) if hit.any() else 0.0


def calibration_error(run, bins=10):
    b = np.minimum((run.score * bins).astype(int), bins - 1)
    return float(sum(abs(run.score[b == k].mean() - run.true[b == k].mean()) * (b == k).mean() for k in range(bins) if (b == k).any()))


def at_recall(run, target, half):
    """클립의 한쪽 절반에서 재현율이 target이 되는 문턱값을 찾아 다른 절반에서 잰다. 두 방향의 수를 더한다."""
    side = half[run.clip]
    total, cuts = np.zeros(3), []
    for a in (True, False):
        fit = np.sort(run.score[(side == a) & run.true])[::-1]
        cut = fit[min(len(fit) - 1, max(0, int(np.ceil(target * len(fit))) - 1))]
        test = side != a
        pred = run.score[test] >= cut
        total += (pred & run.true[test]).sum(), pred.sum(), run.true[test].sum()
        cuts.append(float(cut))
    return {k: float(v) for k, v in rates(*total).items()} | {"cut": float(np.mean(cuts))}


def compare(base, new, draws=DRAWS, seed=13):
    for r in base + new:
        if r.key != base[0].key:
            raise SystemExit("파일마다 val 구간이 다릅니다. 같은 띠 폴더와 같은 split로 평가했는지 확인하세요.")
    n = base[0].clip.max() + 1
    one = np.ones((1, n))
    weights = np.random.default_rng(seed).multinomial(n, np.full(n, 1 / n), size=draws)
    b, w = mean_rates(base, one), mean_rates(new, one)
    diff = {k: mean_rates(new, weights)[k] - v for k, v in mean_rates(base, weights).items()}
    target = float(b["recall"][0])
    half = np.array([random.Random(f"{seed}-{i}").random() < 0.5 for i in range(n)])
    side = lambda runs: {
        "seeds": [{k: float(v[0]) for k, v in rates(*counts(r, one)).items()} for r in runs],
        "ap": float(np.mean([average_precision(r) for r in runs])),
        "ece": float(np.mean([calibration_error(r) for r in runs])),
        "same_recall": {k: float(np.mean([at_recall(r, target, half)[k] for r in runs])) for k in ("precision", "recall", "cut")}}
    return {"windows": len(base[0].key), "clips": int(n), "draws": draws,
            "base": {k: float(v[0]) for k, v in b.items()} | side(base),
            "new": {k: float(v[0]) for k, v in w.items()} | side(new),
            "diff": {k: {"value": float(w[k][0] - b[k][0]), "low": float(np.quantile(v, 0.025)), "high": float(np.quantile(v, 0.975))}
                     for k, v in diff.items()},
            # docs/accuracy-plan.md의 기준 1. 변형 val과 고정 카메라 기준은 따로 본다
            "keeps_original": bool(min(w["precision"][0] - b["precision"][0], w["recall"][0] - b["recall"][0]) >= -0.01)}


def table(r):
    lines = ["| 값 | 지금 설정 | 새 설정 | 차이 (95% 구간) |", "|---|---|---|---|"]
    for k, name in (("precision", "정밀도"), ("recall", "재현율"), ("f1", "F1")):
        d = r["diff"][k]
        lines.append(f"| {name} | {r['base'][k]:.3f} | {r['new'][k]:.3f} | {d['value']:+.3f} ({d['low']:+.3f} ~ {d['high']:+.3f}) |")
    s = (r["base"]["same_recall"], r["new"]["same_recall"])
    lines.append(f"| 그때의 문턱값 | {s[0]['cut']:.3f} | {s[1]['cut']:.3f} | |")
    lines.append(f"| 재현율을 {r['base']['recall']:.3f}에 맞췄을 때 정밀도 | {s[0]['precision']:.3f} | {s[1]['precision']:.3f} | {s[1]['precision'] - s[0]['precision']:+.3f} |")
    for k in ("ap", "ece"):
        lines.append(f"| {k.upper()} | {r['base'][k]:.3f} | {r['new'][k]:.3f} | {r['new'][k] - r['base'][k]:+.3f} |")
    return "\n".join(lines)


def main(argv=None):
    p = argparse.ArgumentParser(description="눕기+앉기의 두 설정 비교")
    p.add_argument("--base", nargs="+", required=True)
    p.add_argument("--new", nargs="+", required=True)
    p.add_argument("--exclude-folders", default="", help="채점에서도 뺄 폴더(쉼표로 구분). 두 설정에 똑같이 적용한다")
    p.add_argument("--new-cut", type=float, help="새 설정은 눕기+앉기 확률의 합이 이 값 이상일 때만 눕기+앉기로 본다")
    p.add_argument("--out")
    a = p.parse_args(argv)
    excluded = [f for f in a.exclude_folders.split(",") if f]
    r = compare([Run(x, excluded) for x in a.base], [Run(x, excluded, a.new_cut) for x in a.new])
    print(table(r))
    if a.out:
        with open(a.out, "w", encoding="utf-8") as f:
            json.dump(r, f, ensure_ascii=False, indent=1)
    return r


if __name__ == "__main__":
    main()
