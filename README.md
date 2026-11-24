# lwq的宝库

安卓待办 + 日历应用。双皮肤（Material 3 / MIUIX 液态玻璃）、WebDAV 云同步、可插拔功能模块。

---

## 最新进展

**2026-11-23 · 第 28 轮｜修底栏两处交互 bug**

① 球滑过去页面不切：`pointerInput` 的 block 只在 key 变化时重建，里面读的 `currentId` 被冻在启动那一刻，判定「已在目标页」于是跳过了 `onSelect`。改走 `rememberUpdatedState`。② 回待办页动画反向：`popUpTo(start)` 让 Navigation 把「跳到最左 tab」当成 pop，而 pop 的方向映射是按「返回上一级」设计的——给首个 tab 特判方向。

→ 完整日志见 **[PROGRESS.md](PROGRESS.md)**

## 当前状态

| 项 | 状态 |
|---|---|
| 里程碑 | **M0 基建** 进行中（S1 构建链、S2 Miuix、S3 多模块骨架、S4 双皮肤均已完成） |
| 可装机 APK | `app/build/outputs/apk/debug/app-debug.apk` |
| 功能完整度 | 导航骨架 + 设置页底栏切换与液态玻璃；待办/日历/同步均为占位页 |
| 构建 | Gradle 9.6.1 · AGP 9.4.1 · JBR 21 · compileSdk 37.2 · minSdk 26 |
| 验证设备 | 手机 M610BB（Android 17 / SDK 37）、平板 25053RP5CC（Android 16 / SDK 36） |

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
