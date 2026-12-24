"""Z001 카메라 화면 한 장에서 침대, 소파 같은 물건을 찾아 구역으로 제안한다. 확인과 저장은 보호자가 화면에서 한다."""
from .detector import WEIGHTS

IMAGE_SIZE = 640
MIN_CONF = 0.4  # 근거: docs/zone-suggest.md
MIN_AREA = 0.01  # 화면의 1%보다 작으면 머문 시간을 잴 만한 자리로 보지 않는다
MAX_PER_NAME, MAX_ZONES = 2, 6
# COCO 클래스 번호와 구역 이름. 현관과 문은 COCO에 없어 찾지 못한다
NAMES = {57: "소파", 59: "침대", 56: "의자", 60: "식탁", 45: "밥그릇"}
# 구역은 아이의 발 위치로 판정한다. 그릇 앞에 선 아이가 들어가도록 그릇만 둘레를 넓힌다
BOWL = 45


def suggest(image_path: str) -> list[dict]:
    """[{name, polygon}]. 이름과 좌표(0~1)는 그대로 구역으로 저장할 수 있다."""
    from ultralytics import YOLO

    boxes = YOLO(WEIGHTS).predict(image_path, imgsz=IMAGE_SIZE, conf=MIN_CONF, classes=list(NAMES), verbose=False)[0].boxes
    return to_zones([(int(k), float(c), *map(float, xy)) for k, c, xy in
                     zip(boxes.cls.tolist(), boxes.conf.tolist(), boxes.xyxyn.tolist())])


def to_zones(found: list[tuple]) -> list[dict]:
    """[(클래스, 신뢰도, x1, y1, x2, y2)]에서 확실한 것부터 고른다. 겹치면 앞의 구역으로 판정하므로 작은 것을 앞에 둔다."""
    picked, count = [], {}
    for kind, conf, x1, y1, x2, y2 in sorted(found, key=lambda f: -f[1]):
        if kind == BOWL:
            w, h = x2 - x1, y2 - y1
            x1, y1, x2, y2 = x1 - w, y1 - h, x2 + w, y2 + h
        x1, y1, x2, y2 = (round(min(max(v, 0.0), 1.0), 4) for v in (x1, y1, x2, y2))
        area = (x2 - x1) * (y2 - y1)
        name = NAMES[kind]
        if conf < MIN_CONF or area < MIN_AREA or count.get(name, 0) >= MAX_PER_NAME or len(picked) >= MAX_ZONES:
            continue
        count[name] = count.get(name, 0) + 1
        picked.append((area, name, [[x1, y1], [x2, y1], [x2, y2], [x1, y2]]))
    zones, seen = [], {}
    for _, name, polygon in sorted(picked, key=lambda p: p[0]):
        seen[name] = seen.get(name, 0) + 1
        zones.append({"name": name if seen[name] == 1 else f"{name} {seen[name]}", "polygon": polygon})
    return zones
