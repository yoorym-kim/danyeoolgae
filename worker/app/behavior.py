"""V003 2초 구간의 행동 분류(ResNet18 + 1D 합성곱). 구조와 입력은 scripts/behavior_train.py, behavior_prep.py와 같아야 한다.

가중치는 레포에 없다. 종마다 best.pt 경로를 환경 변수로 주면 쓰고, 없는 종은 움직임으로만 상태를 나눈다.
"""
import os

CLASSES = {
    "DOG": ["걷기·뛰기", "눕기", "앉기", "돌기", "긁기", "기타"],
    "CAT": ["걷기·뛰기", "눕기", "앉기", "그루밍", "기타"],
}
FRAMES, SIZE, MARGIN = 8, 224, 0.15
WEIGHTS = {"DOG": os.environ.get("BEHAVIOR_WEIGHTS"), "CAT": os.environ.get("BEHAVIOR_WEIGHTS_CAT")}


def build_model(class_count: int):
    import torch.nn as nn
    import torchvision

    class Model(nn.Module):
        def __init__(self):
            super().__init__()
            self.backbone = torchvision.models.resnet18(weights=None)
            self.backbone.fc = nn.Identity()
            self.temporal = nn.Sequential(nn.Conv1d(512, 256, 3, padding=1), nn.ReLU(), nn.Dropout(0.3))
            self.head = nn.Linear(256, class_count)

        def forward(self, x):  # (B, 8, 3, 224, 224)
            b, t = x.shape[:2]
            f = self.backbone(x.flatten(0, 1)).view(b, t, -1).transpose(1, 2)
            return self.head(self.temporal(f).mean(-1))

    return Model()


def crop_square(boxes, width: int, height: int) -> tuple[int, int, int, int]:
    """구간의 박스를 모두 감싸고 여백을 준 정사각형(픽셀). 학습 때 자른 방식과 같다."""
    x0, y0 = min(b.x1 for b in boxes) * width, min(b.y1 for b in boxes) * height
    x1, y1 = max(b.x2 for b in boxes) * width, max(b.y2 for b in boxes) * height
    half = max(x1 - x0, y1 - y0) * (1 + 2 * MARGIN) / 2
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
    return round(cx - half), round(cy - half), round(cx + half), round(cy + half)


def pick(times: list[float], n: int = FRAMES) -> list[int]:
    """처음부터 끝까지 고른 시각 n개에 가장 가까운 프레임의 순번."""
    targets = [times[0] + (times[-1] - times[0]) * i / (n - 1) for i in range(n)]
    return [min(range(len(times)), key=lambda k: abs(times[k] - t)) for t in targets]


class BehaviorClassifier:
    def __init__(self, weights: str, species: str = "DOG"):
        import torch
        self.torch = torch
        self.device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
        self.model = build_model(len(CLASSES[species]))
        self.model.load_state_dict(torch.load(weights, map_location="cpu", weights_only=True)["model"])
        self.model.to(self.device).eval()

    def __call__(self, seen) -> list[float]:
        """seen: [(시각, BGR 프레임, Box)] 한 마리의 2초 구간 → 분류별 확률."""
        import numpy as np
        from PIL import Image
        torch = self.torch
        h, w = seen[0][1].shape[:2]
        square = crop_square([b for _, _, b in seen], w, h)
        images = {}
        for i in set(order := pick([t for t, _, _ in seen])):
            rgb = Image.fromarray(seen[i][1][:, :, ::-1])
            images[i] = np.asarray(rgb.crop(square).resize((SIZE, SIZE), Image.BILINEAR))
        x = torch.from_numpy(np.stack([images[i] for i in order])).permute(0, 3, 1, 2).float() / 255
        mean, std = (torch.tensor(v).view(1, 3, 1, 1) for v in ([0.485, 0.456, 0.406], [0.229, 0.224, 0.225]))
        with torch.no_grad():
            out = self.model(((x - mean) / std)[None].to(self.device))
        return out[0].float().softmax(-1).cpu().tolist()


def posture(probs: list[float], species: str = "DOG") -> str | None:
    """쓸 수 있는 자세만 돌려준다. 기타·걷기는 자세를 알 수 없고, 돌기·긁기는 정밀도가 낮아 쓰지 않는다(이슈 #12).
    고양이의 그루밍은 자세를 정할 수 없지만 안정·불안 기준에 쓰므로(docs/cat-signals.md) 그대로 알린다."""
    known = {"눕기": "LYING", "앉기": "SITTING"} | ({"그루밍": "GROOMING"} if species == "CAT" else {})
    return known.get(CLASSES[species][max(range(len(probs)), key=probs.__getitem__)])
