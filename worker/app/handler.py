"""큐 메시지 한 건을 처리한다. 네트워크·모델은 주입받아 테스트할 수 있게 한다."""
import json
import logging
import os
import tempfile
import time

log = logging.getLogger("worker")


def handle_message(body: str, receive_count: int, api, download, upload, analyze, version_of, max_attempts: int = 3, suggest=None) -> bool:
    """처리를 마쳤으면(성공 또는 최종 실패 보고) True, 큐가 다시 전달하게 둘 때 False."""
    msg = json.loads(body)
    if "zoneSuggestionId" in msg:
        return suggest_zones(int(msg["zoneSuggestionId"]), api, suggest)
    if "sessionId" not in msg:  # 이 워커보다 새로운 API가 보낸 요청. 꺼지지 않고 넘어간다
        log.warning("모르는 요청이라 넘어감: %s", sorted(msg))
        return True
    session_id = int(msg["sessionId"])
    object_key = msg["objectKey"]
    path = None

    def save_image(name: str, jpg: bytes) -> str:
        key = f"sessions/{session_id}/{name}"
        upload(key, jpg)
        return key

    try:
        session = api.start(session_id)
        path = download(object_key)
        started = time.monotonic()
        species = session.get("species") or ["DOG"]  # 종을 보내지 않던 API와도 맞춘다
        model_version = version_of(species)
        result = analyze(path, session["zones"], session["petCount"], lambda v: api.progress(session_id, v), save_image, species)
        # 같은 세션·같은 모델 버전의 재처리는 같은 키라서 서버가 중복을 무시한다
        api.result(session_id, f"{session_id}:{model_version}:{object_key}", model_version, result)
        log.info("세션 %s 분석 완료: 영상 %s초, 분석 %.0f초", session_id, result["durationSec"], time.monotonic() - started)
        return True
    except Exception as e:  # noqa: BLE001 - 어떤 실패든 보고하고 재전달 여부를 결정한다
        log.exception("세션 %s 분석 실패", session_id)
        try:
            api.failure(session_id, f"{type(e).__name__}: {e}", receive_count)
        except Exception:  # noqa: BLE001
            log.exception("실패 보고도 실패")
        # 최종 시도면 메시지를 지워 큐에서 빼고(서버가 FAILED 처리), 아니면 재전달에 맡긴다
        return receive_count >= max_attempts
    finally:
        if path and os.path.exists(path):  # 집 안 영상을 분석 서버에 남기지 않는다
            os.remove(path)


def suggest_zones(suggestion_id: int, api, suggest) -> bool:
    """화면에서 구역을 찾아 보낸다. 보호자가 화면 앞에서 기다리므로 실패해도 다시 시도하지 않고 바로 알린다."""
    path = None
    try:
        image = api.zone_image(suggestion_id)
        with tempfile.NamedTemporaryFile(suffix=".jpg", delete=False) as f:
            path = f.name
            f.write(image)
        found = suggest(path)
        api.zones(suggestion_id, found)
        log.info("구역 제안 %s 완료: %s곳", suggestion_id, len(found))
    except Exception:  # noqa: BLE001 - 어떤 실패든 보고한다
        log.exception("구역 제안 %s 실패", suggestion_id)
        try:
            api.zones_failed(suggestion_id)
        except Exception as e:  # noqa: BLE001 - 이미 지운 요청이면 404
            log.warning("구역 제안 %s 실패를 알리지 못함: %s", suggestion_id, type(e).__name__)
    finally:
        if path and os.path.exists(path):
            os.remove(path)
    return True
