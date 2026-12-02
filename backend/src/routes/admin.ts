import { Hono } from 'hono'
import { z } from 'zod'
import { ApiError, body, key, ok, optionalHttps, pageOf, pagination, text, validate, type AppEnv } from '../core.ts'
import { requireAdmin } from '../middleware/auth.ts'
import { bookFields, bookSource, categories, getBook, toBook } from '../repositories/catalog.ts'
import { loanFields, loanSource, toLoan, type LoanRow } from '../repositories/loans.ts'
import { campusDayStart, DAY } from '../services/loan-time.ts'
import { catalogFilter, searchFilters } from './catalog.ts'
import { profileFields, type Profile } from './auth.ts'

export const admin = new Hono<AppEnv>()
admin.use('*', requireAdmin)

admin.get('/dashboard', async c => {
  const db = c.env.DB
  const today = campusDayStart(Date.now())
  const start = today - 6 * DAY
  const [summary, { results: history }, { results: popular }] = await Promise.all([
    db.prepare(`SELECT
      (SELECT COUNT(*) FROM books WHERE is_listed = 1) AS listedBooks,
      (SELECT COUNT(*) FROM books WHERE is_listed = 1 AND available_copies = 0) AS outOfStock,
      (SELECT COUNT(*) FROM users WHERE role = 'student') AS students,
      (SELECT COUNT(*) FROM borrow_records WHERE returned_at IS NULL) AS activeLoans,
      (SELECT COUNT(*) FROM borrow_records WHERE returned_at IS NULL AND due_at < ?) AS overdueLoans`)
      .bind(today).first(),
    db.prepare(`SELECT CAST((borrowed_at - ?) / ? AS INTEGER) AS dayIndex, COUNT(*) AS count
      FROM borrow_records WHERE borrowed_at >= ? AND borrowed_at < ? GROUP BY dayIndex`)
      .bind(start, DAY, start, today + DAY).all<{ dayIndex: number; count: number }>(),
    db.prepare(`SELECT b.id, b.title, b.author, COUNT(*) AS count FROM borrow_records r
      JOIN books b ON b.id = r.book_id WHERE r.borrowed_at >= ? AND r.borrowed_at < ?
      GROUP BY b.id ORDER BY count DESC, b.title, b.id LIMIT 5`).bind(start, today + DAY).all(),
  ])
  const counts = new Map(history.map(row => [row.dayIndex, row.count]))
  const last7Days = Array.from({ length: 7 }, (_, index) => ({
    date: new Date(start + index * DAY + 8 * 3600000).toISOString().slice(0, 10),
    count: counts.get(index) ?? 0,
  }))
  return ok(c, { summary, last7Days, popular })
})

admin.get('/books', async c => {
  const input = validate(searchFilters.extend({
    listing: z.enum(['all', 'listed', 'unlisted']).default('all'),
    stock: z.enum(['all', 'none']).default('all'),
  }), c.req.query())
  const { where, bindings, order } = catalogFilter(input)
  const listing = input.listing === 'all' ? null : Number(input.listing === 'listed')
  return ok(c, await pageOf(c.env.DB, `SELECT ${bookFields} FROM ${bookSource}
    WHERE ${where} AND (? IS NULL OR b.is_listed = ?) AND (? = 'all' OR b.available_copies = 0)
    ORDER BY ${order}`, [...bindings, listing, listing, input.stock], input, toBook))
})

admin.get('/books/:id', async c => {
  const book = await getBook(c.env.DB, validate(key, c.req.param('id')), true)
  if (!book) throw new ApiError(404, 'BOOK_NOT_FOUND', '图书不存在')
  return ok(c, book)
})

const bookInput = z.object({
  title: text(150, '书名'), author: text(100, '作者'), publisher: text(100, '出版社'),
  isbn: z.string().trim().transform(value => value.replace(/[\s-]/g, '').toUpperCase())
    .refine(value => /^(\d{13}|\d{9}[0-9X])$/.test(value), '请输入 10 位或 13 位 ISBN'),
  categoryId: key, description: text(3000, '简介'), location: text(100, '馆藏位置'),
  coverUrl: optionalHttps, totalCopies: z.number().int().min(0).max(9999),
  tags: z.array(text(30, '标签')).max(12).default([]),
})

function bookWriteError(error: unknown): never {
  const detail = String(error)
  if (detail.includes('books.isbn')) throw new ApiError(409, 'ISBN_EXISTS', '该 ISBN 已存在')
  if (detail.includes('FOREIGN KEY constraint failed')) throw new ApiError(400, 'INVALID_CATEGORY', '所选分类不存在')
  if (detail.includes('available_copies')) {
    throw new ApiError(409, 'COPIES_IN_USE', '馆藏总量不能低于当前在借数量')
  }
  throw error
}

function tagStatements(db: D1Database, bookId: string, tags: string[]) {
  const data = JSON.stringify([...new Set(tags)])
  return [
    db.prepare('DELETE FROM book_tag_relations WHERE book_id = ?').bind(bookId),
    db.prepare(`INSERT OR IGNORE INTO book_tags SELECT j.value FROM json_each(?) j
      WHERE EXISTS (SELECT 1 FROM books WHERE id = ?)`).bind(data, bookId),
    db.prepare(`INSERT INTO book_tag_relations SELECT b.id, j.value
      FROM books b JOIN json_each(?) j WHERE b.id = ?`).bind(data, bookId),
  ]
}

