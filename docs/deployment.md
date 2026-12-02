# 部署

本地使用默认的 `backend/wrangler.toml`。生产使用 `backend/wrangler.production.toml`，其模板在工作区中，实际配置被忽略。需要 Cloudflare 账号和有权创建 Worker、D1 的凭据。

```powershell
cd backend
npm.cmd ci
npx.cmd wrangler login
npx.cmd wrangler d1 create campus_library --update-config=false
Copy-Item wrangler.production.example.toml wrangler.production.toml
```

在生产配置中替换 `database_id`。生产使用 `APP_ENV = "production"`，Worker 要求 HTTPS 并关闭提醒演示端点。

```powershell
npx.cmd wrangler d1 migrations apply campus_library --remote --config wrangler.production.toml
npm.cmd run db:seed:catalog -- --remote
npm.cmd run deploy
```

远程初始化仅导入 100 本模拟馆藏和 10 个分类。本地演示账号和借阅记录留在本地 D1。

通过环境变量设置生产管理员账号 `CAMPUS_ADMIN_ACCOUNT`、密码 `CAMPUS_ADMIN_PASSWORD`，可选昵称 `CAMPUS_ADMIN_NAME`。密码要求 12–96 个字符。运行脚本后清理当前终端环境变量。

```powershell
npm.cmd run db:admin -- --remote
Remove-Item Env:CAMPUS_ADMIN_PASSWORD
```

部署成功后，使用 Worker 的 HTTPS 地址访问 `/admin/`。在 Android 中配置线上 HTTPS 服务地址并签名。更换 Worker 时，将命令里的地址换成新服务的 HTTPS 地址。

```powershell
cd ../android
.\gradlew.bat :app:assembleRelease "-Pcampus.releaseApi=https://book.11145149.xyz/"
```

Release 地址仅支持 HTTPS。正式分发时使用项目的发布密钥签名。当前通过 USB 安装的 Release 构建使用开发签名。

## 当前部署

- [线上管理后台](https://book.11145149.xyz/admin/)
- [健康检查](https://book.11145149.xyz/api/v1/health)

管理员账号为 `CAMPUSADMIN`。口令使用 Windows 用户级加密保存在部署电脑上。使用同一 Windows 账户运行下列命令可将口令复制到剪贴板，再到登录页粘贴。

```powershell
$admin = Import-Clixml "$env:LOCALAPPDATA\CampusLibrary\cloud-admin.credential.xml"
$admin.GetNetworkCredential().Password | Set-Clipboard
```
