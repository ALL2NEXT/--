export type BookRow = {
  id: string; title: string; author: string; publisher: string; isbn: string;
  category_id: string; category_name: string; description: string; location: string;
  cover_url: string | null; total_copies: number; available_copies: number;
  borrow_count: number; is_listed: number; created_at: number; tags_json: string
}

export const bookFields = `b.*, c.name AS category_name,
  (SELECT json_group_array(tag) FROM book_tag_relations WHERE book_id = b.id) AS tags_json`
export const bookSource = 'books b JOIN categories c ON c.id = b.category_id'

export function toBook(row: BookRow) {
  return {
    id: row.id, title: row.title, author: row.author, publisher: row.publisher,
    isbn: row.isbn, categoryId: row.category_id, categoryName: row.category_name,
    description: row.description, location: row.location, coverUrl: row.cover_url,
    totalCopies: row.total_copies, availableCopies: row.available_copies,
    borrowCount: row.borrow_count, listed: row.is_listed === 1, createdAt: row.created_at,
    tags: JSON.parse(row.tags_json) as string[],
  }
}

export type Book = ReturnType<typeof toBook>

export async function getBook(db: D1Database, id: string, includeUnlisted = false) {
  const row = await db.prepare(`SELECT ${bookFields} FROM ${bookSource}
    WHERE b.id = ? AND (b.is_listed = 1 OR ? = 1)`).bind(id, Number(includeUnlisted)).first<BookRow>()
  return row ? toBook(row) : null
}

export async function categories(db: D1Database) {
  const { results } = await db.prepare(`SELECT c.id, c.name, c.sort_order AS sortOrder,
    (SELECT COUNT(*) FROM books WHERE category_id = c.id AND is_listed = 1) AS bookCount
    FROM categories c ORDER BY c.sort_order, c.name, c.id`).all()
  return results
}
