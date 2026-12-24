-- R007 다음 외출 제안 규칙. 아이마다 다르게 둘 수 있다. 기본값은 지금까지 쓰던 값이다.
ALTER TABLE pets ADD COLUMN rule_success INT DEFAULT 3 NOT NULL;
ALTER TABLE pets ADD COLUMN rule_increase_minutes INT DEFAULT 5 NOT NULL;
ALTER TABLE pets ADD COLUMN rule_updated_at TIMESTAMP;
