-- 부하 시험용으로 지어낸 데이터(C008). 빈 DB에 API를 한 번 띄워 표를 만든 뒤 넣는다. 배포한 DB에는 넣지 않는다.
-- 가구 2,000개가 외출을 100번씩 기록한 상태(세션 20만 개). 비밀번호는 모두 Demo1234!
\set ON_ERROR_STOP on
BEGIN;
INSERT INTO users(id, email, password_hash, nickname, created_at)
SELECT g, 'load' || g || '@example.com', :'hash', '부하' || g, now() FROM generate_series(1, 2000) g;
INSERT INTO households(id, name, created_at) SELECT g, '가구' || g, now() FROM generate_series(1, 2000) g;
INSERT INTO household_members(household_id, user_id, role) SELECT g, g, 'OWNER' FROM generate_series(1, 2000) g;
INSERT INTO pets(id, household_id, name, species, created_at)
SELECT g, (g + 1) / 2, '아이' || g, 'DOG', now() FROM generate_series(1, 4000) g;
INSERT INTO scenes(id, household_id, name, created_at) SELECT g, g, '거실', now() FROM generate_series(1, 2000) g;
INSERT INTO zones(scene_id, name, origin, polygon_json)
SELECT g, z, 'MANUAL', '[[0.1,0.1],[0.4,0.1],[0.4,0.6],[0.1,0.6]]' FROM generate_series(1, 2000) g, unnest(ARRAY['현관', '러그']) z;

-- 세션 번호가 가구마다 이어지지 않고 섞이도록 회차를 먼저 돈다(실제로 쌓이는 순서)
INSERT INTO sessions(id, household_id, scene_id, mode, status, planned_minutes, started_at, created_at, object_key, upload_id, content_type, size_bytes, part_size, total_parts, progress, model_version)
SELECT (n - 1) * 2000 + h, h, h, 'UPLOAD', 'ANALYZED', 30, t, t, 'sessions/' || ((n - 1) * 2000 + h) || '/v.mp4', 'u', 'video/mp4', 500000000, 10485760, 48, 1, 'v1'
FROM generate_series(1, 100) n, generate_series(1, 2000) h, LATERAL (SELECT now()::timestamp - make_interval(days => 101 - n, mins => h % 600) t) x;
INSERT INTO session_pets(session_id, pet_id) SELECT s.id, s.household_id * 2 - (s.id / 2000) % 2 FROM sessions s ORDER BY s.id;
INSERT INTO session_metrics(session_id, pet_id, duration_sec, visible_sec, calm_after_sec, anxiety_onset_sec, door_zone_ratio, pacing_score, anxiety_index, grade, learning, baseline_json, zone_stay_json, created_at)
SELECT p.session_id, p.pet_id, 1800, 1700, 300 + (i * 13) % 900, 120 + (i * 7) % 600, i / 200.0, i / 150.0, i, CASE WHEN i < 35 THEN 'STABLE' WHEN i < 60 THEN 'MILD' ELSE 'ANXIOUS' END, false,
  '{"calmDelay":{"mean":0.4,"std":0.1},"onsetEarliness":{"mean":0.4,"std":0.1},"doorZoneRatio":{"mean":0.2,"std":0.1},"pacingScore":{"mean":0.3,"std":0.1}}',
  '{"현관":' || i * 6 || ',"러그":' || 1200 - i * 6 || '}', now()
FROM session_pets p, LATERAL (SELECT (p.session_id * 37 % 90)::int i) x ORDER BY p.session_id;
-- 외출 하나에 상태 구간 60개
INSERT INTO analysis_results(session_id, idempotency_key, model_version, duration_sec, created_at, payload)
SELECT s.id, 'load-' || s.id, 'v1', 1800, now(),
  '{"tracks":[{"trackId":1,"distance":30.0,"turns":60}],"placeStats":[{"trackId":1,"zone":"현관","seconds":300},{"trackId":1,"zone":"러그","seconds":900}],"events":['
  || (SELECT string_agg('{"trackId":1,"type":"STATE","label":"' || (ARRAY['WALKING','SITTING','LYING','PACING','STILL'])[1 + (s.id + e) % 5] || '","startSec":' || e * 30 || ',"endSec":' || e * 30 + 30
     || ',"zone":"' || CASE WHEN (s.id + e) % 3 = 0 THEN '현관' ELSE '러그' END || '","snapshotKey":"sessions/' || s.id || '/evidence/1-' || e * 30 || '.jpg"}', ',') FROM generate_series(0, 59) e) || ']}'
FROM sessions s ORDER BY s.id;
INSERT INTO outbox(type, payload, created_at, published) SELECT 'ANALYSIS_REQUESTED', '{"sessionId":' || id || ',"objectKey":"' || object_key || '"}', created_at, true FROM sessions ORDER BY id;
INSERT INTO notifications(user_id, household_id, type, session_id, pet_id, is_read, created_at)
SELECT s.household_id, s.household_id, 'ANALYSIS_DONE', s.id, p.pet_id, s.id % 20 <> 0, s.created_at FROM sessions s JOIN session_pets p ON p.session_id = s.id ORDER BY s.id;
SELECT setval(pg_get_serial_sequence(t, 'id'), (xpath('/row/m/text()', query_to_xml('select max(id) m from ' || t, true, true, '')))[1]::text::bigint)
FROM unnest(ARRAY['users', 'households', 'pets', 'scenes', 'sessions']) t;
COMMIT;
ANALYZE;
