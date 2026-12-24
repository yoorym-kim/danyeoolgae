-- 탈퇴한 가구 하나(외출 100번)를 지우는 시간. DataCleanup.purge와 같은 순서이며 끝에 되돌린다.
\timing on
BEGIN;
DO $$
DECLARE h bigint := 777; t timestamptz := clock_timestamp();
BEGIN
  DELETE FROM notifications WHERE household_id = h;
  DELETE FROM share_links WHERE report_id IN (SELECT id FROM share_reports WHERE household_id = h);
  DELETE FROM share_reports WHERE household_id = h;
  DELETE FROM track_assignments WHERE session_id IN (SELECT id FROM sessions WHERE household_id = h);
  DELETE FROM session_metrics WHERE session_id IN (SELECT id FROM sessions WHERE household_id = h);
  DELETE FROM analysis_results WHERE session_id IN (SELECT id FROM sessions WHERE household_id = h);
  DELETE FROM session_pets WHERE session_id IN (SELECT id FROM sessions WHERE household_id = h);
  DELETE FROM sessions WHERE household_id = h;
  RAISE NOTICE '세션까지 %', clock_timestamp() - t;
  DELETE FROM zones WHERE scene_id IN (SELECT id FROM scenes WHERE household_id = h);
  DELETE FROM scenes WHERE household_id = h;
  DELETE FROM pets WHERE household_id = h;
  DELETE FROM household_members WHERE household_id = h;
  DELETE FROM households WHERE id = h;
  RAISE NOTICE '전체 %', clock_timestamp() - t;
END $$;
ROLLBACK;
