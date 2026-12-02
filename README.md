# 校园图书

《基于 Android 的高校图书推荐与借阅提醒 App 的设计与实现》毕业设计 MVP。Android 面向学生，Web 后台面向图书管理员。演示馆藏、账号和借阅均为模拟数据。

## 本地运行

需要 Node.js 22.12 或更新版本、JDK 17、Android SDK 36。首次构建会下载已锁定的依赖。以下命令从仓库根目录在 PowerShell 运行。

```powershell
cd backend
npm.cmd ci
npm.cmd run db:migrate
npm.cmd run db:seed
npm.cmd run dev
```

浏览器访问 <http://127.0.0.1:8787/admin/>。Wrangler 在本地运行 Worker 和 D1，数据保存在 `backend/.wrangler/state/`。

另开终端，从仓库根目录执行下列命令。已设置 Android SDK 路径的环境可跳过 `ANDROID_HOME` 设置。

```powershell
cd android
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat :app:assembleDebug
adb -s emulator-5554 install -r app\build\outputs\apk\debug\app-debug.apk
```

模拟器默认通过 `http://10.0.2.2:8787/` 访问主机。将上面的模拟器序列号替换为 `adb devices` 中的实际值。也可以直接用 Android Studio 打开 `android/`，启动模拟器后运行 `app`。

USB 真机调试可使用 ADB 反向端口转发。

```powershell
adb -d reverse tcp:8787 tcp:8787
.\gradlew.bat :app:assembleDebug "-Pcampus.debugApi=http://127.0.0.1:8787/"
adb -d install -r app\build\outputs\apk\debug\app-debug.apk
```

## 演示账号

以下账号用于本地 D1。线上入口和管理员账号见部署文档。 [部署](docs/deployment.md)

| 入口 | 账号 | 密码 |
| --- | --- | --- |
| Android 学生 | `20260001` | `CampusDemo26!` |
| Android 第二学生 | `20260002` | `CampusDemo26!` |
| Android 第三学生 | `20260003` | `CampusDemo26!` |
| Web 管理后台 | `ADMIN001` | `LibraryAdmin26!` |

学生主账号预置了即将到期、逾期和已归还记录。初始化按首次写入日期生成应还日，重跑脚本会补齐缺失的演示记录，已有借阅、库存和资料会保留。在调试 App 中使用「我的 → 提醒设置 → 提醒演示」，可从当前借阅中选择一本并立即发送系统通知。Android 13 及以上需允许通知。

## 验收

```powershell
cd backend
npm.cmd run check
npm.cmd test
npm.cmd run test:integration
```

接口集成测试自行启动隔离的 Worker 和临时 D1，无需提前运行开发服务。实际验收结果和手工复现步骤见文档。 [测试与验收](docs/testing.md)

## 交付文档

- [架构图](docs/architecture.md) · [数据库 ER 图](docs/database.md)
- [REST API 与请求示例](docs/api.md)
- [混合推荐算法](docs/recommendation.md) · [借阅提醒机制](docs/reminder.md)
- [已完成范围与后续工作](docs/requirements.md) · [部署](docs/deployment.md)
