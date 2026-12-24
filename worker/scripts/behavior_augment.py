"""행동 분류 학습의 증강과, 견디는 정도를 재는 변형 (V003, 이슈 #12 #26).

학습 데이터는 보호자가 가까이에서 찍은 밝은 영상이 많고, 서비스는 멀리 고정된 카메라 영상을 받는다.
그 차이(작고 흐림, 가림, 어두움·흑백 야간 화면, 박스가 덜 맞음)를 흉내 낸다.
카메라가 고정돼 있으므로 한 구간의 8장에 똑같이 적용한다. 입력과 출력은 0~1 범위의 (8, 3, 크기, 크기).
아래 확률과 범위는 제안값이다.
"""
import math
import random

import torch
import torch.nn.functional as F


def shrink(x, size):
    """size 픽셀로 줄였다가 되돌린다. 멀리 있어 작게 찍힌 아이."""
    small = F.interpolate(x, size=(size, size), mode="bilinear", antialias=True)
    return F.interpolate(small, size=x.shape[-2:], mode="bilinear")


def darken(x, gain, noise, rng):
    """흑백으로 어둡게 하고 잡음을 넣는다. 불 꺼진 방의 야간 화면."""
    gray = (x * x.new_tensor([0.299, 0.587, 0.114]).view(1, 3, 1, 1)).sum(1, keepdim=True) * gain
    g = torch.Generator().manual_seed(rng.getrandbits(32))
    return (gray + torch.randn(gray.shape, generator=g) * noise).clamp(0, 1).expand_as(x).clone()


def cover(x, share, rng):
    """화면의 share만큼을 한 가지 색의 직사각형으로 가린다. 가구나 기둥 뒤에 있는 아이."""
    size = x.shape[-1]
    ratio = math.exp(rng.uniform(math.log(0.4), math.log(2.5)))
    h, w = (min(size, round(size * math.sqrt(share * r))) for r in (ratio, 1 / ratio))
    top, left = rng.randint(0, size - h), rng.randint(0, size - w)
    out = x.clone()
    out[:, :, top:top + h, left:left + w] = x.new_tensor([rng.random() for _ in range(3)]).view(1, 3, 1, 1)
    return out


def shift(x, scale, dx, dy, degrees):
    """배율·위치·기울기를 바꾼다. 탐지 박스가 라벨 박스만큼 맞지 않는 경우. 밖은 검은색으로 채운다."""
    a = math.radians(degrees)
    c, s = math.cos(a) / scale, math.sin(a) / scale
    theta = x.new_tensor([[c, -s, dx], [s, c, dy]]).expand(len(x), 2, 3)
    return F.grid_sample(x, F.affine_grid(theta, x.shape, align_corners=False), align_corners=False)


PARTS = ("shift", "cover", "dark", "light", "shrink")


def camera(x, rng=random, parts=PARTS):
    """학습용. 고정 카메라에서 생기는 변화를 섞는다. parts로 일부만 켜서 무엇이 효과가 있는지 가른다."""
    if rng.random() < 0.8 and "shift" in parts:
        x = shift(x, rng.uniform(0.8, 1.2), rng.uniform(-0.15, 0.15), rng.uniform(-0.15, 0.15), rng.uniform(-10, 10))
    if rng.random() < 0.3 and "cover" in parts:
        x = cover(x, rng.uniform(0.05, 0.3), rng)
    if rng.random() < 0.15:
        if "dark" in parts:
            x = darken(x, rng.uniform(0.3, 0.9), rng.uniform(0, 0.06), rng)
    elif rng.random() < 0.6 and "light" in parts:
        mean = x.mean()
        x = (((x - mean) * rng.uniform(0.7, 1.3) + mean) * rng.uniform(0.6, 1.3)).clamp(0, 1)
    if rng.random() < 0.5 and "shrink" in parts:
        x = shrink(x, rng.randint(40, 160))
    return x


# 평가용. 같은 구간에는 늘 같은 변형을 준다
VIEWS = {
    "small": lambda x, rng: shrink(x, 56),
    "dark": lambda x, rng: darken(x, 0.4, 0.04, rng),
    "covered": lambda x, rng: cover(x, 0.25, rng),
}
