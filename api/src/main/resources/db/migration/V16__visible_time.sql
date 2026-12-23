-- R009 아이가 화면에 보인 시간(초). 이 열이 생기기 전에 분석한 기록은 null.
ALTER TABLE session_metrics ADD COLUMN visible_sec INT;
