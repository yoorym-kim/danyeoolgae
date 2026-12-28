-- 추세 화면을 시연하려고 지어낸 지난 7주 기록을 한 계정의 강아지마다 넣는다. 실제 측정값이 아니다.
-- 이미 있는 기록과 영상은 건드리지 않는다. 같은 날 실제 기록이 있으면 그날은 건너뛴다. 다시 실행하면 지난번에 넣은 것만 지우고 새로 넣는다.
-- 영상은 없고(보관 기간이 지난 기록처럼 보인다) 알림도 만들지 않는다. 되돌리기: -v undo=1
-- 점수는 여기서 매기지 않는다. '학습 중' 표시를 일부러 어긋나게 넣어, API가 다시 뜰 때 실제 규칙으로 처음부터 매기게 한다(MetricsService.repair).
-- 실행: docs/deploy.md의 '지난 기록 채우기'
\set ON_ERROR_STOP on
\if :{?undo} \else \set undo 0 \endif
BEGIN;
SELECT set_config('demo.email', lower(:'email'), true), set_config('demo.undo', :'undo', true) \g /dev/null

DO $$
DECLARE
  home BIGINT; room BIGINT; pet RECORD; sid BIGINT; n INT; made INT; k INT := 0;
  today DATE := (now() AT TIME ZONE 'Asia/Seoul')::date;
  first DATE := date_trunc('week', today)::date - 49; -- 주간 추세가 보여 주는 8주의 첫 월요일
  d INT; w INT; day DATE; at TIMESTAMP; sev NUMERIC; len INT; calm INT; onset INT; late INT;
  t INT; e INT; i INT; ev JSONB; door INT; stay JSONB; dist NUMERIC; turns INT; bed TEXT; visible INT;
  mine BIGINT[];
  -- 주마다 불안한 정도(0~1). 앞이 7주 전. 처음에 불안하다가 점점 나아진다
  weeks NUMERIC[][] := ARRAY[
    [0.72, 0.82, 0.88, 0.82, 0.70, 0.56, 0.42],
    [0.56, 0.64, 0.66, 0.70, 0.60, 0.46, 0.32]];
