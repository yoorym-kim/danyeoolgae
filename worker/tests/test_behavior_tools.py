"""학습 결과 비교, 라벨 확인, 예약 실행 (V003, 이슈 #68)"""
import csv
import json
import pathlib
import subprocess
import sys

import pytest

np = pytest.importorskip("numpy")
sys.path.insert(0, str(pathlib.Path(__file__).parent.parent / "scripts"))
import behavior_compare as bc  # noqa: E402
import behavior_queue as bq  # noqa: E402

CLASSES = ["걷기·뛰기", "눕기", "앉기", "기타"]


def save(path, clips, order=None):
    """clips: {(폴더, 클립): (정답, [구간마다 눕기 확률])}"""
    rows = [(f, c, k * 2000, CLASSES.index(label), p) for (f, c), (label, ps) in clips.items() for k, p in enumerate(ps)]
    rows = [rows[i] for i in order] if order is not None else rows
    np.savez(path, classes=np.array(CLASSES), labels=np.array([r[3] for r in rows]), start=np.array([r[2] for r in rows]),
             probs=np.array([[0, r[4], 0, 1 - r[4]] for r in rows], dtype=np.float32),
             folder=np.array([r[0] for r in rows]), clip=np.array([r[1] for r in rows]),
             path=np.array([f"{r[0]}_{r[1]}_{r[2]}" for r in rows]))
    return str(path)


def fake(tmp_path, name, bias, seed=0, order=None):
    rng = np.random.default_rng(seed)
    clips = {("LYING" if i % 2 else "HEADING", str(i)): ("눕기" if i % 2 else "기타",
             list(np.clip((0.6 if i % 2 else 0.4) + rng.normal(0, 0.15) + bias + rng.normal(0, 0.05, 6), 0, 1))) for i in range(200)}
    return save(tmp_path / name, clips, order)


def test_V003_같은_모델끼리는_차이가_없고_파일의_줄_순서는_상관없다(tmp_path):
    a = fake(tmp_path, "a.npz", 0)
    b = fake(tmp_path, "b.npz", 0, order=np.random.default_rng(1).permutation(1200))
    r = bc.compare([bc.Run(a)], [bc.Run(b)], draws=200)
    assert r["diff"]["precision"] == {"value": 0, "low": 0, "high": 0} and r["keeps_original"]
    assert r["base"]["ap"] == pytest.approx(r["new"]["ap"])


def test_V003_더_자주_답한_것뿐이면_같은_재현율에서는_정밀도가_같다(tmp_path):
    r = bc.compare([bc.Run(fake(tmp_path, "a.npz", 0))], [bc.Run(fake(tmp_path, "b.npz", 0.1))], draws=300)
    assert r["diff"]["precision"]["high"] < 0 < r["diff"]["recall"]["low"] and not r["keeps_original"]
    assert r["new"]["same_recall"]["precision"] == pytest.approx(r["base"]["same_recall"]["precision"], abs=0.02)
    assert "95% 구간" in bc.table(r)
    cut = r["new"]["same_recall"]["cut"]
    fixed = bc.compare([bc.Run(str(tmp_path / "a.npz"))], [bc.Run(str(tmp_path / "b.npz"), cut=cut)], draws=100)
    assert fixed["new"]["recall"] == pytest.approx(r["base"]["recall"], abs=0.02)


def test_V003_앞뒤_두_구간까지_평균하고_뺀_폴더는_세지_않는다(tmp_path):
    path = save(tmp_path / "a.npz", {("SIT", "1"): ("앉기", [1, 1, 0, 1, 1]), ("HEADING", "2"): ("기타", [1])})
    assert bc.Run(path).pred.tolist() == [True] * 6
    assert len(bc.Run(path, ["HEADING"]).key) == 5


def test_V003_다른_구간을_평가한_파일은_비교하지_않는다(tmp_path):
    a, b = save(tmp_path / "a.npz", {("SIT", "1"): ("앉기", [1])}), save(tmp_path / "b.npz", {("SIT", "2"): ("앉기", [1])})
    with pytest.raises(SystemExit):
        bc.compare([bc.Run(a)], [bc.Run(b)])


