// 로컬 화면 확인용 시연 데이터. 실제 분석 결과가 아니라 지어낸 값이다.
// 백엔드를 local 프로필로 띄운 뒤 실행: node infra/local-demo.mjs
// 리포트에서 영상 구간 재생까지 보려면 30분 안팎의 mp4를 함께 준다: node infra/local-demo.mjs 영상.mp4
import { readFile, stat } from 'node:fs/promises'

const HOST = 'http://127.0.0.1:8080'
const API = `${HOST}/api/v1`
const VIDEO = process.argv[2]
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

/** local 프로필의 임시 폴더 저장소에 올리고 ETag를 돌려준다. */
async function putFile(url, body) {
  const res = await fetch(HOST + url, { method: 'PUT', body })
  if (!res.ok) throw new Error(`PUT ${url} → ${res.status}`)
  return res.headers.get('etag')
}

/** 근거 장면 자리에 넣는 그림. 실제 워커는 영상에서 캡처한 사진을 올린다. */
function scene({ label, startSec, zone }) {
  const lying = label === 'LYING' || label === 'SITTING'
  const [x, y] = zone === '러그' ? [430, 285] : [150, lying ? 275 : 235]
  const time = `${String(Math.floor(startSec / 60)).padStart(2, '0')}:${String(startSec % 60).padStart(2, '0')}`
  return `<svg xmlns="http://www.w3.org/2000/svg" width="640" height="360" viewBox="0 0 640 360"><rect width="640" height="360" fill="#e9dff1"/><rect y="250" width="640" height="110" fill="#d6c8e6"/>
<rect x="50" y="50" width="130" height="215" rx="6" fill="#6d435a"/><circle cx="160" cy="160" r="6" fill="#ffe6e8"/><ellipse cx="430" cy="310" rx="150" ry="28" fill="#ff6978" opacity=".55"/>
<g transform="translate(${x} ${y})" fill="#f3dcc0"><ellipse cx="0" cy="${lying ? 8 : 0}" rx="58" ry="${lying ? 20 : 26}"/><circle cx="-56" cy="${lying ? 0 : -24}" r="24"/><path d="M-72 ${lying ? -14 : -38}l4-26 18 16zM52 ${lying ? 4 : -8}q26-10 24-30" stroke="#d9ad7c" stroke-width="8" stroke-linecap="round" fill="#d9ad7c"/>
${lying ? '' : '<path d="M-36 18v38M-14 22v36M20 22v36M42 16v40" stroke="#f3dcc0" stroke-width="13" stroke-linecap="round"/>'}<circle cx="-64" cy="${lying ? -3 : -27}" r="4" fill="#340068"/></g>
${label === 'PACING' ? '<path d="M240 205h70m0 0-16-12m16 12-16 12M310 255h-70m0 0 16-12m-16 12 16 12" stroke="#340068" stroke-width="5" fill="none" stroke-linecap="round" stroke-linejoin="round"/>' : ''}
<text x="620" y="40" text-anchor="end" font-family="sans-serif" font-size="22" fill="#340068">시연용 그림 ${time}</text></svg>`
}

/** 며칠 전 오전 10시(한국 시각). 시간대 표시 없이 보낸다. */
const daysAgo = (n) => new Date(Date.now() + 9 * 3600e3 - n * 86400e3).toISOString().slice(0, 10) + 'T10:00:00'

async function upload(sceneId, petIds, days) {
  const { sessionId } = await call('POST', '/sessions', { sceneId, petIds, mode: 'UPLOAD', plannedMinutes: 30, startedAt: daysAgo(days) })
  // 영상을 주지 않으면 재생할 수 없는 빈 파일로 상태만 만든다
  const video = VIDEO ? await readFile(VIDEO) : Buffer.from('demo')
  const { partSize, totalParts } = await call('POST', `/sessions/${sessionId}/upload`, { contentType: 'video/mp4', sizeBytes: video.length })
  const parts = []
  for (let n = 1; n <= totalParts; n++) {
    const { urls } = await call('POST', `/sessions/${sessionId}/upload/part-urls`, { partNumbers: [n] })
    parts.push({ partNumber: n, etag: await putFile(urls[0].url, video.subarray((n - 1) * partSize, n * partSize)) })
  }
  await call('POST', `/sessions/${sessionId}/upload/complete`, { parts })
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
  for (const e of tracks.flatMap((t) => t.events)) {
    e.snapshotKey = `sessions/${id}/evidence/${e.trackId}-${e.startSec}.svg`
    await putFile(`/api/v1/local-storage/${e.snapshotKey}`, scene(e))
  }
  await worker('POST', id, 'analysis-start')
  await worker('POST', id, 'analysis-result', {
    idempotencyKey: `demo-${id}`, modelVersion: 'demo', durationSec: DURATION,
    tracks: tracks.map((t) => t.summary), events: tracks.flatMap((t) => t.events),
    placeStats: tracks.flatMap((t) => t.placeStats),
  })
}

async function main() {
  if (VIDEO) await stat(VIDEO).catch(() => { throw new Error(`영상을 찾을 수 없습니다: ${VIDEO}`) })
  try {
    await call('POST', '/auth/signup', { email: EMAIL, password: PASSWORD, nickname: '시연용' })
  } catch (e) {
    if (e.message.includes('→ 409')) throw new Error('시연 데이터가 이미 있습니다. 새로 만들려면 백엔드를 껐다 켜세요.')
    throw e
  }
  token = (await call('POST', '/auth/login', { email: EMAIL, password: PASSWORD })).accessToken
  const { petId } = await call('POST', '/pets', { name: '보리', species: 'DOG', breed: '시바견', birthDate: '2021-04-12', weightKg: 9.2, neutered: true, sex: 'MALE' })
  const { petId: chocoId } = await call('POST', '/pets', { name: '초코', species: 'DOG', breed: '푸들', birthDate: '2023-09-03', weightKg: 4.6, neutered: false, sex: 'FEMALE' })
  for (const [id, file] of [[petId, 'bori'], [chocoId, 'choco']]) {
    const res = await fetch(`${API}/pets/${id}/photo`, {
      method: 'PUT', headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'image/png' }, body: await readFile(new URL(`demo/${file}.png`, import.meta.url)),
    })
    if (!res.ok) throw new Error(`사진 등록 → ${res.status}`)
  }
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
