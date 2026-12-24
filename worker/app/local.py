"""AWS 없이 내 PC의 백엔드(local 프로필)로 영상 하나를 분석해 보낸다. 화면에서 업로드를 마친 세션에 쓴다.

  python -m app.local <세션 번호> <영상 파일>
  python -m app.local zones <구역 제안 번호>
"""
import json
import os
import shutil
import sys
import tempfile

import requests

from . import analyzer, zones
from .api_client import ApiClient
from .handler import handle_message, suggest_zones

BASE = os.environ.get("API_BASE_URL", "http://127.0.0.1:8080")


def main(session_id: str, video: str) -> bool:
    def copy(_key: str) -> str:  # 처리가 끝나면 지우므로 원본이 아니라 복사본을 준다
        path = os.path.join(tempfile.mkdtemp(), "video" + os.path.splitext(video)[1])
        return shutil.copy(video, path)

    def upload(key: str, jpg: bytes) -> None:
        requests.put(f"{BASE}/api/v1/local-storage/{key}", data=jpg, timeout=30).raise_for_status()

    api = ApiClient(BASE, os.environ.get("WORKER_API_TOKEN", "local-worker-token"))
    return handle_message(json.dumps({"sessionId": session_id, "objectKey": os.path.basename(video)}), 1, api, copy, upload,
                          analyzer.analyze, analyzer.model_version)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    if sys.argv[1] == "zones":
        suggest_zones(int(sys.argv[2]), ApiClient(BASE, os.environ.get("WORKER_API_TOKEN", "local-worker-token")), zones.suggest)
        sys.exit()
    ok = main(sys.argv[1], sys.argv[2])
    print("분석 결과를 보냈습니다. 화면을 새로 고쳐 확인하세요." if ok else "분석에 실패했습니다. 위 오류를 확인하세요.")
    sys.exit(0 if ok else 1)
