"""탐지 추가 학습의 자료 고르기와 채점 (V002)."""
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).parent.parent / "scripts"))
import detector_train as dt


def box(image, kind="/m/01yrx", group="0"):
    return {"ImageID": image, "LabelName": kind, "XMin": "0.1", "YMin": "0.2", "XMax": "0.5", "YMax": "0.6", "IsGroupOf": group, "IsDepiction": "0"}


def test_V002_무리가_섞인_사진과_확인되지_않은_빈_사진은_쓰지_않는다():
    said = [{"ImageID": i, "LabelName": "/m/01yrx", "Confidence": c} for i, c in (("e", "0"), ("p", "1"), ("p", "0"), ("a", "0"))]
    said += [{"ImageID": i, "LabelName": "/m/02crq1", "Confidence": c} for i, c in (("h", "1"), ("a", "1"), ("n", "0"))]
    picked, alike, home = dt.choose([box("a"), box("b"), box("b", group="1"), box("c", "/m/0bt9lr")], said, 10, 10)
    assert picked == {"a": [(0, 0.1, 0.2, 0.5, 0.6)], "c": [(1, 0.1, 0.2, 0.5, 0.6)]}
    assert alike == ["e"] and home == ["h"]


def test_V002_라벨을_저장했다_읽어도_같고_화면_밖은_자른다(tmp_path):
    (tmp_path / "x.txt").write_text(dt.to_yolo([(1, -0.2, 0.0, 0.5, 0.4), (0, 0.3, 0.3, 0.3, 0.9)]), encoding="utf-8")
    assert dt.read_label(tmp_path / "x.txt") == [(1, *map(pytest.approx, (0.0, 0.0, 0.5, 0.4)))]


def test_V002_같은_종이고_절반_넘게_겹쳐야_찾은_것으로_센다():
    truth = [(0, 0.0, 0.0, 0.5, 0.5), (0, 0.6, 0.6, 1.0, 1.0)]
    assert dt.match(truth, [(0, 0.9, 0.0, 0.0, 0.5, 0.45), (0, 0.8, 0.0, 0.0, 0.5, 0.5)]) == [True, False]  # 한 라벨은 한 번만
    assert dt.match(truth, [(1, 0.9, 0.0, 0.0, 0.5, 0.5), (0, 0.9, 0.0, 0.0, 0.2, 0.2)]) == [False, False]


def test_V002_차이의_범위는_같은_사진끼리_짝지어_구한다():
    pytest.importorskip("numpy")
    row = lambda hit, extra: {"cat": 1, "cat_hit": hit, "dog": 0, "dog_hit": 0, "extra": extra}
    base, new = [row(i % 2, 1) for i in range(40)], [row(1, 0) for _ in range(40)]
    r = dt.compare(base, new, times=200)
    assert r["cat_found"]["base"] == 0.5 and r["cat_found"]["diff"] == 0.5 and r["cat_found"]["range"][0] > 0.2
    assert r["dog_found"] is None and r["extra_per_image"]["new"] == 0


def test_V002_두_크기에서_찾은_네모는_종마다_확실한_것만_남긴다():
    from detector_merge import merge

    small = [(1, 0.6, 0.0, 0.0, 0.5, 0.5)]
    large = [(1, 0.9, 0.0, 0.0, 0.5, 0.48), (1, 0.4, 0.7, 0.7, 0.8, 0.8), (0, 0.3, 0.0, 0.0, 0.5, 0.5)]
    assert merge(small, large) == [large[0], large[1], large[2]]  # 겹친 강아지는 하나, 떨어진 강아지와 다른 종은 그대로


def test_V002_큰_크기에서만_찾은_네모에만_더_높은_신뢰도를_요구한다():
    from detector_merge import raise_cut

    small = [(1, 0.3, 0.0, 0.0, 0.5, 0.5)]
    same, sure, unsure = (1, 0.4, 0.0, 0.0, 0.5, 0.48), (0, 0.7, 0.7, 0.7, 0.8, 0.8), (0, 0.4, 0.1, 0.8, 0.2, 0.9)
    assert raise_cut(small, [same, sure, unsure], 0.55) == [sure, same]  # 둘 다 찾은 강아지는 그대로, 혼자 찾은 낮은 것만 뺀다
    assert raise_cut(small, [], 0.55) == small
