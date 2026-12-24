"""Z001 화면에서 찾은 물건을 구역으로 바꾸고, 요청을 받아 돌려준다."""
import json
import os

import requests

from app.api_client import ApiClient
from app.handler import handle_message
from app.zones import to_zones

SOFA, BED, CHAIR, BOWL = 57, 59, 56, 45


def test_z001_smaller_zone_comes_first_and_polygon_stays_inside_the_frame():
    zones = to_zones([(BED, 0.9, -0.01, 0.2, 0.6, 1.02), (SOFA, 0.8, 0.7, 0.5, 0.9, 0.8)])
    assert [z["name"] for z in zones] == ["소파", "침대"]
    assert zones[1]["polygon"] == [[0.0, 0.2], [0.6, 0.2], [0.6, 1.0], [0.0, 1.0]]


def test_z001_unsure_and_tiny_and_repeated_things_are_left_out():
    chairs = [(CHAIR, 0.6 + i / 100, 0.1 * i, 0.1, 0.1 * i + 0.2, 0.5) for i in range(4)]
    zones = to_zones([(SOFA, 0.3, 0, 0, 1, 1), (BED, 0.9, 0, 0, 0.05, 0.05), *chairs])
    assert [z["name"] for z in zones] == ["의자", "의자 2"]  # 앞에서부터 번호를 붙인다


def test_z001_bowl_zone_reaches_the_pet_standing_next_to_it():
    assert to_zones([(BOWL, 0.9, 0.4, 0.4, 0.5, 0.5)])[0]["polygon"][0] == [0.3, 0.3]


class FakeApi:
    def __init__(self, image=b"jpg"):
        self.image, self.calls = image, []

    def zone_image(self, sid):
        if self.image is None:
            raise RuntimeError("404")
        return self.image

    def zones(self, sid, zones): self.calls.append((sid, zones))
    def zones_failed(self, sid): self.calls.append((sid, "failed"))


BODY = json.dumps({"zoneSuggestionId": 3, "sessionId": 0, "objectKey": ""})


def test_z001_request_is_answered_once_and_image_is_removed():
    seen = []

    def suggest(path):
        assert open(path, "rb").read() == b"jpg"
        seen.append(path)
        return [{"name": "소파"}]

    api = FakeApi()
    assert handle_message(BODY, 1, api, None, None, None, None, suggest=suggest) is True
    assert api.calls == [(3, [{"name": "소파"}])] and not os.path.exists(seen[0])


def test_z001_failure_is_told_right_away_without_retry():
    api = FakeApi(image=None)
    assert handle_message(BODY, 1, api, None, None, None, None, suggest=None) is True
    assert api.calls == [(3, "failed")]


def test_z001_unknown_request_does_not_stop_the_worker():
    assert handle_message('{"newThing": 1}', 1, None, None, None, None, None) is True


def test_z001_worker_token_is_not_sent_to_storage():
    sent = []

    class Http:
        def get(self, url, headers=None, timeout=None):
            sent.append((url, headers))
            res = requests.Response()
            res.status_code, res._content = 200, b'{"data": {"imageUrl": "https://bucket/a.jpg"}}'
            return res

    ApiClient("http://api", "t", Http()).zone_image(3)
    assert sent == [("http://api/api/v1/internal/zone-suggestions/3", {"X-Worker-Token": "t"}), ("https://bucket/a.jpg", None)]
