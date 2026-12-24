-- N005 알림 종류별 켜기/끄기. 기존 사용자는 모두 켜진 상태로 둔다.
ALTER TABLE users ADD COLUMN notify_analysis BOOLEAN DEFAULT TRUE NOT NULL;
ALTER TABLE users ADD COLUMN notify_deviation BOOLEAN DEFAULT TRUE NOT NULL;
