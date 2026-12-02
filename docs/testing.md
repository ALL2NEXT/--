# 测试与交付

验收于 2026-12-02 进行。工作区从 `4e8f48adf0653a6454ddb176abc4bf0f50aaae00` 开始，检查时没有基线后的本地提交或未提交改动。验证环境为 Windows、Node.js 24.15、JDK 17、Android SDK 36、Android 16 模拟器、Android 12 USB 真机和 Chrome。后端测试、真机功能验收及浏览器操作均使用隔离的本地 D1。

## 自动化结果

| 命令或项目 | 结果 | 覆盖 |
| --- | --- | --- |
| `npm ci` | 通过，最终审计 0 条告警 | 原锁定的开发工具间接依赖 `ws` 经覆盖锁定至 8.23.1 |
| `npm run check` | 通过 | 后端及后台 TypeScript，管理后台构建 |
| `npm test` | 8 项通过 | 画像、重复事件、衰减、解释、多样性、相似书及上海日期边界 |
| `npm run test:integration` | 10 项通过 | 本地新库、原版与已精简旧库升级、认证授权、幂等、日期和所有权、缓存快照、管理员维护 |
| `npm run eval:recommend` | 两次输出一致 | 固定种子、时序训练与留出、三种排序和三种指标 |
| `wrangler deploy --dry-run --config wrangler.toml` | 通过 | 打包 Worker 与本地后台静态资源 |
| `:app:assembleDebug` 与 `:app:assembleRelease` | 通过 | 生成 Debug APK 和未签名 Release APK。Release 配置关闭调试入口 |
| `:app:lintDebug` | 0 错误，18 条警告 | 主要为目标 API、Gradle 及依赖更新建议 |
| `:app:testDebugUnitTest` | 5 项通过 | 节点补偿、剩余与逾期、跨日、跨月、跨年及设备时区变化 |
| `:app:assembleDebugAndroidTest` | 通过 | 生成设备测试包 |
| Android 16 模拟器设备测试 | 4 项通过 | Room 1→2 实际迁移、离线存储投递、拒绝投递后的重试、失效通知集合、账号隔离 |
| Android 12 USB 真机设备测试 | 1 项通过 | 通过实际 Retrofit 和 Worker 完成注册、偏好、推荐、收藏、登记、同步、改期、归还和删除 |

```powershell
cd backend
npm.cmd ci
npm.cmd run check
npm.cmd test
npm.cmd run test:integration
npm.cmd run eval:recommend
```

```powershell
cd android
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:lintDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest
```

当前工作区在中文路径下首次运行 Gradle JVM 测试时，测试进程无法加载已编译的测试类。将同一工作区临时映射到 ASCII 盘符后，完整构建、Lint 和 JVM 测试通过。Windows 遇到该问题可从仓库根目录执行 `subst T: (Get-Location).Path`，在 `T:\android` 重跑，结束后从其他盘执行 `subst T: /D`。用未占用的盘符替代 `T:`。

## 实机与界面验收

- Android 16 模拟器使用主学生账号同步三条当前登记。通知初始未授权。开启飞行模式并确认无默认网络后授予权限，恢复 App 前台，收到 7 天、3 天和首次逾期三条正式系统通知。通知正文展示图书、应还日期和实际剩余或逾期天数。
- 离线点击逾期通知成功进入该书的借阅详情，该通知在再次回到前台后保持已清除。恢复网络后，在日期选择器把另一条记录改为当天到期，原节点通知清除，收到新应还日的当天通知。标记已归还后系统移除了该记录的通知。
- 断网时关闭提醒，应用立即清除了剩余通知并显示设置等待同步。联网后读取隔离 Worker 的设置，确认开关已同步为关闭。
- Chrome 实际登录数据后台并验证四个模块，编辑模拟书目标签和一条登记的应还日期。420 px 视口下宽表格在容器内滚动，页面宽度没有溢出。
- Android 12 使用独立 `.qa` Debug 包和 USB 端口转发访问隔离 Worker。设备测试调用 App 的实际 Repository 注册并走完核心业务，测试包及端口映射在结束后移除。
- Cloudflare 生产 D1 增量迁移已执行，十张保留表的行数一致，外键检查无异常。线上 Worker 与后台已切换，公网后台脚本与本次构建一致。
- USB 真机使用原安装签名覆盖升级至 `1.1.0`。主机和真机的公网 HTTPS 健康检查均返回 HTTP 200。公网正式注册仍待验证，上一版公网注册故障原因尚未定位。

Android 12 设备测试可按[部署说明](deployment.md)构建并安装 `.qa` Debug 包，再同时执行 `:app:assembleDebugAndroidTest` 并安装测试 APK。应用和测试 APK 应使用相同的 `campus.debugApi` 与 `campus.debugAppIdSuffix` 参数。运行前启动隔离的本机 Worker 并导入演示书目。

