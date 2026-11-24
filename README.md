# lwq的宝库

安卓待办 + 日历应用。双皮肤（Material 3 / MIUIX 液态玻璃）、WebDAV 云同步、可插拔功能模块。

---

## 最新进展

**2026-11-24 · 第 29 轮｜M2 待办核心落地**

`:core:database` / `:core:data` / `:feature:tasks` 从空壳变成可用功能：Room 2.8.5 + KSP 2.3.14 建表（schema 入库），五个列表（今天/计划/全部/重要/已完成）、新建与编辑浮层、详情页、长按拖拽排序、搜索、软删全部真机跑通；Expanded 双栏用 `wm size` 造出宽屏验证。顺带把 `immersiveRoutes` 从 `:app` 硬编码改成由 `FeatureEntry` 声明。途中最大的一笔是构建：`dl.google.com` 在本机 TLS 被重置且 Gradle 不超时，卡死 15 分钟，改阿里云镜像后 71 秒通过。

→ 完整日志见 **[PROGRESS.md](PROGRESS.md)**

## 当前状态

| 项 | 状态 |
|---|---|
| 里程碑 | **M0 基建完成**；**M2 待办核心完成**（日历与同步未开始） |
| 可装机 APK | `app/build/outputs/apk/debug/app-debug.apk` |
| 功能完整度 | 待办可用：列表 / 详情 / 新建 / 编辑 / 拖拽排序 / 搜索 / 软删 / 双栏；日历、WebDAV、提醒仍是占位 |
| 数据 | Room `lwq-vault.db`（version 1，schema 导出至 `core/database/schemas/`，无 destructive fallback） |
| 构建 | Gradle 9.6.1 · AGP 9.4.1 · JBR 21 · compileSdk 37.2 · minSdk 26 · Kotlin 2.4.21 · KSP 2.3.14 |
| 依赖源 | 阿里云镜像优先（`dl.google.com` 在本机不可达，见 M0-VERSIONS.md） |
| 验证设备 | 手机 M610BB（Android 17 / SDK 37）已验；平板 25053RP5CC（Android 16 / SDK 36）**未连接、未验证** |

## 构建

```powershell
$env:JAVA_HOME="E:\Android Studio\jbr"
$env:GRADLE_USER_HOME="D:\codex\.gradle-home"
.\gradlew :app:assembleDebug
adb install -r -t app\build\outputs\apk\debug\app-debug.apk
```

## 版本控制

本机仓库，主分支 `main`。

不提交：`build/`、`.gradle/`、`.kotlin/`、`.idea/`、`*.iml`、`captures/`、`local.properties`。
提交：`gradle/wrapper/` 整个目录（含 `gradle-wrapper.jar`——少了它 `gradlew` 直接跑不起来）、`spike/probe` 的源码。

`.gitattributes` 把仓库行尾统一成 LF，只有 `*.bat` 留 CRLF（cmd.exe 用裸 LF 会解析错）。

⚠️ `gradle.properties` 里的 `org.gradle.java.home=E:\Android Studio\jbr` 是**本机**的 JDK 路径，会随仓库一起走，换机器构建前先改这一行。`local.properties` 的 `sdk.dir` 同理，但它已被忽略，需要在新机器上重建。

## 文档

| 文件 | 内容 |
|---|---|
| [PROGRESS.md](PROGRESS.md) | **进度日志，每轮追加** |
| [ARCHITECTURE.md](ARCHITECTURE.md) | 模块树、可扩展性契约、布局断点、底栏实现、已知缺陷 |
| [M0-VERSIONS.md](M0-VERSIONS.md) | 版本锁定、环境绑定、7 条踩坑记录 |
| [M0-LAYOUT.md](M0-LAYOUT.md) | 设备矩阵、三档断点实测、决策依据 |

`spike/probe` 是一次性验证工程（布局断点探针），独立构建，不参与主工程。

## 维护约定

1. **每轮结束必须更新两处**：`PROGRESS.md` 顶部追加一条（做了什么 / 产物 / 怎么验的 / 遗留），本文件「最新进展」换成该轮摘要。
2. 未修的缺陷只记在 `ARCHITECTURE.md` 的缺陷清单里，不散落在对话中。
3. 所有版本变更同步 `gradle/libs.versions.toml`，并在 `M0-VERSIONS.md` 记录原因。