BEGIN
  SELECT m.household_id INTO home FROM users u JOIN household_members m ON m.user_id = u.id
  WHERE lower(u.email) = current_setting('demo.email') AND u.deleted_at IS NULL;
  IF home IS NULL THEN RAISE EXCEPTION '이 이메일로 가입한 계정이 없습니다.'; END IF;

  SELECT coalesce(array_agg(s.id), '{}') INTO mine FROM sessions s
  WHERE s.household_id = home AND EXISTS (SELECT 1 FROM analysis_results r WHERE r.session_id = s.id AND r.idempotency_key = 'demo-history-' || s.id);
  DELETE FROM notifications WHERE session_id = ANY(mine);
  DELETE FROM share_links WHERE session_id = ANY(mine);
  DELETE FROM session_corrections WHERE session_id = ANY(mine);
  DELETE FROM track_assignments WHERE session_id = ANY(mine);
  DELETE FROM session_metrics WHERE session_id = ANY(mine);
  DELETE FROM analysis_results WHERE session_id = ANY(mine);
  DELETE FROM session_pets WHERE session_id = ANY(mine);
  DELETE FROM sessions WHERE id = ANY(mine);
  IF cardinality(mine) > 0 THEN RAISE NOTICE '지난번에 넣은 기록 %개를 지웠습니다.', cardinality(mine); END IF;

  IF current_setting('demo.undo') = '1' THEN
    -- 가장 이른 기록의 표시를 틀리게 해, API가 다시 뜰 때 남은 기록의 점수를 다시 매기게 한다
    UPDATE session_metrics SET learning = false WHERE id IN (
      SELECT DISTINCT ON (m.pet_id) m.id FROM session_metrics m JOIN sessions s ON s.id = m.session_id
      WHERE s.household_id = home AND m.anxiety_index IS NOT NULL AND m.habit_json IS NULL ORDER BY m.pet_id, s.started_at, s.id);
    RETURN;
  END IF;

  SELECT id INTO room FROM scenes WHERE household_id = home ORDER BY id LIMIT 1;
  IF room IS NULL THEN RAISE EXCEPTION '카메라/구역 관리에서 장소를 먼저 하나 만들어 주세요.'; END IF;

  FOR pet IN SELECT id, name FROM pets WHERE household_id = home AND species = 'DOG' AND deleted_at IS NULL ORDER BY id LOOP
    PERFORM setseed((ARRAY[0.89, 0.36, 0.21, 0.12])[1 + k % 4]);
    made := 0;
    FOR d IN REVERSE (today - first)..1 LOOP
      day := today - d;
      w := least(7, (day - first) / 7 + 1);
      -- 평소에는 한 주에 네 번, 일간 추세가 보이게 최근 2주는 거의 매일
      CONTINUE WHEN CASE WHEN d <= 14 THEN d % 7 = 3 ELSE (d + d / 7) % 7 IN (1, 3, 6) END;
      CONTINUE WHEN EXISTS (SELECT 1 FROM sessions s JOIN session_pets p ON p.session_id = s.id WHERE p.pet_id = pet.id AND s.started_at::date = day);
      at := day + CASE WHEN random() < 0.7 THEN time '08:20' ELSE time '17:30' END + make_interval(mins => (random() * 90)::int);
      sev := greatest(0.05, least(0.95, weeks[1 + k % 2][w] + (random() - 0.5) * 0.2
        + CASE WHEN random() < 0.2 THEN 0.22 ELSE 0 END)); -- 다섯 번에 한 번은 유난히 힘든 날
      len := (1800 + random() * 9000)::int;
      calm := greatest(90, (len * sev * 0.85)::int);
      -- 심하면 나가자마자, 나아지면 한참 쉰 뒤에 잠깐 서성인다
      onset := (len * greatest(0.01, (0.75 - sev) * 1.1))::int;
      bed := CASE WHEN random() < 0.6 THEN '소파' ELSE '러그' END;
      ev := '[]'; t := 0; dist := 0; turns := 0; i := 0; late := 0;
      WHILE t < len LOOP
        IF t < calm THEN
          e := least(calm, t + 40 + (random() * 160)::int);
          IF t >= onset THEN
            ev := ev || jsonb_build_object('trackId', 1, 'type', 'STATE', 'label', (ARRAY['PACING', 'STANDING', 'WALKING'])[1 + i % 3],
              'zone', CASE WHEN i % 3 = 2 THEN '거실' ELSE '현관' END, 'startSec', t, 'endSec', e);
            dist := dist + (e - t) / 60.0 * 1.3; turns := turns + ((e - t) / 60.0 * 3)::int;
          ELSE
            e := least(e, onset, t + 200);
            ev := ev || jsonb_build_object('trackId', 1, 'type', 'STATE', 'label', (ARRAY['WALKING', 'SITTING'])[1 + i % 2],
              'zone', '거실', 'startSec', t, 'endSec', e);
            dist := dist + (e - t) / 60.0 * 0.5; turns := turns + ((e - t) / 60.0)::int;
          END IF;
        ELSIF t >= onset AND onset > calm AND late = 0 THEN
          e := least(len, t + 60 + (random() * 120)::int); late := 1;
          ev := ev || jsonb_build_object('trackId', 1, 'type', 'STATE', 'label', 'PACING', 'zone', '현관', 'startSec', t, 'endSec', e);
          dist := dist + 2; turns := turns + 5;
        ELSE
          e := least(len, t + 600 + (random() * 1500)::int);
          IF onset > t AND onset > calm THEN e := least(e, onset); END IF;
          ev := ev || jsonb_build_object('trackId', 1, 'type', 'STATE', 'label', CASE WHEN i % 4 = 3 THEN 'SITTING' ELSE 'LYING' END,
            'zone', bed, 'startSec', t, 'endSec', e);
        END IF;
        t := e; i := i + 1;
      END LOOP;

      SELECT jsonb_object_agg(z, s) INTO stay FROM (SELECT x->>'zone' z, sum((x->>'endSec')::int - (x->>'startSec')::int) s FROM jsonb_array_elements(ev) x GROUP BY 1) q;
      door := coalesce((stay->>'현관')::int, 0);
      SELECT sum((x->>'endSec')::int - (x->>'startSec')::int) INTO visible FROM jsonb_array_elements(ev) x;
      -- 저장하는 지표는 MetricsCalculator와 같은 규칙으로 구간에서 구한다
      SELECT min((x->>'startSec')::int) INTO onset FROM jsonb_array_elements(ev) x
      WHERE x->>'label' = 'PACING' OR (x->>'zone' = '현관' AND x->>'label' IN ('STANDING', 'WALKING') AND (x->>'endSec')::int - (x->>'startSec')::int >= 60);
      SELECT min(a) INTO calm FROM (
        SELECT min(a) a, max(b) b FROM (
          SELECT a, b, c, count(*) FILTER (WHERE NOT c) OVER (ORDER BY a) g FROM (
            SELECT (x->>'startSec')::int a, (x->>'endSec')::int b, x->>'label' IN ('LYING', 'SITTING') c FROM jsonb_array_elements(ev) x) r) r
        WHERE c GROUP BY g) r WHERE b - a >= 300;

      INSERT INTO sessions(household_id, scene_id, mode, status, started_at, created_at, files_deleted_at, analyzed_at, progress, model_version, zones_json)
      VALUES (home, room, 'UPLOAD', 'ANALYZED', at, at, at, at + make_interval(secs => len + 600), 1, 'demo',
        '[{"name":"현관","origin":"MANUAL","polygon":[[0.04,0.12],[0.26,0.12],[0.26,0.72],[0.04,0.72]]},{"name":"소파","origin":"MANUAL","polygon":[[0.55,0.3],[0.95,0.3],[0.95,0.62],[0.55,0.62]]},{"name":"러그","origin":"MANUAL","polygon":[[0.32,0.68],[0.84,0.68],[0.84,0.95],[0.32,0.95]]}]')
      RETURNING id INTO sid;
      INSERT INTO session_pets(session_id, pet_id) VALUES (sid, pet.id);
      INSERT INTO analysis_results(session_id, idempotency_key, model_version, duration_sec, created_at, payload)
      VALUES (sid, 'demo-history-' || sid, 'demo', len, at + make_interval(secs => len + 600), jsonb_build_object(
        'tracks', jsonb_build_array(jsonb_build_object('trackId', 1, 'distance', round(dist, 1), 'turns', turns)), 'events', ev,
        'placeStats', (SELECT jsonb_agg(jsonb_build_object('trackId', 1, 'zone', key, 'seconds', value::int)) FROM jsonb_each_text(stay)))::text);
      INSERT INTO session_metrics(session_id, pet_id, duration_sec, visible_sec, calm_after_sec, anxiety_onset_sec, door_zone_ratio, pacing_score,
        anxiety_index, grade, learning, zone_stay_json, created_at)
      VALUES (sid, pet.id, len, visible, calm, onset, door::float / len,
        least(1, 0.5 * round(dist, 1) / (len / 60.0) + 0.5 * turns / (len / 60.0) / 2), 0, 'STABLE', true, stay::text, at + make_interval(secs => len + 600));
      made := made + 1;
    END LOOP;
    k := k + 1;
    RAISE NOTICE '강아지 %번: 지난 기록 %개를 넣었습니다.', k, made;
  END LOOP;
  IF k = 0 THEN RAISE EXCEPTION '등록한 강아지가 없습니다.'; END IF;
END $$;
COMMIT;
