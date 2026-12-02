# 数据库设计

[查看可缩放 ER 图](figures/database.svg)

```mermaid
erDiagram
  USERS ||--o{ SESSIONS : owns
  USERS ||--o{ BORROW_RECORDS : borrows
  USERS ||--o{ BORROW_ACTIONS : requests
  USERS ||--o{ FAVORITES : saves
  USERS ||--o{ USER_BEHAVIORS : performs
  USERS ||--o{ USER_PREFERENCES : selects
  USERS ||--o| REMINDER_SETTINGS : configures
  USERS ||--o{ NOTIFICATIONS : receives
  CATEGORIES ||--o{ BOOKS : classifies
  CATEGORIES ||--o{ USER_PREFERENCES : appears_in
  BOOKS ||--o{ BOOK_TAG_RELATIONS : uses
  BOOK_TAGS ||--o{ BOOK_TAG_RELATIONS : labels
  BOOKS ||--o{ BORROW_RECORDS : records
  BOOKS ||--o{ FAVORITES : appears_in
  BOOKS ||--o{ USER_BEHAVIORS : appears_in
  BORROW_RECORDS ||--o{ BORROW_ACTIONS : changes_through
  BORROW_RECORDS ||--o{ REMINDER_RECORDS : triggers
  REMINDER_RECORDS ||--o| NOTIFICATIONS : creates
  USERS {
    text id PK
    text student_no UK
    text password_hash
    text role
  }
  SESSIONS {
    text token_hash PK
    text user_id FK
    integer expires_at
  }
  CATEGORIES {
    text id PK
    text name UK
    integer sort_order
  }
  BOOKS {
    text id PK
    text isbn UK
    text category_id FK
    integer total_copies
    integer available_copies
    integer is_listed
  }
  BOOK_TAGS {
    text name PK
  }
  BOOK_TAG_RELATIONS {
    text book_id PK, FK
    text tag PK, FK
  }
  BORROW_RECORDS {
    text id PK
    text user_id FK
    text book_id FK
    text request_key
    integer due_at
    integer returned_at
    integer renewal_count
  }
  BORROW_ACTIONS {
    text user_id PK, FK
    text request_key PK
    text borrow_id FK
    text action
  }
  FAVORITES {
    text user_id PK, FK
    text book_id PK, FK
  }
  USER_BEHAVIORS {
    text user_id PK, FK
    text event_key PK
    text book_id FK
    text kind
  }
  USER_PREFERENCES {
    text user_id PK, FK
    text category_id PK, FK
  }
  REMINDER_SETTINGS {
    text user_id PK, FK
    integer enabled
    integer stages
  }
  REMINDER_RECORDS {
    text borrow_id PK, FK
    integer due_at PK
    integer stage PK
  }
  NOTIFICATIONS {
    text id PK
    text user_id FK
    text borrow_id FK
    integer due_at FK
    integer stage FK
    integer read_at
    integer resolved_at
  }
  LIBRARY_RULES {
    integer id PK
    integer loan_days
    integer active_limit
    integer renewal_limit
    integer renewal_days
  }
  AUTH_RATE_LIMITS {
    text rate_key PK
    integer attempts
    integer expires_at
  }
```

数据库使用 UTC Unix 毫秒。学生端和管理后台按设备时区格式化日期，逾期判定以馆务日历为准。迁移文件包含实际字段、外键、索引、触发器和默认规则。 [0001_library.sql](../backend/migrations/0001_library.sql)

| 约束 | 实现 |
| --- | --- |
| 库存边界 | `0 ≤ available_copies ≤ total_copies`。管理员修改馆藏总数时保留正在借出的数量 |
| 借阅 | 同一事务内校验图书状态、可借库存、账号上限，并扣减库存和记录借阅行为 |
| 归还 | 仅第一次将 `returned_at` 从空值设为归还时间，库存随写入恢复一次 |
| 续借 | 校验记录所有权、未归还、未逾期和次数上限，从原应还日延长 |
| 幂等 | 借阅单和续借、归还命令分别使用账号加请求号。部分唯一索引阻止同一读者重复在借同一本 |
| 提醒去重 | 一个借阅、应还时间、节点组合最多生成一项提醒和一条消息。归还或续借会将旧消息标记为已更新 |
| 会话 | 数据库保存 Token 的 SHA-256 摘要和过期时间。密码使用带随机盐的 scrypt |

默认规则位于 `library_rules` 的第 1 行。下列命令把本地借阅期限设为 30 天、同时在借上限设为 5、续借上限设为 1、每次延长 15 天。配置影响之后的操作，已写入的应还日期保持原值。

```powershell
cd backend
npx.cmd wrangler d1 execute campus_library --local --command "UPDATE library_rules SET loan_days=30, active_limit=5, renewal_limit=1, renewal_days=15 WHERE id=1"
```
