-- Support the original schema and the previously deployed simplified schema.
DROP TRIGGER IF EXISTS check_new_loan;
DROP TRIGGER IF EXISTS record_new_loan;
DROP TRIGGER IF EXISTS apply_borrow_action;
DROP TRIGGER IF EXISTS restore_stock;
DROP TRIGGER IF EXISTS resolve_old_reminders;
DROP TABLE IF EXISTS notifications;
DROP TABLE IF EXISTS reminder_records;
DROP TABLE IF EXISTS library_rules;

CREATE TABLE books_v2 (
  id TEXT PRIMARY KEY,
  title TEXT NOT NULL,
  author TEXT NOT NULL,
  publisher TEXT NOT NULL,
  isbn TEXT NOT NULL UNIQUE,
  category_id TEXT NOT NULL REFERENCES categories(id),
  description TEXT NOT NULL,
  location TEXT NOT NULL,
  cover_url TEXT,
  is_listed INTEGER NOT NULL DEFAULT 1 CHECK (is_listed IN (0, 1)),
  created_at INTEGER NOT NULL
);

-- If the old books table has no location column, SQLite resolves the unqualified
-- column inside the subquery against the enclosing row's default.
WITH book_rows AS (
  SELECT id, title, author, publisher, isbn, category_id, description, cover_url,
    is_listed, created_at, '未收录' AS location
  FROM books
)
INSERT INTO books_v2
  (id, title, author, publisher, isbn, category_id, description, location, cover_url, is_listed, created_at)
SELECT b.id, b.title, b.author, b.publisher, b.isbn, b.category_id, b.description,
  (SELECT location FROM books old_book WHERE old_book.id = b.id), b.cover_url, b.is_listed, b.created_at
FROM book_rows b;

-- Copy the referencing tables before dropping the old books table so that
-- ON DELETE CASCADE cannot erase their data.
CREATE TABLE book_tag_relations_v2 (
  book_id TEXT NOT NULL REFERENCES books_v2(id) ON DELETE CASCADE,
  tag TEXT NOT NULL REFERENCES book_tags(name) ON DELETE CASCADE,
  PRIMARY KEY (book_id, tag)
);
INSERT INTO book_tag_relations_v2 SELECT book_id, tag FROM book_tag_relations;

CREATE TABLE favorites_v2 (
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  book_id TEXT NOT NULL REFERENCES books_v2(id) ON DELETE CASCADE,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, book_id)
);
INSERT INTO favorites_v2 SELECT user_id, book_id, created_at FROM favorites;

CREATE TABLE user_behaviors_v2 (
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  event_key TEXT NOT NULL,
  book_id TEXT NOT NULL REFERENCES books_v2(id) ON DELETE CASCADE,
  kind TEXT NOT NULL CHECK (kind IN ('view', 'favorite', 'borrow')),
  created_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, event_key)
);
INSERT INTO user_behaviors_v2 SELECT user_id, event_key, book_id, kind, created_at FROM user_behaviors;

CREATE TABLE borrow_records_v2 (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id),
  book_id TEXT NOT NULL REFERENCES books_v2(id),
  request_key TEXT NOT NULL,
  borrowed_date TEXT NOT NULL CHECK (date(borrowed_date, '+0 days') IS borrowed_date),
  due_date TEXT NOT NULL CHECK (date(due_date, '+0 days') IS due_date AND due_date >= borrowed_date),
  registered_due_date TEXT NOT NULL CHECK (date(registered_due_date, '+0 days') IS registered_due_date
    AND registered_due_date >= borrowed_date),
  returned_date TEXT CHECK (returned_date IS NULL OR
    (date(returned_date, '+0 days') IS returned_date AND returned_date >= borrowed_date)),
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL CHECK (updated_at >= created_at),
  deleted_at INTEGER,
  UNIQUE (user_id, request_key)
);

-- The simplified schema removed this table. An empty compatibility table
-- lets the same timestamp fallback query run and is dropped in this migration.
CREATE TABLE IF NOT EXISTS borrow_actions (
  borrow_id TEXT NOT NULL,
  action TEXT NOT NULL,
  created_at INTEGER NOT NULL
);

-- Prefer stored creation/update times where present. The original schema uses
-- the outer fallback values and Shanghai dates derived from UTC+8 milliseconds.
WITH loan_rows AS (
  SELECT r.id, r.user_id, r.book_id, r.request_key, r.borrowed_at, r.due_at, r.returned_at,
    r.borrowed_at AS created_at,
    MAX(r.borrowed_at, COALESCE(r.returned_at, r.borrowed_at), COALESCE(a.renewed_at, r.borrowed_at)) AS updated_at
  FROM borrow_records r LEFT JOIN (
    SELECT borrow_id, MAX(created_at) AS renewed_at FROM borrow_actions WHERE action = 'renew' GROUP BY borrow_id
  ) a ON a.borrow_id = r.id
)
INSERT INTO borrow_records_v2
  (id, user_id, book_id, request_key, borrowed_date, due_date, registered_due_date, returned_date, created_at, updated_at)
SELECT r.id, r.user_id, r.book_id, COALESCE(r.request_key, 'legacy:' || r.id),
  date(r.borrowed_at / 1000.0, 'unixepoch', '+8 hours'),
  date(r.due_at / 1000.0, 'unixepoch', '+8 hours'),
  date(r.due_at / 1000.0, 'unixepoch', '+8 hours'),
  date(r.returned_at / 1000.0, 'unixepoch', '+8 hours'),
  (SELECT created_at FROM borrow_records old_loan WHERE old_loan.id = r.id),
  (SELECT updated_at FROM borrow_records old_loan WHERE old_loan.id = r.id)
FROM loan_rows r;

DROP TABLE borrow_actions;
DROP TABLE borrow_records;
DROP TABLE user_behaviors;
DROP TABLE favorites;
DROP TABLE book_tag_relations;
DROP TABLE books;
ALTER TABLE books_v2 RENAME TO books;
ALTER TABLE borrow_records_v2 RENAME TO borrow_records;
ALTER TABLE user_behaviors_v2 RENAME TO user_behaviors;
ALTER TABLE favorites_v2 RENAME TO favorites;
ALTER TABLE book_tag_relations_v2 RENAME TO book_tag_relations;

CREATE INDEX books_by_category ON books(category_id, is_listed, created_at DESC);
CREATE INDEX books_by_creation ON books(is_listed, created_at DESC);
CREATE INDEX favorites_by_time ON favorites(user_id, created_at DESC);
CREATE INDEX behaviors_by_user_kind ON user_behaviors(user_id, kind, created_at DESC);
CREATE INDEX behaviors_by_book_kind ON user_behaviors(book_id, kind);
CREATE UNIQUE INDEX unique_active_book ON borrow_records(user_id, book_id)
  WHERE returned_date IS NULL AND deleted_at IS NULL;
CREATE INDEX borrow_by_user ON borrow_records(user_id, returned_date, due_date, id) WHERE deleted_at IS NULL;
CREATE INDEX borrow_by_book ON borrow_records(book_id) WHERE deleted_at IS NULL;

CREATE TABLE IF NOT EXISTS reminder_settings (
  user_id TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
  stages INTEGER NOT NULL DEFAULT 31 CHECK (stages BETWEEN 0 AND 31)
);
