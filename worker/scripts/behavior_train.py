"""행동 분류 학습·평가 (V003, 이슈 #12 #13 #26).

모델: ImageNet 사전학습 ResNet18로 프레임 8장의 특징(512)을 뽑고,
1D 합성곱 한 층(커널 3)으로 시간축을 본 뒤 평균해 종별 분류(behavior_classes.py)를 낸다.
입력은 behavior_prep.py가 만든 띠 이미지(1792x224)와 index.csv다.

  학습: python behavior_train.py train <띠 폴더> <결과 폴더> [--species CAT] [--seed N] [--resume <체크포인트>]
        [--augment camera] [--label-smoothing 0.1]
  평가: python behavior_train.py eval <띠 폴더> <체크포인트> --split val|test --out <결과.json> [--view small|dark|covered]
        종은 체크포인트에 적힌 값을 쓴다(적혀 있지 않으면 DOG).

- 좌우 반전은 구간의 8장에 똑같이 적용한다. 건수 차이는 클래스 가중치로 보정한다. 시드는 고정한다.
- --augment camera는 고정 카메라 화면을 흉내 낸 변형을 더하고, --view는 val에 같은 종류의 변형을 줘 점수가 얼마나 떨어지는지 본다(behavior_augment.py).
- 모델 선택과 조기 종료는 val 구간 macro F1로만 한다. test는 eval로 마지막에 한 번만 쓴다.
"""
import argparse
import csv
import json
import os
import random
import time
from collections import Counter, defaultdict

import numpy as np
import torch
import torch.nn as nn
import torchvision
from PIL import Image

from behavior_augment import VIEWS, camera
from behavior_classes import ORDER, add_species

CLASSES = ORDER["DOG"]
FRAMES, SIZE = 8, 224
MEAN = torch.tensor([0.485, 0.456, 0.406]).view(1, 3, 1, 1)
REST = ("눕기", "앉기")  # 서비스가 쓰는 분류. 둘 다 안정이라 하나로 본다
STD = torch.tensor([0.229, 0.224, 0.225]).view(1, 3, 1, 1)
SEED = 13


def seed_all(seed):
    random.seed(seed)
    np.random.seed(seed)
    torch.manual_seed(seed)
    torch.cuda.manual_seed_all(seed)


def read_index(strip_dir, split, limit=None, classes=CLASSES):
    with open(os.path.join(strip_dir, "index.csv"), encoding="utf-8") as f:
        rows = [r for r in csv.DictReader(f) if r["split"] == split]
    unknown = {r["class"] for r in rows} - set(classes)
    if unknown:
        raise SystemExit(f"목록에 이 종의 분류가 아닌 것이 있습니다: {sorted(unknown)}. --species를 확인하세요.")
    if limit:
        clips = sorted({(r["folder"], r["clip"]) for r in rows})
        keep = set(random.Random(SEED).sample(clips, min(limit, len(clips))))
        rows = [r for r in rows if (r["folder"], r["clip"]) in keep]
    return rows


class Strips(torch.utils.data.Dataset):
    def __init__(self, strip_dir, rows, flip=False, classes=CLASSES, augment=None, view=None):
        self.dir, self.rows, self.flip, self.classes, self.augment, self.view = strip_dir, rows, flip, classes, augment, view

    def __len__(self):
        return len(self.rows)

    def __getitem__(self, i):
        row = self.rows[i]
        im = np.asarray(Image.open(os.path.join(self.dir, row["path"])).convert("RGB"))  # (224, 1792, 3)
        x = torch.from_numpy(im.copy()).view(SIZE, FRAMES, SIZE, 3).permute(1, 3, 0, 2)  # (8, 3, 224, 224)
        if self.flip and random.random() < 0.5:
            x = x.flip(-1)  # 8장 모두 같은 방향으로 뒤집는다
        x = x.float() / 255
        if self.augment == "camera":
            x = camera(x)
        if self.view:
            x = VIEWS[self.view](x, random.Random(row["path"]))
        x = (x - MEAN) / STD
        return x, self.classes.index(row["class"])


class Model(nn.Module):
    def __init__(self, pretrained=True, classes=CLASSES):
        super().__init__()
        weights = torchvision.models.ResNet18_Weights.IMAGENET1K_V1 if pretrained else None
        self.backbone = torchvision.models.resnet18(weights=weights)
        self.backbone.fc = nn.Identity()
        self.temporal = nn.Sequential(nn.Conv1d(512, 256, 3, padding=1), nn.ReLU(), nn.Dropout(0.3))
        self.head = nn.Linear(256, len(classes))

    def forward(self, x):  # x: (B, 8, 3, 224, 224)
        b, t = x.shape[:2]
        f = self.backbone(x.flatten(0, 1)).view(b, t, -1).transpose(1, 2)  # (B, 512, 8)
        return self.head(self.temporal(f).mean(-1))


