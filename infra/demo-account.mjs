// 테스트 계정에 반려동물, 길이가 다른 영상, 분석 결과를 넣는다. 모두 지어낸 값이고 영상에도 "시연용 영상"이라고 적혀 있다.
// 사이트에서 가입만 하고 반려동물은 등록하지 않은 계정에 쓴다.
//   node infra/demo-account.mjs <시연 자료 폴더> [API 주소]
// 시연 자료 폴더에는 demo.json과 mp4가 있다. 영상은 레포에 올리지 않아 따로 받는다.
// 분석 결과는 워커 대신 이 스크립트가 바로 보낸다. 그 뒤 실제 워커가 같은 요청을 받아도 서버가 거절해 결과는 바뀌지 않는다.
import { readFile } from 'node:fs/promises'
import { join } from 'node:path'
import { createInterface } from 'node:readline'

const [DIR, HOST = 'http://127.0.0.1:8080'] = process.argv.slice(2)
let token

/** 값을 묻는다. 비밀 값은 화면과 명령 기록에 남지 않게 감춘다. 자동 실행에는 환경 변수를 쓴다. */
function ask(question, env, secret = false) {
  if (process.env[env]) return Promise.resolve(process.env[env])
  return new Promise((done) => {
    const rl = createInterface({ input: process.stdin, output: process.stdout, terminal: true })
    rl.question(question, (answer) => { rl.close(); if (secret) console.log(); done(answer.trim()) })
    if (secret) rl._writeToOutput = () => {}
  })
}

async function call(method, path, body, headers = {}) {
  const res = await fetch(`${HOST}/api/v1${path}`, {
    method,
    headers: { ...(body && { 'Content-Type': 'application/json' }), ...(token && { Authorization: `Bearer ${token}` }), ...headers },
    body: body && JSON.stringify(body),
  })
  const json = await res.json().catch(() => ({}))
  if (!res.ok) throw new Error(`${method} ${path} → ${res.status} ${json.code ?? ''} ${json.message ?? ''}`)
  return json.data
}

/** n일 전의 정해진 시각(한국 시각). 시간대 표시 없이 보낸다. */
const startedAt = (daysAgo, time) => `${new Date(Date.now() + 9 * 3600e3 - daysAgo * 86400e3).toISOString().slice(0, 10)}T${time}:00`

async function upload(sessionId, file) {
  const video = await readFile(join(DIR, file))
  const { partSize, totalParts } = await call('POST', `/sessions/${sessionId}/upload`, { contentType: 'video/mp4', sizeBytes: video.length })
  const parts = []
  for (let n = 1; n <= totalParts; n++) {
    const { urls } = await call('POST', `/sessions/${sessionId}/upload/part-urls`, { partNumbers: [n] })
    const res = await fetch(new URL(urls[0].url, HOST), { method: 'PUT', body: video.subarray((n - 1) * partSize, n * partSize) })
    if (!res.ok) throw new Error(`${file} 올리기 → ${res.status}`)
    parts.push({ partNumber: n, etag: res.headers.get('etag') })
  }
  return parts
}

function resultOf(visit, sessionId) {
  const tracks = visit.tracks.map((t, i) => ({ trackId: i + 1, distance: t.distance, turns: t.turns }))
  const events = [], placeStats = []
  visit.tracks.forEach((t, i) => {
    const stay = {}
    for (const [label, zone, startSec, endSec] of t.events) {
      events.push({ trackId: i + 1, type: 'STATE', label, startSec, endSec, zone })
      stay[zone] = (stay[zone] ?? 0) + endSec - startSec
    }
    for (const [startSec, endSec] of t.abnormal) events.push({ trackId: i + 1, type: 'ABNORMAL', label: 'ABNORMAL', startSec, endSec })
    for (const [zone, seconds] of Object.entries(stay)) placeStats.push({ trackId: i + 1, zone, seconds })
  })
  return { idempotencyKey: `demo-account-${sessionId}`, modelVersion: 'demo', durationSec: visit.durationSec, tracks, events, placeStats }
}

async function main() {
  if (!DIR) throw new Error('사용법: node infra/demo-account.mjs <시연 자료 폴더> [API 주소]')
  const demo = JSON.parse(await readFile(join(DIR, 'demo.json'), 'utf8'))
  const email = await ask('테스트 계정 이메일: ', 'DEMO_EMAIL')
  const password = await ask('비밀번호(화면에 보이지 않습니다): ', 'DEMO_PASSWORD', true)
  const worker = { 'X-Worker-Token': await ask('WORKER_API_TOKEN(화면에 보이지 않습니다): ', 'WORKER_API_TOKEN', true) }
  token = (await call('POST', '/auth/login', { email, password })).accessToken
  const old = await call('GET', '/pets')
  if ((old.pets ?? old).length) throw new Error('이미 반려동물이 있는 계정입니다. 실제 기록과 섞이지 않게 새로 가입한 계정을 쓰세요.')

  const petIds = []
  for (const p of demo.pets) petIds.push((await call('POST', '/pets', { ...p, species: 'DOG' })).petId)
  const { sceneId } = await call('POST', '/scenes', { name: '거실' })
  await call('PUT', `/scenes/${sceneId}/zones`, { zones: demo.zones.map((z) => ({ ...z, origin: 'MANUAL' })) })

  for (const [i, visit] of demo.visits.entries()) {
    const ids = visit.tracks.map((t) => petIds[t.pet])
    const { sessionId } = await call('POST', '/sessions', { sceneId, petIds: ids, mode: 'UPLOAD', startedAt: startedAt(visit.daysAgo, visit.time) })
    const parts = await upload(sessionId, visit.file)
    token = (await call('POST', '/auth/login', { email, password })).accessToken // 올리는 동안 만료되지 않게 새로 받는다
    await call('POST', `/sessions/${sessionId}/upload/complete`, { parts })
    await call('POST', `/internal/sessions/${sessionId}/analysis-start`, null, worker)
    await call('POST', `/internal/sessions/${sessionId}/analysis-result`, resultOf(visit, sessionId), worker)
    if (ids.length > 1 && visit.assigned) {
      await call('PUT', `/sessions/${sessionId}/tracks/pets`, { assignments: ids.map((petId, n) => ({ trackId: n + 1, petId })) })
    }
    console.log(`${i + 1}/${demo.visits.length} ${visit.file}`)
  }
  console.log('테스트 계정에 넣었습니다. 사이트에서 로그인해 확인하세요.')
}
main().catch((e) => { console.error(e.message); process.exitCode = 1 })
