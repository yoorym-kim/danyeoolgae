-- M002 카카오로 가입한 사용자는 이메일과 비밀번호가 없다. 둘 중 하나로는 반드시 찾을 수 있어야 한다.
ALTER TABLE users ALTER COLUMN email DROP NOT NULL;
ALTER TABLE users ALTER COLUMN password_hash DROP NOT NULL;
ALTER TABLE users ADD COLUMN kakao_id BIGINT;
ALTER TABLE users ADD CONSTRAINT uq_users_kakao_id UNIQUE (kakao_id);
ALTER TABLE users ADD CONSTRAINT ck_users_login CHECK ((email IS NOT NULL AND password_hash IS NOT NULL) OR kakao_id IS NOT NULL);
