import type { Context } from 'hono'
import type { ContentfulStatusCode } from 'hono/utils/http-status'
import { z } from 'zod'

export type Role = 'student' | 'admin'
export type Viewer = { id: string; role: Role; tokenHash: string }
export type AppEnv = {
  Bindings: { DB: D1Database; ASSETS: Fetcher; APP_ENV: string }
  Variables: { viewer: Viewer }
}
export type ApiContext = Context<AppEnv>

export class ApiError extends Error {
  constructor(readonly status: ContentfulStatusCode, readonly code: string, message: string) {
    super(message)
  }
}

export function ok<T>(c: ApiContext, data: T, status: ContentfulStatusCode = 200) {
  return c.json({ data, error: null }, status)
}

export function validate<T>(schema: z.ZodType<T>, value: unknown): T {
  const parsed = schema.safeParse(value)
  if (!parsed.success) {
    const issue = parsed.error.issues[0]
    throw new ApiError(400, 'INVALID_INPUT', issue.message)
  }
  return parsed.data
}

export async function body<T>(c: ApiContext, schema: z.ZodType<T>): Promise<T> {
  let value: unknown
  try {
    value = await c.req.json()
  } catch {
    throw new ApiError(400, 'INVALID_JSON', '请求内容必须是有效的 JSON')
  }
  return validate(schema, value)
}

export const key = z.string().regex(/^[a-zA-Z0-9_-]{1,80}$/, '编号格式有误')
export const text = (max: number, label: string) =>
  z.string().trim().min(1, `请填写${label}`).max(max, `${label}最多 ${max} 个字符`)
const count = (min: number, max: number) => z.string().regex(/^\d+$/, '分页参数有误')
  .transform(Number).pipe(z.number().int().min(min).max(max))

export const pagination = {
  page: count(1, 100000).optional().transform(value => value ?? 1),
  pageSize: count(1, 50).optional().transform(value => value ?? 20),
}

export type Pagination = { page: number; pageSize: number }
export async function pageOf<Row, Result>(
  db: D1Database, sql: string, bindings: (string | number | null)[], page: Pagination,
  map: (row: Row) => Result,
) {
  const { results } = await db.prepare(`${sql} LIMIT ? OFFSET ?`)
    .bind(...bindings, page.pageSize + 1, (page.page - 1) * page.pageSize).all<Row>()
  return {
    items: results.slice(0, page.pageSize).map(map),
    page: page.page,
    pageSize: page.pageSize,
    hasMore: results.length > page.pageSize,
  }
}

export function idempotencyKey(c: ApiContext) {
  const parsed = z.uuid().safeParse(c.req.header('Idempotency-Key'))
  if (!parsed.success) throw new ApiError(400, 'IDEMPOTENCY_KEY_REQUIRED', '操作需要有效的请求编号')
  return parsed.data.toLowerCase()
}

export const optionalHttps = z.string().max(500, '链接过长')
  .refine(value => {
    try {
      const url = new URL(value)
      return url.protocol === 'https:' && Boolean(url.host) && !url.username && !url.password
    } catch { return false }
  }, '请输入 HTTPS 图片链接').nullable()
