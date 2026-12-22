// 로컬 화면 확인용 시연 데이터. 실제 분석 결과가 아니라 지어낸 값이다.
// 백엔드를 local 프로필로 띄운 뒤 실행: node infra/local-demo.mjs
const API = 'http://127.0.0.1:8080/api/v1'
const EMAIL = 'demo@example.com'
const PASSWORD = 'Demo1234!'
const DURATION = 1800
let token

async function call(method, path, body, headers = {}) {
  const res = await fetch(API + path, {
    method,
    headers: { ...(body && { 'Content-Type': 'application/json' }), ...(token && { Authorization: `Bearer ${token}` }), ...headers },
    body: body && JSON.stringify(body),
  }).catch(() => { throw new Error('백엔드(127.0.0.1:8080)에 연결할 수 없습니다. 먼저 백엔드를 실행하세요.') })
  const json = await res.json().catch(() => ({}))
  if (!res.ok) throw Object.assign(new Error(`${method} ${path} → ${res.status} ${json.code ?? ''} ${json.message ?? ''}`), { code: json.code })
  return json.data
}
const worker = (method, id, path, body) =>
  call(method, `/internal/sessions/${id}/${path}`, body, { 'X-Worker-Token': 'local-worker-token' })

/** 며칠 전 오전 10시(한국 시각). 시간대 표시 없이 보낸다. */
const daysAgo = (n) => new Date(Date.now() + 9 * 3600e3 - n * 86400e3).toISOString().slice(0, 10) + 'T10:00:00'

async function upload(sceneId, petIds, days) {
  const { sessionId } = await call('POST', '/sessions', { sceneId, petIds, mode: 'UPLOAD', plannedMinutes: 30, startedAt: daysAgo(days) })
  const { uploadId } = await call('POST', `/sessions/${sessionId}/upload`, { contentType: 'video/mp4', sizeBytes: 1000 })
  await call('POST', `/sessions/${sessionId}/upload/complete`, { parts: [{ partNumber: 1, etag: `etag-${uploadId}-1` }] })
  return sessionId
}

/** calm: 누워 쉬기 시작한 시각(초), pacing: 서성인 구간(초), door: 현관 체류(초) */
function track(trackId, { calm, pacing, door, turns }) {
  const events = [{ trackId, type: 'STATE', label: 'WALKING', startSec: 0, endSec: pacing ? pacing[0] : calm, zone: '거실' }]
  if (pacing) events.push({ trackId, type: 'STATE', label: 'PACING', startSec: pacing[0], endSec: pacing[1], zone: '현관' })
  if (pacing && pacing[1] < calm) events.push({ trackId, type: 'STATE', label: 'SITTING', startSec: pacing[1], endSec: calm, zone: '현관' })
  events.push({ trackId, type: 'STATE', label: 'LYING', startSec: calm, endSec: DURATION, zone: '러그' })
  const placeStats = [{ trackId, zone: '현관', seconds: door }, { trackId, zone: '러그', seconds: DURATION - calm }]
  return { summary: { trackId, distance: turns / 2, turns }, events, placeStats }
}

/** 아이 한 마리당 결과 하나. 트랙 번호는 1부터 붙인다. */
async function analyze(id, ...results) {
  const tracks = results.map((r, i) => track(i + 1, r))
  await worker('POST', id, 'analysis-start')
  await worker('POST', id, 'analysis-result', {
    idempotencyKey: `demo-${id}`, modelVersion: 'demo', durationSec: DURATION,
    tracks: tracks.map((t) => t.summary), events: tracks.flatMap((t) => t.events),
    placeStats: tracks.flatMap((t) => t.placeStats),
  })
}

async function main() {
  try {
    await call('POST', '/auth/signup', { email: EMAIL, password: PASSWORD, nickname: '시연용' })
  } catch (e) {
    if (e.message.includes('→ 409')) throw new Error('시연 데이터가 이미 있습니다. 새로 만들려면 백엔드를 껐다 켜세요.')
    throw e
  }
  token = (await call('POST', '/auth/login', { email: EMAIL, password: PASSWORD })).accessToken
  const { petId } = await call('POST', '/pets', { name: '보리', species: 'DOG' })
  const { petId: chocoId } = await call('POST', '/pets', { name: '초코', species: 'DOG' })
  const { sceneId } = await call('POST', '/scenes', { name: '거실' })
  await call('PUT', `/scenes/${sceneId}/zones`, { zones: [
    { name: '현관', polygon: [[0.02, 0.1], [0.28, 0.1], [0.28, 0.75], [0.02, 0.75]], origin: 'MANUAL' },
    { name: '러그', polygon: [[0.45, 0.55], [0.95, 0.55], [0.95, 0.95], [0.45, 0.95]], origin: 'MANUAL' },
  ] })

  const visits = [
    [26, { calm: 1100, pacing: [240, 700], door: 620, turns: 120 }],
    [22, { calm: 1000, pacing: [300, 720], door: 560, turns: 110 }],
    [19, { calm: 950, pacing: [360, 700], door: 500, turns: 100 }],
    [15, { calm: 700, pacing: [420, 620], door: 340, turns: 70 }],
    [12, { calm: 520, pacing: [420, 500], door: 240, turns: 50 }],
    [8, { calm: 400, door: 150, turns: 35 }],
    [5, { calm: 300, door: 120, turns: 25 }],
    [2, { calm: 1500, pacing: [120, 1200], door: 1100, turns: 160 }], // 평소보다 나쁜 날 → 이탈 알림
  ]
  for (const [days, result] of visits) await analyze(await upload(sceneId, [petId], days), result)

  // 두 마리 세션: 하나는 지정까지 마치고, 하나는 화면에서 지정해 볼 수 있게 남겨 둔다
  const pair = [{ calm: 450, door: 160, turns: 30 }, { calm: 800, pacing: [200, 600], door: 420, turns: 80 }]
  const assigned = await upload(sceneId, [petId, chocoId], 4)
  await analyze(assigned, ...pair)
  await call('PUT', `/sessions/${assigned}/tracks/pets`, { assignments: [{ trackId: 1, petId }, { trackId: 2, petId: chocoId }] })
  await analyze(await upload(sceneId, [petId, chocoId], 3), ...pair)

  const failed = await upload(sceneId, [petId], 1)
  await worker('POST', failed, 'analysis-start')
  await worker('POST', failed, 'analysis-failure', { reason: 'DECODE_ERROR', attempt: 3 })
  const running = await upload(sceneId, [petId], 0.5)
  await worker('POST', running, 'analysis-start')
  await worker('PUT', running, 'progress', { progress: 0.4 })

  console.log(`시연 데이터를 만들었습니다(지어낸 값).\n  주소: http://localhost:5173\n  이메일: ${EMAIL}\n  비밀번호: ${PASSWORD}`)
}
main().catch((e) => { console.error(e.message); process.exitCode = 1 })
