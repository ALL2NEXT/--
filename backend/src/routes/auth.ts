import { Hono } from 'hono'
import { z } from 'zod'
import { ApiError, body, ok, text, type AppEnv, type Role } from '../core.ts'
import { checkRate, hashPassword, newSession, requireUser, verifyPassword } from '../middleware/auth.ts'

const credentials = z.object({
  studentNo: z.string().trim().regex(/^[a-zA-Z0-9]{4,24}$/, '请输入 4–24 位字母或数字')
    .transform(value => value.toUpperCase()),
  password: z.string().min(8, '密码至少需要 8 个字符').max(96, '密码最多 96 个字符'),
})
const registration = credentials.extend({ nickname: text(30, '昵称') })

export const profileFields = `id, student_no AS studentNo, role, nickname,
  avatar_url AS avatarUrl, college, major, created_at AS createdAt`
export type Profile = {
  id: string; studentNo: string; role: Role; nickname: string; avatarUrl: string | null;
  college: string; major: string; createdAt: number
}

export const auth = new Hono<AppEnv>()

auth.post('/register', async c => {
  const { studentNo, nickname, password } = await body(c, registration)
  const db = c.env.DB
  await checkRate(db, [{ key: `register:${c.req.header('CF-Connecting-IP') ?? 'local'}`, limit: 20 }])
  if (await db.prepare('SELECT 1 FROM users WHERE student_no = ?').bind(studentNo).first()) {
    throw new ApiError(409, 'ACCOUNT_EXISTS', '该学号已注册')
  }
  const user: Profile = {
    id: crypto.randomUUID(), studentNo, nickname, role: 'student',
    avatarUrl: null, college: '', major: '', createdAt: Date.now(),
  }
  const [passwordHash, session] = await Promise.all([hashPassword(password), newSession(db, user.id)])
  try {
    await db.batch([
      db.prepare(`INSERT INTO users (id, student_no, nickname, password_hash, created_at)
        VALUES (?, ?, ?, ?, ?)`).bind(user.id, studentNo, nickname, passwordHash, user.createdAt),
      db.prepare('INSERT INTO reminder_settings (user_id) VALUES (?)').bind(user.id),
      session.statement,
    ])
  } catch (error) {
    if (String(error).includes('users.student_no')) {
      throw new ApiError(409, 'ACCOUNT_EXISTS', '该学号已注册')
    }
    throw error
  }
  return ok(c, { user, token: session.token, expiresAt: session.expiresAt }, 201)
})

function login(expectedRole: Role) {
  const router = new Hono<AppEnv>()
  return router.post('/', async c => {
    const { studentNo, password } = await body(c, credentials)
    const db = c.env.DB
    const ip = c.req.header('CF-Connecting-IP') ?? 'local'
    await checkRate(db, [
      { key: `login:${ip}`, limit: 40 },
      { key: `login:${ip}:${studentNo}`, limit: 8 },
    ])
    const row = await db.prepare(`SELECT ${profileFields}, password_hash AS passwordHash
      FROM users WHERE student_no = ?`).bind(studentNo).first<Profile & { passwordHash: string }>()
    const authorized = await verifyPassword(password, row?.passwordHash)
    if (!row || !authorized || row.role !== expectedRole) {
      throw new ApiError(401, 'INVALID_CREDENTIALS', '账号或密码有误')
    }
    const { passwordHash: _, ...user } = row
    const session = await newSession(db, user.id)
    await db.batch([
      db.prepare('DELETE FROM sessions WHERE expires_at <= ?').bind(Date.now()),
      session.statement,
    ])
    return ok(c, { user, token: session.token, expiresAt: session.expiresAt })
  })
}

auth.route('/login', login('student'))
auth.route('/admin/login', login('admin'))
auth.post('/logout', requireUser, async c => {
  await c.env.DB.prepare('DELETE FROM sessions WHERE token_hash = ?').bind(c.get('viewer').tokenHash).run()
  return ok(c, { signedOut: true })
})
