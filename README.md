# lwq的宝库

安卓待办 + 日历应用。双皮肤（Material 3 / MIUIX 液态玻璃）、WebDAV 云同步、可插拔功能模块。

---

## 最新进展

**2026-11-27 · 第 53 轮｜M5 真机云同步与真实迁移闭环**

M5 已在 Android 17 真机跑通：设备既有 v2 库真实升级到 v3，17 行原任务业务字段不变；WebDAV 首次上传 17 条、无变化轮 0 上传且远端字节不变、第二写入者新增后真机下载 1 条、删除后上传墓碑。Android Keystore 配置在 force-stop 后仍可解密并连接成功，原 17 行最终保持不动，远端专用测试文件已清理。设备端 412/409 与密钥失效等异常分支仍单列为未验，详见 [PROGRESS.md](PROGRESS.md)。

**2026-11-25 · 第 45 轮｜M4 四片收尾：完成态、共享详情路由、多日历复合键、RRULE**

日历不再只知道"有没有事"，也不再只能看。四片一起落地：**完成态可见**——新增 `observeDueBetweenIncludingDone`（与 open-only 的旧查询并列，Today/列表语义一个字没改），月视图的点变双色，open 用主色、done 用主色 35% 透明度、最多 3 个、open 在前（完成要看得见，但不能和"还有事要做"混为一谈）；**日视图能点进详情**——卡片整卡可点，两个入口都经 `:core:feature-api` 的 `taskDetailRoute(id)` 跳 `tasks/detail/{taskId}`，`:feature:calendar` 仍不依赖 `:feature:tasks`（跨 feature 跳转是 route 契约，不是模块依赖）；**多日历复合键**——映射从 `taskId -> eventId` 升级成 `(calendarId, taskId) -> eventId`，`linkedEvents()` 改逐行返回、新增 `locateEvent` 回答事件落在哪个日历，同一任务在多个日历里各留一条事件；旧键（纯数字 key）**只有读到真实 `CALENDAR_ID` 才迁移**，读不到就保留旧键并中止该任务的写入——宁可少写一条，也不猜日历、不删键、不先建后查；**RRULE 落库**——`rrule` 原样复制到 `RRULE` + `DURATION`、清 `DTEND`，移除规则时反向恢复，`HAS_ALARM` 恒 0、永不写 Reminders。四片逐片跑聚焦测试全绿、既有用例零删除；**这四片目前只有 JVM 证据，真实 provider 行为未验**，四项 UNVERIFIED 都记在 [BACKLOG.md](BACKLOG.md) 第 7 节。

**2026-11-25 · 第 44 轮｜M3 提醒链路真机闭环**

提醒这条链路在真机上走完了：精确闹钟排程、通知上的完成动作、重复任务同行推进（`COUNT` 递减、`dueAt` 前进、`doneAt` 仍空，耗尽才 done）、列表与详情两侧的完成/取消完成、编辑里移动提醒、force-stop 后重排恢复、过去提醒不补发——A–K 十一条验收里**九条 VERIFIED**。收尾也做了取证：只删本轮造的夹具，用户既有 17 行**逐字节未变**（14 列全字段比对），终态 alarm 0、通知 0，权限恢复到出厂态。两条 **UNVERIFIED，原因是平台把可观测性堵死了**，不是没测：shell 广播打不进 `exported=false` 的接收器、连"没收到"和"Stale 生效"都分辨不开；HyperOS 直接拒绝 `MY_PACKAGE_REPLACED` 自启动（原文 `process is not permitted to auto start`），重排实际由 SystemUI 拉起进程后的启动 IO 完成，`ReminderRestoreReceiver` 在 MIUI 上**无法实证**——而这意味着**后台静默升级后提醒可能一直不恢复到用户下次打开应用**，这是产品风险，已进 [BACKLOG.md](BACKLOG.md) 第 7 节。

**2026-11-24 · 第 43 轮｜M4 日历工具落地，并修掉一个"声明了但从不生效"的沉浸路由**

日历不再是占位页：周一起始的月视图（有任务的日子打点）、点进去的日视图（自带返回箭头 + 当天卡片），以及**系统日历单向写入**——查可写日历、选目标、授权、写入，报「新建 / 更新 / 跳过 / 失败」四类结果。写入的幂等不是靠本地文件：事件上带 `customAppUri=lwq://task/<id>`，把本地映射删掉、进程重启后再写，仍然只更新不新增（真机核过 provider 里始终是 6 行）。顺带挖出一个第 40 轮埋下的静默缺陷：`:app` 用**折叠后的 tab id** 去比沉浸路由，而工具页的 route 会被折成 `toolbox`，于是工具的 `immersiveRoutes` 一条都不会生效——改用原始 route 后，日历日视图（含 `toolbox/` 前缀那条）第一次真的把底栏藏了起来。两个新坑进日志：MIUI 本地日历的 provider 值是资源键（`calendar_displayname_local`），全天事件必须是 UTC 午夜。