```powershell
adb -s <设备序列号> shell am instrument -w -e campusLocalWorker true -e class cn.campus.library.data.LocalWorkerSmokeTest cn.campus.library.qa.test/androidx.test.runner.AndroidJUnitRunner
```

手工复现全流程见 [README 答辩演示](../README.md#答辩演示)。跨设备同步滞后、系统节电与强制停止限制见[本地提醒](reminder.md)。离线实验的结果与推断边界见[推荐实验](recommendation.md)。

## 重构交付清单

- 保留登录注册、个人资料、搜索与分类、收藏、阅读偏好、相似书目、混合推荐框架，以及管理员权限与基础数据维护。
- 增强手动登记、上海自然日校验、并发与幂等防护、有效借阅对推荐的反馈、可复现推荐对照实验、离线提醒及账号分区。
- 移除库存及借阅资格、借阅上限、固定借期与续借规则、借阅交易流水、馆务仪表盘、服务端通知接口、消息中心和浏览历史页面。
- 错误登记采用逻辑删除以支持幂等防重。提醒设置本地先保存，联网后同步最新值。管理员的登记维护限于更正当前记录的应还日期。

### 实际变更文件

以下路径相对于项目根目录。

#### Android

| 操作 | 文件 |
| --- | --- |
| 修改 | `android/app/build.gradle.kts` |
| 新增 | `android/app/schemas/cn.campus.library.reminders.ReminderDatabase/2.json` |
| 新增 | `android/app/src/androidTest/java/cn/campus/library/data/LocalWorkerSmokeTest.kt` |
| 新增 | `android/app/src/androidTest/java/cn/campus/library/reminders/ReminderDatabaseTest.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/data/LibraryApi.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/data/LibraryRepository.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/data/Models.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/LibraryApplication.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/MainActivity.kt` |
| 新增 | `android/app/src/main/java/cn/campus/library/reminders/LibraryNotifier.kt` |
| 新增 | `android/app/src/main/java/cn/campus/library/reminders/ReminderDatabase.kt` |
| 新增 | `android/app/src/main/java/cn/campus/library/reminders/ReminderDelivery.kt` |
| 新增 | `android/app/src/main/java/cn/campus/library/reminders/ReminderPlan.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/reminders/ReminderWork.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/ui/AccountScreens.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/ui/CatalogScreens.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/ui/Components.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/ui/LibraryRoot.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/ui/LoanScreens.kt` |
| 修改 | `android/app/src/main/java/cn/campus/library/ui/ReminderScreens.kt` |
| 新增 | `android/app/src/test/java/cn/campus/library/reminders/ReminderPlanTest.kt` |

#### Worker / Web

| 操作 | 文件 |
| --- | --- |
| 修改 | `backend/admin/app.ts` |
| 新增 | `backend/experiments/recommend.mjs` |
| 新增 | `backend/migrations/0002_loan_records.sql` |
| 修改 | `backend/package-lock.json` |
| 修改 | `backend/package.json` |
| 修改 | `backend/public/admin/index.html` |
| 修改 | `backend/public/admin/style.css` |
| 修改 | `backend/seeds/catalog.mjs` |
| 修改 | `backend/seeds/create-admin.mjs` |
| 修改 | `backend/seeds/seed.mjs` |
| 修改 | `backend/src/algorithms/recommend.ts` |
| 修改 | `backend/src/index.ts` |
| 修改 | `backend/src/repositories/catalog.ts` |
| 修改 | `backend/src/repositories/loans.ts` |
| 修改 | `backend/src/routes/admin.ts` |
| 修改 | `backend/src/routes/borrows.ts` |
| 修改 | `backend/src/routes/catalog.ts` |
| 删除 | `backend/src/routes/notifications.ts` |
| 修改 | `backend/src/routes/readers.ts` |
| 新增 | `backend/src/routes/settings.ts` |
| 新增 | `backend/src/services/campus-date.ts` |
| 删除 | `backend/src/services/loan-time.ts` |
| 删除 | `backend/src/services/reminders.ts` |
| 修改 | `backend/tests/api.integration.mjs` |
| 新增 | `backend/tests/campus-date.test.ts` |
| 删除 | `backend/tests/loan-time.test.ts` |
| 修改 | `backend/tests/recommend.test.ts` |

#### 项目文档

| 操作 | 文件 |
| --- | --- |
| 修改 | `初版.md` |
| 修改 | `docs/api.md` |
| 修改 | `docs/architecture.md` |
| 修改 | `docs/database.md` |
| 修改 | `docs/deployment.md` |
| 修改 | `docs/figures/architecture.svg` |
| 修改 | `docs/figures/database.svg` |
| 修改 | `docs/recommendation.md` |
| 修改 | `docs/reminder.md` |
| 修改 | `docs/requirements.md` |
| 修改 | `docs/testing.md` |
| 修改 | `README.md` |
