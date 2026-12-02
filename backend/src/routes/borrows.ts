import { Hono } from 'hono'
import { z } from 'zod'
import { ApiError, body, idempotencyKey, key, ok, pageOf, pagination, validate, type AppEnv } from '../core.ts'
import { loanFields, loanSource, missingLoan, toLoan, updateLoan, userLoan, type LoanRow } from '../repositories/loans.ts'
import { campusDate } from '../services/campus-date.ts'
import { settingsQuery, toReminderSettings, type SettingsRow } from './settings.ts'

export const borrows = new Hono<AppEnv>()
const filters = z.object({ ...pagination, status: z.enum(['active', 'returned']).default('active') })
const businessDate = z.iso.date('日期必须是有效的 YYYY-MM-DD').refine(
  value => !value.startsWith('0000-'), '年份必须在 0001 至 9999 之间',
)

borrows.get('/', async c => {
  const input = validate(filters, c.req.query())
  const active = input.status === 'active'
  return ok(c, await pageOf(c.env.DB, `SELECT ${loanFields} FROM ${loanSource}
    WHERE r.user_id = ? AND r.deleted_at IS NULL AND r.returned_date ${active ? 'IS NULL' : 'IS NOT NULL'}
    ORDER BY ${active ? 'r.due_date' : 'r.returned_date DESC'}, r.id`,
  [c.get('viewer').id], input, toLoan))
})

borrows.get('/snapshot', async c => {
  const db = c.env.DB
  const userId = c.get('viewer').id
  const [active, settings] = await db.batch([
    db.prepare(`SELECT ${loanFields} FROM ${loanSource}
      WHERE r.user_id = ? AND r.deleted_at IS NULL AND r.returned_date IS NULL
      ORDER BY r.due_date, r.id`).bind(userId),
    settingsQuery(db, userId),
  ])
  return ok(c, { loans: (active.results as LoanRow[]).map(toLoan),
    settings: toReminderSettings(settings.results[0] as SettingsRow | undefined) })
})

borrows.get('/:id', async c => ok(c, await userLoan(c.env.DB, c.get('viewer').id, validate(key, c.req.param('id')))))

borrows.post('/', async c => {
  const { bookId, borrowedDate, dueDate } = await body(c, z.strictObject({
    bookId: key, borrowedDate: businessDate, dueDate: businessDate,
  }))
  const requestKey = idempotencyKey(c)
  const userId = c.get('viewer').id
  const id = crypto.randomUUID()
  const db = c.env.DB
  const now = Date.now()
  if (borrowedDate > campusDate(now)) throw new ApiError(400, 'FUTURE_BORROW', '借阅日期不能晚于今天')
  if (dueDate < borrowedDate) throw new ApiError(400, 'INVALID_DATE_ORDER', '应还日期不能早于借阅日期')

  let row: LoanRow | undefined
  try {
    const [, query] = await db.batch<LoanRow>([
      db.prepare(`INSERT INTO borrow_records
        (id, user_id, book_id, request_key, borrowed_date, due_date, registered_due_date, created_at, updated_at)
        SELECT ?, ?, b.id, ?, ?, ?, ?, ?, ? FROM books b WHERE b.id = ? AND b.is_listed = 1
          AND NOT EXISTS (SELECT 1 FROM borrow_records WHERE user_id = ? AND request_key = ?)`)
        .bind(id, userId, requestKey, borrowedDate, dueDate, dueDate, now, now, bookId, userId, requestKey),
      db.prepare(`SELECT ${loanFields} FROM ${loanSource} WHERE r.user_id = ? AND r.request_key = ?`)
        .bind(userId, requestKey),
    ])
    row = query.results[0]
  } catch (error) {
    if (String(error).includes('borrow_records.user_id, borrow_records.book_id')) {
      throw new ApiError(409, 'ALREADY_REGISTERED', '这本图书已有一条当前借阅记录')
    }
    throw error
  }
  if (!row) throw new ApiError(404, 'BOOK_NOT_FOUND', '图书不存在或已停用')
  if (row.id !== bookId || row.borrowed_date !== borrowedDate || row.registered_due_date !== dueDate) {
    throw new ApiError(409, 'IDEMPOTENCY_CONFLICT', '请求编号已用于另一条登记')
  }
  if (row.deleted_at !== null) throw missingLoan()
  return ok(c, toLoan(row), row.loan_id === id ? 201 : 200)
})

export const changeDueDate = z.strictObject({ dueDate: businessDate })
const changeLoan = z.union([changeDueDate, z.strictObject({ returnedDate: businessDate })])

borrows.patch('/:id', async c => {
  const id = validate(key, c.req.param('id'))
  const input = await body(c, changeLoan)
  const now = Date.now()
  if ('returnedDate' in input && input.returnedDate > campusDate(now)) {
    throw new ApiError(400, 'FUTURE_RETURN', '归还日期不能晚于今天')
  }
  return ok(c, await updateLoan(c.env.DB, id, c.get('viewer').id, input, now))
})

borrows.delete('/:id', async c => {
  const id = validate(key, c.req.param('id'))
  const now = Date.now()
  const row = await c.env.DB.prepare(`UPDATE borrow_records SET deleted_at = COALESCE(deleted_at, ?),
    updated_at = CASE WHEN deleted_at IS NULL THEN MAX(updated_at + 1, ?) ELSE updated_at END
    WHERE id = ? AND user_id = ? RETURNING id`).bind(now, now, id, c.get('viewer').id).first()
  if (!row) throw missingLoan()
  return ok(c, { deleted: true })
})
