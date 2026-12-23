-- V001 이 외출의 영상 화면에 맞춰 정한 구역([{name, origin, polygon}]). null이면 장면의 구역을 쓴다.
ALTER TABLE sessions ADD COLUMN zones_json TEXT;