**2026-11-24 · 第 42 轮｜修掉浮层在键盘弹出时"点了没反应"**

第 41 轮发现的缺陷：键盘一弹，`LwqDialogSheet` 里的点击全部失效。定位没靠猜——先做了个分叉实验：键盘在屏时点**蒙层**，连它都不响应，于是问题锁定在窗口级而不是控件级。根因是 `decorFitsSystemWindows = false` 让 Dialog 窗口 edge-to-edge、全靠 `imePadding()` 抬起卡片，而在这台 ROM 上键盘一弹**整个窗口的触摸面就和绘制脱节**。改成让平台自己 resize（`decorFitsSystemWindows = true` + `SOFT_INPUT_ADJUST_RESIZE`），深色与浅色下键盘在屏点「保存」都能保存成功。这是容器级修复，编辑/下拉/删除确认一起受益。代价如实记下：蒙层不再覆盖状态栏那 70px——深色看不出，浅色是顶部一条亮带；取舍是主流程点不动 vs 一条亮带，选前者。

**2026-11-24 · 第 41 轮｜M2 收尾四项全部完成**

ARCHITECTURE 缺陷清单上挂着的四条一次做完。**拖拽边缘自动滚动**：手指进到离视口边缘 72dp 内就滚，速度线性加速；要点是把滚动量反向补偿到 `dragOffset`，否则被拖的行会从手指下面跑掉、落点落在用户没指过的地方（手指位置还得自己累加，不能读 `change.position`——被拖行带着 translationY）。**日期选择器**：新增可内联的 `LwqMonthGrid`，顺带拆掉缺陷 8 的根因——原来远期日期被映射成"今天"显示、保存时还会被改写，现在状态直接是 `LocalDate?`，选中的远期日期会在 chips 里多出一个只读项。**双栏删后清选择**：`onDeleted` 回调，右侧回到「选一条待办」而不是「这条待办不存在」。**搜索防抖**：220ms，清空不等待。另外实测到一个**既有缺陷**并记入清单：键盘弹出时 `LwqDialogSheet` 内的点击全部失效（收键盘后立刻正常）。

**2026-11-24 · 第 40 轮｜工具箱容器落地：主栏四项、网格、日历双入口**

非核心功能不再各占一个底栏格子。这一轮按 BACKLOG 第 5 节的三步走完：先把底栏宽度从 `min(TabWidth × n, 可用宽)` 改成**按 tab 收缩**（`min(88, 可用宽/n)`）——四个 tab 从"352dp 超上限、退化成铺满"变成每格 85.3dp、总宽 341dp，而**三 tab 时这是恒等变换**，第 26–28 轮验过的几何一格没动；再加 `ToolEntry` 契约与 `:feature:toolbox`（它**不认识任何具体工具**，只渲染交给它的列表）；最后把日历以 `CalendarTool` 的形式搬进去，与主栏 tab 并存（过渡期双入口，两者渲染同一个 screen）。真机验了四项布局、网格、进入/返回、以及三档两皮肤。两个静默坑记进了日志：`toolbox/<id>` 路由匹配不到 nav item 会让**四个 tab 全不选中**、球跳回第一格；顶层属性按声明顺序初始化，`toolEntries` 写在 `featureRegistry` 之后会收到 null。

**2026-11-24 · 第 39 轮｜嵌套 backdrop 试验：技术上成立，产品上没有对象**

把 `lwqGlassSource` 从整页降到列表、让 FAB 成为它的兄弟——这条第 38 轮留下的路试完了。**结论分两半**：技术上嵌套 backdrop **不会**自引用（两个独立图层，装机无崩溃，第 38 轮"嵌套必然崩"的担心被否掉）；但产品上 FAB 玻璃**没有东西可采**——列表刻意留了 `inset + 96dp` 的底部留白，行永远不会滚到 FAB 下面，它模糊的永远是同一片均匀卡片。压矮屏幕让卡片与 FAB 重叠后，FAB 内部依旧均匀深蓝、看不到任何边界，这就是回滚的依据。留一句话在 ARCHITECTURE：**"能不能采到"和"有没有东西可采"是两件事**。

