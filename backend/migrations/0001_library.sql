CREATE TABLE users (
  id TEXT PRIMARY KEY,
  student_no TEXT NOT NULL UNIQUE,
  password_hash TEXT NOT NULL,
  role TEXT NOT NULL DEFAULT 'student' CHECK (role IN ('student', 'admin')),
  nickname TEXT NOT NULL,
  avatar_url TEXT,
  college TEXT NOT NULL DEFAULT '',
  major TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL
);

CREATE TABLE sessions (
  token_hash TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  expires_at INTEGER NOT NULL
);
CREATE INDEX sessions_by_user ON sessions(user_id, expires_at);
CREATE INDEX sessions_by_expiry ON sessions(expires_at);

CREATE TABLE auth_rate_limits (
  rate_key TEXT PRIMARY KEY,
  attempts INTEGER NOT NULL,
  expires_at INTEGER NOT NULL
);
CREATE INDEX auth_rate_expiry ON auth_rate_limits(expires_at);

CREATE TABLE categories (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL UNIQUE,
  sort_order INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE books (
  id TEXT PRIMARY KEY,
  title TEXT NOT NULL,
  author TEXT NOT NULL,
  publisher TEXT NOT NULL,
  isbn TEXT NOT NULL UNIQUE,
  category_id TEXT NOT NULL REFERENCES categories(id),
  description TEXT NOT NULL,
  location TEXT NOT NULL,
  cover_url TEXT,
  total_copies INTEGER NOT NULL CHECK (total_copies >= 0),
  available_copies INTEGER NOT NULL CHECK (available_copies BETWEEN 0 AND total_copies),
  borrow_count INTEGER NOT NULL DEFAULT 0 CHECK (borrow_count >= 0),
  is_listed INTEGER NOT NULL DEFAULT 1 CHECK (is_listed IN (0, 1)),
  created_at INTEGER NOT NULL
);
CREATE INDEX books_by_category ON books(category_id, is_listed, created_at DESC);
CREATE INDEX books_by_creation ON books(is_listed, created_at DESC);
CREATE INDEX books_by_popularity ON books(is_listed, borrow_count DESC);

CREATE TABLE book_tags (name TEXT PRIMARY KEY);
CREATE TABLE book_tag_relations (
  book_id TEXT NOT NULL REFERENCES books(id) ON DELETE CASCADE,
  tag TEXT NOT NULL REFERENCES book_tags(name) ON DELETE CASCADE,
  PRIMARY KEY (book_id, tag)
);

CREATE TABLE library_rules (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  loan_days INTEGER NOT NULL CHECK (loan_days BETWEEN 1 AND 365),
  active_limit INTEGER NOT NULL CHECK (active_limit BETWEEN 1 AND 100),
  renewal_limit INTEGER NOT NULL CHECK (renewal_limit BETWEEN 0 AND 10),
  renewal_days INTEGER NOT NULL CHECK (renewal_days BETWEEN 1 AND 365)
);
INSERT INTO library_rules VALUES (1, 30, 5, 1, 15);

CREATE TABLE borrow_records (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id),
  book_id TEXT NOT NULL REFERENCES books(id),
  request_key TEXT NOT NULL,
  borrowed_at INTEGER NOT NULL,
  due_at INTEGER NOT NULL CHECK (due_at >= borrowed_at),
  returned_at INTEGER CHECK (returned_at >= borrowed_at),
  renewal_count INTEGER NOT NULL DEFAULT 0 CHECK (renewal_count >= 0),
  UNIQUE (user_id, request_key)
);
CREATE UNIQUE INDEX unique_active_book ON borrow_records(user_id, book_id) WHERE returned_at IS NULL;
CREATE INDEX borrow_by_user ON borrow_records(user_id, returned_at, borrowed_at DESC);
CREATE INDEX borrow_by_due ON borrow_records(due_at) WHERE returned_at IS NULL;
CREATE INDEX borrow_by_book ON borrow_records(book_id, returned_at);
CREATE INDEX borrow_by_date ON borrow_records(borrowed_at DESC);

CREATE TABLE borrow_actions (
  user_id TEXT NOT NULL REFERENCES users(id),
  request_key TEXT NOT NULL,
  borrow_id TEXT NOT NULL REFERENCES borrow_records(id),
  action TEXT NOT NULL CHECK (action IN ('renew', 'return')),
  created_at INTEGER NOT NULL,
  today_start INTEGER NOT NULL,
  PRIMARY KEY (user_id, request_key)
);

CREATE TABLE favorites (
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  book_id TEXT NOT NULL REFERENCES books(id) ON DELETE CASCADE,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, book_id)
);
CREATE INDEX favorites_by_time ON favorites(user_id, created_at DESC);

CREATE TABLE user_behaviors (
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  event_key TEXT NOT NULL,
  book_id TEXT NOT NULL REFERENCES books(id) ON DELETE CASCADE,
  kind TEXT NOT NULL CHECK (kind IN ('view', 'favorite', 'borrow')),
  created_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, event_key)
);
CREATE INDEX behaviors_by_user_kind ON user_behaviors(user_id, kind, created_at DESC);

CREATE TABLE user_preferences (
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  category_id TEXT NOT NULL REFERENCES categories(id) ON DELETE CASCADE,
  PRIMARY KEY (user_id, category_id)
);