def class_weights(rows, classes=CLASSES):
    counts = Counter(r["class"] for r in rows)
    n, k = len(rows), len(classes)
    return torch.tensor([n / (k * counts[c]) if counts[c] else 0.0 for c in classes])


def metrics(y_true, y_pred, classes=CLASSES):
    k = len(classes)
    cm = [[0] * k for _ in range(k)]
    for t, p in zip(y_true, y_pred):
        cm[t][p] += 1
    per = {}
    for c in range(k):
        tp = cm[c][c]
        pred = sum(cm[r][c] for r in range(k))
        true = sum(cm[c])
        prec = tp / pred if pred else 0.0
        rec = tp / true if true else 0.0
        f1 = 2 * prec * rec / (prec + rec) if prec + rec else 0.0
        per[classes[c]] = {"precision": prec, "recall": rec, "f1": f1, "support": true}
    present = [v["f1"] for v in per.values() if v["support"]]
    return {"macro_f1": sum(present) / len(present) if present else 0.0,
            "accuracy": sum(cm[c][c] for c in range(k)) / max(len(y_true), 1),
            "per_class": per, "confusion": cm, "n": len(y_true)}


def worker_init(_):
    # 워커 시드는 로더 생성기에서 나오므로 에폭마다 다르고, 생성기 시드가 같으면 다시 같다
    s = torch.initial_seed() % 2**32
    random.seed(s)
    np.random.seed(s)


def loader(ds, batch, shuffle, workers, seed=SEED):
    g = torch.Generator().manual_seed(seed)
    return torch.utils.data.DataLoader(ds, batch_size=batch, shuffle=shuffle, num_workers=workers,
                                       pin_memory=torch.cuda.is_available(), generator=g,
                                       worker_init_fn=worker_init, persistent_workers=False)


@torch.no_grad()
def predict(model, dl, device):
    model.eval()
    probs, labels = [], []
    for x, y in dl:
        with torch.autocast(device.type, dtype=torch.bfloat16, enabled=device.type == "cuda"):
            out = model(x.to(device, non_blocking=True))
        probs.append(out.float().softmax(-1).cpu())
        labels.append(y)
    return torch.cat(probs), torch.cat(labels)


def smoothed(probs, rows):
    """워커처럼 같은 클립의 앞뒤 두 구간까지 확률을 평균한다(app/summarize.py)."""
    by_clip = defaultdict(list)
    for i, r in enumerate(rows):
        by_clip[r["folder"], r["clip"]].append(i)
    out = torch.empty_like(probs)
    for idx in by_clip.values():
        idx.sort(key=lambda i: int(rows[i]["window_start_ms"]))
        for k, i in enumerate(idx):
            out[i] = probs[idx[max(0, k - 2):k + 3]].mean(0)
    return out


def rest(probs, labels, classes=CLASSES):
    """눕기와 앉기를 하나로 볼 때의 정밀도와 재현율."""
    ids = torch.tensor([classes.index(c) for c in REST])
    pred, true = torch.isin(probs.argmax(-1), ids), torch.isin(labels, ids)
    hit = int((pred & true).sum())
    return {"precision": hit / max(int(pred.sum()), 1), "recall": hit / max(int(true.sum()), 1)}


def evaluate(probs, labels, rows, majority, classes=CLASSES):
    """구간 단위, 클립 단위(구간 확률 평균), 가장 많은 분류로만 답했을 때, 눕기+앉기(구간 하나, 앞뒤 평균)."""
    window = metrics(labels.tolist(), probs.argmax(-1).tolist(), classes)
    by_clip = defaultdict(list)
    for i, r in enumerate(rows):
        by_clip[r["folder"], r["clip"]].append(i)
    clip_true, clip_pred = [], []
    for idx in by_clip.values():
        clip_true.append(int(labels[idx[0]]))
        clip_pred.append(int(probs[idx].mean(0).argmax()))
    clip = metrics(clip_true, clip_pred, classes)
    base = {"window": metrics(labels.tolist(), [majority] * len(labels), classes),
            "clip": metrics(clip_true, [majority] * len(clip_true), classes)}
    return {"window": window, "clip": clip, "majority_baseline": base, "majority_class": classes[majority],
            "rest": {"window": rest(probs, labels, classes), "smoothed": rest(smoothed(probs, rows), labels, classes)}}


