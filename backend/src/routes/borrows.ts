import { Hono } from 'hono'
import { z } from 'zod'
import { ApiError, body, idempotencyKey, key, ok, pageOf, pagination, validate, type AppEnv } from '../core.ts'
import { loanFields, loanSource, toLoan, userLoan, type LoanRow } from '../repositories/loans.ts'
import { campusDayStart, DAY } from '../services/loan-time.ts'

export const borrows = new Hono<AppEnv>()
const filters = z.object({ ...pagination, status: z.enum(['active', 'returned']).default('active') })

borrows.get('/', async c => {
  const input = validate(filters, c.req.query())
  const now = Date.now()
  const active = input.status === 'active'
  return ok(c, await pageOf(c.env.DB, `SELECT ${loanFields} FROM ${loanSource}
    WHERE r.user_id = ? AND r.returned_at ${active ? 'IS NULL' : 'IS NOT NULL'}
    ORDER BY ${active ? 'r.due_at' : 'r.returned_at DESC'}, r.id`,
  [c.get('viewer').id], input, (row: LoanRow) => toLoan(row, now)))
})

borrows.get('/:id', async c => ok(c, await userLoan(c.env.DB, c.get('viewer').id,
  validate(key, c.req.param('id')), Date.now())))

const loanErrors: Record<string, [404 | 409, string]> = {
  ALREADY_BORROWED: [409, '这本书还在你的当前借阅中'],
  OUT_OF_STOCK: [409, '这本书已经借完了'],
  BORROW_LIMIT: [409, '已达到可同时借阅数量上限'],
  BOOK_NOT_FOUND: [404, '图书不存在或已下架'],
  BORROW_NOT_FOUND: [404, '未找到这条借阅记录'],
  ALREADY_RETURNED: [409, '该图书已经归还'],
  OVERDUE: [409, '逾期图书不能续借'],
  RENEWAL_LIMIT: [409, '已达到续借次数上限'],
}

function rethrowLoanError(error: unknown): never {
  const detail = String(error)
  for (const [code, [status, message]] of Object.entries(loanErrors)) {
    if (detail.includes(code)) throw new ApiError(status, code, message)
  }
  throw error
}

borrows.post('/', async c => {
  const { bookId } = await body(c, z.object({ bookId: key }))
  const requestKey = idempotencyKey(c)
  const userId = c.get('viewer').id
  const newId = crypto.randomUUID()
  const db = c.env.DB
  const now = Date.now()
  try {
    const [, query] = await db.batch<LoanRow>([
      db.prepare(`INSERT INTO borrow_records (id, user_id, book_id, request_key, borrowed_at, due_at)
        SELECT ?, ?, ?, ?, ?, ? + loan_days * ? FROM library_rules WHERE id = 1 AND NOT EXISTS (
          SELECT 1 FROM borrow_records WHERE user_id = ? AND request_key = ?
        )`).bind(newId, userId, bookId, requestKey, now, now, DAY, userId, requestKey),
      db.prepare(`SELECT ${loanFields} FROM ${loanSource} WHERE r.user_id = ? AND r.request_key = ?`)
        .bind(userId, requestKey),
    ])
    const row = query.results[0]
    if (row.id !== bookId) throw new ApiError(409, 'IDEMPOTENCY_CONFLICT', '请求编号已用于另一项借阅操作')
    return ok(c, toLoan(row, now), row.loan_id === newId ? 201 : 200)
  } catch (error) {
    rethrowLoanError(error)
  }
})

borrows.post('/:id/:action{renew|return}', async c => {
  const loanId = validate(key, c.req.param('id'))
  const action = c.req.param('action')
  const db = c.env.DB
  const userId = c.get('viewer').id
  const requestKey = idempotencyKey(c)
  const now = Date.now()
  try {
    const [, query] = await db.batch<{ borrow_id: string; action: string }>([
      db.prepare(`INSERT INTO borrow_actions SELECT ?, ?, ?, ?, ?, ?
        WHERE NOT EXISTS (SELECT 1 FROM borrow_actions WHERE user_id = ? AND request_key = ?)`)
        .bind(userId, requestKey, loanId, action, now, campusDayStart(now), userId, requestKey),
      db.prepare('SELECT borrow_id, action FROM borrow_actions WHERE user_id = ? AND request_key = ?')
        .bind(userId, requestKey),
    ])
    const previous = query.results[0]
    if (previous.borrow_id !== loanId || previous.action !== action) {
      throw new ApiError(409, 'IDEMPOTENCY_CONFLICT', '请求编号已用于另一项操作')
    }
    return ok(c, await userLoan(db, userId, loanId, now))
  } catch (error) {
    rethrowLoanError(error)
  }
})
