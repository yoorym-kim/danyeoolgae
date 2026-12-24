-- R009 쉬운 설명의 문장 규칙을 바꿔, 예전 규칙으로 만든 문장을 비운다. 리포트에서 버튼을 누르면 다시 만든다.
UPDATE session_metrics SET narrative = NULL;
