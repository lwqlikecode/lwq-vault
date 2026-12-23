# lwq的宝库

安卓个人工具箱，里面有待办、日历、语料库和 VNDB 作品库。支持 Material 3、MIUIX 和 Blue Archive 三种界面风格，目前主要在 Android 17 真机上开发和验证。

## 下载

[v0.3.0 调试包](https://github.com/lwqlikecode/lwq-vault/releases/download/v0.3.0/lwq-vault-v0.3.0-debug.apk)

Android 8.0 及以上，约 16.4 MiB。这个包使用调试签名，主要用来安装测试。

SHA-256：

```text
d3e2f0a43de8cea75d877a8d4ce2721f461952a9f4d820e767d5de0f44a88614
```

其他版本和源码包见 [Releases](https://github.com/lwqlikecode/lwq-vault/releases)。

## 目前能做什么

- 待办：新建、编辑、搜索、拖拽排序、软删除，以及双栏布局。
- 提醒：精确闹钟、通知里的完成动作、重复任务和提醒恢复。
- 日历：月视图、日视图、待办详情跳转，以及向系统日历写入事件。
- 语料库：收藏、编辑、复制、删除和清空。
- 数据：待办与语料可以分别导入、导出；待办支持 WebDAV 手动同步。
- 设置：主题切换、提醒权限、数据传输和 WebDAV 配置。
- VNDB：搜索和查看作品详情、预览 CG、查看网站评论；登录后可以读取个人列表并修改收藏状态。

VNDB 的真实账号读写还需要在你自己的设备和账号上验证。

后台自动同步、多账号和端到端加密还没做。已知的限制与待办事项记录在 [BACKLOG.md](BACKLOG.md)。

## 构建

项目使用 Gradle Wrapper，不需要另外安装 Gradle。构建环境为 JBR 21、Android SDK 37.2，其他依赖版本见 `gradle/libs.versions.toml`。

第一次构建前，先检查两个本机路径：

- `gradle.properties` 里的 `org.gradle.java.home` 要指向自己机器上的 JDK。
- `local.properties` 里的 `sdk.dir` 由 Android Studio 生成，不会随仓库提交。

PowerShell 构建示例：

```powershell
$env:JAVA_HOME="E:\Android Studio\jbr"
.\gradlew :app:assembleDebug
```

APK 输出在：

```text
app\build\outputs\apk\debug\app-debug.apk
```

如果当前网络访问依赖仓库较慢，可以检查 `settings.gradle.kts` 里的镜像配置。现有配置按开发机网络实测调整过，换网络后不必照搬。

## 测试

运行 JVM 单测并构建调试包：

```powershell
.\gradlew testDebugUnitTest :app:assembleDebug
```

真实 WebDAV 端到端测试需要另外设置 `LWQ_WEBDAV_TEST_URL`、`LWQ_WEBDAV_TEST_USERNAME` 和 `LWQ_WEBDAV_TEST_PASSWORD`。没有配置时会跳过，不会访问服务器。

## 目录

```text
app/        应用入口与模块装配
core/       数据、数据库、提醒、同步、日历和设计系统
feature/    待办、日历、语料库、工具箱、VNDB 和设置页面
spike/      独立验证工程，不参与主应用构建
gradle/     Gradle Wrapper 与依赖版本
```

## 文档

- [PROGRESS.md](PROGRESS.md)：每轮开发做了什么、怎么验证、还遗留什么。
- [BACKLOG.md](BACKLOG.md)：待办事项和已知限制。
- [ARCHITECTURE.md](ARCHITECTURE.md)：模块划分、数据层、导航、布局与实现约束。
- [M0-VERSIONS.md](M0-VERSIONS.md)：构建环境和依赖版本的实测记录。
- [M0-LAYOUT.md](M0-LAYOUT.md)：早期布局断点验证记录。

日常看当前功能用这份 README 就够了；需要追某次修改时再查 PROGRESS。

## 提交约定

主分支是 `main`。`build/`、`.gradle/`、验证截图与日志、本机配置等文件不要提交；`gradle/wrapper/` 和 Room 导出的 `core/database/schemas/` 需要保留。

仓库行尾统一为 LF，只有 `*.bat` 使用 CRLF。中文提交信息先写入无 BOM 的 UTF-8 文件，再执行 `git commit -F <文件>`，避免 Windows PowerShell 5.1 把命令行参数转成乱码。
