"""API 서버 내부 엔드포인트 호출(analysis-start / progress / analysis-result / analysis-failure)."""
import logging
import time

import requests

log = logging.getLogger("worker")

# API가 다시 뜨는 동안(자동 배포 포함) 기다리는 간격(초). 받는 쪽이 같은 요청을 중복으로 처리하지 않아 다시 보내도 된다
RETRY_WAITS = (2, 5, 10, 20, 30)


def _temporary(e: requests.RequestException) -> bool:
    """잠깐 끊긴 것으로 보고 다시 시도할 오류. 4xx는 다시 보내도 같다."""
    if e.response is not None:
        return e.response.status_code >= 500
    return isinstance(e, (requests.ConnectionError, requests.Timeout))


class ApiClient:
    def __init__(self, base: str, token: str, session=None, sleep=time.sleep):
        self.base = base
        self.headers = {"X-Worker-Token": token}
        self.http = session or requests
        self.sleep = sleep

    def _post(self, session_id: int, path: str, timeout: int, **kwargs):
        return self._send("post", self._url(session_id, path), f"세션 {session_id} {path}", timeout, **kwargs)

    def _send(self, method: str, url: str, what: str, timeout: int, **kwargs):
        for wait in (*RETRY_WAITS, None):
            try:
                res = getattr(self.http, method)(url, headers=self.headers, timeout=timeout, **kwargs)
                res.raise_for_status()
                return res
            except requests.RequestException as e:
                if wait is None or not _temporary(e):
                    raise
                log.warning("%s 전송 실패, %s초 뒤 다시 보냄: %s", what, wait, type(e).__name__)
                self.sleep(wait)

    def _url(self, session_id: int, path: str) -> str:
        return f"{self.base}/api/v1/internal/sessions/{session_id}/{path}"

    def start(self, session_id: int) -> dict:
        """분석에 필요한 구역 좌표(zones), 마릿수(petCount), 종(species)을 받는다."""
        return self._post(session_id, "analysis-start", 30).json()["data"]

    def progress(self, session_id: int, value: float) -> None:
        """진행률은 놓쳐도 다음 값이 덮어쓰므로, 잠깐 끊긴 것으로 분석을 멈추지 않는다. 세션이 사라졌으면(404) 멈춘다."""
        try:
            self.http.put(self._url(session_id, "progress"), headers=self.headers,
                          json={"progress": value}, timeout=10).raise_for_status()
        except requests.RequestException as e:
            if not _temporary(e):
                raise
            log.warning("세션 %s 진행률을 보내지 못함: %s", session_id, type(e).__name__)

    def result(self, session_id: int, idempotency_key: str, model_version: str, payload: dict) -> None:
        body = {"idempotencyKey": idempotency_key, "modelVersion": model_version, **payload}
        self._post(session_id, "analysis-result", 60, json=body)

    def failure(self, session_id: int, reason: str, attempt: int) -> None:
        self._post(session_id, "analysis-failure", 30, json={"reason": reason[:500], "attempt": attempt})

    def _zones(self, method: str, suggestion_id: int, path: str = "", **kwargs):
        return self._send(method, f"{self.base}/api/v1/internal/zone-suggestions/{suggestion_id}{path}", f"구역 제안 {suggestion_id}", 30, **kwargs)

    def zone_image(self, suggestion_id: int) -> bytes:
        """구역을 찾을 화면. 저장소 주소에는 워커 토큰을 보내지 않는다."""
        url = self._zones("get", suggestion_id).json()["data"]["imageUrl"]
        res = self.http.get(url if url.startswith("http") else self.base + url, timeout=30)  # 로컬 저장소는 경로만 준다
        res.raise_for_status()
        return res.content

    def zones(self, suggestion_id: int, zones: list[dict]) -> None:
        self._zones("post", suggestion_id, "/result", json={"zones": zones})

    def zones_failed(self, suggestion_id: int) -> None:
        self._zones("post", suggestion_id, "/failure")
