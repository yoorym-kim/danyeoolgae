"""API 서버 내부 엔드포인트 호출(analysis-start / progress / analysis-result / analysis-failure)."""
import requests


class ApiClient:
    def __init__(self, base: str, token: str, session=None):
        self.base = base
        self.headers = {"X-Worker-Token": token}
        self.http = session or requests

    def _url(self, session_id: int, path: str) -> str:
        return f"{self.base}/api/v1/internal/sessions/{session_id}/{path}"

    def start(self, session_id: int) -> dict:
        """분석에 필요한 구역 좌표(zones)와 마릿수(petCount)를 받는다."""
        res = self.http.post(self._url(session_id, "analysis-start"), headers=self.headers, timeout=30)
        res.raise_for_status()
        return res.json()["data"]

    def progress(self, session_id: int, value: float) -> None:
        self.http.put(self._url(session_id, "progress"), headers=self.headers,
                      json={"progress": value}, timeout=30).raise_for_status()

    def result(self, session_id: int, idempotency_key: str, model_version: str, payload: dict) -> None:
        body = {"idempotencyKey": idempotency_key, "modelVersion": model_version, **payload}
        self.http.post(self._url(session_id, "analysis-result"), headers=self.headers,
                       json=body, timeout=60).raise_for_status()

    def failure(self, session_id: int, reason: str, attempt: int) -> None:
        self.http.post(self._url(session_id, "analysis-failure"), headers=self.headers,
                       json={"reason": reason[:500], "attempt": attempt}, timeout=30).raise_for_status()
