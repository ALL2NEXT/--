# REST API

本地基址为 `http://127.0.0.1:8787/api/v1`。请求体使用 `Content-Type: application/json`。除健康检查、注册和两种登录外，均需 `Authorization: Bearer <token>`。所有 `/admin` 接口额外校验管理员角色。

```json
{"data":{"status":"ok"},"error":null}
```

```json
{"data":null,"error":{"code":"OUT_OF_STOCK","message":"这本书已经借完了"}}
```

列表通用参数为 `page`（默认 1）和 `pageSize`（默认 20，最大 50）。有分页的接口返回 `{items,page,pageSize,hasMore}`。时间戳为 UTC Unix 毫秒。新增使用 201，查询与幂等重放使用 200。

| HTTP | 常见错误码 |
| --- | --- |
| 400 | `INVALID_INPUT`、`INVALID_JSON`、`INVALID_CATEGORY`、`IDEMPOTENCY_KEY_REQUIRED` |
| 401 | `INVALID_CREDENTIALS`、`UNAUTHORIZED` |
| 403 | `FORBIDDEN` |
| 404 | `BOOK_NOT_FOUND`、`BORROW_NOT_FOUND`、`NOTICE_NOT_FOUND`、`CATEGORY_NOT_FOUND`、`NOT_FOUND` |
| 409 | `ACCOUNT_EXISTS`、`ISBN_EXISTS`、`CATEGORY_EXISTS`、`CATEGORY_IN_USE`、`COPIES_IN_USE`、`ALREADY_BORROWED`、`OUT_OF_STOCK`、`BORROW_LIMIT`、`ALREADY_RETURNED`、`OVERDUE`、`RENEWAL_LIMIT`、`IDEMPOTENCY_CONFLICT` |
| 413 | `BODY_TOO_LARGE`，请求体上限 32 KiB |
| 429 | `RATE_LIMITED` |
| 500 | `INTERNAL_ERROR` |

## 认证和个人信息

| 方法及路径 | 请求数据 | `data` |
| --- | --- | --- |
| GET `/health` | 无 | `{status}` |
| POST `/auth/register` | `{studentNo,password,nickname}` | `{user,token,expiresAt}` |
| POST `/auth/login` | `{studentNo,password}` | `{user,token,expiresAt}` |
| POST `/auth/admin/login` | `{studentNo,password}`，`studentNo` 提供管理员账号 | `{user,token,expiresAt}` |
| POST `/auth/logout` | 无 | `{signedOut}` |
| GET `/users/me` | 无 | User |
| PATCH `/users/me` | `{nickname,avatarUrl,college,major}`，头像是 HTTPS 链接或 `null` | User |
| GET `/users/me/preferences` | 无 | `{categoryIds}` |
| PUT `/users/me/preferences` | `{categoryIds}`，空数组清除偏好 | `{categoryIds}` |

User 包含 `id,studentNo,nickname,avatarUrl,college,major,role,createdAt`。学生账号使用 4–24 位字母或数字，服务端统一转为大写。密码长度为 8–96 字符。会话有效期 30 天，退出撤销当前 Token。登录对每来源和来源加账号应用 15 分钟窗口，分别最多 40 次和 8 次，注册为每来源 20 次。

## 馆藏、推荐和行为

| 方法及路径 | 请求数据 | `data` |
| --- | --- | --- |
| GET `/categories` | 无 | `[{id,name,sortOrder,bookCount}]`，数量统计在架图书 |
| GET `/books` | 分页，`q`、`categoryId`、`sort=newest\|popular` | Book 分页 |
| GET `/books/:id` | 图书 ID | `{book,favorite,activeBorrowId,loanDays,similar}` |
| GET `/recommendations` | 分页 | `{book,score,reason}` 分页，最多 12 项 |
| GET `/recommendations/home` | 无 | `{recommended,categories,popular,recent,upcoming}` |
| GET `/favorites` | 分页 | Book 分页 |
| PUT `/favorites/:bookId` | 无 | `{favorite:true}` |
| DELETE `/favorites/:bookId` | 无 | `{favorite:false}` |
| POST `/behaviors` | `{bookId,kind:"view"}` | `{recorded}` |
| GET `/behaviors/history` | 分页 | 去重后的 Book 分页 |

Book 包含 `id,title,author,publisher,isbn,categoryId,categoryName,description,location,coverUrl,totalCopies,availableCopies,borrowCount,listed,createdAt,tags`。学生列表仅返回在架图书。本人尚未归还的下架图书仍能访问详情。浏览以同一用户、图书、UTC 日期合并写入。收藏和借阅行为由相应的业务接口记录。

## 借阅

| 方法及路径 | 请求数据 | `data` |
| --- | --- | --- |
| GET `/borrows` | 分页，`status=active\|returned`，默认 `active` 包含逾期 | Loan 分页 |
| GET `/borrows/:id` | 借阅 ID | Loan |
| POST `/borrows` | `{bookId}` | Loan |
| POST `/borrows/:id/renew` | 无 | Loan |
| POST `/borrows/:id/return` | 无 | Loan |