**2026-11-24 · 第 38 轮｜玻璃的边界：三条路都被证伪，代码全部回滚**

这轮没有新增视觉特性，产出是三条带证据的否定结论。最要紧的一条修正了架构假设：**玻璃表面必须是被录制容器的兄弟节点**——把玻璃挂到页面内的 FAB 上，等于让录制的图层包含自己的采样者，HWUI 直接递归到栈溢出（500+ 帧 native 崩溃，不是能 catch 的异常）。第二条同样反直觉：把胶囊的折射带随按压加宽 8dp，深浅两色下的像素差都只有 **0.08/255、最大 1.0、超过阈值的 0 个**——加宽 band 只改变"哪些像素被搬动"，不改变"搬的是什么"，平整卡片搬来搬去还是平的；折射需要 backdrop 里有空间频率。第三条：`SurfaceFlinger --latency` 在这台 ROM 上只返回一行刷新周期，加上已知的 `gfxinfo` 空表，adb 侧三条采帧路全断。三处代码全部回滚，只留下注释记录结论。

**2026-11-24 · 第 37 轮｜球按速度拉伸、松手带惯性滑行**

继续玻璃，做掉剩下三项里的两项。**拉伸原来是拿位移冒充速度**——每次拖拽增量除以格宽，于是轻轻一晃和快速一甩可能给出同样的单帧位移，球都会被拉成椭圆；现在按 `uptimeMillis` 算真实 px/s，6 格/秒为满量程，实测快速甩出**275px 宽**（基线 204px，正好对应 `1+0.35`）、慢速拖仍是近正圆。**fling 惯性**：松手速度超过 1.5 格/秒就 `animateDecay` 滑一段再吸附，实测甩到 0.77 格松手会滑到下一格之外。两个坑写进了日志——`splineBasedDecay` 在此 BOM 解析不到，得用 `exponentialDecay`；低通滤波的初值为 0，让**单事件甩动只报出 40% 的真实速度**，正好把 fling 挡在阈值外。第三项重力感应高光本轮没做：库只给 `rememberTiltLight()`（内部读真实传感器，`LightSource` 构造私有），没有倾斜就无法验证，不接半成品。

**2026-11-24 · 第 36 轮｜玻璃补上厚度（InnerShadow）与鲜度（Vibrancy），色散实测后关掉**

上游那套 `liquid/` 里还差两件没搬，这轮补齐。**InnerShadow**（内阴影）是"厚度"的唯一来源——模糊说透了什么、折射说边缘怎么弯，只有内阴影说这层玻璃有多厚；第一版照上游把暗带放在顶缘，实测只有 5% 的亮度台阶（顶缘 sheen 本来就在提亮，两者抵消），改成落底缘才立起来。**Vibrancy** 用 `colorControls(saturation = 1.5)`，理由不是好看：模糊是低通，天然把颜色拉向邻域均值，不提回来就像透过雾。至于拖了两轮的**色散**，这轮用实测结案：同手势 0.5 vs 0 逐像素比，平均差 **0.07/255**、9900 点里只有 3 个超过阈值 6——7 次采样换来看不见的差异，关掉，球改走单采样 shader。顺带如实记一笔失败：`dumpsys gfxinfo` 在这台 HyperOS + Compose 上取不到帧数据，没有数字就不编。

**2026-11-24 · 第 35 轮｜按上游源码重做折射：修掉三处实质错误、胶囊挂上 lens**

上一轮的折射"能看见弧线"但几何是错的。这轮把 InstallerX-Revived 的 `liquid/` 源码取回来逐条对照，查出三处：**`size` 没除 `downscaleFactor`**（SDF 半宽高翻倍，带落在边缘之外——这才是当初得把参数放大到 30/60 才勉强可见的真因）、**缺 `padding` 偏移**（shader 坐标空间比 `size` 每边多一个 padding）、**位移方向反了**（上游传负 amount＝向内采样＝边缘放大，我们向外＝拖影）。顺带把四角半径改成从 `shape` 读、梯度改解析式并加 0 除保护，**胶囊也挂上了 lens**（band 12/amount 10，参考实现的 24dp 在 58dp 高的胶囊上会变"波浪"）。最深的一条教训不在代码里：**玻璃自身的模糊会把背景糊平，位移一片灰还是灰**——所以让位的不只是 tint 和 sheen，还有 blur 半径。真机 A/B：静止是干净白圆，拖动时球顶被拽出一排背景内容。

