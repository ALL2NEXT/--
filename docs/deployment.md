# 运行与部署

## Android 模拟器和 USB 真机

在本机按 README 初始化 Worker 和 D1。Android Debug 默认使用 `http://10.0.2.2:8787/`，这个地址由模拟器映射到开发机。Android 12 真机可以用 USB 和 `adb reverse` 访问同一个本地 Worker。使用独立 Debug 应用 ID 可与已安装的正式 App 共存。

```powershell
adb devices
adb -s <设备序列号> reverse tcp:8787 tcp:8787
cd android
.\gradlew.bat :app:assembleDebug "-Pcampus.debugApi=http://127.0.0.1:8787/" "-Pcampus.debugAppIdSuffix=.qa"
adb -s <设备序列号> install -r app\build\outputs\apk\debug\app-debug.apk
adb -s <设备序列号> shell am start -n cn.campus.library.qa/cn.campus.library.MainActivity
```

在该 Debug App 注册一个本地测试账号。验证完成可移除该端口的 USB 映射。

```powershell
adb -s <设备序列号> reverse --remove tcp:8787
```

检查联机注册时，首先确认 APK 编译时的 API 地址，再从目标网络验证相同服务的 `/api/v1/health`。客户端分别提示域名解析、HTTPS、超时、端口连接失败及 API 返回的校验错误。开发使用的 HTTP 仅在 Debug 配置开放。Release 需要可达的 HTTPS 域名与可信证书。公开服务地址的主机侧健康检查、Android 设备路径与实际注册结果见[验收记录](testing.md)。

## 生产升级步骤

使用 `wrangler.production.example.toml` 创建实际配置，填入自己的 Worker 名称、D1 ID、域名并设为生产环境。远程操作需在获得授权及确定切换窗口后执行。

1. 用隔离的预发布库演练升级及新旧版本切换。旧版客户端的借阅和通知协议依赖旧表结构，安排新版 Android 与新版 Worker 一起更新。
2. 为目标 D1 保存当前 Time Travel 还原点或导出备份，记录用户、图书、收藏、行为、偏好、借阅及提醒设置的行数。在备份副本对照到期、已归还及停用图书的记录。 [D1 Time Travel](https://developers.cloudflare.com/d1/reference/time-travel/) · [外键校验](https://developers.cloudflare.com/d1/sql-api/foreign-keys/)
3. 构建管理后台并上传 Worker 版本。切换窗口内应用增量迁移，再把已上传版本切换至 100% 流量。确认 `0002_loan_records.sql` 登记成功，核对 `PRAGMA foreign_key_check`、保留表行数和自定义域名的线上后台资源。

```powershell
cd backend
npm.cmd run build:admin
npx wrangler versions upload --keep-vars --config wrangler.production.toml
npx wrangler d1 migrations list campus_library --remote --config wrangler.production.toml
npx wrangler d1 migrations apply campus_library --remote --config wrangler.production.toml
npx wrangler versions deploy "<上传返回的版本 ID>@100%" --yes --config wrangler.production.toml
```

4. 用新 Worker 域名构建、签名并发布新版 Android。Release 默认填入 `https://library.invalid/` 供编译校验。发布时以实际服务地址覆盖它。保留原应用 ID 与正式签名，Android 版本号为 `1.1.0`，`versionCode` 为 2。

```powershell
cd android
.\gradlew.bat :app:assembleRelease "-Pcampus.releaseApi=https://library.example.edu/"
```

5. 本地演示账号和演示借阅仅由本地种子创建。若需要在获准的远程库导入明确标注的示例书目，可使用 `npm.cmd run db:seed:catalog -- --remote`。示例书目导入保留现存书目字段，可补全示例标签关联。管理员账号通过项目提供的 `db:admin` 命令创建。

## 2026-12-02 发布记录

生产库已有旧版精简迁移 `0002_recommendation_reminders.sql`。新版兼容迁移在生产备份中演练后执行，十张保留表的行数与切换前一致，外键检查返回空结果。SQL 备份和 Time Travel 还原点保存在部署主机。

Worker `campus-library` 的版本 `f122bf21-a6ee-4d76-9861-45fd8bcb624a` 已切换至 100% 流量。公网健康接口返回 HTTP 200，管理后台脚本与本次构建一致。 [管理后台](https://book.11145149.xyz/admin/) · [健康接口](https://book.11145149.xyz/api/v1/health)

Android 12 真机通过 USB 原位升级至 `1.1.0`。Release 构建使用与原安装匹配的本机调试签名，API 地址为 `https://book.11145149.xyz/`。USB 真机通过公网 HTTPS 健康检查。公网注册和应用商店发布仍待验证。
