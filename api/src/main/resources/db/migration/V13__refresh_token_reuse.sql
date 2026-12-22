-- M002 이미 바꾼 토큰이 다시 오면 훔친 토큰으로 보고 그 계정의 토큰을 모두 지운다
ALTER TABLE refresh_tokens ADD COLUMN revoked_at TIMESTAMP;
CREATE INDEX idx_refresh_tokens_user ON refresh_tokens(user_id);
