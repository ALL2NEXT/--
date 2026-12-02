import type { Book } from '../src/repositories/catalog.ts'
import type { toLoan } from '../src/repositories/loans.ts'
import type { Profile } from '../src/routes/auth.ts'

type Page<T> = { items: T[]; page: number; hasMore: boolean }
type Category = { id: string; name: string; sortOrder: number; bookCount: number }
type Loan = ReturnType<typeof toLoan> & { studentNo: string; nickname: string }
type Login = { token: string; user: Profile; expiresAt: number }
type Dashboard = {
  summary: { listedBooks: number; outOfStock: number; students: number; activeLoans: number; overdueLoans: number };
  last7Days: { date: string; count: number }[];
  popular: { id: string; title: string; count: number }[];
}

type Child = Node | string
function el<K extends keyof HTMLElementTagNameMap>(tag: K, className = '', ...children: Child[]): HTMLElementTagNameMap[K] {
  const node = document.createElement(tag)
  node.className = className
  for (const child of children) node.appendChild(typeof child === 'string' ? document.createTextNode(child) : child)
  return node
}
function selectElement<T extends HTMLElement>(id: string) { return document.getElementById(id) as T }
function button(label: string, click: () => void, className = 'quiet') {
  const result = el('button', className, label)
  result.type = 'button'
  result.addEventListener('click', click)
  return result
}
function link(label: string, href: string) {
  const result = el('a', '', label)
  result.href = href
  return result
}
function date(value: number) { return new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium' }).format(value) }

const login = selectElement<HTMLElement>('login')
const loginForm = selectElement<HTMLFormElement>('login-form')
const loginError = selectElement<HTMLParagraphElement>('login-error')
const workspace = selectElement<HTMLDivElement>('workspace')
const view = selectElement<HTMLElement>('view')
const editor = selectElement<HTMLDialogElement>('editor')
const flash = selectElement<HTMLParagraphElement>('flash')
const titles = { overview: '概览', books: '图书管理', categories: '馆藏分类', users: '用户列表', borrows: '借阅记录' }
type View = keyof typeof titles
let session: Login | null = restore()
let flashTimer: number | undefined

function restore(): Login | null {
  try {
    const saved = JSON.parse(sessionStorage.getItem('campus-admin') ?? 'null') as Login | null
    return saved && saved.expiresAt > Date.now() && saved.user.role === 'admin' ? saved : null
  } catch { return null }
}

function updateSession(value: Login | null) {
  session = value
  if (value) sessionStorage.setItem('campus-admin', JSON.stringify(value))
  else sessionStorage.removeItem('campus-admin')
  showSession()
}

function showSession() {
  login.hidden = !!session
  workspace.hidden = !session
  if (session) {
    selectElement('account-name').textContent = session.user.nickname
    render()
  } else {
    if (editor.open) editor.close()
    view.replaceChildren()
    flash.hidden = true
    loginForm.querySelector<HTMLInputElement>('[name=studentNo]')?.focus()
  }
}

class RequestError extends Error { constructor(readonly status: number, message: string) { super(message) } }
function message(error: unknown) { return error instanceof Error ? error.message : '操作失败，请重试' }
async function api<T>(path: string, method = 'GET', data?: unknown): Promise<T> {
  const token = session?.token
  const headers = new Headers({ Accept: 'application/json' })
  if (token) headers.set('Authorization', 'Bearer ' + token)
  if (data !== undefined) headers.set('Content-Type', 'application/json')
  let response: Response
  try {
    response = await fetch('/api/v1' + path, { method, headers, body: data === undefined ? undefined : JSON.stringify(data) })
  } catch { throw new RequestError(0, '无法连接服务器，请检查网络后重试') }
  const result = await response.json().catch(() => null) as { data: T; error?: { message: string } } | null
  if (!response.ok || !result) {
    if (response.status === 401 && token && session?.token === token) {
      updateSession(null)
      loginError.textContent = '登录已过期，请重新登录'
      loginError.hidden = false
    }
    throw new RequestError(response.status, result?.error?.message ?? '服务暂时不可用，请重试')
  }
  return result.data
}

loginForm.addEventListener('submit', async event => {
  event.preventDefault()
  const submit = loginForm.querySelector('button')!
  const form = new FormData(loginForm)
  submit.disabled = true
  submit.textContent = '正在登录…'
  loginError.hidden = true
  try {
    const value = await api<Login>('/auth/admin/login', 'POST', Object.fromEntries(form))
    loginForm.reset()
    updateSession(value)
  } catch (error) {
    loginError.textContent = message(error)
    loginError.hidden = false
  } finally {
    submit.disabled = false
    submit.textContent = '登录'
  }
})

const logout = selectElement<HTMLButtonElement>('logout')
logout.addEventListener('click', async () => {
  logout.disabled = true
  try {
    await api('/auth/logout', 'POST')
    updateSession(null)
    loginError.hidden = true
  } catch (error) {
    if (session) announce(message(error))
  } finally { logout.disabled = false }
})

function announce(text: string) {
  flash.textContent = text
  flash.hidden = false
  window.clearTimeout(flashTimer)
  flashTimer = window.setTimeout(() => { flash.hidden = true }, 3800)
}

function searchParams(params: Record<string, string | number>) {
  return new URLSearchParams(Object.entries(params).map(([key, value]) => [key, String(value)])).toString()
}

function render() {
  if (!session) return
  if (editor.open) editor.close()
  const [name, query] = location.hash.slice(1).split('?')
  const current: View = Object.hasOwn(titles, name) ? name as View : 'overview'
  const params = new URLSearchParams(query)
  const actions = el('div', 'heading-actions')
  const title = el('h1', '', titles[current])
  const section = el('section')
  view.replaceChildren(el('div', 'heading', title, actions), section)
  document.title = titles[current] + ' · 校园图书'
  for (const node of document.querySelectorAll<HTMLAnchorElement>('[data-view]')) {
    if (node.dataset.view === current) node.setAttribute('aria-current', 'page')
    else node.removeAttribute('aria-current')
  }
  switch (current) {
    case 'overview': overview(section, actions); break
    case 'books': books(section, actions, params); break
    case 'categories': categories(section, actions); break
    case 'users': users(section, params); break
    case 'borrows': borrows(section, params); break
  }
}

function state(text: string, retry?: () => void) {
  const panel = el('div', 'state', el('p', '', text))
  panel.setAttribute('role', 'status')
  if (retry) panel.appendChild(button('重试', retry, 'secondary'))
  return panel
}

function overview(root: HTMLElement, actions: HTMLElement) {
  async function reload() {
    root.replaceChildren(state('正在加载…'))
    try {
      const data = await api<Dashboard>('/admin/dashboard')
      const metrics: [string, number, string, string?][] = [
        ['在架图书', data.summary.listedBooks, '#books?listing=listed'],
        ['暂无可借', data.summary.outOfStock, '#books?listing=listed&stock=none'],
        ['学生账号', data.summary.students, '#users?role=student'],
        ['当前借阅', data.summary.activeLoans, '#borrows?status=active'],
        ['逾期借阅', data.summary.overdueLoans, '#borrows?status=overdue', 'attention'],
      ]
      const indicators = el('div', 'metrics', ...metrics.map(([label, count, href, modifier]) => {
        const cell = link('', href)
        cell.className = 'metric ' + (modifier ?? '')
        cell.replaceChildren(el('span', '', label), el('strong', '', count.toLocaleString('zh-CN')))
        return cell
      }))
      const maximum = Math.max(1, ...data.last7Days.map(day => day.count))
      const chart = el('ol', 'chart', ...data.last7Days.map(day => {
        const time = el('time', '', day.date.slice(5))
        time.dateTime = day.date
        const bar = el('meter')
        bar.max = maximum
        bar.value = day.count
        bar.setAttribute('aria-hidden', 'true')
        return el('li', '', time, bar, el('span', 'numeric', String(day.count)))
      }))
      const rank = el('ol', 'rank', ...data.popular.map(book =>
        el('li', '', button(book.title, () => { location.hash = 'books?' + searchParams({ q: book.title }) }),
          el('span', 'numeric', `${book.count} 次`))))
      root.replaceChildren(indicators, el('div', 'overview',
        el('section', 'panel', el('h2', '', '近七天借阅'), chart),
        el('section', 'panel', el('h2', '', '近七天热门'), data.popular.length ? rank : state('近七天暂无借阅'))))
    } catch (error) { root.replaceChildren(state(message(error), reload)) }
  }
  actions.appendChild(button('刷新', reload, 'secondary'))
  void reload()
}

function field(name: string, label: string, value: string | number = '', options: {
  type?: string; max?: number; required?: boolean; hint?: string; wide?: boolean; multiline?: boolean
} = {}) {
  const input = options.multiline ? el('textarea') : el('input')
  if (input instanceof HTMLInputElement) {
    input.type = options.type ?? 'text'
    if (input.type === 'number') { input.min = '0'; input.max = String(options.max ?? 9999); input.step = '1' }
  } else input.rows = 3
  if (options.max && options.type !== 'number') input.maxLength = options.max
  input.value = String(value)
  input.name = name
  input.required = options.required ?? false
  if (options.hint) input.placeholder = options.hint
  return el('label', options.wide ? 'wide' : '', label, input)
}

function choice(name: string, label: string, options: [string, string][], value = '', required = false) {
  const input = el('select')
  input.name = name
  input.required = required
  for (const [key, text] of options) {
    const option = el('option', '', text)
    option.value = key
    input.appendChild(option)
  }
  if (options.some(([key]) => key === value)) input.value = value
  return el('label', '', label, el('span', 'select-wrap', input))
}

function table(labels: string[], rows: Child[][]) {
  const head = el('tr', '', ...labels.map(label => {
    const cell = el('th', '', label)
    cell.scope = 'col'
    return cell
  }))
  const body = rows.map(values => el('tr', '', ...values.map((value, index) => {
    const cell = index === 0 ? el('th', '', value) : el('td', '', value)
    if (index === 0) (cell as HTMLTableCellElement).scope = 'row'
    return cell
  })))
  return el('div', 'table-scroll', el('table', '', el('thead', '', head), el('tbody', '', ...body)))
}

function listing<T>(
  root: HTMLElement, filters: HTMLFormElement, url: string, labels: string[], row: (item: T) => Child[], empty: string,
) {
  const data = el('div')
  root.className = 'listing'
  root.replaceChildren(filters, data)
  let current = 1
  let sequence = 0
  async function load(page = current) {
    const order = ++sequence
    data.replaceChildren(state('正在加载…'))
    const params = new URLSearchParams()
    for (const [key, value] of new FormData(filters)) if (String(value).trim()) params.set(key, String(value).trim())
    params.set('page', String(page))
    params.set('pageSize', '15')
    try {
      const listing = await api<Page<T>>(url + '?' + params)
      if (order !== sequence || !root.isConnected) return
      if (listing.items.length === 0 && page > 1) { void load(page - 1); return }
      current = page
      const previous = button('上一页', () => { void load(current - 1) }, 'secondary')
      previous.disabled = current === 1
      const next = button('下一页', () => { void load(current + 1) }, 'secondary')
      next.disabled = !listing.hasMore
      data.replaceChildren(listing.items.length ? table(labels, listing.items.map(row)) : state(empty))
      if (current > 1 || listing.hasMore) data.appendChild(el('div', 'pagination', previous, `第 ${current} 页`, next))
    } catch (error) {
      if (order === sequence) data.replaceChildren(state(message(error), () => { void load(page) }))
    }
  }
  filters.addEventListener('submit', event => { event.preventDefault(); void load(1) })
  filters.addEventListener('change', event => { if (event.target instanceof HTMLSelectElement) void load(1) })
  void load()
  return () => { void load() }
}

function filters(searchLabel: string, initial: string, ...fields: HTMLElement[]) {
  const search = field('q', searchLabel, initial, { type: 'search', max: 120 })
  search.className = 'search'
  const submit = el('button', 'secondary', '搜索')
  submit.type = 'submit'
  return el('form', 'filters', search, ...fields, submit)
}

function badge(label: string, modifier = '') { return el('span', 'badge ' + modifier, label) }

function openEditor(
  title: string, fields: Child[], submitLabel: string, save: (data: FormData) => Promise<unknown>,
  after: () => void, dangerous = false,
) {
  if (editor.open) return
  const header = el('h2', '', title)
  header.id = 'editor-title'
  const errorLine = el('p', 'error')
  errorLine.setAttribute('role', 'alert')
  errorLine.hidden = true
  const cancel = button('取消', () => editor.close(), 'secondary')
  const submit = el('button', 'primary' + (dangerous ? ' danger' : ''), submitLabel)
  submit.type = 'submit'
  const form = el('form', 'editor-form', header, el('div', 'editor-grid', ...fields, errorLine),
    el('div', 'editor-actions', cancel, submit))
  editor.replaceChildren(form)
  let saving = false
  editor.oncancel = event => { if (saving) event.preventDefault() }
  form.addEventListener('submit', async event => {
    event.preventDefault()
    if (saving) return
    saving = true
    cancel.disabled = submit.disabled = true
    submit.textContent = '处理中…'
    errorLine.hidden = true
    try {
      await save(new FormData(form))
      editor.close()
      after()
    } catch (error) {
      errorLine.textContent = message(error)
      errorLine.hidden = false
    } finally {
      saving = false
      cancel.disabled = submit.disabled = false
      submit.textContent = submitLabel
    }
  })
  editor.showModal()
}

function books(root: HTMLElement, actions: HTMLElement, params: URLSearchParams) {
  async function setup() {
    root.replaceChildren(state('正在加载…'))
    try {
      const options = await api<Category[]>('/admin/categories')
      if (!root.isConnected) return
      const categoryOptions: [string, string][] = options.map(category => [category.id, category.name])
      const filter = filters('书名、作者或 ISBN', params.get('q') ?? '',
        choice('categoryId', '分类', [['', '全部分类'], ...categoryOptions], params.get('categoryId') ?? ''),
        choice('listing', '上架状态', [['all', '全部'], ['listed', '在架'], ['unlisted', '已下架']], params.get('listing') ?? 'all'),
        choice('stock', '库存', [['all', '全部'], ['none', '暂无可借']], params.get('stock') ?? 'all'),
        choice('sort', '排序', [['newest', '最近上架'], ['popular', '热门借阅']], params.get('sort') ?? 'newest'))
      const reload = listing<Book>(root, filter, '/admin/books',
        ['图书', '分类', '可借 / 馆藏', '状态', '操作'], book => [
          el('div', '', el('strong', '', book.title), el('small', '', book.author + ' · ' + book.isbn)),
          book.categoryName, `${book.availableCopies} / ${book.totalCopies}`,
          badge(book.listed ? '在架' : '已下架', book.listed ? '' : 'neutral'),
          el('div', 'actions', button('编辑', () => edit(book)), button(book.listed ? '下架' : '上架', () => {
            const action = book.listed ? '下架' : '上架'
            openEditor(action + '图书', [el('p', '', `确认${action}《${book.title}》？`,
              book.listed ? '已有借阅仍可归还。' : '上架后学生可以搜索并借阅。')], '确认' + action,
              () => api('/admin/books/' + book.id + '/listing', 'PATCH', { listed: !book.listed }),
              () => { reload(); announce('已' + action) }, book.listed)
          }, book.listed ? 'danger' : 'quiet')),
        ], '没有符合条件的图书')
      const add = button('新增图书', () => edit(), 'primary')
      if (!options.length) actions.replaceChildren(link('先新增分类', '#categories'))
      else actions.replaceChildren(add)
      function edit(book?: Book) {
        openEditor(book ? '编辑图书' : '新增图书', [
          field('title', '书名', book?.title, { required: true, max: 150, wide: true }),
          field('author', '作者', book?.author, { required: true, max: 100 }),
          field('publisher', '出版社', book?.publisher, { required: true, max: 100 }),
          field('isbn', 'ISBN', book?.isbn, { required: true, max: 24 }),
          choice('categoryId', '分类', [['', '请选择'], ...categoryOptions], book?.categoryId, true),
          field('location', '馆藏位置', book?.location, { required: true, max: 100 }),
          field('totalCopies', '馆藏总量', book?.totalCopies ?? 1, { required: true, type: 'number' }),
          field('tags', '标签（用逗号分隔）', book?.tags.join('，'), { max: 380, wide: true }),
          field('coverUrl', '封面 HTTPS 链接（选填）', book?.coverUrl ?? '', { type: 'url', max: 500, wide: true }),
          field('description', '简介', book?.description, { required: true, max: 3000, wide: true, multiline: true }),
        ], book ? '保存' : '新增', values => {
          const inputs = Object.fromEntries(values)
          return api('/admin/books' + (book ? '/' + book.id : ''), book ? 'PUT' : 'POST', {
            ...inputs, coverUrl: String(inputs.coverUrl).trim() || null, totalCopies: Number(inputs.totalCopies),
            tags: String(inputs.tags).split(/[,，]/).map(tag => tag.trim()).filter(Boolean),
          })
        }, () => { reload(); announce(book ? '图书已更新' : '图书已新增') })
      }
    } catch (error) { root.replaceChildren(state(message(error), setup)) }
  }
  void setup()
}

function categories(root: HTMLElement, actions: HTMLElement) {
  async function reload() {
    root.className = 'listing'
    root.replaceChildren(state('正在加载…'))
    try {
      const items = await api<Category[]>('/admin/categories')
      root.replaceChildren(items.length ? table(['分类名称', '显示顺序', '在架图书', '操作'], items.map(category => [
        category.name, String(category.sortOrder), String(category.bookCount), el('div', 'actions',
          button('编辑', () => edit(category)),
          button('删除', () => openEditor('删除分类', [el('p', '', `确认删除「${category.name}」？`)], '确认删除',
            () => api('/admin/categories/' + category.id, 'DELETE'),
            () => { void reload(); announce('分类已删除') }, true), 'danger'),
        ),
      ])) : state('暂无分类'))
    } catch (error) { root.replaceChildren(state(message(error), reload)) }
  }
  function edit(category?: Category) {
    openEditor(category ? '编辑分类' : '新增分类', [
      field('name', '分类名称', category?.name, { required: true, max: 40 }),
      field('sortOrder', '显示顺序', category?.sortOrder ?? 0, { required: true, type: 'number' }),
    ], '保存', values => api('/admin/categories' + (category ? '/' + category.id : ''), category ? 'PUT' : 'POST',
      { name: values.get('name'), sortOrder: Number(values.get('sortOrder')) }),
    () => { void reload(); announce('分类已保存') })
  }
  actions.appendChild(button('新增分类', () => edit(), 'primary'))
  void reload()
}

function users(root: HTMLElement, params: URLSearchParams) {
  listing<Profile>(root, filters('学号或昵称', params.get('q') ?? '', choice('role', '角色',
    [['all', '全部角色'], ['student', '学生'], ['admin', '管理员']], params.get('role') ?? 'all')),
  '/admin/users', ['昵称', '学号 / 账号', '角色', '学院与专业', '注册日期', '操作'], user => [
    user.nickname, user.studentNo, badge(user.role === 'student' ? '学生' : '管理员'),
    [user.college, user.major].filter(Boolean).join(' · ') || '—', date(user.createdAt),
    user.role === 'student' ? link('查看借阅', '#borrows?' + searchParams({ userId: user.id, q: user.studentNo })) : '—',
  ], '没有符合条件的用户')
}

function borrows(root: HTMLElement, params: URLSearchParams) {
  const filter = filters('书名、学号或昵称', params.get('q') ?? '', choice('status', '借阅状态',
    [['all', '全部'], ['active', '未归还'], ['overdue', '已逾期'], ['returned', '已归还']], params.get('status') ?? 'all'))
  if (params.get('userId')) {
    const id = el('input')
    id.type = 'hidden'
    id.name = 'userId'
    id.value = params.get('userId')!
    filter.appendChild(id)
    filter.appendChild(link('查看全部用户记录', '#borrows'))
  }
  listing<Loan>(root, filter, '/admin/borrows', ['图书', '借阅人', '借阅日期', '应还日期', '归还日期', '状态'], loan => [
    loan.book.title, el('div', '', loan.nickname, el('small', '', loan.studentNo)), date(loan.borrowedAt),
    date(loan.dueAt), loan.returnedAt != null ? date(loan.returnedAt) : '—',
    loan.status === 'overdue' ? badge(`逾期 ${-loan.remainingDays} 天`, 'overdue') :
      loan.status === 'returned' ? badge('已归还', 'neutral') : badge(loan.remainingDays === 0 ? '今天到期' : '借阅中'),
  ], '没有符合条件的借阅记录')
}

document.querySelector('.skip-link')?.addEventListener('click', event => { event.preventDefault(); view.focus() })
window.addEventListener('hashchange', () => { render(); if (session) window.scrollTo(0, 0) })
showSession()
