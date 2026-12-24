-- V001 구역을 다시 볼 때 깔아 줄 장면 사진
ALTER TABLE scenes ADD COLUMN image_key VARCHAR(255);
-- E002 외출 하나의 리포트도 링크로 공유한다. 기간 리포트 링크는 report_id, 외출 리포트 링크는 session_id와 pet_id를 쓴다
ALTER TABLE share_links ALTER COLUMN report_id DROP NOT NULL;
ALTER TABLE share_links ADD COLUMN session_id BIGINT REFERENCES sessions(id);
ALTER TABLE share_links ADD COLUMN pet_id BIGINT REFERENCES pets(id);
CREATE INDEX idx_share_links_session ON share_links(session_id);
