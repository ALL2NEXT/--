import { ApiError } from '../core.ts'
import { bookFields, toBook, type BookRow } from './catalog.ts'
import { campusDayStart, DAY, daysRemaining } from '../services/loan-time.ts'

export type LoanRow = BookRow & {
  loan_id: string; user_id: string; borrowed_at: number; due_at: number;
  returned_at: number | null; renewal_count: number; renewal_limit: number; renewal_days: number;
}
export const loanFields = `r.id AS loan_id, r.user_id, r.borrowed_at, r.due_at,
  r.returned_at, r.renewal_count, rules.renewal_limit, rules.renewal_days, ${bookFields}`
export const loanSource = `borrow_records r JOIN books b ON r.book_id = b.id
  JOIN categories c ON c.id = b.category_id JOIN library_rules rules ON rules.id = 1`

export function toLoan(row: LoanRow, now: number) {
  const remainingDays = daysRemaining(row.due_at, now)
  const state = row.returned_at !== null ? 'returned' : remainingDays < 0 ? 'overdue' : 'active'
  return {
    id: row.loan_id, book: toBook(row), borrowedAt: row.borrowed_at, dueAt: row.due_at,
    returnedAt: row.returned_at, renewals: row.renewal_count, remainingDays,
    renewalLimit: row.renewal_limit, renewalDays: row.renewal_days,
    status: state, canRenew: state === 'active' && row.renewal_count < row.renewal_limit,
  }
}

export async function userLoan(db: D1Database, userId: string, id: string, now: number) {
  const row = await db.prepare(`SELECT ${loanFields} FROM ${loanSource} WHERE r.id = ? AND r.user_id = ?`)
    .bind(id, userId).first<LoanRow>()
  if (!row) throw new ApiError(404, 'BORROW_NOT_FOUND', '未找到这条借阅记录')
  return toLoan(row, now)
}

export async function upcomingLoans(db: D1Database, userId: string, now: number) {
  const { results } = await db.prepare(`SELECT ${loanFields} FROM ${loanSource}
    WHERE r.user_id = ? AND r.returned_at IS NULL AND r.due_at < ?
    ORDER BY r.due_at, r.id LIMIT 3`).bind(userId, campusDayStart(now) + 8 * DAY).all<LoanRow>()
  return results.map(row => toLoan(row, now))
}
