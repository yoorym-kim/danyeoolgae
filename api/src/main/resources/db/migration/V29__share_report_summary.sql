-- E001 기간 리포트를 전문가가 빨리 읽도록 정리한 문장(이슈 54). 소유자가 만들면 채워지고 공유 링크에도 나온다.
ALTER TABLE share_reports ADD COLUMN summary VARCHAR(1000);
