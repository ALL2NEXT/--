import assert from 'node:assert/strict'
import { test } from 'node:test'
import { cosine, recommend, recommendationWeights, similarTo, type Candidate, type Signal } from '../src/algorithms/recommend.ts'

const now = Date.UTC(2026, 11, 2)
const day = 86400000
const book = (id: string, categoryId: string, tags: string[], borrowCount = 0, createdAt = now - 100 * day): Candidate =>
  ({ id, title: id, categoryId, categoryName: categoryId, tags, borrowCount, createdAt })

const source = book('a1', '计算机', ['数据', '算法'])
const near = book('a2', '计算机', ['数据'])
const cross = book('b1', '工程', ['数据'])
const popular = book('b2', '工程', ['测量'], 12)
const books = [source, near, cross, popular]
const signal = (kind: Signal['kind'], bookId = source.id, createdAt = now): Signal => ({ kind, bookId, createdAt })
const rank = (signals: Signal[], categories: string[] = [], excluded = [source.id]) =>
  recommend(books, signals, new Set(categories), new Set(excluded), now, 8)

test('保留综合评分与行为权重', () => {
  assert.deepEqual(recommendationWeights.score, { content: 0.50, preference: 0.30, popularity: 0.15, recency: 0.05 })
  assert.deepEqual(recommendationWeights.activity, { view: 1, favorite: 3, borrow: 5 })
  assert.equal(recommendationWeights.chosenCategory, 6)
})

test('冷启动依据应用内热度，热度为零依据目录时间', () => {
  const cold = rank([])
  assert.equal(cold[0].id, popular.id)
  assert.equal(cold[0].reason, '应用内热门图书')
  assert.equal(cold.find(item => item.id === 'a2')?.reason, '按目录收录时间推荐')
})

test('重复行为只使用最近一次，主动分类偏好与行为解释来自真实贡献', () => {
  const view = signal('view')
  assert.deepEqual(rank([view]), rank([signal('view', source.id, now - day), view, view]))
  assert.match(rank([], ['计算机'])[0].reason, /计算机类阅读偏好/)
  assert.match(rank([signal('favorite')])[0].reason, /收藏/)
  assert.match(rank([signal('borrow')])[0].reason, /借阅登记/)
  assert.ok(rank([signal('view')]).every(item => !item.reason.includes('收藏')))
})

test('浏览与借阅随时间衰减和截止，当前收藏保持', () => {
  const recent = rank([signal('borrow'), signal('favorite', popular.id)])
  const aged = rank([signal('borrow', source.id, now - 270 * day), signal('favorite', popular.id)])
  assert.equal(recent[0].id, near.id)
  assert.equal(aged[0].id, popular.id)
  assert.deepEqual(rank([signal('view', source.id, now - 366 * day), signal('borrow', source.id, now + day)]), rank([]))
  assert.deepEqual(rank([signal('favorite', source.id, now - 900 * day)]), rank([signal('favorite')]))
})

test('相似图书按分类、标签余弦排序并去除自身和重复', () => {
  const tagged = book('b3', '历史', [' 数据 ', '数据'])
  assert.deepEqual(similarTo(source, [...books, cross, tagged], 20).map(item => item.id), [near.id, cross.id, tagged.id])
  assert.equal(cosine(new Map(), new Map([['数据', 1]])), 0)
  assert.ok(Math.abs(cosine(new Map([['数据', 2]]), new Map([['数据', 1], ['写作', 1]])) - Math.SQRT1_2) < 1e-10)
})

test('过滤当前借阅并控制分类多样性，目录不足时补足', () => {
  const data = [...Array.from({ length: 7 }, (_, i) => book('a' + i, 'A', [], 20 - i)),
    book('b0', 'B', [], 2), book('c0', 'C', [], 1)]
  const ids = (limit: number) => recommend([...data, data[0]], [], new Set(), new Set(['a0']), now, limit).map(item => item.id)
  assert.deepEqual(ids(4), ['a1', 'a2', 'b0', 'c0'])
  assert.equal(new Set(ids(8)).size, 8)
  assert.deepEqual(ids(0), [])
})
