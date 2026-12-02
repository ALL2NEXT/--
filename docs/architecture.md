# 系统架构

[查看可缩放架构图](figures/architecture.svg)

```mermaid
flowchart TB
  subgraph clients["客户端"]
    direction LR
    subgraph android["Android 客户端"]
      direction TB
      student["学生"] --> compose["Compose 界面与导航"]
      compose --> viewmodel["ViewModel · StateFlow"]
      viewmodel --> repository["Repository · Retrofit / OkHttp"]
      repository --> storage["DataStore · 加密会话"]
      work["WorkManager"] --> repository
      work --> ledger["Room · 通知去重"]
      work --> androidnotice["系统通知"]
      androidnotice -. 打开借阅详情 .-> compose
    end
    subgraph browser["浏览器"]
      librarian["管理员"] --> web["馆务后台 · HTML / CSS / TypeScript"]
    end
  end
  clients -->|HTTPS JSON 与静态资源| worker
  subgraph worker["Cloudflare Worker"]
    direction LR
    rest["Hono REST API"] --> domain["认证 · 馆藏 · 借阅 · 提醒"]
    rest --> engine["混合推荐"]
    domain --> db[("Cloudflare D1")]
    engine --> db
    rest --> assets["后台静态资源"]
  end
```

Android 的数据页面由 ViewModel 管理刷新、分页与错误状态。Repository 统一处理网络调用、会话和写操作。DataStore 会话使用 Android Keystore 的 AES-GCM 密钥加密，Room 保存这台设备已经发出的通知 ID。馆藏和借阅的业务状态以服务器为准。

Worker 对 Android 和浏览器提供同一套 JSON API。后台页面和脚本由同一 Worker 提供，管理员角色在服务端校验。开发时 Wrangler 使用本地 workerd 和 D1。生产时使用远程 D1 和独立的生产配置。 [D1 Worker API](https://developers.cloudflare.com/d1/worker-api/d1-database/) [Worker 静态资源绑定](https://developers.cloudflare.com/workers/static-assets/binding/)
