import { randomBytes, scryptSync } from 'node:crypto'
import { spawnSync } from 'node:child_process'
import { mkdirSync, writeFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { collections, demoBooks } from './catalog.mjs'
import { campusDate } from '../src/services/campus-date.ts'

const day = 86400000
const now = Date.now()
const remote = process.argv.includes('--remote')
const catalogOnly = process.argv.includes('--catalog-only')
if (remote && !catalogOnly) {
  console.error('远程初始化仅支持导入馆藏，请运行 npm run db:seed:catalog -- --remote。')
  process.exit(1)
}
const sql = [`-- 校园图书演示数据。书名、出版社、馆藏均为模拟。\n`]
const quote = value => value == null ? 'NULL' : typeof value === 'number' ? String(value) :
  "'" + value.replaceAll("'", "''") + "'"
const tuple = values => values.map(quote).join(', ')
const insert = (table, values) => sql.push(`INSERT OR IGNORE INTO ${table} VALUES (${tuple(values)});`)

function passwordHash(value) {
  const salt = randomBytes(16)
  const hash = scryptSync(value, salt, 32, { N: 32768, r: 8, p: 3, maxmem: 48 * 1024 * 1024 })
  return `scrypt-v1:${salt.toString('hex')}:${hash.toString('hex')}`
}
for (const [index, [id, name]] of collections.entries()) insert('categories', [id, name, (index + 1) * 10])

const books = demoBooks(now)
for (const book of books) {
  sql.push(`INSERT OR IGNORE INTO books
    (id, title, author, publisher, isbn, category_id, description, location, cover_url, created_at)
    VALUES (${tuple([book.id, book.title, book.author, book.publisher, book.isbn, book.category,
    book.description, book.location, null, book.createdAt])});`)
  for (const tag of book.tags) {
    insert('book_tags', [tag])
    insert('book_tag_relations', [book.id, tag])
  }
}

if (!catalogOnly) {
  const accounts = [
    ['demo-student', '20260001', 'CampusDemo26!', 'student', '林同学', '信息工程学院', '软件工程'],
    ['demo-reader2', '20260002', 'CampusDemo26!', 'student', '陈同学', '文学院', '汉语言文学'],
    ['demo-reader3', '20260003', 'CampusDemo26!', 'student', '沈同学', '理学院', '应用物理'],
    ['demo-admin', 'ADMIN001', 'LibraryAdmin26!', 'admin', '数据管理员', '', ''],
  ]
  for (const [id, studentNo, password, role, name, college, major] of accounts) {
    insert('users', [id, studentNo, passwordHash(password), role, name, null, college, major, now - 90 * day])
    insert('reminder_settings', [id, 1, 31])
  }

  function loan(id, userId, bookId, started, due, returned) {
    sql.push(`INSERT INTO borrow_records
      (id, user_id, book_id, request_key, borrowed_date, due_date, registered_due_date, returned_date, created_at, updated_at)
      SELECT ${tuple([id, userId, bookId, id, campusDate(started), campusDate(due), campusDate(due),
      returned == null ? null : campusDate(returned), started, returned ?? started])}
      WHERE NOT EXISTS (SELECT 1 FROM borrow_records WHERE id = ${quote(id)});`)
  }
  loan('demo-loan-soon', 'demo-student', 'demo-001', now - 27 * day, now + 3 * day, null)
  loan('demo-loan-overdue', 'demo-student', 'demo-014', now - 32 * day, now - 2 * day, null)
  loan('demo-loan-week', 'demo-student', 'demo-035', now - 23 * day, now + 7 * day, null)
  loan('demo-loan-extended', 'demo-reader2', 'demo-006', now - 5 * day, now + 25 * day, null)
  const popularBooks = [2, 3, 12, 13, 23, 24, 31, 37, 41, 43, 51, 62, 71, 84, 92]
  for (let index = 0; index < 65; index++) {
    const bookIndex = popularBooks[index % popularBooks.length] - 1
    const userId = accounts[index % 3][0]
    const started = now - (3 + index % 30) * day
    loan(`demo-archive-${index}`, userId, books[bookIndex].id, started, started + 30 * day, started + 2 * day)
  }
  for (const categoryId of ['computer', 'design']) insert('user_preferences', ['demo-student', categoryId])
  for (const bookId of ['demo-003', 'demo-043']) {
    insert('favorites', ['demo-student', bookId, now - day])
  }
  for (const bookId of ['demo-005', 'demo-041', 'demo-022']) {
    insert('user_behaviors', ['demo-student', `seed-view:${bookId}`, bookId, 'view', now - 2 * day])
  }
}

const output = new URL('./.generated/', import.meta.url)
mkdirSync(output, { recursive: true })
const file = new URL(catalogOnly ? './catalog.sql' : './demo.sql', output)
writeFileSync(file, sql.join('\n'), 'utf8')
const wrangler = fileURLToPath(new URL('../node_modules/wrangler/bin/wrangler.js', import.meta.url))
const cwd = fileURLToPath(new URL('../', import.meta.url))
const dataDir = process.env.CAMPUS_D1_DIRECTORY
const args = ['d1', 'execute', 'campus_library', remote ? '--remote' : '--local', '--file', fileURLToPath(file), '--json']
if (remote) args.push('--config', 'wrangler.production.toml')
else if (dataDir) args.push('--persist-to', dataDir)
const result = spawnSync(process.execPath, [wrangler, ...args], { cwd, encoding: 'utf8', maxBuffer: 16 * 1024 * 1024 })
if (result.status !== 0) process.stderr.write(result.stderr || result.stdout || 'Wrangler 执行失败\n')
if (result.status !== 0) process.exit(result.status ?? 1)
console.log(`${catalogOnly ? '模拟馆藏' : '演示数据'}已初始化。图书 ${books.length} 本，分类 ${collections.length} 种。`)
