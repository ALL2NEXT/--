import { Hono } from 'hono'
import { z } from 'zod'
import { behaviorLookback, popularOrder, recommend, similarTo, type Signal } from '../algorithms/recommend.ts'
import { ApiError, key, ok, pageOf, pagination, validate, type AppEnv } from '../core.ts'
import { bookFields, bookSource, categories, getBook, toBook, type BookRow } from '../repositories/catalog.ts'

export const books = new Hono<AppEnv>()
export const categoryRoutes = new Hono<AppEnv>()
export const recommendations = new Hono<AppEnv>()

export const searchFilters = z.object({
  ...pagination,
  q: z.string().trim().max(120, '搜索词过长').default(''),
  categoryId: key.optional(),
  sort: z.enum(['newest', 'popular']).default('newest'),
})
export function catalogFilter(input: z.output<typeof searchFilters>) {
  const columns = ['b.title', 'b.author', 'b.isbn']
  const search = columns.map(column => `instr(lower(${column}), lower(?)) > 0`).join(' OR ')
  const cleanedIsbn = /^[0-9Xx\s-]+$/.test(input.q) ? input.q.replace(/[\s-]+/g, '') : input.q
  return {
    where: `(? = '' OR ${search}) AND (? IS NULL OR b.category_id = ?)`,
    bindings: [input.q, input.q, input.q, cleanedIsbn, input.categoryId ?? null, input.categoryId ?? null],
    order: input.sort === 'popular' ? 'borrow_count DESC, b.created_at DESC, b.id' : 'b.created_at DESC, b.id',
  }
}

async function catalogueBooks(db: D1Database, listedOnly: boolean) {
  const { results } = await db.prepare(`SELECT ${bookFields} FROM ${bookSource} WHERE (? = 0 OR b.is_listed = 1)`)
    .bind(Number(listedOnly)).all<BookRow>()
  return results.map(toBook)
}

categoryRoutes.get('/', async c => ok(c, await categories(c.env.DB)))

books.get('/', async c => {
  const input = validate(searchFilters, c.req.query())
  const { where, bindings, order } = catalogFilter(input)
  return ok(c, await pageOf(c.env.DB, `SELECT ${bookFields} FROM ${bookSource}
    WHERE b.is_listed = 1 AND ${where} ORDER BY ${order}`, bindings, input, toBook))
})

books.get('/:id', async c => {
  const db = c.env.DB
  const user = c.get('viewer').id
  const id = validate(key, c.req.param('id'))
  const [book, state] = await Promise.all([
    getBook(db, id, true),
    db.prepare(`SELECT
      EXISTS(SELECT 1 FROM favorites WHERE user_id = ? AND book_id = ?) AS favorite,
      (SELECT r.id FROM borrow_records r WHERE r.user_id = ? AND r.book_id = ?
        AND r.returned_date IS NULL AND r.deleted_at IS NULL) AS activeBorrowId`)
      .bind(user, id, user, id).first<{ favorite: number; activeBorrowId: string | null }>(),
  ])
  if (!book || !state || (!book.listed && !state.activeBorrowId)) {
    throw new ApiError(404, 'BOOK_NOT_FOUND', '图书不存在或已下架')
  }
  return ok(c, { ...state, favorite: state.favorite === 1, book, similar: similarTo(book, await catalogueBooks(db, true), 6) })
})

async function rankedBooks(db: D1Database, userId: string, now: number) {
  const [catalogue, { results: signals }, { results: preference }, { results: active }] = await Promise.all([
    catalogueBooks(db, false),
    db.prepare(`SELECT 'view' AS kind, book_id AS bookId, MAX(created_at) AS createdAt FROM user_behaviors
      WHERE user_id = ? AND kind = 'view' AND created_at >= ? GROUP BY book_id
      UNION ALL SELECT 'favorite', book_id, created_at FROM favorites WHERE user_id = ?
      UNION ALL SELECT 'borrow', book_id, MAX(created_at) FROM borrow_records
        WHERE user_id = ? AND deleted_at IS NULL AND created_at >= ? GROUP BY book_id`)
      .bind(userId, now - behaviorLookback, userId, userId, now - behaviorLookback).all<Signal>(),
    db.prepare('SELECT category_id AS id FROM user_preferences WHERE user_id = ?').bind(userId).all<{ id: string }>(),
    db.prepare(`SELECT book_id AS id FROM borrow_records
      WHERE user_id = ? AND returned_date IS NULL AND deleted_at IS NULL`)
      .bind(userId).all<{ id: string }>(),
  ])
  const items = recommend(catalogue, signals, new Set(preference.map(cat => cat.id)),
    new Set([...active.map(book => book.id), ...catalogue.filter(book => !book.listed).map(book => book.id)]),
    now, 12).map(({ score, reason, ...book }) => ({ book, score, reason }))
  return { catalogue: catalogue.filter(book => book.listed), items }
}

recommendations.get('/', async c => {
  const page = validate(z.object(pagination), c.req.query())
  const { items } = await rankedBooks(c.env.DB, c.get('viewer').id, Date.now())
  const offset = (page.page - 1) * page.pageSize
  return ok(c, { ...page, items: items.slice(offset, offset + page.pageSize), hasMore: items.length > offset + page.pageSize })
})

recommendations.get('/home', async c => {
  const db = c.env.DB
  const user = c.get('viewer').id
  const now = Date.now()
  const [{ items, catalogue }, sections] = await Promise.all([
    rankedBooks(db, user, now), categories(db),
  ])
  const popular = catalogue.sort(popularOrder).slice(0, 8)
  return ok(c, { recommended: items.slice(0, 8), categories: sections, popular })
})
