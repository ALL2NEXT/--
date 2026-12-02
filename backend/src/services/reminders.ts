import { ApiError } from '../core.ts'
import { DAY, daysRemaining, reminderCopy, stageAt, stageBit, STAGES, type Stage } from './loan-time.ts'

type SettingsRow = { enabled: number; stages: number }
export type Notice = {
  id: string; borrowId: string; dueAt: number; stage: Stage; title: string; body: string;
  createdAt: number; readAt: number | null; resolvedAt: number | null;
}
export const noticeFields = `n.id, n.borrow_id AS borrowId, n.due_at AS dueAt, n.stage,
  n.title, n.body, n.created_at AS createdAt, n.read_at AS readAt, n.resolved_at AS resolvedAt`

export async function reminderSettings(db: D1Database, userId: string) {
  const row = await db.prepare('SELECT enabled, stages FROM reminder_settings WHERE user_id = ?')
    .bind(userId).first<SettingsRow>()
  return {
    enabled: (row?.enabled ?? 1) === 1,
    stages: STAGES.filter(stage => ((row?.stages ?? 31) & stageBit(stage)) !== 0),
  }
}

export async function syncReminders(db: D1Database, userId: string, now: number) {
  const [settings, { results: loans }] = await Promise.all([
    reminderSettings(db, userId),
    db.prepare(`SELECT r.id, r.due_at AS dueAt, b.title FROM borrow_records r
      JOIN books b ON b.id = r.book_id WHERE r.user_id = ? AND r.returned_at IS NULL`)
      .bind(userId).all<{ id: string; dueAt: number; title: string }>(),
  ])
  if (!settings.enabled) return []
  const pending = loans.flatMap(loan => {
    const stage = stageAt(loan.dueAt, now)
    if (stage === null || !settings.stages.includes(stage)) return []
    return [{
      id: `${loan.id}:${loan.dueAt}:${stage}`, borrowId: loan.id, dueAt: loan.dueAt, stage, bit: stageBit(stage),
      ...reminderCopy(stage, loan.title, daysRemaining(loan.dueAt, now)),
    }]
  })
  if (!pending.length) return []
  const json = JSON.stringify(pending)
  const currentLoans = `FROM json_each(?) AS pending
    JOIN borrow_records r ON r.id = json_extract(pending.value, '$.borrowId')
      AND r.due_at = json_extract(pending.value, '$.dueAt') AND r.returned_at IS NULL
    JOIN reminder_settings s ON s.user_id = r.user_id
      AND s.enabled = 1 AND (s.stages & json_extract(pending.value, '$.bit')) <> 0`
  // 写入前再次校验借阅、应还时间和提醒设置，并依赖唯一约束避免重复生成通知。
  const result = await db.batch<Notice>([
    db.prepare(`INSERT INTO reminder_records (borrow_id, due_at, stage, created_at)
      SELECT r.id, r.due_at, json_extract(pending.value, '$.stage'), ?
      ${currentLoans} WHERE r.user_id = ? ON CONFLICT DO NOTHING`).bind(now, json, userId),
    db.prepare(`INSERT INTO notifications (id, user_id, borrow_id, due_at, stage, title, body, created_at)
      SELECT json_extract(pending.value, '$.id'), r.user_id, r.id, r.due_at,
        json_extract(pending.value, '$.stage'), json_extract(pending.value, '$.title'),
        json_extract(pending.value, '$.body'), ?
      ${currentLoans} WHERE r.user_id = ? ON CONFLICT DO NOTHING`).bind(now, json, userId),
    db.prepare(`SELECT ${noticeFields} ${currentLoans} JOIN notifications n
      ON n.id = json_extract(pending.value, '$.id')
      WHERE r.user_id = ? AND n.resolved_at IS NULL ORDER BY n.due_at, n.id`).bind(json, userId),
  ])
  return result[2].results
}

export async function debugReminder(db: D1Database, userId: string, borrowId: string, stage: Stage): Promise<Notice> {
  const loan = await db.prepare(`SELECT r.id, r.due_at AS dueAt, b.title FROM borrow_records r
    JOIN books b ON b.id = r.book_id WHERE r.user_id = ? AND r.id = ? AND r.returned_at IS NULL`)
    .bind(userId, borrowId).first<{ id: string; dueAt: number; title: string }>()
  if (!loan) throw new ApiError(404, 'BORROW_NOT_FOUND', '请选择一条当前借阅')
  const simulated = loan.dueAt - stage * DAY
  const computedStage = stageAt(loan.dueAt, simulated)!
  const copy = reminderCopy(computedStage, loan.title, daysRemaining(loan.dueAt, simulated))
  return {
    ...copy, title: `演示 · ${copy.title}`, id: 'preview.' + crypto.randomUUID(), borrowId,
    dueAt: loan.dueAt, stage: computedStage, createdAt: Date.now(), readAt: null, resolvedAt: null,
  }
}
