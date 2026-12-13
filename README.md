# poker-peeper

**peeper** 是一款 Android 扑克牌训练应用，内置炸金花模拟器，也可从摄像头或 WebRTC/WHEP 视频流读取画面，在手机上识别特定编码的扑克牌。识别结果不参与模拟对局，识别画面不会上传。

## 体验 Demo

[下载 Android Demo v0.9.6](https://peeper-api.yygame.biz/releases/peeper-v0.9.6.apk)（无需登录即可下载）。安装后使用公开体验账号登录：

- 账号：`demo`
- 密码：`Demo123456`

体验账号由多人共享，请勿修改密码、充值或上传个人信息。

## 界面与识别素材

| 应用截图 | 应用截图 |
| --- | --- |
| <img src="1000089801.jpg" alt="peeper 应用截图一" width="300"> | <img src="1000089802.jpg" alt="peeper 应用截图二" width="300"> |

<img src="peeper-code.jpg" alt="peeper 牌码参考图" width="600">

## 从源码运行

- `app/app/`：Kotlin、Jetpack Compose、CameraX 和 WebRTC，支持 Android 7.0（API 24）及以上。
- `app/core/`：炸金花规则、胜率估算和 Kotlin 本机条码识别。
- `backend/`：Go 服务，包含账户、版本策略、管理后台和对局 API。管理数据使用 SQLite，可配置 MySQL 8 存储业务数据。

安装 JDK 21、Gradle 8.9 和 Android SDK 35，在仓库根目录执行：

```sh
gradle -p app :core:cardRecognizerSelfTest :app:assembleDebug
```

运行本地后端：

```sh
cd backend
go test ./...
go run ./cmd/server
```

自建后端时，请在 Android 的 `BackendConfig.kt` 中配置自己的 API 地址；使用 MySQL 时按需执行 `backend/migrations/` 下的建表脚本，并通过环境变量或本地配置提供数据库连接信息。

公开 Demo APK 与本仓库的源码快照可能不同步。许可见 [LICENSE](LICENSE)。
