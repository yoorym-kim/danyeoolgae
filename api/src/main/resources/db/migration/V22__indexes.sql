-- C008 부하 시험에서 표 전체를 읽던 곳(docs/load-test.md). 기록이 쌓일수록 느려진다.
-- 2초마다 보내지 않은 분석 요청을 찾는다
CREATE INDEX idx_outbox_pending ON outbox(published, id);
-- 세션, 장면, 아이를 지울 때 가리키는 행이 남았는지 외래 키마다 확인한다
CREATE INDEX idx_notifications_session ON notifications(session_id);
CREATE INDEX idx_session_pets_pet ON session_pets(pet_id);
CREATE INDEX idx_track_assignments_pet ON track_assignments(pet_id);
CREATE INDEX idx_sessions_scene ON sessions(scene_id);
