// C008 화면 단위 부하 시험. seed.sql을 넣은 API를 띄운 뒤 실행: k6 run infra/load/api.js
// 화면마다 부르는 API를 묶어 차례로 재며, 화면 하나가 다 뜨는 시간과 API별 시간을 남긴다.
import http from 'k6/http'
import { check } from 'k6'
import { Trend } from 'k6/metrics'

const API = `${__ENV.HOST || 'http://127.0.0.1:8080'}/api/v1`
const VUS = Number(__ENV.VUS || 20)
const SEC = Number(__ENV.SEC || 10)
const USERS = 40
const NAMES = (__ENV.ONLY || 'home,report,trend,upload,login').split(',')
const screen = Object.fromEntries(NAMES.map((n) => [n, new Trend(`screen_${n}`, true)]))

export const options = {
  scenarios: Object.fromEntries(NAMES.map((name, i) => [name, {
    executor: 'constant-vus', vus: VUS, duration: `${SEC}s`, startTime: `${i * (SEC + 2)}s`, gracefulStop: '2s', exec: name,
  }])),
  // 아래 값이 있어야 화면별 결과가 요약에 나온다. 목표: 화면 하나 p95 500ms(제안값), 실패 1% 미만
  thresholds: {
    http_req_failed: ['rate<0.01'],
    ...Object.fromEntries(NAMES.map((n) => [`screen_${n}`, ['p(95)<500']])),
    ...Object.fromEntries(['me', 'sessions', 'insights', 'unread', 'detail', 'report', 'evidence', 'events', 'progress', 'places',
      'create', 'start', 'part', 'complete', 'login'].map((n) => [`http_req_duration{name:${n}}`, ['p(95)<60000']])),
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'count'],
}

const json = (token) => ({ 'Content-Type': 'application/json', ...(token && { Authorization: `Bearer ${token}` }) })
const signIn = (id) => http.post(`${API}/auth/login`, JSON.stringify({ email: `load${id}@example.com`, password: 'Demo1234!' }), { headers: json(), tags: { name: 'login' } })

export function setup() {
  // 가구 2,000개에서 고르게 40명
  return Array.from({ length: USERS }, (_, i) => 1 + i * 50).map((id) => ({ id, token: signIn(id).json('data.accessToken') }))
}

const pick = (users) => users[(__VU * 7 + __ITER) % USERS]
const get = (u, name, path) => ({ method: 'GET', url: API + path, params: { headers: json(u.token), tags: { name } } })
function load(name, requests) {
  const from = Date.now()
  const all = http.batch(requests)
  screen[name].add(Date.now() - from)
  check(all, { '200': (rs) => rs.every((r) => r.status === 200) })
}
const day = (ago) => new Date(Date.now() - ago * 86400e3).toISOString().slice(0, 10)

export function home(users) {
  const u = pick(users)
  load('home', [get(u, 'me', '/users/me'), get(u, 'sessions', '/sessions?page=0&size=20'), get(u, 'insights', '/pets/insights'), get(u, 'unread', '/users/me/notifications?status=UNREAD&size=1')])
}
export function report(users) {
  const u = pick(users)
  const id = 198000 - 2000 * (__ITER % 30) + u.id
  load('report', [get(u, 'detail', `/sessions/${id}`), get(u, 'report', `/sessions/${id}/report`), get(u, 'evidence', `/sessions/${id}/evidence`), get(u, 'events', `/sessions/${id}/events`)])
}
export function trend(users) {
  const u = pick(users)
  const range = `from=${day(100)}&to=${day(0)}&unit=WEEK`
  load('trend', [get(u, 'progress', `/pets/${u.id * 2}/progress?${range}`), get(u, 'places', `/pets/${u.id * 2}/places?${range}`)])
}
/** 세션을 만들고 업로드를 마칠 때까지 API가 하는 일. 영상은 한 글자짜리다(실제 전송은 S3가 받는다). */
export function upload(users) {
  const u = pick(users)
  const post = (name, path, body) => http.post(API + path, JSON.stringify(body), { headers: json(u.token), tags: { name } })
  const from = Date.now()
  const id = post('create', '/sessions', { sceneId: u.id, petIds: [u.id * 2], mode: 'UPLOAD' }).json('data.sessionId')
  post('start', `/sessions/${id}/upload`, { contentType: 'video/mp4', sizeBytes: 1 })
  const { url } = post('part', `/sessions/${id}/upload/part-urls`, { partNumbers: [1] }).json('data.urls')[0]
  const etag = http.put(API.replace('/api/v1', '') + url, 'x', { tags: { name: 'put' } }).headers.Etag
  const done = post('complete', `/sessions/${id}/upload/complete`, { parts: [{ partNumber: 1, etag }] })
  screen.upload.add(Date.now() - from)
  check(done, { '200': (r) => r.status === 200 })
}
export function login(users) {
  const from = Date.now()
  check(signIn(pick(users).id), { '200': (r) => r.status === 200 })
  screen.login.add(Date.now() - from)
}
