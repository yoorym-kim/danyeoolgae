"""AI Hub 반려동물 영상(dataSetSn=59)의 종별 행동 폴더와 학습용 분류 (V003, 이슈 #13 #26).

폴더 이름은 데이터의 zip 이름과 같다. 개의 분류 순서는 이미 학습한 가중치와 묶여 있으므로 바꾸지 않는다.
고양이의 묶음은 초안이다. 라벨 집계의 "폴더 × 행동" 표로 폴더 뜻을 확인한 뒤 확정한다.
"""
FOLDERS = {
    "DOG": {
        "WALKRUN": "걷기·뛰기",
        "LYING": "눕기", "BODYLOWER": "눕기",
        "SIT": "앉기",
        "TURN": "돌기",
        "BODYSCRATCH": "긁기",
        "BODYSHAKE": "기타", "FEETUP": "기타", "FOOTUP": "기타", "HEADING": "기타",
        "MOUNTING": "기타", "TAILING": "기타", "TAILLOW": "기타",
    },
    "CAT": {
        "WALKRUN": "걷기·뛰기",
        "LYING": "눕기", "LAYDOWN": "눕기", "GETDOWN": "눕기",
        "SITDOWN": "앉기",
        "GROOMING": "그루밍",
        "ARCH": "기타", "ARMSTRETCH": "기타", "FOOTPUSH": "기타", "HEADING": "기타",
        "ROLL": "기타", "TAILING": "기타",
    },
}
ORDER = {
    "DOG": ["걷기·뛰기", "눕기", "앉기", "돌기", "긁기", "기타"],
    "CAT": ["걷기·뛰기", "눕기", "앉기", "그루밍", "기타"],
}


def add_species(parser):
    parser.add_argument("--species", choices=sorted(FOLDERS), default="DOG", help="데이터의 종 폴더(기본 DOG)")
