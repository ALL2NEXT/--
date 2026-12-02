import { ApiError } from '../core.ts'
import { bookFields, toBook, type BookRow } from './catalog.ts'

export type LoanRow = BookRow & {
  loan_id: string; user_id: string; borrowed_date: string; due_date: string; registered_due_date: string;
  returned_date: string | null; loan_created_at: number; loan_updated_at: number; deleted_at: number | null;
}
export const loanFields = `r.id AS loan_id, r.user_id, r.borrowed_date, r.due_date, r.registered_due_date,
  r.returned_date, r.created_at AS loan_created_at, r.updated_at AS loan_updated_at, r.deleted_at, ${bookFields}`
export const loanSource = `borrow_records r JOIN books b ON r.book_id = b.id
  JOIN categories c ON c.id = b.category_id`

export function toLoan(row: LoanRow) {
  return {
    id: row.loan_id, userId: row.user_id, book: toBook(row),
    borrowedDate: row.borrowed_date, dueDate: row.due_date, returnedDate: row.returned_date,
    createdAt: row.loan_created_at, updatedAt: row.loan_updated_at,
  }
}

export function loanQuery(db: D1Database, id: string, userId: string | null) {
  return db.prepare(`SELECT ${loanFields} FROM ${loanSource}
    WHERE r.id = ? AND (? IS NULL OR r.user_id = ?) AND r.deleted_at IS NULL`).bind(id, userId, userId)
}

export const missingLoan = () => new ApiError(404, 'BORROW_NOT_FOUND', '未找到这条借阅记录')

export async function userLoan(db: D1Database, userId: string, id: string) {
  const row = await loanQuery(db, id, userId).first<LoanRow>()
  if (!row) throw missingLoan()
  return toLoan(row)
}

export async function updateLoan(
  db: D1Database, id: string, userId: string | null, change: { dueDate: string } | { returnedDate: string }, now: number,
) {
  const date = 'dueDate' in change ? change.dueDate : change.returnedDate
  const column = 'dueDate' in change ? 'due_date' : 'returned_date'
  const [, query] = await db.batch([
    db.prepare(`UPDATE borrow_records SET ${column} = ?, updated_at = MAX(updated_at + 1, ?)
      WHERE id = ? AND (? IS NULL OR user_id = ?) AND deleted_at IS NULL AND returned_date IS NULL
        AND borrowed_date <= ? AND ${column} IS NOT ?`).bind(date, now, id, userId, userId, date, date),
    loanQuery(db, id, userId),
  ])
  const row = query.results[0] as LoanRow | undefined
  if (!row) throw missingLoan()
  if (row.returned_date !== null && !('returnedDate' in change && row.returned_date === date)) {
    throw new ApiError(409, 'ALREADY_RETURNED', '这条记录已标记归还')
  }
  if (date < row.borrowed_date) throw new ApiError(400, 'INVALID_DATE_ORDER', '日期不能早于借阅日期')
  return toLoan(row)
}
