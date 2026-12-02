# 校园图书

毕业设计《基于 Android 的高校图书推荐与借阅提醒 App 的设计与实现》。

学生可以设置阅读偏好、获得个性化推荐、搜索和收藏图书。在学校图书馆借书后，学生在 App 登记借阅日和应还日。Android 同步记录后在本机计算归还提醒，学生实际归还后可标记已归还。当前目录包含 100 本模拟图书和 10 个分类。

| 部分 | 技术 |
| --- | --- |
| Android | Kotlin、Jetpack Compose、ViewModel、Repository、Retrofit / OkHttp、Room、DataStore、WorkManager、NotificationManager |
| API | Cloudflare Workers、Hono、TypeScript、D1 |
| 数据后台 | HTML、CSS、TypeScript |

## 本地运行

准备 Node.js 22.12+、JDK 17、Android SDK 36 和 Android 模拟器。Windows 下如果 Gradle 未找到 SDK，可把实际路径写入 `android/local.properties` 的 `sdk.dir`，或在当前终端设置 `ANDROID_HOME`。

```powershell
cd backend
npm.cmd ci
npm.cmd run db:migrate
npm.cmd run db:seed
npm.cmd run dev
```

Worker 默认监听 `127.0.0.1:8787`，健康检查在 `/api/v1/health`，后台在 `/admin/`。使用 Android Studio 运行 Debug，或在另一个终端执行以下命令后安装 `android/app/build/outputs/apk/debug/app-debug.apk`。Debug 默认通过模拟器的 `10.0.2.2:8787` 访问本机 Worker。USB 真机另见部署文档。

```powershell
cd android
.\gradlew.bat :app:assembleDebug
```

| 本地演示身份 | 学号或账号 | 密码 |
| --- | --- | --- |
| 主学生 | `20260001` | `CampusDemo26!` |
| 第二学生 | `20260002` | `CampusDemo26!` |
| 数据管理员 | `ADMIN001` | `LibraryAdmin26!` |

## 答辩演示

1. 在 App 登录主学生账号或注册本地测试账号。打开「我的 → 阅读偏好」选择分类，回「推荐」查看图书和推荐理由。新账号可先体验热门冷启动。
2. 在「找书」搜索书名、作者或 ISBN，打开详情，查看相似图书并收藏。主学生的演示数据包括数条已同步后可提醒的借阅。
3. 模拟在学校图书馆借书后，在详情点击「登记借阅」，选择借阅日和应还日。到「提醒」查看当日到期、即将到期、逾期及同步时间。
4. 要演示正式离线通知，先确认借阅已成功同步，在系统尚未授权通知时断开网络，再允许通知并恢复 App 前台。点通知进入借阅详情。同一到期节点已经成功发送时，可通过 Debug「提醒设置 → 提醒演示」演示其他节点。
5. 恢复网络，修改应还日期，再标记已归还。到「借阅历史」核对登记，到「推荐」观察新登记作为兴趣信号后的排序。另建一条错误登记并验证删除。
6. 用管理员账号进入本地后台，查看、编辑或停用模拟图书，维护分类和标签，查询用户与借阅记录。运行 `npm.cmd run eval:recommend` 查看可复现的模拟离线对照结果。

## 项目文档

- [需求与边界](docs/requirements.md) · [系统架构和业务流程](docs/architecture.md) · [数据库与迁移](docs/database.md)
- [API](docs/api.md) · [推荐方法和实验](docs/recommendation.md) · [Android 本地提醒](docs/reminder.md)
- [构建、验收与交付](docs/testing.md) · [本地运行、USB 真机与部署](docs/deployment.md)
