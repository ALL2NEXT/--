import { Hono } from 'hono'
import { z } from 'zod'
import { body, ok, type AppEnv } from '../core.ts'

const stages = [7, 3, 1, 0, -1] as const
export type SettingsRow = { enabled: number; stages: number }

export const settingsQuery = (db: D1Database, userId: string) =>
  db.prepare('SELECT enabled, stages FROM reminder_settings WHERE user_id = ?').bind(userId)

export function toReminderSettings(row?: SettingsRow | null) {
  return {
    enabled: row?.enabled !== 0,
    stages: stages.filter((_, index) => ((row?.stages ?? 31) & (1 << index)) !== 0),
  }
}

export const settings = new Hono<AppEnv>()
settings.get('/reminders', async c => ok(c,
  toReminderSettings(await settingsQuery(c.env.DB, c.get('viewer').id).first<SettingsRow>())))

settings.put('/reminders', async c => {
  const input = await body(c, z.object({ enabled: z.boolean(), stages: z.array(z.literal(stages)).max(stages.length) }))
  const mask = stages.reduce<number>((value, stage, index) => value | (input.stages.includes(stage) ? 1 << index : 0), 0)
  const row = { enabled: Number(input.enabled), stages: mask }
  await c.env.DB.prepare(`INSERT INTO reminder_settings (user_id, enabled, stages) VALUES (?, ?, ?)
    ON CONFLICT(user_id) DO UPDATE SET enabled = excluded.enabled, stages = excluded.stages`)
    .bind(c.get('viewer').id, row.enabled, row.stages).run()
  return ok(c, toReminderSettings(row))
})
