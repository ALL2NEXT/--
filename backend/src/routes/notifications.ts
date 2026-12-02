import { Hono } from 'hono'
import { z } from 'zod'
import { ApiError, body, key, ok, pageOf, pagination, validate, type AppEnv } from '../core.ts'
import { stageBit, type Stage } from '../services/loan-time.ts'
import { debugReminder, noticeFields, reminderSettings, syncReminders, type Notice } from '../services/reminders.ts'

export const notifications = new Hono<AppEnv>()
export const settings = new Hono<AppEnv>()
const stageValue = z.literal([7, 3, 1, 0, -1] as const)

settings.get('/reminders', async c => ok(c, await reminderSettings(c.env.DB, c.get('viewer').id)))
settings.put('/reminders', async c => {
  const input = await body(c, z.object({ enabled: z.boolean(), stages: z.array(stageValue).max(5) }))
  const stages = [...new Set<Stage>(input.stages)]
  const mask = stages.reduce<number>((value, stage) => value | stageBit(stage), 0)
  await c.env.DB.prepare(`INSERT INTO reminder_settings VALUES (?, ?, ?)
    ON CONFLICT(user_id) DO UPDATE SET enabled = excluded.enabled, stages = excluded.stages`)
    .bind(c.get('viewer').id, Number(input.enabled), mask).run()
  return ok(c, { ...input, stages })
})

notifications.post('/sync', async c => ok(c, {
  items: await syncReminders(c.env.DB, c.get('viewer').id, Date.now()),
}))

notifications.get('/', async c => {
  const input = validate(z.object(pagination), c.req.query())
  return ok(c, await pageOf(c.env.DB, `SELECT ${noticeFields} FROM notifications n
    WHERE n.user_id = ? ORDER BY n.created_at DESC, n.id`, [c.get('viewer').id], input, (row: Notice) => row))
})

notifications.post('/:id/read', async c => {
  const id = validate(z.string().regex(/^[A-Za-z0-9_-]{1,80}:\d{1,15}:(7|3|1|0|-1)$/), c.req.param('id'))
  const row = await c.env.DB.prepare(`UPDATE notifications SET read_at = COALESCE(read_at, ?)
    WHERE id = ? AND user_id = ? RETURNING read_at AS readAt`)
    .bind(Date.now(), id, c.get('viewer').id).first()
  if (!row) throw new ApiError(404, 'NOTICE_NOT_FOUND', '未找到这条消息')
  return ok(c, row)
})

notifications.post('/debug', async c => {
  if (c.env.APP_ENV !== 'development') throw new ApiError(404, 'NOT_FOUND', '接口不存在')
  const input = await body(c, z.object({ borrowId: key, stage: stageValue }))
  return ok(c, await debugReminder(c.env.DB, c.get('viewer').id, input.borrowId, input.stage))
})
