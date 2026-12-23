import pathlib
import sys

# 학습 스크립트끼리는 같은 폴더의 모듈로 불러온다(python scripts/x.py로 실행할 때와 같게)
sys.path.insert(0, str(pathlib.Path(__file__).parent.parent / "scripts"))
