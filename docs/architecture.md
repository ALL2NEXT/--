# 系统架构

![Android、Web、Workers、D1 与本地通知的关系](figures/architecture.svg)

| 部分 | 职责 |
| --- | --- |
| Compose 与 ViewModel | 四个一级页面，处理加载、表单提交、分页、日期状态及通知详情导航 |
| Android Repository | 使用 Retrofit / OkHttp 访问 REST API，管理会话、缓存同步、写入和相关界面刷新 |
| DataStore 与 Room | DataStore 保存经 Android Keystore 加密的会话。Room 按账号保存当前借阅、提醒设置、同步状态和已发送历史 |
| WorkManager 与 NotificationManager | 网络同步和本地检查为两个任务。本地检查读取 Room，计算节点、去重并发送系统通知 |
| Workers / Hono / D1 | 认证与授权、模拟书目维护、阅读行为、推荐计算、借阅与提醒设置同步 |
| Web 后台 | 使用原生前端技术向同一 REST API 提交数据维护操作 |

## 学生业务流程

```mermaid
flowchart TD
  Login["学生登录"] --> Pref["选择阅读偏好"]
  Pref --> Recommend["查看个性化推荐和理由"]
  Recommend --> Search["搜索或打开图书详情"]
  Search --> Library["到学校图书馆实际借书"]
  Library --> Form["在 App 登记借阅日和应还日"]
  Form --> Commit{"服务器保存成功？"}
  Commit -->|没有| Retry["保留表单，提示检查日期或网络"] --> Form
  Commit -->|成功| Cache["写入 Room 并同步当前记录"]
  Cache --> Check{"本地检查找到可发送节点？"}
  Check -->|等候| Next["下一次本地检查"] --> Check
  Check -->|有| Notify["发送通知，点击进入借阅详情"]
  Notify --> Return["实际归还后标记已归还"]
  Return --> History["进入借阅历史，清理活动通知"]
  History --> Recommend
```

登记成功就参与用户兴趣建模。归还将当前借阅移入历史，并解除该书在个性化推荐候选中的当前借阅过滤。删除错误登记会同时排除兴趣权重与热度计数。日期计算与任务触发的时间边界见[本地提醒](reminder.md)。
