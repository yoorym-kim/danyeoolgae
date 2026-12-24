-- M001 대소문자만 다른 이메일로 두 번 가입하지 못하게 소문자로 맞춘다. 이미 둘 다 있으면 그대로 둔다.
UPDATE users SET email = LOWER(email)
WHERE email <> LOWER(email) AND LOWER(email) NOT IN (SELECT u.email FROM users u WHERE u.email IS NOT NULL);
-- M002 이용약관에 동의한 시각. 이 열이 생기기 전에 가입했으면 비어 있다.
ALTER TABLE users ADD COLUMN terms_agreed_at TIMESTAMP;
-- P003 몸무게를 소수점 둘째 자리까지 받는다.
ALTER TABLE pets ALTER COLUMN weight_kg SET DATA TYPE NUMERIC(5,2);
