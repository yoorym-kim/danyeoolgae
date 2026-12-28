-- E001 공유 링크에 담을 대표 장면. 소유자가 고른 장면의 외출 번호와 구간만 저장하고 사진 주소는 열 때마다 새로 만든다
ALTER TABLE share_links ADD COLUMN clips_json TEXT;
