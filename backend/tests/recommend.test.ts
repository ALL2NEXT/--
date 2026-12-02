import assert from 'node:assert/strict'
import test from 'node:test'
import { cosine, recommend, similarTo, type Candidate } from '../src/algorithms/recommend.ts'

const now = Date.UTC(2026, 10, 27)
const sample = (id: string, categoryId: string, borrowCount = 0, tags: string[] = []): Candidate => ({
  id, title: '图书 ' + id, categoryId, categoryName: categoryId, tags, borrowCount, createdAt: now,
})

test('余弦相似度边界与重合特征', () => {
  assert.equal(cosine(new Map(), new Map([['x', 2]])), 0)
  assert.equal(cosine(new Map([['x', 1]]), new Map([['y', 1]])), 0)
  assert.equal(cosine(new Map([['x', 1], ['y', 2]]), new Map([['x', 2], ['y', 4]])), 1)
})

test('冷启动使用热门度，选择分类时返回对应理由', () => {
  const books = [sample('a', '文学'), sample('b', '科技', 99), sample('c', '艺术', 10)]
  const cold = recommend(books, [], new Set(), new Set(), now, 3)
  assert.deepEqual(cold.map(book => book.id), ['b', 'c', 'a'])
  const preferred = recommend(books, [], new Set(['文学']), new Set(), now, 3)
  assert.equal(preferred[0].id, 'a')
  assert.match(preferred[0].reason, /文学类偏好/)
  assert.ok(preferred.every(book => book.score >= 0 && book.score <= 1))
})

test('行为权重影响排序，重复浏览不膨胀权重，当前在借和重复候选被排除', () => {
  const books = [sample('a1', '技术', 1, ['网络']), sample('a2', '技术', 1, ['网络']),
    sample('b1', '文学', 1, ['随笔']), sample('b2', '文学', 1, ['随笔'])]
  const excluded = new Set(['a1', 'b1'])
  const before = recommend(books, [{ bookId: 'a1', kind: 'view' }], new Set(), excluded, now, 3)
  assert.equal(before[0].id, 'a2')
  const after = recommend([...books, books[1]], [
    ...Array.from({ length: 10 }, () => ({ bookId: 'a1', kind: 'view' } as const)),
    { bookId: 'b1', kind: 'favorite' },
  ], new Set(), excluded, now, 3)
  assert.deepEqual(after.map(book => book.id), ['b2', 'a2'])
  assert.match(after[0].reason, /文学类阅读记录/)
  const loan = recommend(books, [{ bookId: 'a1', kind: 'borrow' }, { bookId: 'b1', kind: 'favorite' }],
    new Set(), excluded, now, 3)
  assert.equal(loan[0].id, 'a2')
})

test('多样性限制同类集中度，候选不足时补足推荐', () => {
  const oneCategory = Array.from({ length: 8 }, (_, index) => sample('x' + index, '技术', 10 - index))
  const diversified = recommend([...oneCategory, sample('y', '文学'), sample('z', '艺术')],
    [], new Set(), new Set(), now, 4)
  assert.deepEqual(diversified.map(book => book.categoryId), ['技术', '技术', '文学', '艺术'])
  assert.equal(recommend(oneCategory, [], new Set(), new Set(), now, 4).length, 4)
})

test('类似图书使用分类和标签，不包含原书或无重合书', () => {
  const reference = sample('a', '技术', 0, ['网络', '协议'])
  const books = [reference, sample('b', '技术', 0, ['网络', '协议']),
    sample('c', '技术', 5, ['数据库']), sample('d', '文学', 99, ['小说'])]
  assert.deepEqual(similarTo(reference, books, 8).map(book => book.id), ['b', 'c'])
})
