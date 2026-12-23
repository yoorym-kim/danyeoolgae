import json

from app.handler import handle_message


class FakeApi:
    def __init__(self):
        self.calls = []

    def start(self, sid):
        self.calls.append(("start", sid))
        return {"zones": [{"name": "현관", "polygon": [[0, 0], [1, 0], [1, 1]]}], "petCount": 1}

    def progress(self, sid, v): self.calls.append(("progress", sid, v))
    def result(self, sid, key, mv, payload): self.calls.append(("result", sid, key, mv))
    def failure(self, sid, reason, attempt): self.calls.append(("failure", sid, attempt))


BODY = json.dumps({"sessionId": 7, "objectKey": "sessions/7/a.mp4"})


def test_success_passes_zones_saves_images_and_removes_video(tmp_path, caplog):
    caplog.set_level("INFO", logger="worker")
    api, saved = FakeApi(), {}
    video = tmp_path / "a.mp4"
    video.write_bytes(b"v")

    def analyze(path, zones, pet_count, report, save_image):
        assert (zones[0]["name"], pet_count) == ("현관", 1)
        report(0.5)
        assert save_image("evidence/1-0.jpg", b"jpg") == "sessions/7/evidence/1-0.jpg"
        return {"durationSec": 60, "tracks": [], "events": [], "placeStats": []}

    assert handle_message(BODY, 1, api, lambda k: str(video), saved.__setitem__, analyze, "v1") is True
    assert [c[0] for c in api.calls] == ["start", "progress", "result"]
    assert api.calls[-1][2] == "7:v1:sessions/7/a.mp4"  # 재처리 시 같은 멱등 키
    assert saved == {"sessions/7/evidence/1-0.jpg": b"jpg"}
    assert not video.exists()  # 원본은 분석 서버에 남기지 않는다
    assert "세션 7 분석 완료: 영상 60초" in caplog.text


def test_failure_is_reported_and_retried_until_last_attempt(tmp_path):
    api = FakeApi()
    video = tmp_path / "a.mp4"

    def download(key):
        video.write_bytes(b"v")
        return str(video)

    def boom(*args):
        raise RuntimeError("oom")

    assert handle_message(BODY, 1, api, download, None, boom, "v1") is False  # 재전달에 맡김
    assert not video.exists()
    assert handle_message(BODY, 3, api, download, None, boom, "v1") is True   # 마지막 시도: 큐에서 제거
    assert [c for c in api.calls if c[0] == "failure"] == [("failure", 7, 1), ("failure", 7, 3)]
