import assert from 'node:assert/strict'
import { spawn, spawnSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { once } from 'node:events'
import { copyFileSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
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
let directory, worker, base, admin, alpha, beta, fixture, issued
let workerLog = ''

function run(args, env = environment) {
  const done = spawnSync(process.execPath, args, { cwd, env, encoding: 'utf8', maxBuffer: 16 * 1024 * 1024,
    timeout: 50000, windowsHide: true })
  assert.equal(done.status, 0, done.error?.message ?? (done.stderr || done.stdout))
  return done.stdout
}

function localD1(directory, command) {
  return run([wrangler, 'd1', ...command, '--local', '--persist-to', directory])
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
  localD1(directory, ['migrations', 'apply', 'campus_library'])
  const seedEnv = { ...environment, CAMPUS_D1_DIRECTORY: directory }
  for (let i = 0; i < 2; i++) run(['--experimental-strip-types', 'seeds/seed.mjs'], seedEnv)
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

function removeTestData(path) {
  if (path && dirname(resolve(path)) === resolve(tmpdir()) && basename(path).startsWith(prefix)) {
    rmSync(path, { recursive: true, force: true, maxRetries: 4, retryDelay: 250 })
  }
}

after(async () => {
  if (worker && worker.exitCode === null && worker.signalCode === null) {
    const exited = once(worker, 'exit')
    worker.kill()
    await Promise.race([exited, wait(4000, null, { ref: false })])
  }
  removeTestData(directory)
})

async function call(path, { method = 'GET', auth, data, key } = {}) {
  const headers = new Headers({ Accept: 'application/json' })
  if (auth) headers.set('Authorization', 'Bearer ' + auth.token)
  if (data !== undefined) headers.set('Content-Type', 'application/json')
  if (key) headers.set('Idempotency-Key', key)
  const response = await fetch(base + '/api/v1' + path, {
    method, headers, body: data === undefined ? undefined : JSON.stringify(data), signal: AbortSignal.timeout(15000),
  })
  return { status: response.status, ...await response.json() }
}

function get(response, expected = 200) {
  assert.equal(response.status, expected, JSON.stringify(response.error))
  assert.equal(response.error, null)
  return response.data
}
function rejected(response, status, code) {
  assert.equal(response.status, status, JSON.stringify(response.error))
  assert.equal(response.error.code, code)
}

function login(studentNo, password, admin = false) {
  return call(admin ? '/auth/admin/login' : '/auth/login', { method: 'POST', data: { studentNo, password } })
}
async function register() {
  const credentials = { studentNo: 'S' + randomUUID().replaceAll('-', '').slice(0, 12),
    password: 'IsolatedTest26!', nickname: '自动化学生' }
  const auth = get(await call('/auth/register', { method: 'POST', data: credentials }), 201)
  return { auth, credentials }
}

const dates = { borrowedDate: '2024-02-28', dueDate: '2024-02-29' }
const today = () => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai', dateStyle: 'short' }).format()
function apply(auth, bookId, key = randomUUID(), dateFields = dates) {
  return call('/borrows', { method: 'POST', auth, key, data: { bookId, ...dateFields } })
}
function change(auth, id, data, path = '/borrows/') {
  return call(path + id, { method: 'PATCH', auth, data })
}
const remove = (auth, id) => call('/borrows/' + id, { auth, method: 'DELETE' })

test('静态后台入口、注册登录、会话退出与角色校验', async () => {
  const page = await fetch(base + '/admin/')
  assert.equal(page.status, 200)
  assert.match(await page.text(), /管理员登录/)
  assert.match(page.headers.get('content-security-policy'), /frame-ancestors/)
  rejected(await call('/books'), 401, 'UNAUTHORIZED')
  const fresh = await register()
  alpha = fresh.auth
  beta = (await register()).auth
  admin = get(await login('ADMIN001', 'LibraryAdmin26!', true))
  assert.equal(get(await call('/users/me', { auth: alpha })).studentNo, fresh.credentials.studentNo.toUpperCase())
  rejected(await call('/auth/register', { method: 'POST', data: fresh.credentials }), 409, 'ACCOUNT_EXISTS')
  rejected(await login(fresh.credentials.studentNo, 'WrongPassword26!'), 401, 'INVALID_CREDENTIALS')
  rejected(await login('20260001', 'CampusDemo26!', true), 401, 'INVALID_CREDENTIALS')
  rejected(await call('/admin/books', { auth: alpha }), 403, 'FORBIDDEN')
  const current = get(await login(fresh.credentials.studentNo, fresh.credentials.password))
  assert.notEqual(current.token, alpha.token)
  assert.equal(get(await call('/auth/logout', { method: 'POST', auth: current })).signedOut, true)
  rejected(await call('/users/me', { auth: current }), 401, 'UNAUTHORIZED')
  assert.equal(get(await call('/users/me', { auth: alpha })).id, alpha.user.id)
})

test('目录分页和检索，取消收藏和重复浏览及时反映在推荐中', async () => {
  const first = get(await call('/books?page=1&pageSize=50', { auth: alpha }))
  const second = get(await call('/books?page=2&pageSize=50', { auth: alpha }))
  assert.equal(new Set([...first.items, ...second.items].map(book => book.id)).size, 100)
  assert.equal(second.hasMore, false)
  assert.equal(get(await call('/categories', { auth: alpha })).length, 10)
  const detail = get(await call('/books/demo-003', { auth: alpha }))
  assert.match(detail.book.description, /模拟馆藏/)
  assert.ok(detail.book.tags.includes('交互设计'))
  assert.ok(detail.similar.every(book => book.id !== detail.book.id))
  for (const query of [detail.book.title, detail.book.author, detail.book.isbn.slice(0, 3) + '-' + detail.book.isbn.slice(3)]) {
    const found = get(await call('/books?' + new URLSearchParams({ q: query, categoryId: 'computer' }), { auth: alpha }))
    assert.ok(found.items.some(book => book.id === detail.book.id))
  }
  rejected(await call('/books?pageSize=51', { auth: alpha }), 400, 'INVALID_INPUT')
  const profile = { nickname: '新的昵称', college: '测试学院', major: '软件工程', avatarUrl: null }
  assert.equal(get(await call('/users/me', { method: 'PATCH', auth: alpha, data: profile })).nickname, profile.nickname)
  const cold = get(await call('/recommendations/home', { auth: alpha })).recommended[0]
  assert.equal(cold.reason, '应用内热门图书')
  assert.ok(cold.book.borrowCount > 0)
  const recommend = async () => get(await call('/recommendations', { auth: alpha })).items
  const view = async () => get(await call('/behaviors', { method: 'POST', auth: alpha,
    data: { bookId: 'demo-003', kind: 'view' } }))
  await view()
  const onceViewed = (await recommend()).map(item => item.book.id)
  for (let i = 0; i < 3; i++) await view()
  assert.deepEqual((await recommend()).map(item => item.book.id), onceViewed)
  assert.equal(get(await call('/favorites/demo-003', { method: 'PUT', auth: alpha })).favorite, true)
  assert.ok(get(await call('/favorites', { auth: alpha })).items.some(book => book.id === 'demo-003'))
  assert.ok((await recommend()).some(item => item.reason.includes('收藏')))
  assert.equal(get(await call('/favorites/demo-003', { method: 'DELETE', auth: alpha })).favorite, false)
  assert.ok((await recommend()).every(item => !item.reason.includes('收藏')))
  assert.deepEqual((await recommend()).map(item => item.book.id), onceViewed)
  get(await call('/users/me/preferences', { method: 'PUT', auth: alpha, data: { categoryIds: ['literature'] } }))
  assert.ok((await recommend()).some(item => item.book.categoryId === 'literature' && item.reason.includes('偏好')))
  rejected(await call('/users/me/preferences', { method: 'PUT', auth: alpha, data: { categoryIds: ['missing'] } }), 400, 'INVALID_CATEGORY')
  assert.deepEqual(get(await call('/users/me/preferences', { auth: alpha })).categoryIds, ['literature'])
})

test('管理员维护图书、标签、分类和目录状态', async () => {
  const created = get(await call('/admin/categories', { method: 'POST', auth: admin,
    data: { name: '测试分类', sortOrder: 90 } }), 201)
  get(await call('/admin/categories/' + created.id, { method: 'PUT', auth: admin,
    data: { name: '新测试分类', sortOrder: 91 } }))
  fixture = { title: '测试阅读', author: '测试作者', publisher: '测试出版社', isbn: '9787900009996',
    categoryId: created.id, description: '自动化测试用书', location: 'QA 架', coverUrl: null, tags: ['测试'] }
  issued = get(await call('/admin/books', { method: 'POST', auth: admin, data: fixture }), 201)
  assert.equal(issued.borrowCount, 0)
  assert.deepEqual(issued.tags, ['测试'])
  rejected(await call('/admin/categories/' + created.id, { method: 'DELETE', auth: admin }), 409, 'CATEGORY_IN_USE')
  get(await call('/admin/books/' + issued.id + '/listing', { method: 'PATCH', auth: admin, data: { listed: false } }))
  rejected(await call('/books/' + issued.id, { auth: alpha }), 404, 'BOOK_NOT_FOUND')
  rejected(await apply(alpha, issued.id), 404, 'BOOK_NOT_FOUND')
  get(await call('/admin/books/' + issued.id + '/listing', { method: 'PATCH', auth: admin, data: { listed: true } }))
  const edited = get(await call('/admin/books/' + issued.id, { method: 'PUT', auth: admin,
    data: { ...fixture, tags: ['已编辑', '已编辑'] } }))
  assert.deepEqual(edited.tags, ['已编辑'])
  const spare = get(await call('/admin/categories', { method: 'POST', auth: admin, data: { name: '空分类', sortOrder: 99 } }), 201)
  get(await call('/admin/categories/' + spare.id, { method: 'DELETE', auth: admin }))
})

test('并发登记、幂等请求、账号所有权、日期校验与取消登记', async () => {
  const key = randomUUID()
  const concurrent = await Promise.all([apply(alpha, issued.id, key), apply(alpha, issued.id, key), apply(beta, issued.id)])
  assert.deepEqual(concurrent.map(item => item.status).sort(), [200, 201, 201])
  assert.equal(concurrent[0].data.id, concurrent[1].data.id)
  const mine = concurrent[0].data
  assert.equal(mine.userId, alpha.user.id)
  assert.equal(mine.dueDate, dates.dueDate)
  assert.equal(mine.createdAt, mine.updatedAt)
  assert.notEqual(mine.id, concurrent[2].data.id)
  rejected(await apply(alpha, issued.id, key, { ...dates, dueDate: '2024-03-01' }), 409, 'IDEMPOTENCY_CONFLICT')
  rejected(await apply(alpha, issued.id), 409, 'ALREADY_REGISTERED')
  rejected(await apply(alpha, 'demo-001', undefined, { ...dates, borrowedDate: '2999-01-01', dueDate: '2999-03-01' }), 400, 'FUTURE_BORROW')
  rejected(await apply(alpha, 'demo-001', undefined, { ...dates, dueDate: '2025-02-29' }), 400, 'INVALID_INPUT')
  rejected(await apply(alpha, 'demo-001', undefined, { ...dates, dueDate: '2024-02-27' }), 400, 'INVALID_DATE_ORDER')
  rejected(await call('/borrows/' + mine.id, { auth: beta }), 404, 'BORROW_NOT_FOUND')
  rejected(await change(beta, mine.id, { dueDate: '2024-04-01' }), 404, 'BORROW_NOT_FOUND')
  rejected(await remove(beta, mine.id), 404, 'BORROW_NOT_FOUND')
  rejected(await change(alpha, mine.id, { dueDate: '2024-02-27' }), 400, 'INVALID_DATE_ORDER')
  rejected(await change(alpha, mine.id, { returnedDate: '2999-02-27' }), 400, 'FUTURE_RETURN')
  const changed = get(await change(alpha, mine.id, { dueDate: '2024-04-01' }))
  assert.ok(changed.updatedAt > mine.updatedAt)
  assert.equal(get(await apply(alpha, issued.id, key)).dueDate, changed.dueDate)
  assert.equal(get(await change(alpha, mine.id, { dueDate: changed.dueDate })).updatedAt, changed.updatedAt)
  const returns = await Promise.all([change(alpha, mine.id, { returnedDate: '2024-04-03' }),
    change(alpha, mine.id, { returnedDate: '2024-04-03' })])
  assert.ok(returns.map(item => get(item)).every(item => item.returnedDate === '2024-04-03'))
  assert.equal(returns[0].data.updatedAt, returns[1].data.updatedAt)
  rejected(await change(alpha, mine.id, { dueDate: '2024-04-10' }), 409, 'ALREADY_RETURNED')
  assert.ok(get(await call('/borrows?status=returned', { auth: alpha })).items.some(loan => loan.id === mine.id))
  assert.equal(get(await call('/books/' + issued.id, { auth: alpha })).book.borrowCount, 2)
  get(await remove(alpha, mine.id))
  get(await remove(alpha, mine.id))
  rejected(await apply(alpha, issued.id, key), 404, 'BORROW_NOT_FOUND')
  rejected(await call('/borrows/' + mine.id, { auth: alpha }), 404, 'BORROW_NOT_FOUND')
  assert.equal(get(await call('/books/' + issued.id, { auth: alpha })).book.borrowCount, 1)
  get(await apply(alpha, issued.id), 201)
})

test('多条有效登记参与兴趣画像，当前借阅从个性化候选中排除', async () => {
  const chosen = ['demo-002', 'demo-003', 'demo-004', 'demo-005', 'demo-007', 'demo-009']
  const results = await Promise.all(chosen.map(id => apply(alpha, id)))
  assert.ok(results.every(result => result.status === 201), JSON.stringify(results.map(result => result.error)))
  const active = get(await call('/borrows', { auth: alpha })).items
  const excluded = new Set(active.map(loan => loan.book.id))
  assert.ok(excluded.size > 5)
  const ranked = get(await call('/recommendations', { auth: alpha })).items
  assert.ok(ranked.every(item => !excluded.has(item.book.id)))
  assert.ok(ranked.some(item => item.reason.includes('借阅登记')))
})

test('同步快照按账号隔离，包含全部当前借阅和设置，及时收敛到更新结果', async () => {
  const getSnapshot = async auth => get(await call('/borrows/snapshot', { auth }))
  const snapshot = await getSnapshot(alpha)
  const onlyBeta = await getSnapshot(beta)
  assert.ok(snapshot.loans.length >= 6)
  assert.equal(onlyBeta.loans.length, 1)
  assert.ok(snapshot.loans.every(loan => loan.userId === alpha.user.id))
  assert.deepEqual(snapshot.settings, { enabled: true, stages: [7, 3, 1, 0, -1] })
  const save = { enabled: false, stages: [1, -1] }
  assert.deepEqual(get(await call('/settings/reminders', { method: 'PUT', auth: alpha, data: save })), save)
  assert.deepEqual((await getSnapshot(alpha)).settings, save)
  assert.deepEqual((await getSnapshot(beta)).settings, onlyBeta.settings)
  const loan = snapshot.loans[0]
  get(await change(alpha, loan.id, { dueDate: '2028-03-01' }))
  assert.equal((await getSnapshot(alpha)).loans.find(item => item.id === loan.id).dueDate, '2028-03-01')
  const other = snapshot.loans[1]
  get(await change(alpha, loan.id, { returnedDate: '2024-03-01' }))
  get(await remove(alpha, other.id))
  assert.ok((await getSnapshot(alpha)).loans.every(item => item.id !== loan.id && item.id !== other.id))
  for (const path of ['/notifications', '/notifications/sync', '/admin/dashboard', '/borrows/' + loan.id + '/renew']) {
    rejected(await call(path, { method: 'POST', auth: admin }), 404, 'NOT_FOUND')
  }
})

test('管理员查询基础数据和更正应还日期，应还当天不属于逾期', async () => {
  const users = get(await call('/admin/users?role=student&pageSize=2', { auth: admin }))
  assert.ok(users.hasMore)
  assert.ok(users.items.every(user => user.role === 'student' && !('passwordHash' in user)))
  const loan = get(await apply(beta, 'demo-008', undefined, { borrowedDate: today(), dueDate: today() }), 201)
  const query = '/admin/borrows?userId=' + beta.user.id
  const active = get(await call(query + '&status=active', { auth: admin })).items
  assert.ok(active.some(record => record.id === loan.id))
  assert.ok(active.every(record => record.studentNo === beta.user.studentNo))
  const overdue = get(await call(query + '&status=overdue', { auth: admin })).items
  assert.ok(overdue.length > 0)
  assert.ok(overdue.every(record => record.dueDate < today() && !record.returnedDate))
  assert.ok(overdue.every(record => record.id !== loan.id))
  rejected(await change(beta, loan.id, { dueDate: '2999-01-01' }, '/admin/borrows/'), 403, 'FORBIDDEN')
  assert.equal(get(await change(admin, loan.id, { dueDate: '2999-01-01' }, '/admin/borrows/')).dueDate, '2999-01-01')
  rejected(await change(admin, loan.id, { returnedDate: today() }, '/admin/borrows/'), 400, 'INVALID_INPUT')
})

test('登录尝试受频率限制', async () => {
  for (let i = 0; i < 8; i++) rejected(await login('RATELIMITEDUSER', 'WrongPassword26!'), 401, 'INVALID_CREDENTIALS')
  rejected(await login('RATELIMITEDUSER', 'WrongPassword26!'), 429, 'RATE_LIMITED')
})

test('真实 Wrangler 本地 D1 增量升级保留记录、关联和设置', () => {
  const upgradeDir = mkdtempSync(resolve(tmpdir(), prefix))
  try {
    const legacy = resolve(upgradeDir, 'legacy')
    mkdirSync(legacy)
    copyFileSync(resolve(cwd, 'migrations/0001_library.sql'), resolve(legacy, '0001_library.sql'))
    const config = resolve(upgradeDir, 'wrangler.toml')
    writeFileSync(config, `name = "campus-library-local"
compatibility_date = "2026-11-01"
send_metrics = false
[[d1_databases]]
binding = "DB"
database_name = "campus_library"
database_id = "00000000-0000-4000-8000-000000000001"
migrations_dir = "legacy"
`)
    localD1(upgradeDir, ['migrations', 'apply', 'campus_library', '--config', config])
    const start = Date.parse('2026-11-30T16:00:00Z')
    const due = Date.parse('2026-12-31T15:59:59Z')
    const renewed = Date.parse('2026-12-05T16:00:00Z')
    const returned = Date.parse('2026-12-06T16:00:00Z')
    const fixturePath = resolve(upgradeDir, 'fixture.sql')
    writeFileSync(fixturePath, `
INSERT INTO users (id,student_no,password_hash,nickname,created_at) VALUES ('legacy-user','LEGACY1','fixture','legacy',${start});
INSERT INTO sessions VALUES ('legacy-session','legacy-user',${due});
INSERT INTO categories VALUES ('legacy-category','Legacy',10);
INSERT INTO books VALUES ('legacy-book','Legacy title','Author','Publisher','9787900009996','legacy-category',
  'description','location',NULL,5,5,0,1,${start});
INSERT INTO book_tags VALUES ('tag');
INSERT INTO book_tag_relations VALUES ('legacy-book','tag');
INSERT INTO favorites VALUES ('legacy-user','legacy-book',${start});
INSERT INTO user_preferences VALUES ('legacy-user','legacy-category');
INSERT INTO user_behaviors VALUES ('legacy-user','view:fixture','legacy-book','view',${start});
INSERT INTO borrow_records VALUES ('legacy-old','legacy-user','legacy-book','old',${start},${due},${returned},0);
INSERT INTO borrow_records VALUES ('legacy-active','legacy-user','legacy-book','open',${start},${due},NULL,0);
INSERT INTO borrow_actions VALUES ('legacy-user','renew-fixture','legacy-active','renew',${renewed},${renewed});
INSERT INTO reminder_records VALUES ('legacy-active',${due + 15 * 86400000},0,${renewed});
INSERT INTO notifications (id,user_id,borrow_id,due_at,stage,title,body,created_at)
  VALUES ('old-notice','legacy-user','legacy-active',${due + 15 * 86400000},0,'title','body',${renewed});
INSERT INTO reminder_settings VALUES ('legacy-user',0,5);
`)
    localD1(upgradeDir, ['execute', 'campus_library', '--file', fixturePath, '--json'])
    localD1(upgradeDir, ['migrations', 'apply', 'campus_library'])
    const query = sql => JSON.parse(localD1(upgradeDir, ['execute', 'campus_library', '--command', sql, '--json']))[0].results
    assert.deepEqual(query(`SELECT id, borrowed_date, due_date, returned_date, updated_at
      FROM borrow_records ORDER BY id`), [
      { id: 'legacy-active', borrowed_date: '2026-12-01', due_date: '2027-01-15', returned_date: null, updated_at: renewed },
      { id: 'legacy-old', borrowed_date: '2026-12-01', due_date: '2026-12-31', returned_date: '2026-12-07', updated_at: returned },
    ])
    const [counts] = query(`SELECT (SELECT COUNT(*) FROM users) AS users, (SELECT COUNT(*) FROM sessions) AS sessions,
      (SELECT COUNT(*) FROM books) AS books, (SELECT COUNT(*) FROM book_tag_relations) AS tags,
      (SELECT COUNT(*) FROM favorites) AS favorites, (SELECT COUNT(*) FROM user_preferences) AS preferences,
      (SELECT COUNT(*) FROM user_behaviors) AS behaviors, (SELECT stages FROM reminder_settings) AS stages,
      (SELECT location FROM books WHERE id = 'legacy-book') AS location`)
    assert.deepEqual(counts, { users: 1, sessions: 1, books: 1, tags: 1, favorites: 1, preferences: 1,
      behaviors: 3, stages: 5, location: 'location' })
    assert.deepEqual(query('PRAGMA foreign_key_check'), [])
    assert.deepEqual(query(`SELECT name FROM sqlite_master WHERE name IN
      ('library_rules','borrow_actions','reminder_records','notifications','record_new_loan','restore_stock')`), [])
    assert.ok(query("PRAGMA table_info('books')").every(row => !['available_copies', 'total_copies', 'borrow_count'].includes(row.name)))
  } finally { removeTestData(upgradeDir) }
})

test('已精简的旧库保留创建和更新时间，补全缺失的设置表和可空请求键', () => {
  const upgradeDir = mkdtempSync(resolve(tmpdir(), prefix))
  try {
    const fixturePath = resolve(upgradeDir, 'simplified.sql')
    const start = Date.parse('2026-11-30T16:00:00Z')
    const created = start + 1000
    const updated = start + 2000
    writeFileSync(fixturePath, `
CREATE TABLE d1_migrations (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT UNIQUE,
  applied_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL);
INSERT INTO d1_migrations (name) VALUES ('0001_library.sql'), ('0002_recommendation_reminders.sql');
CREATE TABLE users (id TEXT PRIMARY KEY);
CREATE TABLE categories (id TEXT PRIMARY KEY);
CREATE TABLE book_tags (name TEXT PRIMARY KEY);
CREATE TABLE books (id TEXT PRIMARY KEY, title TEXT, author TEXT, publisher TEXT, isbn TEXT,
  category_id TEXT REFERENCES categories(id), description TEXT, cover_url TEXT, is_listed INTEGER, created_at INTEGER);
CREATE TABLE borrow_records (id TEXT PRIMARY KEY, user_id TEXT REFERENCES users(id), book_id TEXT REFERENCES books(id),
  request_key TEXT, borrowed_at INTEGER, due_at INTEGER, returned_at INTEGER, created_at INTEGER, updated_at INTEGER);
CREATE TABLE favorites (user_id TEXT REFERENCES users(id), book_id TEXT REFERENCES books(id) ON DELETE CASCADE, created_at INTEGER);
CREATE TABLE book_tag_relations (book_id TEXT REFERENCES books(id) ON DELETE CASCADE, tag TEXT REFERENCES book_tags(name));
CREATE TABLE user_behaviors (user_id TEXT REFERENCES users(id), event_key TEXT,
  book_id TEXT REFERENCES books(id) ON DELETE CASCADE, kind TEXT, created_at INTEGER);
INSERT INTO users VALUES ('reader');
INSERT INTO categories VALUES ('category');
INSERT INTO book_tags VALUES ('tag');
INSERT INTO books VALUES ('book','Title','Author','Publisher','9787900009996','category','Description',NULL,1,${start});
INSERT INTO borrow_records VALUES ('record','reader','book',NULL,${start},${start + 86400000},NULL,${created},${updated});
INSERT INTO favorites VALUES ('reader','book',${created});
INSERT INTO book_tag_relations VALUES ('book','tag');
INSERT INTO user_behaviors VALUES ('reader','view:book','book','view',${created});
`)
    localD1(upgradeDir, ['execute', 'campus_library', '--file', fixturePath, '--json'])
    localD1(upgradeDir, ['migrations', 'apply', 'campus_library'])
    const query = sql => JSON.parse(localD1(upgradeDir, ['execute', 'campus_library', '--command', sql, '--json']))[0].results
    assert.deepEqual(query(`SELECT r.id, r.request_key, r.borrowed_date, r.due_date, r.created_at, r.updated_at, b.location,
      (SELECT COUNT(*) FROM reminder_settings) AS settings,
      (SELECT COUNT(*) FROM favorites) AS favorites, (SELECT COUNT(*) FROM book_tag_relations) AS tags,
      (SELECT COUNT(*) FROM user_behaviors) AS behaviors FROM borrow_records r JOIN books b ON b.id = r.book_id`),
    [{ id: 'record', request_key: 'legacy:record', borrowed_date: '2026-12-01', due_date: '2026-12-02',
      created_at: created, updated_at: updated, location: '未收录', settings: 0, favorites: 1, tags: 1, behaviors: 1 }])
    assert.deepEqual(query('PRAGMA foreign_key_check'), [])
  } finally { removeTestData(upgradeDir) }
})
