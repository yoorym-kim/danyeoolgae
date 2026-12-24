-- R008 고양이의 불안지수에 쓰는 값(쉼, 숨음, 활동량, 그루밍). 강아지와 화면에 절반도 보이지 않은 기록은 null.
ALTER TABLE session_metrics ADD COLUMN habit_json TEXT;
