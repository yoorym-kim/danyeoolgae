-- M001 가입 직후에는 닉네임이 없다. 반려견 등록 다음 단계에서 받는다.
ALTER TABLE users ALTER COLUMN nickname DROP NOT NULL;
