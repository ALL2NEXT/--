export type Candidate = {
  id: string; title: string; categoryId: string; categoryName: string; tags: string[];
  borrowCount: number; createdAt: number
}
export type Signal = { bookId: string; kind: 'view' | 'favorite' | 'borrow' }
export const recommendationWeights = {
  activity: { view: 1, favorite: 3, borrow: 5 },
  chosenCategory: 6,
  score: { content: 0.5, preference: 0.3, popularity: 0.15, recency: 0.05 },
}

type Vector = Map<string, number>
const day = 86400000

function features(book: Candidate) {
  return [`category:${book.categoryId}`, ...[...new Set(book.tags)].map(tag => `tag:${tag}`)]
}

function vectorsFor(books: Candidate[]) {
  const featuresByBook = books.map(features)
  const frequency = new Map<string, number>()
  for (const terms of featuresByBook) {
    for (const term of terms) frequency.set(term, (frequency.get(term) ?? 0) + 1)
  }
  // 用逆文档频率降低常见分类和标签的影响，让区分度高的特征贡献更多相似度。
  return new Map(books.map((book, index) => [
    book.id,
    new Map(featuresByBook[index].map(term => [
      term, 1 + Math.log((1 + books.length) / (1 + (frequency.get(term) ?? 0))),
    ])),
  ]))
}

export function cosine(a: Vector, b: Vector) {
  let dot = 0
  let lengthA = 0
  let lengthB = 0
  for (const [term, weight] of a) {
    lengthA += weight ** 2
    dot += weight * (b.get(term) ?? 0)
  }
  for (const weight of b.values()) lengthB += weight ** 2
  return lengthA && lengthB ? Math.min(1, dot / Math.sqrt(lengthA * lengthB)) : 0
}

function add(vector: Vector, term: string, weight: number) {
  vector.set(term, (vector.get(term) ?? 0) + weight)
}

function diversify<T extends { categoryId: string }>(items: T[], limit: number) {
  const result: T[] = []
  const skipped: T[] = []
  const counts = new Map<string, number>()
  // 先限制单个分类占比；候选不足时再补回暂存结果，保证尽量填满推荐数量。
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

export function recommend<T extends Candidate>(
  candidates: T[], signals: Signal[], categories: Set<string>, excluded: Set<string>,
  now: number, limit: number, weights = recommendationWeights,
) {
  const books = [...new Map(candidates.map(book => [book.id, book])).values()]
  const byId = new Map(books.map(book => [book.id, book]))
  const vectors = vectorsFor(books)
  const profile: Vector = new Map()
  const preference: Vector = new Map()
  const observed: Vector = new Map()
  const bookWeights = new Map<string, number>()
  const strongest = new Map<string, string>()
  const strongestWeight = new Map<string, number>()
  const counted = new Set<string>()

  for (const signal of signals) {
    const book = byId.get(signal.bookId)
    const event = `${signal.kind}:${signal.bookId}`
    if (!book || counted.has(event)) continue
    // 同一本书的同类行为只计一次，避免重复事件放大用户画像权重。
    counted.add(event)
    const weight = weights.activity[signal.kind]
    add(bookWeights, book.id, weight)
    add(preference, book.categoryId, weight)
    add(observed, book.categoryId, weight)
    for (const term of vectors.get(book.id)?.keys() ?? []) {
      if (weight > (strongestWeight.get(term) ?? 0)) {
        strongestWeight.set(term, weight)
        strongest.set(term, book.title)
      }
    }
  }
  for (const [bookId, weight] of bookWeights) {
    for (const [term, value] of vectors.get(bookId) ?? []) add(profile, term, weight * value)
  }
  for (const category of categories) {
    add(profile, `category:${category}`, weights.chosenCategory)
    add(preference, category, weights.chosenCategory)
  }

  const maxPreference = Math.max(1, ...preference.values())
  const maxPopular = Math.max(1, ...books.map(book => book.borrowCount))
  // 没有行为或主动偏好时采用热门排序，避免空画像产生无意义的内容相似度。
  const cold = profile.size === 0
  const ranked = books.filter(book => !excluded.has(book.id)).map(book => {
    const vector = vectors.get(book.id) ?? new Map()
    const content = cosine(profile, vector)
    const affinity = (preference.get(book.categoryId) ?? 0) / maxPreference
    const popularity = book.borrowCount / maxPopular
    const recency = Math.max(0, Math.min(1, 1 - (now - book.createdAt) / (90 * day)))
    const score = cold ? popularity : content * weights.score.content +
      affinity * weights.score.preference + popularity * weights.score.popularity + recency * weights.score.recency

    const sharedTag = book.tags.find(tag => strongest.has(`tag:${tag}`))
    const source = sharedTag ? strongest.get(`tag:${sharedTag}`) : undefined
    let reason = book.borrowCount > 0 ? '有馆内借阅记录' : recency > 0 ? '近期上架' : '馆藏推荐'
    if (source && sharedTag) reason = `与阅读记录中的《${source}》共享「${sharedTag}」主题`
    if (observed.has(book.categoryId)) reason = `根据你的${book.categoryName}类阅读记录推荐`
    if (categories.has(book.categoryId)) reason = `根据你选择的${book.categoryName}类偏好推荐`
    return { ...book, score, reason }
  }).sort((a, b) => b.score - a.score || b.borrowCount - a.borrowCount ||
    b.createdAt - a.createdAt || a.id.localeCompare(b.id))

  return diversify(ranked, limit)
}

export function similarTo<T extends Candidate>(reference: Candidate, books: T[], limit: number) {
  const vectors = vectorsFor([...books.filter(book => book.id !== reference.id), reference])
  const vector = vectors.get(reference.id) ?? new Map()
  return books.filter(book => book.id !== reference.id).map(book => ({
    book, score: cosine(vector, vectors.get(book.id) ?? new Map()),
  })).filter(item => item.score > 0).sort((a, b) => b.score - a.score ||
    b.book.borrowCount - a.book.borrowCount || a.book.id.localeCompare(b.book.id))
    .slice(0, limit).map(item => item.book)
}