**2026-11-24 · 第 34 轮｜液态玻璃：自研 AGSL 折射跑通**

球的液体感不再只靠 tint：新增 `glass/LwqLens.kt`，用 `BackdropEffectScope.runtimeShaderEffect()` 注入一段 AGSL，做「圆角矩形 SDF + 边缘带折射 + 7 采样色散」。拖动时折射随进度升起、静止时完全不跑 shader。两处关键发现：**tint 和 sheen 画在折射之上，不让位就等于白做**（浅色球 0.90 白把折射盖死，降到 0.50 才可见）；**折射只在球背后有内容时看得见**（深色空白页上位移搬的是黑色）。A/B 验证：压矮屏幕让列表行落到球下，静止是干净白圆，拖动时左缘被拉出内容弧线。

**2026-11-24 · 第 33 轮｜工具箱三项决策落定（仍未开工）**

主栏四项并存（待办 0 · 日历 1 · 工具箱 2 · 设置 9），日历先过渡、撤不撤以后定，Expanded 分栏待定。写清单时算出两个必须先解决的坑：**底栏加到 4 格会顶破**（`88dp × 4 = 352dp` 超过 341dp 上限，退化成第 26 轮被否掉的铺满形态），以及**日历过渡期有两个 route、两个 back stack entry**，所以它的状态必须进 ViewModel/数据层而不是 remember 在 composable 里。详见 [BACKLOG.md](BACKLOG.md) 第 5 节。

**2026-11-24 · 第 32 轮｜工具箱设计入库（未开工）**

只动文档。日历计划表只是众多功能之一，未来还会有彼此不相关的小功能——所以主栏不能再"一个功能一个 tab"。方案写进 [BACKLOG.md](BACKLOG.md) 第 5 节：主栏只留「待办 · 工具箱 · 设置」，工具用新的 `ToolEntry` 契约住在工具箱里，`:feature:toolbox` 不认识任何具体工具（由 `:app` 装配），日历保留独立模块只改成实现该契约。三件要你定的事列在条目末尾。

**2026-11-24 · 第 31 轮｜液态玻璃实现方案入库（未开工）**

只动文档，没写功能代码。把自研 AGSL 折射的完整方案写进 [BACKLOG.md](BACKLOG.md) 第 4 节（算法、接线点、坑、验收标准），来源是 InstallerX-Revived 的分析材料。顺带更正一条错误结论：此前 `ARCHITECTURE.md` 记"球内折射做不到，`miuix-blur` 不提供"——`javap` 取证后确认 `BackdropEffectScope.runtimeShaderEffect()` 允许注入自研 AGSL，**这是"未实现"而不是"做不到"**。

**2026-11-24 · 第 30 轮｜网络镜像收尾、平板搁置、待办导入导出**

三条指令各一件。网络按**通道**逐个实测而不是笼统加镜像：Gradle 发行包改走腾讯源（官方 2.6s vs 镜像 53ms，并实跑 `gradlew --version` 确认能自举），`spike/probe` 补上阿里云镜像，**而 SDK 源实测可达（97–412ms）故不动**——挂掉的只是 `/dl/android/maven2/` 那一条路径。平板验证按指示搁置，原因与恢复条件写进新的 [BACKLOG.md](BACKLOG.md)。导入导出落在设置页「数据」分组：SAF 选文件、`org.json` 零新依赖、忽略文件里的 id、按 (标题, 截止) 去重；导出 / 全新导入 / 重复导入 / 非法 JSON / 异格式 JSON 五条链路全部真机验过。

→ 完整日志见 **[PROGRESS.md](PROGRESS.md)**

## 当前状态

