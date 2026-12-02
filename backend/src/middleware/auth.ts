import { createMiddleware } from 'hono/factory'
import { randomBytes, scrypt, timingSafeEqual } from 'node:crypto'
import { ApiError, type AppEnv, type Role } from '../core.ts'

const SCRYPT_OPTIONS = { N: 32768, r: 8, p: 3, maxmem: 48 * 1024 * 1024 }
const SESSION_LIFETIME = 30 * 86400000
const DUMMY_PASSWORD_HASH = 'scrypt-v1:' + '00'.repeat(16) + ':' + '00'.repeat(32)

function derive(password: string, salt: Buffer) {
  return new Promise<Buffer>((resolve, reject) => {
    scrypt(password, salt, 32, SCRYPT_OPTIONS, (error, digest) => {
      if (error) reject(error)
      else resolve(digest)
    })
  })
}

export async function hashPassword(password: string) {
  const salt = randomBytes(16)
  const digest = await derive(password, salt)
  return `scrypt-v1:${salt.toString('hex')}:${digest.toString('hex')}`
}

export async function verifyPassword(password: string, encoded: string | undefined) {
  const [version, salt, expected] = (encoded ?? DUMMY_PASSWORD_HASH).split(':')
  if (version !== 'scrypt-v1' || !/^[a-f0-9]{32}$/.test(salt) || !/^[a-f0-9]{64}$/.test(expected)) {
    return false
  }
  const digest = await derive(password, Buffer.from(salt, 'hex'))
  return timingSafeEqual(digest, Buffer.from(expected, 'hex')) && encoded !== undefined
}

export async function sha256(value: string) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(value))
  return Buffer.from(digest).toString('hex')
}

export async function newSession(db: D1Database, userId: string) {
  const token = randomBytes(32).toString('base64url')
  const expiresAt = Date.now() + SESSION_LIFETIME
  const statement = db.prepare('INSERT INTO sessions VALUES (?, ?, ?)')
    .bind(await sha256(token), userId, expiresAt)
  return { token, expiresAt, statement }
}

export const requireUser = createMiddleware<AppEnv>(async (c, next) => {
  const token = /^Bearer ([A-Za-z0-9_-]{43})$/.exec(c.req.header('Authorization') ?? '')?.[1]
  if (!token) throw new ApiError(401, 'UNAUTHORIZED', '请登录后继续')
  const tokenHash = await sha256(token)
  const row = await c.env.DB.prepare(`SELECT u.id, u.role FROM sessions s
    JOIN users u ON u.id = s.user_id WHERE s.token_hash = ? AND s.expires_at > ?`)
    .bind(tokenHash, Date.now()).first<{ id: string; role: Role }>()
  if (!row) throw new ApiError(401, 'UNAUTHORIZED', '登录已过期，请重新登录')
  c.set('viewer', { ...row, tokenHash })
  await next()
})

export const requireAdmin = createMiddleware<AppEnv>(async (c, next) => {
  if (c.get('viewer').role !== 'admin') throw new ApiError(403, 'FORBIDDEN', '需要管理员权限')
  await next()
})

export async function checkRate(db: D1Database, scopes: { key: string; limit: number }[]) {
  const now = Date.now()
  const expires = now + 15 * 60 * 1000
  const keys = await Promise.all(scopes.map(scope => sha256(scope.key)))
  const writes = keys.map(key => db.prepare(`INSERT INTO auth_rate_limits VALUES (?, 1, ?)
    ON CONFLICT(rate_key) DO UPDATE SET
      attempts = CASE WHEN expires_at <= ? THEN 1 ELSE attempts + 1 END,
      expires_at = CASE WHEN expires_at <= ? THEN excluded.expires_at ELSE expires_at END
    RETURNING attempts`).bind(key, expires, now, now))
  const results = await db.batch<{ attempts: number }>([
    db.prepare('DELETE FROM auth_rate_limits WHERE expires_at <= ?').bind(now), ...writes,
  ])
  if (scopes.some((scope, index) => results[index + 1].results[0].attempts > scope.limit)) {
    throw new ApiError(429, 'RATE_LIMITED', '操作过于频繁，请稍后再试')
  }
}