def train(args):
    seed_all(args.seed)
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    if device.type == "cuda" and args.max_gpu_gb:
        total = torch.cuda.get_device_properties(0).total_memory
        torch.cuda.set_per_process_memory_fraction(min(1.0, args.max_gpu_gb * 1e9 / total))
    torch.backends.cudnn.benchmark = True
    os.makedirs(args.out, exist_ok=True)
    classes = ORDER[args.species]
    tr_rows = read_index(args.strips, "train", args.limit, classes)
    va_rows = read_index(args.strips, "val", args.limit, classes)
    tr_dl = loader(Strips(args.strips, tr_rows, flip=True, classes=classes, augment=args.augment), args.batch, True, args.workers)
    va_dl = loader(Strips(args.strips, va_rows, classes=classes), args.batch, False, args.workers)
    model = Model(not args.no_pretrained, classes).to(device)
    opt = torch.optim.AdamW([{"params": model.backbone.parameters(), "lr": args.lr},
                             {"params": list(model.temporal.parameters()) + list(model.head.parameters()),
                              "lr": args.lr * 10}], weight_decay=1e-4)
    weights = class_weights(tr_rows, classes)
    loss_fn = nn.CrossEntropyLoss(weight=weights.to(device), label_smoothing=args.label_smoothing)
    majority = classes.index(Counter(r["class"] for r in tr_rows).most_common(1)[0][0])
    state = {"epoch": 0, "best_f1": -1.0, "best_epoch": 0, "bad_epochs": 0, "history": []}
    if args.resume:
        ck = torch.load(args.resume, map_location=device, weights_only=False)
        if ck["config"].get("species", "DOG") != args.species:
            raise SystemExit("체크포인트의 종과 --species가 다릅니다.")
        if ck["config"].get("seed", SEED) != args.seed:
            raise SystemExit("체크포인트의 시드와 --seed가 다릅니다.")
        if (ck["config"].get("augment"), ck["config"].get("label_smoothing", 0.0)) != (args.augment, args.label_smoothing):
            raise SystemExit("체크포인트의 증강·라벨 완화 설정이 다릅니다.")
        model.load_state_dict(ck["model"])
        opt.load_state_dict(ck["opt"])
        state = ck["state"]
        random.setstate(ck["rng"]["py"])
        np.random.set_state(ck["rng"]["np"])
        torch.set_rng_state(ck["rng"]["torch"].cpu())  # map_location이 GPU로 옮겨 놓으므로 되돌린다
        print(f"이어서 학습: {state['epoch']}에폭 다음부터", flush=True)
    config = {k: v for k, v in vars(args).items() if k != "func"}
    config |= {"class_weights": dict(zip(classes, weights.tolist())), "train_windows": len(tr_rows),
               "val_windows": len(va_rows), "device": str(device)}
    with open(os.path.join(args.out, "config.json"), "w", encoding="utf-8") as f:
        json.dump(config, f, ensure_ascii=False, indent=1)

    while state["epoch"] < args.epochs and state["bad_epochs"] < args.patience:
        epoch = state["epoch"] + 1
        tr_dl.generator.manual_seed(args.seed + epoch)  # 섞는 순서·반전이 에폭 번호로 정해져, 이어서 학습해도 같다
        model.train()
        start, losses = time.time(), []
        for step, (x, y) in enumerate(tr_dl, 1):
            with torch.autocast(device.type, dtype=torch.bfloat16, enabled=device.type == "cuda"):
                loss = loss_fn(model(x.to(device, non_blocking=True)).float(), y.to(device))
            opt.zero_grad(set_to_none=True)
            loss.backward()
            opt.step()
            losses.append(loss.item())
            if step % args.log_every == 0:
                print(f"에폭 {epoch} 단계 {step}/{len(tr_dl)} 손실 {np.mean(losses[-args.log_every:]):.4f}"
                      f" {time.time() - start:.0f}s", flush=True)
        train_time = time.time() - start
        probs, labels = predict(model, va_dl, device)
        result = evaluate(probs, labels, va_rows, majority, classes)
        f1 = result["window"]["macro_f1"]
        improved = f1 > state["best_f1"]
        state["epoch"] = epoch
        state["bad_epochs"] = 0 if improved else state["bad_epochs"] + 1
        if improved:
            state["best_f1"], state["best_epoch"] = f1, epoch
        record = {"epoch": epoch, "train_loss": float(np.mean(losses)), "train_sec": round(train_time),
                  "total_sec": round(time.time() - start), "val_window_macro_f1": f1,
                  "val_clip_macro_f1": result["clip"]["macro_f1"],
                  "max_gpu_mem_gb": round(torch.cuda.max_memory_allocated() / 1e9, 2) if device.type == "cuda" else 0}
        state["history"].append(record)
        print(json.dumps(record, ensure_ascii=False), flush=True)
        ck = {"model": model.state_dict(), "opt": opt.state_dict(), "state": state, "config": config,
              "rng": {"py": random.getstate(), "np": np.random.get_state(), "torch": torch.get_rng_state()}}
        torch.save(ck, os.path.join(args.out, f"epoch_{epoch:02d}.pt"))
        if improved:
            torch.save({"model": model.state_dict(), "state": state, "config": config, "val": result},
                       os.path.join(args.out, "best.pt"))
    reason = "조기 종료" if state["bad_epochs"] >= args.patience else "최대 에폭"
    print(f"끝({reason}): 최고 val macro F1 {state['best_f1']:.4f} ({state['best_epoch']}에폭)", flush=True)
    return state


