import importlib.util
import io
import json
import pathlib
import zipfile

path = pathlib.Path(__file__).parent.parent / "scripts" / "label_stats.py"
spec = importlib.util.spec_from_file_location("label_stats", path)
label_stats = importlib.util.module_from_spec(spec)
spec.loader.exec_module(label_stats)


def label(action, abnormal):
    meta = {"species": "DOG", "owner": {"situation": "혼자"}, "inspect": {"action": action, "abnormalAction": abnormal, "emotion": "불안"}}
    return json.dumps({"metadata": meta, "annotations": [{"keypoints": {"1": {"x": 77123}}}]}, ensure_ascii=False)


def test_V003_압축을_풀지_않고_라벨을_집계한다(tmp_path):
    inner = io.BytesIO()
    with zipfile.ZipFile(inner, "w") as z:
        z.writestr("c.json", label("앉기", "유"))
    with zipfile.ZipFile(tmp_path / "[라벨]DOG.zip", "w") as z:
        z.writestr("a/a.json", label("앉기", "무"))
        z.writestr("a/깨짐.json", "{")
        z.writestr("a/a.mp4", b"0")
        z.writestr("nested.zip", inner.getvalue())
    (tmp_path / "b.json").write_text(label("걷거나 뜀", "무"), encoding="utf-8")
    (tmp_path / "원천.zip.part0").write_bytes(b"0")
    (tmp_path / "손상.zip").write_bytes(b"not a zip")
    before = sorted(p.name for p in tmp_path.iterdir())

    stats = label_stats.scan(tmp_path)
    text = label_stats.report(stats)

    assert stats.total == 3
    assert "| DOG | 앉기 | 2 | 66.7% |" in text
    assert "| DOG | 유 | 1 | 33.3% |" in text
    assert "JSONDecodeError 1" in text
    assert "## 종 × 폴더 × 행동" in text
    assert "| DOG | DOG | 앉기 | 2 | 66.7% |" in text  # 폴더는 zip 이름에서 온다
    assert "| DOG | (없음) | 걷거나 뜀 | 1 | 33.3% |" in text
    assert "분할 파일" in text and "열 수 없음: BadZipFile" in text
    assert "`metadata.inspect.abnormalAction`" in text
    assert "77123" not in text  # 개별 라벨 값은 나오지 않는다
    assert sorted(p.name for p in tmp_path.iterdir()) == before


def test_V003_필드가_없으면_없음으로_센다(tmp_path):
    (tmp_path / "a.json").write_text('{"metadata": {"species": "DOG"}}', encoding="utf-8")
    text = label_stats.report(label_stats.scan(tmp_path))
    assert "| DOG | (없음) | 1 | 100.0% |" in text
