-- P003 삭제한 아이는 목록에서 빼되, 지난 리포트가 이름·사진을 계속 쓰도록 행은 남긴다.
ALTER TABLE pets ADD COLUMN deleted_at TIMESTAMP;