admin.post('/books', async c => {
  const input = await body(c, bookInput)
  const db = c.env.DB
  const id = crypto.randomUUID()
  try {
    await db.batch([
      db.prepare(`INSERT INTO books (id, title, author, publisher, isbn, category_id, description, location,
        cover_url, total_copies, available_copies, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`)
        .bind(id, input.title, input.author, input.publisher, input.isbn, input.categoryId, input.description,
          input.location, input.coverUrl, input.totalCopies, input.totalCopies, Date.now()),
      ...tagStatements(db, id, input.tags),
    ])
  } catch (error) { bookWriteError(error) }
  return ok(c, await getBook(db, id, true), 201)
})

admin.put('/books/:id', async c => {
  const id = validate(key, c.req.param('id'))
  const input = await body(c, bookInput)
  const db = c.env.DB
  try {
    const [update] = await db.batch([
      db.prepare(`UPDATE books SET title = ?, author = ?, publisher = ?, isbn = ?, category_id = ?, description = ?,
        location = ?, cover_url = ?, available_copies = ? - (total_copies - available_copies), total_copies = ?
        WHERE id = ?`).bind(input.title, input.author, input.publisher, input.isbn, input.categoryId,
        input.description, input.location, input.coverUrl, input.totalCopies, input.totalCopies, id),
      ...tagStatements(db, id, input.tags),
    ])
    if (!update.meta.changes) throw new ApiError(404, 'BOOK_NOT_FOUND', '图书不存在')
  } catch (error) { bookWriteError(error) }
  return ok(c, await getBook(db, id, true))
})

admin.patch('/books/:id/listing', async c => {
  const id = validate(key, c.req.param('id'))
  const { listed } = await body(c, z.object({ listed: z.boolean() }))
  const row = await c.env.DB.prepare('UPDATE books SET is_listed = ? WHERE id = ? RETURNING id')
    .bind(Number(listed), id).first()
  if (!row) throw new ApiError(404, 'BOOK_NOT_FOUND', '图书不存在')
  return ok(c, { id, listed })
})

const categoryInput = z.object({ name: text(40, '分类名称'), sortOrder: z.number().int().min(0).max(9999) })
function categoryError(error: unknown): never {
  if (String(error).includes('categories.name')) {
    throw new ApiError(409, 'CATEGORY_EXISTS', '同名分类已存在')
  }
  if (String(error).includes('FOREIGN KEY constraint failed')) {
    throw new ApiError(409, 'CATEGORY_IN_USE', '该分类还有图书，请先把图书移到其他分类')
  }
  throw error
}

admin.get('/categories', async c => ok(c, await categories(c.env.DB)))
admin.post('/categories', async c => {
  const input = await body(c, categoryInput)
  const id = crypto.randomUUID()
  try {
    await c.env.DB.prepare('INSERT INTO categories VALUES (?, ?, ?)').bind(id, input.name, input.sortOrder).run()
  } catch (error) { categoryError(error) }
  return ok(c, { id, ...input, bookCount: 0 }, 201)
})
admin.put('/categories/:id', async c => {
  const id = validate(key, c.req.param('id'))
  const input = await body(c, categoryInput)
  try {
    const result = await c.env.DB.prepare('UPDATE categories SET name = ?, sort_order = ? WHERE id = ?')
      .bind(input.name, input.sortOrder, id).run()
    if (!result.meta.changes) throw new ApiError(404, 'CATEGORY_NOT_FOUND', '分类不存在')
  } catch (error) { categoryError(error) }
  return ok(c, { id, ...input })
})
admin.delete('/categories/:id', async c => {
  const id = validate(key, c.req.param('id'))
  try {
    const result = await c.env.DB.prepare('DELETE FROM categories WHERE id = ?').bind(id).run()
    if (!result.meta.changes) throw new ApiError(404, 'CATEGORY_NOT_FOUND', '分类不存在')
  } catch (error) { categoryError(error) }
  return ok(c, { deleted: true })
})

const keyword = z.string().trim().max(120, '搜索词过长').default('')
admin.get('/users', async c => {
  const input = validate(z.object({ ...pagination, q: keyword, role: z.enum(['all', 'student', 'admin']).default('all') }),
    c.req.query())
  return ok(c, await pageOf(c.env.DB, `SELECT ${profileFields} FROM users
    WHERE (instr(lower(student_no), lower(?)) > 0 OR instr(lower(nickname), lower(?)) > 0 OR ? = '')
      AND (? = 'all' OR role = ?) ORDER BY created_at DESC, id`,
  [input.q, input.q, input.q, input.role, input.role], input, (row: Profile) => row))
})

admin.get('/borrows', async c => {
  const input = validate(z.object({ ...pagination, q: keyword, userId: key.optional(),
    status: z.enum(['all', 'active', 'returned', 'overdue']).default('all'),
  }), c.req.query())
  const now = Date.now()
  const conditions = {
    all: '1 = 1',
    active: 'r.returned_at IS NULL',
    returned: 'r.returned_at IS NOT NULL',
    overdue: 'r.returned_at IS NULL AND r.due_at < ?',
  }
  return ok(c, await pageOf(c.env.DB, `SELECT ${loanFields}, u.student_no AS studentNo, u.nickname FROM ${loanSource}
    JOIN users u ON u.id = r.user_id
    WHERE (? IS NULL OR r.user_id = ?) AND (? = '' OR instr(lower(b.title), lower(?)) > 0
      OR instr(lower(u.student_no), lower(?)) > 0 OR instr(lower(u.nickname), lower(?)) > 0)
      AND ${conditions[input.status]} ORDER BY ${input.status === 'overdue' ? 'r.due_at' : 'r.borrowed_at DESC'}, r.id`,
  [input.userId ?? null, input.userId ?? null, input.q, input.q, input.q, input.q,
    ...(input.status === 'overdue' ? [campusDayStart(now)] : [])], input,
  (row: LoanRow & { studentNo: string; nickname: string }) =>
    ({ ...toLoan(row, now), studentNo: row.studentNo, nickname: row.nickname })))
})
