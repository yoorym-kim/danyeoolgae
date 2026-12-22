-- M003 탈퇴한 계정과 가구는 30일 뒤 행까지 지운다. 그동안은 로그인과 조회를 막는다.
ALTER TABLE users ADD COLUMN deleted_at TIMESTAMP;
ALTER TABLE households ADD COLUMN deleted_at TIMESTAMP;
-- S008 저장소에서 영상과 캡처를 지운 시각. 이벤트와 지표는 남는다.
ALTER TABLE sessions ADD COLUMN files_deleted_at TIMESTAMP;
