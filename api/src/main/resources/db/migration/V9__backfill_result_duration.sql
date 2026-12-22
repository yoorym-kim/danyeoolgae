-- P004: 길이를 저장하기 전의 결과는 지표 행의 길이를 옮긴다. 지정을 모두 해제해 행이 지워져도 같은 길이로 다시 계산한다.
UPDATE analysis_results SET duration_sec =
    (SELECT MAX(m.duration_sec) FROM session_metrics m WHERE m.session_id = analysis_results.session_id)
WHERE duration_sec IS NULL;