class Fake:
    """학습·평가 명령 대신 결과 파일만 만든다."""

    def __init__(self, fail=0):
        self.fail, self.calls = fail, []

    def __call__(self, cmd, **_):
        self.calls.append(cmd)
        if self.fail:
            self.fail -= 1
            return subprocess.CompletedProcess(cmd, 1)
        if cmd[2] == "train":
            for f in ("best.pt", "epoch_03.pt"):
                (pathlib.Path(cmd[4]) / f).touch()
        else:
            pathlib.Path(cmd[cmd.index("--out") + 1]).touch()
        return subprocess.CompletedProcess(cmd, 0)


def test_V003_예약_실행은_실패하면_이어서_다시_하고_끝난_것은_건너뛴다(tmp_path):
    job, waits = {"name": "a", "strips": "s", "args": ["--seed", "13"]}, []
    (tmp_path / "a").mkdir()
    (tmp_path / "a" / "epoch_02.pt").touch()
    run = Fake(fail=1)
    assert bq.run_job(job, str(tmp_path), run, waits.append) == "끝남"
    assert waits == [bq.WAIT_SEC] and run.calls[1][-1].endswith("epoch_02.pt")
    assert len(run.calls) == 2 + 4 and all("test" not in c for c in run.calls)
    assert bq.run_job(job, str(tmp_path), run, waits.append) == "끝남" and len(run.calls) == 6


def test_V003_예약_실행은_세_번_실패하면_넘어가고_필요한_파일이_없으면_건너뛴다(tmp_path):
    run = Fake(fail=9)
    assert bq.run_job({"name": "a", "strips": "s"}, str(tmp_path), run, lambda _: None).startswith("실패")
    assert len(run.calls) == bq.TRIES
    assert bq.run_job({"name": "b", "strips": "s", "needs": str(tmp_path / "x")}, str(tmp_path), run).startswith("건너뜀")
    evaluated = Fake()
    bq.run_job({"name": "c", "strips": "s", "evaluate": "v1/best.pt"}, str(tmp_path), evaluated)
    assert [c[2] for c in evaluated.calls] == ["eval"] * 4


def test_V003_라벨_확인지는_라벨을_숨기고_집계해_뺄_폴더를_정한다(tmp_path):
    Image = pytest.importorskip("PIL.Image")
    import behavior_label_sheet as sheet
    rows = []
    for folder, cls in (("HEADING", "기타"), ("FEETUP", "기타"), ("LYING", "눕기"), ("SIT", "앉기")):
        for i in range(12):
            Image.new("RGB", (1792, 224)).save(tmp_path / f"{folder}{i}.jpg")
            rows.append({"split": "val", "folder": folder, "class": cls, "clip": str(i), "window_start_ms": 0, "path": f"{folder}{i}.jpg"})
    with open(tmp_path / "index.csv", "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, rows[0])
        w.writeheader()
        w.writerows(rows)
    np.savez(tmp_path / "p.npz", classes=np.array(CLASSES), labels=np.array([CLASSES.index(r["class"]) for r in rows]),
             probs=np.eye(4)[[1] * 48], path=np.array([r["path"] for r in rows]))
    out = tmp_path / "sheet"
    sheet.main(["make", str(tmp_path), str(out), "--probs", str(tmp_path / "p.npz")])
    page = (out / "sheet.html").read_text(encoding="utf-8")
    assert "HEADING" not in page and "기타" not in page
    key = list(csv.DictReader(open(out / "key.csv", encoding="utf-8")))
    assert [sum(r["why"] == w for r in key) for w in ("random", "wrong", "control")] == [20, 4, 20]
    with open(tmp_path / "answers.csv", "w", encoding="utf-8-sig") as f:
        f.write("id,answer\n" + "\n".join(f"{r['id']},{'서거나 움직임' if r['folder'] == 'FEETUP' else '누움'}" for r in key))
    r = sheet.main(["score", str(out), str(tmp_path / "answers.csv")])
    assert r["exclude"] == ["HEADING"] and r["control"]["share"] == 1 and r["folders"]["FEETUP"]["share"] == 0
