import assert from 'node:assert/strict'
import { spawn, spawnSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { once } from 'node:events'
import { mkdtempSync, rmSync } from 'node:fs'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { basename, dirname, resolve } from 'node:path'
import { setTimeout as wait } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { after, before, test } from 'node:test'

const cwd = fileURLToPath(new URL('../', import.meta.url))
const wrangler = resolve(cwd, 'node_modules/wrangler/bin/wrangler.js')
const environment = { ...process.env, WRANGLER_SEND_METRICS: 'false' }
const prefix = 'campus-d1-test-'
const day = 86400000
let directory, worker, base, admin, alpha, beta, demo, fixture, issued
let workerLog = ''

function run(args, env) {
  const done = spawnSync(process.execPath, args, { cwd, env, encoding: 'utf8', maxBuffer: 16 * 1024 * 1024,
    timeout: 50000, windowsHide: true })
  assert.equal(done.status, 0, done.error?.message ?? (done.stderr || done.stdout))
}

async function freePort() {
  const server = createServer().listen(0, '127.0.0.1')
  await once(server, 'listening')
  const port = server.address().port
  await new Promise((resolve, reject) => server.close(error => error ? reject(error) : resolve()))
  return port
}

before(async () => {
  directory = mkdtempSync(resolve(tmpdir(), prefix))
  run([wrangler, 'd1', 'migrations', 'apply', 'campus_library', '--local', '--persist-to', directory], environment)
  const seedEnv = { ...environment, CAMPUS_D1_DIRECTORY: directory }
  run(['seeds/seed.mjs'], seedEnv)
  run(['seeds/seed.mjs'], seedEnv)
  const port = await freePort()
  base = `http://127.0.0.1:${port}`
  worker = spawn(process.execPath, [wrangler, 'dev', '--local', '--ip', '127.0.0.1', '--port', String(port),
    '--inspector-port', '0', '--persist-to', directory], { cwd, env: environment, windowsHide: true })
  for (const source of [worker.stdout, worker.stderr]) source.on('data', data => {
    workerLog = (workerLog + data.toString()).slice(-5000)
  })
  for (let attempt = 0; attempt < 80; attempt++) {
    if (worker.exitCode !== null) break
    try {
      if ((await fetch(base + '/api/v1/health')).ok) return
    } catch {}
    await wait(250)
  }
  assert.fail('隔离 Worker 启动失败\n' + workerLog)
})

after(async () => {
  if (worker && worker.exitCode === null && worker.signalCode === null) {
    const exited = once(worker, 'exit')
    worker.kill()
    await Promise.race([exited, wait(4000, null, { ref: false })])
  }
  if (directory && dirname(resolve(directory)) === resolve(tmpdir()) && basename(directory).startsWith(prefix)) {
    rmSync(directory, { recursive: true, force: true, maxRetries: 4, retryDelay: 250 })
  }
})

async function call(path, { method = 'GET', auth, data, key } = {}) {
  const headers = new Headers({ Accept: 'application/json' })
  if (auth) headers.set('Authorization', 'Bearer ' + auth.token)
  if (data !== undefined) headers.set('Content-Type', 'application/json')
  if (key) headers.set('Idempotency-Key', key)
  const response = await fetch(base + '/api/v1' + path, {
    method, headers, body: data === undefined ? undefined : JSON.stringify(data), signal: AbortSignal.timeout(15000),
  })
  const json = await response.json()
  return { status: response.status, ...json }
}

function get(response, expected = 200) {
  assert.equal(response.status, expected, JSON.stringify(response.error))
  assert.equal(response.error, null)
  return response.data
}
function rejected(response, status, code) {
  assert.equal(response.status, status, JSON.stringify(response.error))
  assert.equal(response.error.code, code)
  assert.equal(response.data, null)
}
function login(studentNo, password, asAdmin = false) {
  return call(asAdmin ? '/auth/admin/login' : '/auth/login', { method: 'POST', data: { studentNo, password } })
}
async function register() {
  const credentials = { studentNo: 'S' + randomUUID().replaceAll('-', '').slice(0, 12),
    password: 'IsolatedTest26!', nickname: '自动化学生' }
  const auth = get(await call('/auth/register', { method: 'POST', data: credentials }), 201)
  return { auth, credentials }
}
function apply(auth, bookId, key = randomUUID()) {
  return call('/borrows', { method: 'POST', auth, key, data: { bookId } })
}
function change(auth, id, action, key = randomUUID()) {
  return call(`/borrows/${id}/${action}`, { method: 'POST', auth, key })
}

test('静态入口、注册登录、会话退出与角色校验', async () => {
  const page = await fetch(base + '/admin/')
  assert.equal(page.status, 200)
  assert.match(await page.text(), /馆务登录/)
  assert.match(page.headers.get('content-security-policy'), /frame-ancestors/)
  rejected(await call('/books'), 401, 'UNAUTHORIZED')
  const fresh = await register()
  alpha = fresh.auth
  beta = (await register()).auth
  demo = get(await login('20260001', 'CampusDemo26!'))
  admin = get(await login('ADMIN001', 'LibraryAdmin26!', true))
  assert.equal(get(await call('/users/me', { auth: alpha })).studentNo, fresh.credentials.studentNo.toUpperCase())
  rejected(await call('/auth/register', { method: 'POST', data: fresh.credentials }), 409, 'ACCOUNT_EXISTS')
  rejected(await login(fresh.credentials.studentNo, 'WrongPassword26!'), 401, 'INVALID_CREDENTIALS')
  rejected(await login('20260001', 'CampusDemo26!', true), 401, 'INVALID_CREDENTIALS')
  rejected(await call('/admin/dashboard', { auth: alpha }), 403, 'FORBIDDEN')
  const current = get(await login(fresh.credentials.studentNo, fresh.credentials.password))
  assert.notEqual(current.token, alpha.token)
  assert.equal(get(await call('/auth/logout', { method: 'POST', auth: current })).signedOut, true)
  rejected(await call('/users/me', { auth: current }), 401, 'UNAUTHORIZED')
  assert.equal(get(await call('/users/me', { auth: alpha })).id, alpha.user.id)
})

test('馆藏分页与按书名、作者、ISBN 查询，收藏、偏好和浏览记录写入真实数据', async () => {
  const first = get(await call('/books?page=1&pageSize=50', { auth: alpha }))
  const second = get(await call('/books?page=2&pageSize=50', { auth: alpha }))
  assert.equal(new Set([...first.items, ...second.items].map(book => book.id)).size, 100)
  assert.equal(second.hasMore, false)
  assert.equal(get(await call('/categories', { auth: alpha })).length, 10)
  const detail = get(await call('/books/demo-003', { auth: alpha }))
  assert.ok(detail.similar.every(book => book.id !== detail.book.id))
  for (const query of [detail.book.title, detail.book.author, detail.book.isbn.slice(0, 3) + '-' + detail.book.isbn.slice(3)]) {
    const found = get(await call('/books?' + new URLSearchParams({ q: query, categoryId: 'computer' }), { auth: alpha }))
    assert.ok(found.items.some(book => book.id === detail.book.id))
  }
  rejected(await call('/books?pageSize=51', { auth: alpha }), 400, 'INVALID_INPUT')
  const profile = { nickname: '新的昵称', college: '测试学院', major: '软件工程', avatarUrl: null }
  assert.equal(get(await call('/users/me', { method: 'PATCH', auth: alpha, data: profile })).nickname, profile.nickname)
  const home = get(await call('/recommendations/home', { auth: alpha }))
  assert.ok(home.recommended[0].book.borrowCount > 0)
  assert.equal(get(await call('/favorites/demo-003', { method: 'PUT', auth: alpha })).favorite, true)
  assert.ok(get(await call('/favorites', { auth: alpha })).items.some(book => book.id === 'demo-003'))
  for (let i = 0; i < 2; i++) get(await call('/behaviors', { method: 'POST', auth: alpha, data: { bookId: 'demo-003', kind: 'view' } }))
  assert.equal(get(await call('/behaviors/history', { auth: alpha })).items.length, 1)
  get(await call('/users/me/preferences', { method: 'PUT', auth: alpha, data: { categoryIds: ['literature'] } }))
  const ranked = get(await call('/recommendations', { auth: alpha })).items
  assert.ok(ranked.some(item => item.book.categoryId === 'literature' && item.reason.includes('偏好')))
  rejected(await call('/users/me/preferences', { method: 'PUT', auth: alpha, data: { categoryIds: ['missing'] } }), 400, 'INVALID_CATEGORY')
  assert.deepEqual(get(await call('/users/me/preferences', { auth: alpha })).categoryIds, ['literature'])
  assert.equal(get(await call('/favorites/demo-003', { method: 'DELETE', auth: alpha })).favorite, false)
})

test('管理员管理分类、图书和上下架，学生接口隐藏下架图书', async () => {
  const created = get(await call('/admin/categories', { method: 'POST', auth: admin, data: { name: '测试分类', sortOrder: 90 } }), 201)
  get(await call('/admin/categories/' + created.id, { method: 'PUT', auth: admin,
    data: { name: '测试分类新名称', sortOrder: 91 } }))
  fixture = { title: '库存并发测试书', author: '测试作者', publisher: '测试出版社', isbn: '9787900009996',
    categoryId: created.id, description: '自动化测试用书', location: 'QA 架', coverUrl: null, totalCopies: 1, tags: ['测试'] }
  issued = get(await call('/admin/books', { method: 'POST', auth: admin, data: fixture }), 201)
  assert.equal(issued.availableCopies, 1)
  assert.deepEqual(issued.tags, ['测试'])
  rejected(await call('/admin/categories/' + created.id, { method: 'DELETE', auth: admin }), 409, 'CATEGORY_IN_USE')
  get(await call('/admin/books/' + issued.id + '/listing', { method: 'PATCH', auth: admin, data: { listed: false } }))
  rejected(await call('/books/' + issued.id, { auth: alpha }), 404, 'BOOK_NOT_FOUND')
  rejected(await apply(alpha, issued.id), 404, 'BOOK_NOT_FOUND')
  get(await call('/admin/books/' + issued.id + '/listing', { method: 'PATCH', auth: admin, data: { listed: true } }))
  const draft = get(await call('/admin/categories', { method: 'POST', auth: admin, data: { name: '空分类', sortOrder: 99 } }), 201)
  get(await call('/admin/categories/' + draft.id, { method: 'DELETE', auth: admin }))
})

test('并发争夺最后一本，幂等借阅、续借与归还，各自库存及所有权正确', async () => {
  const alphaKey = randomUUID()
  const betaKey = randomUUID()
  const results = await Promise.all([apply(alpha, issued.id, alphaKey), apply(beta, issued.id, betaKey)])
  assert.deepEqual(results.map(result => result.status).sort(), [201, 409])
  const winnerWasAlpha = results[0].status === 201
  const winner = winnerWasAlpha ? alpha : beta
  const other = winnerWasAlpha ? beta : alpha
  const won = get(results[winnerWasAlpha ? 0 : 1], 201)
  rejected(results[winnerWasAlpha ? 1 : 0], 409, 'OUT_OF_STOCK')
  assert.equal(won.dueAt - won.borrowedAt, 30 * day)
  assert.equal(won.book.availableCopies, 0)
  assert.equal(get(await apply(winner, issued.id, winnerWasAlpha ? alphaKey : betaKey)).id, won.id)
  rejected(await apply(winner, 'demo-002', winnerWasAlpha ? alphaKey : betaKey), 409, 'IDEMPOTENCY_CONFLICT')
  rejected(await apply(winner, issued.id), 409, 'ALREADY_BORROWED')
  rejected(await call('/borrows/' + won.id, { auth: other }), 404, 'BORROW_NOT_FOUND')
  for (const action of ['renew', 'return']) rejected(await change(other, won.id, action), 404, 'BORROW_NOT_FOUND')
  rejected(await call('/admin/books/' + issued.id, { method: 'PUT', auth: admin,
    data: { ...fixture, totalCopies: 0, tags: ['错误变更'] } }), 409, 'COPIES_IN_USE')
  assert.deepEqual(get(await call('/admin/books/' + issued.id, { auth: admin })).tags, ['测试'])
  const key = randomUUID()
  const renewals = await Promise.all([change(winner, won.id, 'renew', key), change(winner, won.id, 'renew', key)])
  for (const renewed of renewals.map(item => get(item))) {
    assert.equal(renewed.dueAt - won.dueAt, 15 * day)
    assert.equal(renewed.renewals, 1)
  }
  rejected(await change(winner, won.id, 'renew'), 409, 'RENEWAL_LIMIT')
  for (const returned of (await Promise.all([change(winner, won.id, 'return'), change(winner, won.id, 'return')])).map(item => get(item))) {
    assert.equal(returned.status, 'returned')
    assert.equal(returned.book.availableCopies, 1)
  }
  assert.equal(get(await call('/books/' + issued.id, { auth: winner })).book.availableCopies, 1)
  assert.ok(get(await call('/borrows?status=returned', { auth: winner })).items.some(loan => loan.id === won.id))
  const editable = get(await call('/admin/books/' + issued.id, { method: 'PUT', auth: admin,
    data: { ...fixture, totalCopies: 4, tags: ['已编辑'] } }))
  assert.equal(editable.availableCopies, 4)
})

test('同一账号并发借不同书，最多成功五笔，推荐排除在借图书', async () => {
  const chosen = ['demo-002', 'demo-003', 'demo-004', 'demo-005', 'demo-007', 'demo-009']
  const results = await Promise.all(chosen.map(id => apply(alpha, id)))
  assert.equal(results.filter(item => item.status === 201).length, 5)
  rejected(results.find(item => item.status !== 201), 409, 'BORROW_LIMIT')
  const active = get(await call('/borrows', { auth: alpha })).items
  const activeIds = new Set(active.map(loan => loan.book.id))
  assert.equal(activeIds.size, 5)
  const ranked = get(await call('/recommendations', { auth: alpha })).items
  assert.ok(ranked.every(item => !activeIds.has(item.book.id)))
})

test('并发生成提醒去重，支持已读、关闭节点、归还和续借后的旧消息更新', async () => {
  const sync = () => call('/notifications/sync', { method: 'POST', auth: demo })
  const [left, right] = (await Promise.all([sync(), sync()])).map(item => get(item).items)
  assert.deepEqual(left.map(item => item.id), right.map(item => item.id))
  assert.deepEqual(left.map(item => item.stage).sort((a, b) => a - b), [-1, 3, 7])
  assert.ok(left.every(item => !item.id.startsWith('preview.')))
  assert.equal(get(await call('/notifications', { auth: demo })).items.length, 3)
  const soon = left.find(notice => notice.stage === 3)
  const overdue = left.find(notice => notice.stage === -1)
  assert.ok(get(await call('/notifications/' + encodeURIComponent(soon.id) + '/read', { method: 'POST', auth: demo })).readAt)
  rejected(await call('/notifications/' + encodeURIComponent(soon.id) + '/read', { method: 'POST', auth: alpha }), 404, 'NOTICE_NOT_FOUND')
  get(await call('/settings/reminders', { method: 'PUT', auth: demo, data: { enabled: false, stages: [3] } }))
  assert.deepEqual(get(await sync()).items, [])
  get(await call('/settings/reminders', { method: 'PUT', auth: demo, data: { enabled: true, stages: [3, -1] } }))
  assert.equal(get(await sync()).items.length, 2)
  for (const stage of [7, 3, 1, 0, -1]) {
    const notification = get(await call('/notifications/debug', { method: 'POST', auth: demo, data: { borrowId: soon.borrowId, stage } }))
    assert.equal(notification.stage, stage)
    assert.match(notification.title, /^演示/)
    assert.match(notification.id, /^preview\./)
  }
  rejected(await change(demo, overdue.borrowId, 'renew'), 409, 'OVERDUE')
  get(await change(demo, soon.borrowId, 'renew'))
  get(await change(demo, overdue.borrowId, 'return'))
  assert.deepEqual(get(await sync()).items, [])
  const history = get(await call('/notifications', { auth: demo })).items
  for (const id of [soon.id, overdue.id]) assert.ok(history.find(notification => notification.id === id).resolvedAt)
})

test('管理员概览、用户分页、借阅和逾期筛选读取同一套业务记录', async () => {
  const dashboard = get(await call('/admin/dashboard', { auth: admin }))
  assert.equal(dashboard.summary.listedBooks, 101)
  assert.equal(dashboard.last7Days.length, 7)
  assert.ok(dashboard.last7Days.at(-1).count > 0)
  const users = get(await call('/admin/users?role=student&pageSize=2', { auth: admin }))
  assert.ok(users.hasMore)
  assert.ok(users.items.every(user => user.role === 'student' && !('passwordHash' in user)))
  const records = get(await call('/admin/borrows?userId=' + alpha.user.id, { auth: admin }))
  assert.ok(records.items.length >= 5)
  assert.ok(records.items.every(record => record.studentNo === alpha.user.studentNo))
  assert.ok(get(await call('/admin/borrows?status=overdue', { auth: admin })).items.every(loan => loan.status === 'overdue'))
})

test('登录尝试受频率限制', async () => {
  for (let i = 0; i < 8; i++) rejected(await login('RATELIMITEDUSER', 'WrongPassword26!'), 401, 'INVALID_CREDENTIALS')
  rejected(await login('RATELIMITEDUSER', 'WrongPassword26!'), 429, 'RATE_LIMITED')
})