Loan 包含 `id,book,borrowedAt,dueAt,returnedAt,status,remainingDays,renewals,renewalLimit,renewalDays,canRenew`。`status` 是 `active`、`overdue` 或 `returned`，`remainingDays` 以馆务日历计算。

三个写操作都要求 `Idempotency-Key` 为 UUID。发送失败或超时后用同一个 UUID 重试同一个操作。服务端返回记录的当前状态，成功操作不会再次扣库存或续借。复用已成功的借阅请求号来借另一册，或复用已成功的续借、归还请求号来修改其他记录，会返回 409。

## 通知和提醒

| 方法及路径 | 请求数据 | `data` |
| --- | --- | --- |
| GET `/settings/reminders` | 无 | `{enabled,stages}` |
| PUT `/settings/reminders` | `{enabled,stages}`，节点为 `7,3,1,0,-1` 的子集 | 已保存设置 |
| POST `/notifications/sync` | 无 | `{items}`，当前匹配的 Notice 列表 |
| GET `/notifications` | 分页 | Notice 分页 |
| POST `/notifications/:id/read` | 通知 ID，路径参数可做 URL 编码 | `{readAt}` |
| POST `/notifications/debug` | `{borrowId,stage}`，仅本地开发配置可用 | 演示 Notice |

Notice 包含 `id,borrowId,dueAt,stage,title,body,createdAt,readAt,resolvedAt`。`stage=-1` 表示逾期。通知生成时 `readAt` 和 `resolvedAt` 均为空，阅读和借阅状态更新分别写入这两个字段。演示通知 ID 使用 `preview.` 前缀。

## 管理后台

| 方法及路径 | 请求数据 | `data` |
| --- | --- | --- |
| GET `/admin/dashboard` | 无 | `{summary,last7Days,popular}` |
| GET `/admin/books` | 分页，`q,categoryId,sort,listing,stock` | Book 分页 |
| GET `/admin/books/:id` | 图书 ID | Book |
| POST `/admin/books` | BookInput | Book |
| PUT `/admin/books/:id` | BookInput | Book |
| PATCH `/admin/books/:id/listing` | `{listed}` | `{id,listed}` |
| GET `/admin/categories` | 无 | 分类数组 |
| POST `/admin/categories` | `{name,sortOrder}` | 新分类 |
| PUT `/admin/categories/:id` | `{name,sortOrder}` | `{id,name,sortOrder}` |
| DELETE `/admin/categories/:id` | 分类 ID | `{deleted}`，只允许删除没有馆藏的分类 |
| GET `/admin/users` | 分页，`q` 匹配账号或昵称，`role=all\|student\|admin` | User 分页 |
| GET `/admin/borrows` | 分页，`q` 匹配书名、学号或昵称，`userId`，`status=all\|active\|overdue\|returned` | 带 `studentNo,nickname` 的 Loan 分页 |

BookInput 包含 `title,author,publisher,isbn,categoryId,description,location,coverUrl,totalCopies,tags`。ISBN 支持 10 或 13 位格式，提交时移除连字符。馆藏总量为 0–9999 的整数。标签为至多 12 个字符串。已有借出的图书必须预留该数量。列表 `listing` 支持 `all,listed,unlisted`，`stock` 支持 `all,none`。

概览 `summary` 包含 `listedBooks,outOfStock,students,activeLoans,overdueLoans`。近七天由馆务日历切分，空白日期返回零。

## PowerShell 示例

```powershell
$base = 'http://127.0.0.1:8787/api/v1'
$login = Invoke-RestMethod "$base/auth/login" -Method Post -ContentType 'application/json' -Body (
    @{studentNo='20260001'; password='CampusDemo26!'} | ConvertTo-Json
)
$headers = @{Authorization = "Bearer $($login.data.token)"}
$catalog = Invoke-RestMethod "$base/books?categoryId=computer&sort=newest&page=1" -Headers $headers
$searchQ = [uri]::EscapeDataString('给初学者的操作系统')
Invoke-RestMethod "$base/books?q=$searchQ" -Headers $headers

$borrowHeaders = $headers.Clone()
$borrowHeaders['Idempotency-Key'] = [guid]::NewGuid().ToString()
$loan = Invoke-RestMethod "$base/borrows" -Headers $borrowHeaders -Method Post -ContentType 'application/json' -Body (
    @{bookId='demo-002'} | ConvertTo-Json
)
$loanId = $loan.data.id
$borrowHeaders['Idempotency-Key'] = [guid]::NewGuid().ToString()
Invoke-RestMethod "$base/borrows/$loanId/renew" -Headers $borrowHeaders -Method Post
$borrowHeaders['Idempotency-Key'] = [guid]::NewGuid().ToString()
Invoke-RestMethod "$base/borrows/$loanId/return" -Headers $borrowHeaders -Method Post

Invoke-RestMethod "$base/notifications/sync" -Headers $headers -Method Post
Invoke-RestMethod "$base/auth/logout" -Headers $headers -Method Post
```
