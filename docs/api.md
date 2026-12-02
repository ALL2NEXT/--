# REST API

根路径为 `/api/v1`。JSON 成功响应为 `{"data": ..., "error": null}`，错误响应为 `{"data": null, "error":{"code":"…","message":"…"}}`。除健康检查、注册和登录外，请求需要 `Authorization: Bearer <token>`。管理接口额外要求管理员角色。分页响应包含 `items`、`page`、`pageSize`、`hasMore`，每页最多 50 项。

## 认证、书目与推荐

| 方法与路径 | 用途 |
| --- | --- |
| `GET /health` | 健康检查 |
| `POST /auth/register` | 提交 `studentNo`、`password`、`nickname`，创建学生账号并返回会话 |
| `POST /auth/login`、`POST /auth/admin/login` | 按账号和密码返回会话 |
| `POST /auth/logout` | 撤销当前会话 |
| `GET /users/me`、`PATCH /users/me` | 查询、更新基础资料 |
| `GET /users/me/preferences`、`PUT /users/me/preferences` | 读取或整体更新 `categoryIds` |
| `GET /categories`、`GET /books` | 分类及搜索，图书支持 `q`、`categoryId`、`sort=newest\|popular` |
| `GET /books/{id}` | 书目、收藏状态、当前登记 ID 与相似图书 |
| `GET /favorites`、`PUT /favorites/{bookId}`、`DELETE /favorites/{bookId}` | 查询、添加和取消收藏 |
| `POST /behaviors` | 提交 `{"bookId":"…","kind":"view"}`，记录一次图书浏览 |
| `GET /recommendations`、`GET /recommendations/home` | 推荐分页与首页聚合，每项个性化推荐返回书目、评分和理由 |

`borrowCount` 由未删除的应用登记计算，包含历史归还。首页包含 `recommended`、`categories` 和 `popular`。Android 在 Room 计算首页到期摘要。

## 借阅登记与提醒设置

| 方法与路径 | 用途 |
| --- | --- |
| `GET /borrows?status=active\|returned` | 分页查询本账号当前或已归还记录，默认当前 |
| `GET /borrows/{id}` | 查询自己的单条有效登记 |
| `POST /borrows` | 请求头 `Idempotency-Key` 使用 UUID，正文包含 `bookId`、`borrowedDate`、`dueDate` |
| `PATCH /borrows/{id}` | 提交 `{"dueDate":"YYYY-MM-DD"}` 修改应还日，或提交 `{"returnedDate":"YYYY-MM-DD"}` 标记归还 |
| `DELETE /borrows/{id}` | 删除错误登记，重复调用返回 `{"deleted":true}` |
| `GET /borrows/snapshot` | 一次读取本账号全部有效当前借阅 `loans` 与提醒 `settings`，用于覆盖 Room 快照 |
| `GET /settings/reminders`、`PUT /settings/reminders` | 读取或更新 `{"enabled":true,"stages":[7,3,1,0,-1]}` |

借阅响应包含 `id`、`userId`、`book`（含图书 `id`）、`borrowedDate`、`dueDate`、`returnedDate`、`createdAt` 和 `updatedAt`。日期为上海自然日，`returnedDate` 可为空。登记成功返回 201，同一请求安全重放返回 200。重用 UUID 提交不同日期或书目返回 409。跨账号访问和已删除记录返回 404。相同归还日期重放返回现有记录，改期仅适用于当前未归还登记。

## 数据管理

| 方法与路径 | 用途 |
| --- | --- |
| `GET /admin/books`、`GET /admin/books/{id}` | 分页检索目录并查看单本，包括停用书目 |
| `POST /admin/books`、`PUT /admin/books/{id}` | 写入书目、分类和标签 |
| `PATCH /admin/books/{id}/listing` | 用 `{"listed":true}` 启用，用 `false` 停用 |
| `GET /admin/categories`、`POST /admin/categories`、`PUT /admin/categories/{id}`、`DELETE /admin/categories/{id}` | 维护分类，仍有关联图书的分类返回 409 |
| `GET /admin/users` | 查询基础用户资料 |
| `GET /admin/borrows`、`PATCH /admin/borrows/{id}` | 按关键词、用户和状态查询，或更正有效当前记录的应还日 |

新版客户端与新版 Worker 配套。原借阅交易动作、服务端通知及馆务统计路径已退役。
