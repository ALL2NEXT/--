import assert from 'node:assert/strict'
import { collections, demoBooks } from '../seeds/catalog.mjs'
import { popularOrder, recommend, recommendationWeights } from '../src/algorithms/recommend.ts'

const seed = 20261202
let randomState = seed
// 在所有支持的 Node 版本上使用相同的无符号 32 位随机序列。
function random() {
  randomState = (Math.imul(1664525, randomState) + 1013904223) >>> 0
  return randomState / 2 ** 32
}
const pick = values => values[Math.floor(random() * values.length)]
const day = 86400000
const cutoff = Date.parse('2026-11-30T16:00:00Z')
const names = new Map(collections.map(([id, name]) => [id, name]))
const categories = [...names.keys()]
const catalogue = demoBooks(cutoff).map((book, index) => ({
  ...book, categoryId: book.category, categoryName: names.get(book.category), borrowCount: 0,
  exposureWeight: 1 + (index % 7) * 0.10,
}))

function draw(choices, at) {
  const available = choices.filter(item => item.book.createdAt <= at)
  let cursor = random() * available.reduce((total, item) => total + item.weight, 0)
  const selected = available.find(item => (cursor -= item.weight) < 0) ?? available.at(-1)
  assert.ok(selected)
  return choices.splice(choices.indexOf(selected), 1)[0].book
}

const users = Array.from({ length: 120 }, (_, index) => {
  const primary = pick(categories)
  const secondary = pick(categories.filter(category => category !== primary))
  const topicA = pick(pick(catalogue.filter(book => book.categoryId === primary)).tags.slice(0, 3))
  const topicB = pick(pick(catalogue.filter(book => book.categoryId === secondary)).tags.slice(0, 3))
  const choices = catalogue.map(book => ({
    book,
    weight: book.exposureWeight * (1 + (book.categoryId === primary ? 5 : book.categoryId === secondary ? 2 : 0) +
      3 * Number(book.tags.includes(topicA)) + 3 * Number(book.tags.includes(topicB))),
  }))
  const cold = index % 10 === 0
  const chosen = new Set(cold || index % 4 === 0 ? [] : [primary])
  const trainingCount = cold ? 0 : 8 + index % 5
  const train = Array.from({ length: trainingCount }, (_, number) => {
    const createdAt = cutoff - (1 + (trainingCount - number) * 5) * day
    const book = draw(choices, createdAt)
    const kind = pick(['view', 'view', 'favorite', 'borrow'])
    return { bookId: book.id, kind, createdAt }
  })
  const test = Array.from({ length: 5 }, (_, number) => {
    const createdAt = cutoff + (1 + number) * day
    return { bookId: draw(choices, createdAt).id, createdAt }
  })
  return { train, test, chosen }
})

const byId = new Map(catalogue.map(book => [book.id, book]))
for (const { train, test } of users) {
  const trained = new Set(train.map(event => event.bookId))
  assert.ok(train.every(event => event.createdAt < cutoff))
  assert.ok(test.every(event => event.createdAt > cutoff && !trained.has(event.bookId)))
  for (const event of train) {
    if (event.kind === 'borrow') byId.get(event.bookId).borrowCount++
  }
}

function metrics(items, relevant, k) {
  const discounts = Array.from({ length: Math.min(k, relevant.size) }, (_, index) => 1 / Math.log2(index + 2))
  const ideal = discounts.reduce((sum, weight) => sum + weight, 0)
  let hits = 0, dcg = 0
  for (const [index, item] of items.slice(0, k).entries()) {
    if (!relevant.has(item.id)) continue
    hits++
    dcg += 1 / Math.log2(index + 2)
  }
  return [hits / k, hits / relevant.size, dcg / ideal]
}

const categoryWeights = { ...recommendationWeights,
  score: { content: 0, preference: 1, popularity: 0, recency: 0 } }
const methods = {
  '热门': (user, excluded, k) => catalogue.filter(book => !excluded.has(book.id)).sort(popularOrder).slice(0, k),
  '分类偏好': (user, excluded, k) => recommend(catalogue, user.train, user.chosen, excluded, cutoff, k, categoryWeights),
  '混合': (user, excluded, k) => recommend(catalogue, user.train, user.chosen, excluded, cutoff, k),
}

const rows = []
for (const [method, rank] of Object.entries(methods)) {
  for (const k of [5, 10]) {
    const totals = [0, 0, 0]
    for (const user of users) {
      const excluded = new Set(user.train.map(event => event.bookId))
      const relevant = new Set(user.test.map(event => event.bookId))
      const items = rank(user, excluded, k)
      assert.equal(new Set(items.map(item => item.id)).size, k)
      assert.ok(items.every(item => !excluded.has(item.id)))
      metrics(items, relevant, k).forEach((value, index) => { totals[index] += value })
    }
    const [precision, recall, ndcg] = totals.map(sum => (sum / users.length).toFixed(4))
    rows.push({ method, k, precision, recall, ndcg })
  }
}

console.log(`模拟离线实验 | 种子 ${seed} | ${catalogue.length} 本图书 | ${users.length} 名模拟用户`)
console.log(`切分点 ${new Date(cutoff).toISOString()} | 训练 ${users.reduce((n, user) => n + user.train.length, 0)} 条` +
  ` | 留出相关图书 ${users.reduce((n, user) => n + user.test.length, 0)} 条`)
console.table(rows)
