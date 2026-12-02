import { Hono } from 'hono'
import { bodyLimit } from 'hono/body-limit'
import { secureHeaders } from 'hono/secure-headers'
import { ApiError, ok, type ApiContext, type AppEnv } from './core.ts'
import { requireUser } from './middleware/auth.ts'
import { admin } from './routes/admin.ts'
import { auth } from './routes/auth.ts'
import { borrows } from './routes/borrows.ts'
import { books, categoryRoutes, recommendations } from './routes/catalog.ts'
import { notifications, settings } from './routes/notifications.ts'
import { behaviors, favorites, users } from './routes/readers.ts'

const app = new Hono<AppEnv>({ strict: false })
app.use('*', secureHeaders({
  contentSecurityPolicy: {
    defaultSrc: ["'self'"], connectSrc: ["'self'"], imgSrc: ["'self'", 'https:', 'data:'],
    objectSrc: ["'none'"], frameAncestors: ["'none'"], formAction: ["'self'"], baseUri: ["'none'"],
  },
}))
app.use('*', async (c, next) => {
  if (c.env.APP_ENV === 'production' && new URL(c.req.url).protocol !== 'https:') {
    throw new ApiError(400, 'HTTPS_REQUIRED', '请通过 HTTPS 访问')
  }
  await next()
})

const api = new Hono<AppEnv>({ strict: false })
api.use('*', async (c, next) => {
  c.header('Cache-Control', 'no-store')
  await next()
})
api.use('*', bodyLimit({
  maxSize: 32768,
  onError: () => { throw new ApiError(413, 'BODY_TOO_LARGE', '请求内容过大') },
}))
api.get('/health', c => ok(c, { status: 'ok' }))
api.route('/auth', auth)
api.use('*', requireUser)
api.route('/books', books)
api.route('/categories', categoryRoutes)
api.route('/recommendations', recommendations)
api.route('/borrows', borrows)
api.route('/users', users)
api.route('/favorites', favorites)
api.route('/behaviors', behaviors)
api.route('/notifications', notifications)
api.route('/settings', settings)
api.route('/admin', admin)
api.all('*', () => { throw new ApiError(404, 'NOT_FOUND', '接口不存在') })
app.route('/api/v1', api)

app.get('/', c => c.redirect('/admin/'))
async function asset(c: ApiContext) {
  const response = await c.env.ASSETS.fetch(c.req.raw)
  return new Response(response.body, { status: response.status, headers: response.headers })
}
app.on(['GET', 'HEAD'], '/admin/*', asset)
app.on(['GET', 'HEAD'], '/admin', asset)
app.notFound(c => c.json({ data: null, error: { code: 'NOT_FOUND', message: '页面不存在' } }, 404))
app.onError((error, c) => {
  if (error instanceof ApiError) {
    return c.json({ data: null, error: { code: error.code, message: error.message } }, error.status)
  }
  console.error('Unhandled Worker error', error.name)
  return c.json({ data: null, error: { code: 'INTERNAL_ERROR', message: '服务暂时不可用，请稍后重试' } }, 500)
})
export default app
