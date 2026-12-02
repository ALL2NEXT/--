import { Hono } from 'hono'
import { z } from 'zod'
import { ApiError, body, key, ok, optionalHttps, pageOf, pagination, text, validate, type AppEnv } from '../core.ts'
import { bookFields, bookSource, getBook, toBook } from '../repositories/catalog.ts'
import { profileFields, type Profile } from './auth.ts'

export const users = new Hono<AppEnv>()
export const favorites = new Hono<AppEnv>()
export const behaviors = new Hono<AppEnv>()

users.get('/me', async c => ok(c, await c.env.DB.prepare(`SELECT ${profileFields} FROM users WHERE id = ?`)
  .bind(c.get('viewer').id).first<Profile>()))

const editProfile = z.object({
  nickname: text(30, '昵称'), avatarUrl: optionalHttps,
  college: z.string().trim().max(80), major: z.string().trim().max(80),
})
users.patch('/me', async c => {
  const input = await body(c, editProfile)
  return ok(c, await c.env.DB.prepare(`UPDATE users SET nickname = ?, avatar_url = ?, college = ?, major = ?
    WHERE id = ? RETURNING ${profileFields}`).bind(input.nickname, input.avatarUrl, input.college, input.major,
    c.get('viewer').id).first<Profile>())
})

users.get('/me/preferences', async c => {
  const { results } = await c.env.DB.prepare(`SELECT category_id AS id FROM user_preferences
    WHERE user_id = ? ORDER BY category_id`).bind(c.get('viewer').id).all<{ id: string }>()
  return ok(c, { categoryIds: results.map(row => row.id) })
})

users.put('/me/preferences', async c => {
  const { categoryIds } = await body(c, z.object({ categoryIds: z.array(key).max(100) }))
  const db = c.env.DB
  const user = c.get('viewer').id
  const ids = [...new Set(categoryIds)]
  try {
    await db.batch([
      db.prepare('DELETE FROM user_preferences WHERE user_id = ?').bind(user),
      db.prepare(`INSERT INTO user_preferences (user_id, category_id)
        SELECT ?, value FROM json_each(?)`).bind(user, JSON.stringify(ids)),
    ])
  } catch (error) {
    if (String(error).includes('FOREIGN KEY constraint failed')) {
      throw new ApiError(400, 'INVALID_CATEGORY', '部分分类已不存在，请刷新后重试')
    }
    throw error
  }
  return ok(c, { categoryIds: ids })
})

favorites.get('/', async c => {
  const input = validate(z.object(pagination), c.req.query())
  return ok(c, await pageOf(c.env.DB, `SELECT ${bookFields} FROM ${bookSource} JOIN favorites f ON f.book_id = b.id
    WHERE f.user_id = ? AND b.is_listed = 1 ORDER BY f.created_at DESC, b.id`, [c.get('viewer').id], input, toBook))
})

favorites.put('/:bookId', async c => {
  const db = c.env.DB
  const id = validate(key, c.req.param('bookId'))
  const user = c.get('viewer').id
  const now = Date.now()
  const [favorite] = await db.batch([
    db.prepare(`INSERT OR IGNORE INTO favorites SELECT ?, b.id, ? FROM books b WHERE b.id = ? AND b.is_listed = 1`)
      .bind(user, now, id),
    db.prepare(`INSERT OR IGNORE INTO user_behaviors SELECT ?, ?, book_id, 'favorite', created_at
      FROM favorites WHERE user_id = ? AND book_id = ?`).bind(user, `favorite:${id}`, user, id),
  ])
  if (favorite.meta.changes === 0 && !await getBook(db, id)) {
    throw new ApiError(404, 'BOOK_NOT_FOUND', '图书不存在或已下架')
  }
  return ok(c, { favorite: true })
})

favorites.delete('/:bookId', async c => {
  const db = c.env.DB
  const id = validate(key, c.req.param('bookId'))
  const user = c.get('viewer').id
  await db.batch([
    db.prepare('DELETE FROM favorites WHERE user_id = ? AND book_id = ?').bind(user, id),
    db.prepare("DELETE FROM user_behaviors WHERE user_id = ? AND book_id = ? AND kind = 'favorite'").bind(user, id),
  ])
  return ok(c, { favorite: false })
})

behaviors.post('/', async c => {
  const { bookId } = await body(c, z.object({ bookId: key, kind: z.literal('view') }))
  const user = c.get('viewer').id
  const now = Date.now()
  const date = new Date(now).toISOString().slice(0, 10)
  const row = await c.env.DB.prepare(`INSERT INTO user_behaviors
    SELECT ?, ?, id, 'view', ? FROM books WHERE id = ? AND is_listed = 1
    ON CONFLICT(user_id, event_key) DO UPDATE SET created_at = excluded.created_at
    RETURNING book_id`).bind(user, `view:${bookId}:${date}`, now, bookId).first()
  if (!row) throw new ApiError(404, 'BOOK_NOT_FOUND', '图书不存在或已下架')
  return ok(c, { recorded: true })
})

behaviors.get('/history', async c => {
  const input = validate(z.object(pagination), c.req.query())
  return ok(c, await pageOf(c.env.DB, `SELECT ${bookFields} FROM ${bookSource}
    JOIN (SELECT book_id, MAX(created_at) AS viewed_at FROM user_behaviors
      WHERE user_id = ? AND kind = 'view' GROUP BY book_id) v ON v.book_id = b.id
    WHERE b.is_listed = 1 ORDER BY v.viewed_at DESC, b.id`, [c.get('viewer').id], input, toBook))
})