def run_eval(args):
    if args.view and args.split == "test":
        raise SystemExit("--view는 val에만 씁니다. test는 마지막에 한 번만 평가합니다.")
    seed_all(SEED)
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    ck = torch.load(args.checkpoint, map_location=device, weights_only=False)
    species = ck["config"].get("species", "DOG")
    classes = ORDER[species]
    model = Model(False, classes).to(device)
    model.load_state_dict(ck["model"])
    rows = read_index(args.strips, args.split, args.limit, classes)
    tr_rows = read_index(args.strips, "train", classes=classes)
    majority = classes.index(Counter(r["class"] for r in tr_rows).most_common(1)[0][0])
    probs, labels = predict(model, loader(Strips(args.strips, rows, classes=classes, view=args.view), args.batch, False, args.workers), device)
    result = evaluate(probs, labels, rows, majority, classes)
    if args.split == "test":  # 처음 보는 프로필만 따로
        idx = [i for i, r in enumerate(rows) if r.get("in_train_profile") == "N"]
        if idx:
            result["unseen_profile"] = evaluate(probs[idx], labels[idx], [rows[i] for i in idx], majority, classes)
    result |= {"species": species, "split": args.split, "view": args.view, "checkpoint_epoch": ck["state"]["best_epoch"]}
    with open(args.out, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=1)
    print(f"{args.split}: 구간 macro F1 {result['window']['macro_f1']:.4f}, 클립 macro F1 {result['clip']['macro_f1']:.4f},"
          f" 눕기+앉기(앞뒤 평균) {result['rest']['smoothed']['precision']:.3f} / {result['rest']['smoothed']['recall']:.3f}")
    return result


def main(argv=None):
    p = argparse.ArgumentParser(description="행동 분류 학습·평가")
    sub = p.add_subparsers(required=True)
    t = sub.add_parser("train")
    t.add_argument("strips")
    t.add_argument("out")
    t.add_argument("--resume")
    t.add_argument("--epochs", type=int, default=30)
    t.add_argument("--patience", type=int, default=4)
    t.add_argument("--batch", type=int, default=32)
    t.add_argument("--lr", type=float, default=1e-4)
    t.add_argument("--workers", type=int, default=8)
    t.add_argument("--limit", type=int, help="split마다 클립 N개만(짧은 시험용)")
    t.add_argument("--seed", type=int, default=SEED, help="가중치 초기값·섞는 순서·반전의 시드(--limit의 표본은 그대로)")
    t.add_argument("--augment", choices=["camera"], help="고정 카메라 화면을 흉내 낸 증강(기본은 좌우 반전만)")
    t.add_argument("--label-smoothing", type=float, default=0.0, help="틀린 라벨을 덜 믿게 하는 정도(기본 0)")
    t.add_argument("--max-gpu-gb", type=float, default=20.0)
    t.add_argument("--log-every", type=int, default=100)
    t.add_argument("--no-pretrained", action="store_true", help="사전학습 가중치 없이(테스트용)")
    add_species(t)
    t.set_defaults(func=train)
    e = sub.add_parser("eval")
    e.add_argument("strips")
    e.add_argument("checkpoint")
    e.add_argument("--split", choices=["val", "test"], required=True)
    e.add_argument("--out", required=True)
    e.add_argument("--view", choices=sorted(VIEWS), help="같은 구간에 변형을 줘서 평가(작게, 어둡게, 가림)")
    e.add_argument("--batch", type=int, default=64)
    e.add_argument("--workers", type=int, default=8)
    e.add_argument("--limit", type=int)
    e.set_defaults(func=run_eval)
    args = p.parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    main()
