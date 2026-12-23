"""V001 긴 분석 중에 API나 큐가 잠깐 끊겨도(배포 포함) 분석을 잃지 않는지 확인한다."""
import pytest
import requests
from botocore.exceptions import ClientError

from app import main
from app.api_client import RETRY_WAITS, ApiClient


class FakeHttp:
    """차례로 돌려줄 값: 예외면 던지고, 숫자면 그 상태 코드로 답한다."""

    def __init__(self, *replies):
        self.replies, self.sent = list(replies), []

    def _next(self, url, **kwargs):
        self.sent.append((url.rsplit("/", 1)[1], kwargs.get("json")))
        r = self.replies.pop(0)
        if isinstance(r, Exception):
            raise r
        res = requests.Response()
        res.status_code, res._content = r, b'{"data": {"zones": [], "petCount": 1}}'
        return res

    post = put = _next


def client(*replies):
    waits = []
    http = FakeHttp(*replies)
    return ApiClient("http://api", "t", http, waits.append), http, waits


def test_v001_result_is_sent_again_after_api_restart():
    api, http, waits = client(requests.ConnectionError(), 502, 200)
    api.result(7, "key", "v1", {"durationSec": 60})
    assert [body["idempotencyKey"] for _, body in http.sent] == ["key"] * 3  # 같은 키라 서버가 중복을 무시한다
    assert waits == [2, 5]


def test_v001_gives_up_after_the_last_wait():
    api, http, waits = client(*[requests.Timeout()] * (len(RETRY_WAITS) + 1))
    with pytest.raises(requests.Timeout):
        api.start(7)
    assert waits == list(RETRY_WAITS)


def test_v001_rejected_request_is_not_repeated():
    api, http, waits = client(409)
    with pytest.raises(requests.HTTPError):
        api.start(7)
    assert len(http.sent) == 1 and waits == []


def test_v001_missed_progress_does_not_stop_analysis_but_deleted_session_does():
    api, http, _ = client(requests.ConnectionError(), 503, 404)
    api.progress(7, 0.1)
    api.progress(7, 0.2)
    with pytest.raises(requests.HTTPError):  # 탈퇴했거나 영상을 지운 세션
        api.progress(7, 0.3)
    assert len(http.sent) == 3


class FakeSqs:
    def __init__(self, denied=False):
        self.denied, self.deleted, self.delayed = denied, [], []

    def receive_message(self, **_):
        return {"Messages": [{"Body": "b", "ReceiptHandle": "r", "Attributes": {"ApproximateReceiveCount": "2"}}]}

    def delete_message(self, ReceiptHandle, **_):
        self.deleted.append(ReceiptHandle)

    def change_message_visibility(self, VisibilityTimeout, **_):
        if self.denied:
            raise ClientError({"Error": {"Code": "AccessDenied"}}, "ChangeMessageVisibility")
        self.delayed.append(VisibilityTimeout)


def test_v001_done_message_is_deleted_and_failed_one_comes_back_soon():
    sqs, counts = FakeSqs(), []
    main.poll(sqs, "q", lambda body, count: counts.append(count) or True)
    assert (sqs.deleted, sqs.delayed, counts) == (["r"], [], [2])
    sqs = FakeSqs()
    main.poll(sqs, "q", lambda body, count: False)
    assert (sqs.deleted, sqs.delayed) == ([], [main.RETRY_SEC])


def test_v001_missing_permission_leaves_message_in_queue():
    sqs = FakeSqs(denied=True)
    main.poll(sqs, "q", lambda body, count: False)
    assert sqs.deleted == []


def test_v001_worker_keeps_running_when_queue_is_unreachable(monkeypatch):
    class Stop(Exception):
        pass

    calls = []

    def poll(*_):
        calls.append(1)
        if len(calls) == 2:
            raise Stop
        raise ClientError({"Error": {"Code": "ServiceUnavailable"}}, "ReceiveMessage")

    for k in ("API_BASE_URL", "WORKER_API_TOKEN", "SQS_QUEUE_URL", "S3_BUCKET"):
        monkeypatch.setenv(k, "x")
    monkeypatch.setattr(main.boto3, "client", lambda *a, **k: None)
    monkeypatch.setattr(main.time, "sleep", lambda s: None)
    monkeypatch.setattr(main, "poll", poll)
    with pytest.raises(Stop):
        main.run()
    assert len(calls) == 2