| 项 | 状态 |
|---|---|
| 里程碑 | **M0 基建完成**；**M2 待办核心完成**（含导入导出）；**工具箱容器完成**（第 40 轮）；**M4 日历工具完成**（第 43 轮，第 45 轮补齐完成态/详情路由/多日历/RRULE）；**M3 提醒真机闭环**（第 44 轮，含两项平台限制导致的无实证项）；**M5 手动 WebDAV 待办同步本地切片完成**（第 52 轮，未上机测试） |
| 可装机 APK | `app/build/outputs/apk/debug/app-debug.apk` |
| 功能完整度 | 待办可用：列表 / 详情 / 新建 / 编辑 / 拖拽排序 / 搜索 / 软删 / 双栏 / 导入导出；提醒可用：精确闹钟 + 通知完成动作 + 重复任务同行推进（平台限制见 BACKLOG 第 7 节）；工具箱可用（网格 + 路由），内含可用的日历工具（月视图含完成态双色点 / 日视图可点进详情 / 写入与移除系统日历 / 重复规则映射）与可用的语料库（逐条收藏 / 编辑 / 复制 / 删除 / 清空全部 / 导入导出）；WebDAV 已提供手动保存 / 测试连接 / 同步、三种冲突策略，范围仅 task 与删除墓碑，密码由 Android Keystore 加密；**未上机测试** |
| 数据 | Room `lwq-vault.db`（version 3，新增可空 `task.syncId` 唯一索引，schema 导出至 `core/database/schemas/`，无 destructive fallback） |
| 构建 | Gradle 9.6.1 · AGP 9.4.1 · JBR 21 · compileSdk 37.2 · minSdk 26 · Kotlin 2.4.21 · KSP 2.3.14 |
| 依赖源 | Maven 走阿里云镜像、Gradle 发行包走腾讯镜像、SDK 源为官方（实测可达）。详见 M0-VERSIONS.md §1.1 |
| 验证设备 | 手机 M610BB（Android 17 / SDK 37）已验；平板 25053RP5CC（Android 16 / SDK 36）**按 YG 指示搁置** |

## 构建

```powershell
$env:JAVA_HOME="E:\Android Studio\jbr"
$env:GRADLE_USER_HOME="D:\codex\.gradle-home"
.\gradlew :app:assembleDebug
adb install -r -t app\build\outputs\apk\debug\app-debug.apk
```

`gradlew` 的发行包现在从腾讯镜像拉（`gradle/wrapper/gradle-wrapper.properties`），首次执行会下载约 100MB 并缓存到 `GRADLE_USER_HOME/wrapper/dists`。本机也装了独立的 Gradle 9.6.1 在 `D:\codex\tools\`，两条路等价。

## 版本控制

本机仓库，主分支 `main`。

不提交：`build/`、`.gradle/`、`.kotlin/`、`.idea/`、`*.iml`、`captures/`、`local.properties`、验证截图（`.shots/`）。
提交：`gradle/wrapper/` 整个目录（含 `gradle-wrapper.jar`——少了它 `gradlew` 直接跑不起来）、`spike/probe` 的源码、`core/database/schemas/`（Room 导出的 schema，迁移审查的唯一依据）。

`.gitattributes` 把仓库行尾统一成 LF，只有 `*.bat` 留 CRLF（cmd.exe 用裸 LF 会解析错）。

⚠️ `gradle.properties` 里的 `org.gradle.java.home=E:\Android Studio\jbr` 是**本机**的 JDK 路径，会随仓库一起走，换机器构建前先改这一行。`local.properties` 的 `sdk.dir` 同理，但它已被忽略，需要在新机器上重建。换到**不同的网络环境**时，`settings.gradle.kts` 里的镜像优先级也要复核（见 BACKLOG 第 1 节）。

提交信息用无 BOM 的 UTF-8 文件 + `git commit -F`：本机是 Windows PowerShell 5.1，中文参数走命令行会乱码。

## 文档

| 文件 | 内容 |
|---|---|
| [PROGRESS.md](PROGRESS.md) | **进度日志，每轮追加** |
| [BACKLOG.md](BACKLOG.md) | **待办清单**：网络源、平板验证、导入导出剩余项、液态玻璃剩余项、工具箱设计、里程碑路线、技术债 |
| [ARCHITECTURE.md](ARCHITECTURE.md) | 模块树、可扩展性契约、布局断点、数据层、底栏实现、浮层、已知缺陷 |
| [M0-VERSIONS.md](M0-VERSIONS.md) | 版本锁定、环境绑定、依赖源与踩坑记录 |
| [M0-LAYOUT.md](M0-LAYOUT.md) | 设备矩阵、三档断点实测、决策依据 |

`spike/probe` 是一次性验证工程（布局断点探针），独立构建，不参与主工程。

## 维护约定

1. **每轮结束必须更新三处**：`PROGRESS.md` 顶部追加一条（做了什么 / 产物 / 怎么验的 / 遗留）、本文件「最新进展」换成该轮摘要、`BACKLOG.md` 里做完的划掉、新发现的问题补上。
2. **分工不要混**：还没做的事进 `BACKLOG.md`；已存在的缺陷与架构约束进 `ARCHITECTURE.md` 的缺陷清单；做过的事进 `PROGRESS.md`。
3. 所有版本变更同步 `gradle/libs.versions.toml`，并在 `M0-VERSIONS.md` 记录原因。
