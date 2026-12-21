import json

from app.handler import handle_message


class FakeApi:
    def __init__(self):
        self.calls = []

    def start(self, sid): self.calls.append(("start", sid))
    def progress(self, sid, v): self.calls.append(("progress", sid, v))
    def result(self, sid, key, mv, payload): self.calls.append(("result", sid, key, mv))
    def failure(self, sid, reason, attempt): self.calls.append(("failure", sid, attempt))


BODY = json.dumps({"sessionId": 7, "objectKey": "sessions/7/a.mp4"})


def test_success_reports_start_progress_result():
    api = FakeApi()

    def analyze(path, report):
        report(0.5)
        return {"tracks": [], "events": [], "placeStats": []}

    done = handle_message(BODY, 1, api, lambda k: "/tmp/x", analyze, "v1")
    assert done is True
    assert [c[0] for c in api.calls] == ["start", "progress", "result"]
    assert api.calls[-1][2] == "7:v1:sessions/7/a.mp4"  # 재처리 시 같은 멱등 키


def test_failure_is_reported_and_retried_until_last_attempt():
    api = FakeApi()

    def boom(path, report):
        raise RuntimeError("oom")

    assert handle_message(BODY, 1, api, lambda k: "/tmp/x", boom, "v1") is False  # 재전달에 맡김
    assert handle_message(BODY, 3, api, lambda k: "/tmp/x", boom, "v1") is True   # 마지막 시도: 큐에서 제거
    assert [c for c in api.calls if c[0] == "failure"] == [("failure", 7, 1), ("failure", 7, 3)]


def test_unimplemented_analyzer_fails_loudly():
    from app import analyzer
    api = FakeApi()
    handle_message(BODY, 1, api, lambda k: "/tmp/x", analyzer.analyze, analyzer.MODEL_VERSION)
    assert api.calls[-1][0] == "failure"  # 결과를 꾸며내지 않는다
