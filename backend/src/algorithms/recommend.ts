export type Candidate = {
  id: string; title: string; categoryId: string; categoryName: string; tags: string[];
  borrowCount: number; createdAt: number
}
export type Signal = { bookId: string; kind: 'view' | 'favorite' | 'borrow'; createdAt: number }
export const recommendationWeights = {
  activity: { view: 1, favorite: 3, borrow: 5 },
  chosenCategory: 6,
  score: { content: 0.50, preference: 0.30, popularity: 0.15, recency: 0.05 },
}

type Vector = Map<string, number>
type Evidence = { book: Candidate; kind: Signal['kind']; weight: number; vector: Vector }
const day = 86400000
const halfLife = 90 * day
export const behaviorLookback = 365 * day

function features(book: Candidate) {
  const tags = new Set(book.tags.map(tag => tag.normalize('NFKC').trim().toLowerCase()).filter(Boolean))
  return [`category:${book.categoryId}`, ...[...tags].map(tag => `tag:${tag}`)]
}

function uniqueBooks<T extends Candidate>(books: T[]) {
  return [...new Map(books.map(book => [book.id, book])).values()]
}

function vectorsFor(books: Candidate[]) {
  const featuresByBook = books.map(features)
  const frequency = new Map<string, number>()
  for (const terms of featuresByBook) {
    for (const term of terms) frequency.set(term, (frequency.get(term) ?? 0) + 1)
  }
  return new Map(books.map((book, index) => [
    book.id,
    new Map(featuresByBook[index].map(term => [
      term, 1 + Math.log((1 + books.length) / (1 + (frequency.get(term) ?? 0))),
    ])),
  ]))
}

function dot(a: Vector, b: Vector) {
  let result = 0
  for (const [term, weight] of a) result += weight * (b.get(term) ?? 0)
  return result
}

export function cosine(a: Vector, b: Vector) {
  const length = Math.sqrt(dot(a, a) * dot(b, b))
  return length ? Math.min(1, dot(a, b) / length) : 0
}

function add(vector: Vector, term: string, weight: number) {
  vector.set(term, (vector.get(term) ?? 0) + weight)
}

function diversify<T extends { categoryId: string }>(items: T[], limit: number) {
  const result: T[] = []
  const skipped: T[] = []
  const counts = new Map<string, number>()
  const categoryLimit = Math.max(2, Math.ceil(limit / 3))
  for (const item of items) {
    const count = counts.get(item.categoryId) ?? 0
    if (count >= categoryLimit) {
      skipped.push(item)
      continue
    }
    result.push(item)
    counts.set(item.categoryId, count + 1)
    if (result.length === limit) return result
  }
  return [...result, ...skipped].slice(0, limit)
}

function latestSignals(signals: Signal[], now: number) {
  const latest = new Map<string, Signal>()
  for (const signal of signals) {
    const key = `${signal.kind}:${signal.bookId}`
    const age = now - signal.createdAt
    if (age < 0 || (signal.kind !== 'favorite' && age > behaviorLookback)) continue
    if ((latest.get(key)?.createdAt ?? -Infinity) < signal.createdAt) latest.set(key, signal)
  }
  return [...latest.values()].sort((a, b) => a.bookId.localeCompare(b.bookId) || a.kind.localeCompare(b.kind))
}

const kindLabel = { view: '浏览', favorite: '收藏', borrow: '借阅登记' }
const newBookReason = '近期收录的图书'
const popularReason = '应用内热门图书'
const catalogueReason = '按目录收录时间推荐'