CREATE TABLE reminder_settings (
  user_id TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
  stages INTEGER NOT NULL DEFAULT 31 CHECK (stages BETWEEN 0 AND 31)
);

CREATE TABLE reminder_records (
  borrow_id TEXT NOT NULL REFERENCES borrow_records(id) ON DELETE CASCADE,
  due_at INTEGER NOT NULL,
  stage INTEGER NOT NULL CHECK (stage IN (7, 3, 1, 0, -1)),
  created_at INTEGER NOT NULL,
  PRIMARY KEY (borrow_id, due_at, stage)
);

CREATE TABLE notifications (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  borrow_id TEXT NOT NULL,
  due_at INTEGER NOT NULL,
  stage INTEGER NOT NULL,
  title TEXT NOT NULL,
  body TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  read_at INTEGER,
  resolved_at INTEGER,
  FOREIGN KEY (borrow_id, due_at, stage) REFERENCES reminder_records(borrow_id, due_at, stage) ON DELETE CASCADE,
  UNIQUE (borrow_id, due_at, stage)
);
CREATE INDEX notifications_by_user ON notifications(user_id, created_at DESC);
CREATE INDEX notifications_by_loan ON notifications(borrow_id, resolved_at);

CREATE TRIGGER check_new_loan BEFORE INSERT ON borrow_records WHEN NEW.returned_at IS NULL
BEGIN
  SELECT CASE WHEN EXISTS (
    SELECT 1 FROM borrow_records WHERE user_id = NEW.user_id AND book_id = NEW.book_id AND returned_at IS NULL
  ) THEN RAISE(ABORT, 'ALREADY_BORROWED') END;
  SELECT CASE WHEN NOT EXISTS (
    SELECT 1 FROM books WHERE id = NEW.book_id AND is_listed = 1
  ) THEN RAISE(ABORT, 'BOOK_NOT_FOUND') END;
  SELECT CASE WHEN (SELECT available_copies FROM books WHERE id = NEW.book_id) < 1
    THEN RAISE(ABORT, 'OUT_OF_STOCK') END;
  SELECT CASE WHEN (SELECT COUNT(*) FROM borrow_records WHERE user_id = NEW.user_id AND returned_at IS NULL)
    >= (SELECT active_limit FROM library_rules WHERE id = 1)
    THEN RAISE(ABORT, 'BORROW_LIMIT') END;
END;

CREATE TRIGGER record_new_loan AFTER INSERT ON borrow_records
BEGIN
  UPDATE books SET available_copies = available_copies - (NEW.returned_at IS NULL),
    borrow_count = borrow_count + 1 WHERE id = NEW.book_id;
  INSERT INTO user_behaviors VALUES (NEW.user_id, 'borrow:' || NEW.id, NEW.book_id, 'borrow', NEW.borrowed_at);
END;

CREATE TRIGGER apply_borrow_action AFTER INSERT ON borrow_actions
BEGIN
  SELECT CASE WHEN NOT EXISTS (
    SELECT 1 FROM borrow_records WHERE id = NEW.borrow_id AND user_id = NEW.user_id
  ) THEN RAISE(ABORT, 'BORROW_NOT_FOUND') END;
  SELECT CASE WHEN NEW.action = 'renew' AND
    (SELECT returned_at FROM borrow_records WHERE id = NEW.borrow_id) IS NOT NULL
    THEN RAISE(ABORT, 'ALREADY_RETURNED') END;
  SELECT CASE WHEN NEW.action = 'renew' AND
    (SELECT due_at FROM borrow_records WHERE id = NEW.borrow_id) < NEW.today_start
    THEN RAISE(ABORT, 'OVERDUE') END;
  SELECT CASE WHEN NEW.action = 'renew' AND
    (SELECT renewal_count FROM borrow_records WHERE id = NEW.borrow_id) >=
    (SELECT renewal_limit FROM library_rules WHERE id = 1)
    THEN RAISE(ABORT, 'RENEWAL_LIMIT') END;
  UPDATE borrow_records SET returned_at = NEW.created_at
    WHERE id = NEW.borrow_id AND NEW.action = 'return' AND returned_at IS NULL;
  UPDATE borrow_records SET renewal_count = renewal_count + 1,
    due_at = due_at + 86400000 * (SELECT renewal_days FROM library_rules WHERE id = 1)
    WHERE id = NEW.borrow_id AND NEW.action = 'renew';
END;

CREATE TRIGGER restore_stock AFTER UPDATE OF returned_at ON borrow_records
WHEN OLD.returned_at IS NULL AND NEW.returned_at IS NOT NULL
BEGIN
  UPDATE books SET available_copies = available_copies + 1 WHERE id = NEW.book_id;
END;

CREATE TRIGGER resolve_old_reminders AFTER UPDATE OF due_at, returned_at ON borrow_records
WHEN OLD.due_at <> NEW.due_at OR (OLD.returned_at IS NULL AND NEW.returned_at IS NOT NULL)
BEGIN
  UPDATE notifications SET resolved_at = CAST(unixepoch('subsec') * 1000 AS INTEGER)
    WHERE borrow_id = NEW.id AND resolved_at IS NULL;
END;
