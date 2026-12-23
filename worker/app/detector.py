"""V002 영상에서 반려동물을 찾아 추적한다(Ultralytics YOLO + ByteTrack). 모델·영상 라이브러리는 실제로 분석할 때만 불러온다."""
import os
from dataclasses import dataclass

SAMPLE_FPS = 5           # 초당 볼 프레임 수. 추적이 이어질 만큼 촘촘하고, 긴 영상도 처리할 만큼 성기게
SPECIES_CLASS = {"DOG": 16, "CAT": 15}  # COCO 클래스 번호
WEIGHTS = os.environ.get("YOLO_WEIGHTS", "yolo11s.pt")


@dataclass(frozen=True)
class Box:
    """한 순간의 한 마리. 좌표는 화면 크기를 1로 정규화한다."""
    track_id: int
    conf: float
    x1: float
    y1: float
    x2: float
    y2: float
    species: str = "DOG"

    @property
    def foot(self) -> tuple[float, float]:
        """구역 판정과 이동 계산에 쓰는 위치(박스 하단 중심)."""
        return (self.x1 + self.x2) / 2, self.y2


def track_pets(video_path: str, on_progress=lambda v: None, on_frame=lambda t, frame, boxes: None, species=("DOG",)):
    """프레임마다 on_frame(시각, 이미지, 박스)을 부르고, (영상 길이(초), [(시각(초), [Box])])를 돌려준다.
    세션에 등록한 종만 찾고, 없는 프레임도 빈 목록으로 남긴다."""
    import cv2
    from ultralytics import YOLO

    classes = [SPECIES_CLASS[s] for s in species]
    model = YOLO(WEIGHTS)
    cap = cv2.VideoCapture(video_path)
    if not cap.isOpened():
        raise ValueError("영상을 열 수 없습니다.")
    try:
        fps = cap.get(cv2.CAP_PROP_FPS) or 30
        total = cap.get(cv2.CAP_PROP_FRAME_COUNT)
        frames, index, t, next_at = [], 0, 0.0, 0.0
        while cap.grab():
            # 휴대폰 영상은 프레임 간격이 일정하지 않아 기록된 시각을 쓰고, 없으면 프레임 번호로 계산한다
            t = max(t, cap.get(cv2.CAP_PROP_POS_MSEC) / 1000 or index / fps)
            index += 1
            if t + 1e-6 < next_at:
                continue
            next_at = t + 1 / SAMPLE_FPS
            ok, frame = cap.retrieve()
            if not ok:
                continue
            boxes = _boxes(model.track(frame, persist=True, classes=classes, tracker="bytetrack.yaml", verbose=False)[0])
            frames.append((t, boxes))
            on_frame(t, frame, boxes)
            if total > 0:
                on_progress(min(index / total, 1.0))
        if not frames:
            raise ValueError("영상에서 프레임을 읽지 못했습니다.")
        return t + 1 / fps, frames
    finally:
        cap.release()


def _boxes(result) -> list[Box]:
    if result.boxes is None or result.boxes.id is None:
        return []
    names = {number: name for name, number in SPECIES_CLASS.items()}
    return [Box(int(i), float(c), *map(float, xy), names[int(k)]) for i, c, xy, k in
            zip(result.boxes.id.tolist(), result.boxes.conf.tolist(), result.boxes.xyxyn.tolist(), result.boxes.cls.tolist())]


def capture(video_path: str, shots: dict[str, tuple[float, Box | None]]) -> dict[str, bytes]:
    """{이름: (시각, 잘라 낼 박스 또는 None)} → {이름: JPEG}. 읽지 못한 장면은 뺀다."""
    import cv2

    cap = cv2.VideoCapture(video_path)
    out = {}
    try:
        for name, (at, box) in sorted(shots.items(), key=lambda s: s[1][0]):
            cap.set(cv2.CAP_PROP_POS_MSEC, at * 1000)
            ok, frame = cap.read()
            if not ok:
                continue
            h, w = frame.shape[:2]
            if box:
                frame = frame[int(max(box.y1, 0) * h):int(min(box.y2, 1) * h) + 1, int(max(box.x1, 0) * w):int(min(box.x2, 1) * w) + 1]
                h, w = frame.shape[:2]
            scale = min(1.0, 640 / max(h, w))
            if scale < 1:
                frame = cv2.resize(frame, (max(1, int(w * scale)), max(1, int(h * scale))), interpolation=cv2.INTER_AREA)
            ok, jpg = cv2.imencode(".jpg", frame, [cv2.IMWRITE_JPEG_QUALITY, 80])
            if ok:
                out[name] = jpg.tobytes()
        return out
    finally:
        cap.release()
