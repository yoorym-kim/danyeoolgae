-- R009 지표를 쉬운 문장으로 옮긴 설명. 지표를 다시 계산하면(P004 다시 지정) 행이 새로 생겨 함께 비워진다.
ALTER TABLE session_metrics ADD COLUMN narrative VARCHAR(1000);