function personalReason(
  book: Candidate, vector: Vector, evidence: Evidence[], chosenWeight: number, component: 'content' | 'preference',
) {
  let source: Evidence | undefined
  let best = component === 'content' ? chosenWeight * (vector.get(`category:${book.categoryId}`) ?? 0) : chosenWeight
  for (const event of evidence) {
    const contribution = event.weight * (component === 'content'
      ? dot(vector, event.vector) : Number(event.book.categoryId === book.categoryId))
    if (contribution > best) {
      best = contribution
      source = event
    }
  }
  if (!source) return `根据你选择的${book.categoryName}类阅读偏好推荐`
  const kind = kindLabel[source.kind]
  if (component === 'preference') return `根据你的${book.categoryName}类${kind}记录推荐`
  if (source.book.id === book.id) return `你有这本图书的${kind}记录`
  return `与${kind}记录中的《${source.book.title}》主题相似`
}

export function popularOrder(a: Candidate, b: Candidate) {
  return b.borrowCount - a.borrowCount || b.createdAt - a.createdAt || a.id.localeCompare(b.id)
}

export function recommend<T extends Candidate>(
  candidates: T[], signals: Signal[], categories: Set<string>, excluded: Set<string>,
  now: number, limit: number, weights = recommendationWeights,
) {
  if (limit <= 0) return []
  const books = uniqueBooks(candidates)
  const eligible = books.filter(book => !excluded.has(book.id))
  const byId = new Map(books.map(book => [book.id, book]))
  const vectors = vectorsFor(books)
  const profile: Vector = new Map()
  const preference: Vector = new Map()
  const evidence: Evidence[] = []

  for (const signal of latestSignals(signals, now)) {
    const book = byId.get(signal.bookId)
    const vector = vectors.get(signal.bookId)
    if (!book || !vector) continue
    // 当前收藏持续反映偏好。浏览和借阅登记随时间衰减。
    const decay = signal.kind === 'favorite' ? 1 : 0.5 ** ((now - signal.createdAt) / halfLife)
    const weight = weights.activity[signal.kind] * decay
    if (weight <= 0) continue
    evidence.push({ book, vector, weight, kind: signal.kind })
    add(preference, book.categoryId, weight)
    for (const [term, value] of vector) add(profile, term, weight * value)
  }
  const knownCategories = new Set(books.map(book => book.categoryId))
  for (const category of categories) {
    if (!knownCategories.has(category) || weights.chosenCategory <= 0) continue
    add(profile, `category:${category}`, weights.chosenCategory)
    add(preference, category, weights.chosenCategory)
  }

  const maxPreference = Math.max(1, ...preference.values())
  const maxPopular = Math.max(1, ...eligible.map(book => book.borrowCount))
  const cold = profile.size === 0
  const ranked = eligible.map(book => {
    const popularity = book.borrowCount / maxPopular
    if (cold) return { ...book, score: popularity, reason: popularity > 0 ? popularReason : catalogueReason }

    const vector = vectors.get(book.id)!
    const content = cosine(profile, vector) * weights.score.content
    const affinity = (preference.get(book.categoryId) ?? 0) / maxPreference * weights.score.preference
    const heat = popularity * weights.score.popularity
    const recency = Math.max(0, Math.min(1, 1 - (now - book.createdAt) / halfLife)) * weights.score.recency
    const score = content + affinity + heat + recency
    const best = Math.max(content, affinity, heat, recency)
    let reason = catalogueReason
    if (best > 0) {
      if (best === affinity || best === content) {
        reason = personalReason(book, vector, evidence, categories.has(book.categoryId) ? weights.chosenCategory : 0,
          best === affinity ? 'preference' : 'content')
      } else {
        reason = best === heat ? popularReason : newBookReason
      }
    }
    return { ...book, score, reason }
  }).sort((a, b) => b.score - a.score || popularOrder(a, b))
  return diversify(ranked, limit)
}

export function similarTo<T extends Candidate>(reference: Candidate, books: T[], limit: number) {
  const others = uniqueBooks(books).filter(book => book.id !== reference.id)
  const vectors = vectorsFor([...others, reference])
  const vector = vectors.get(reference.id)!
  return others.map(book => ({ book, score: cosine(vector, vectors.get(book.id)!) }))
    .filter(item => item.score > 0).sort((a, b) => b.score - a.score || popularOrder(a.book, b.book))
    .slice(0, limit).map(item => item.book)
}
