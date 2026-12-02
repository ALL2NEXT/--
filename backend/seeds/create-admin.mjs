import { randomBytes, randomUUID, scryptSync } from 'node:crypto'
import { spawnSync } from 'node:child_process'
import { mkdtempSync, rmdirSync, unlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

const account = process.env.CAMPUS_ADMIN_ACCOUNT?.trim().toUpperCase()
const nickname = process.env.CAMPUS_ADMIN_NAME?.trim() || '数据管理员'
const password = process.env.CAMPUS_ADMIN_PASSWORD
if (!account || !/^[A-Z0-9]{4,24}$/.test(account) || !password || password.length < 12 ||
    password.length > 96 || nickname.length > 30) {
  console.error('设置 CAMPUS_ADMIN_ACCOUNT（4–24 位字母或数字）和 CAMPUS_ADMIN_PASSWORD（12–96 字符）。')
  process.exit(1)
}

const salt = randomBytes(16)
const digest = scryptSync(password, salt, 32, { N: 32768, r: 8, p: 3, maxmem: 48 * 1024 * 1024 })
const encoded = `scrypt-v1:${salt.toString('hex')}:${digest.toString('hex')}`
const quote = value => "'" + value.replaceAll("'", "''") + "'"
const dir = mkdtempSync(join(tmpdir(), 'campus-bootstrap-'))
const sqlFile = join(dir, 'admin.sql')
const remote = process.argv.includes('--remote')
const args = ['d1', 'execute', 'campus_library', '--file', sqlFile, '--json', remote ? '--remote' : '--local']
if (remote) args.push('--config', 'wrangler.production.toml')
const wrangler = fileURLToPath(new URL('../node_modules/wrangler/bin/wrangler.js', import.meta.url))
const cwd = fileURLToPath(new URL('../', import.meta.url))
const env = { ...process.env }
delete env.CAMPUS_ADMIN_PASSWORD
try {
  writeFileSync(sqlFile, `INSERT INTO users (id, student_no, password_hash, role, nickname, created_at)
    VALUES (${[randomUUID(), account, encoded, 'admin', nickname].map(quote).join(', ')}, ${Date.now()});`, { mode: 0o600 })
  const result = spawnSync(process.execPath, [wrangler, ...args], { cwd, env, encoding: 'utf8', windowsHide: true })
  if (result.status !== 0) {
    console.error('创建管理员失败。请确认数据库已迁移、账号未被使用，并检查 Wrangler 配置。')
    process.exitCode = 1
  } else console.log(`管理员 ${account} 已创建。`)
} finally {
  unlinkSync(sqlFile)
  rmdirSync(dir)
}
