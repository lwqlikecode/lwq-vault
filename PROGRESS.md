# 进度日志

> **约定：每做完一轮就追加一条，最新的放最上面。**
> 每条只写四件事：做了什么、产物、怎么验的、遗留什么。不写过程流水账。

---

## 2026-11-24 · 第 43 轮｜M4 日历工具：月/日视图 + 系统日历单向写入

按 BACKLOG 第 6 节开工 M4。日历从占位页变成能用的工具，系统日历那一路从字段到事件全程真机取证。顺带修掉一个第 40 轮埋下的静默缺陷：**工具的 `immersiveRoutes` 在这之前是死代码**。

**做了什么**

1. **月视图**（`CalendarScreen`）。周一起始的 6 行网格，今天描边填色，有任务的日子在日号下方打点（最多 3 个）。用点不用数字徽标：格子只有 48dp 宽，两位数会跟日号抢位置，而月视图要回答的只是"这天有没有事"。点某天进日视图。
2. **日视图**（`CalendarDayScreen`）。自带返回箭头 + 日期标题 + 当天任务卡片（全天/时间 + 重要度 + 备注）。它是一条**独立路由**，不是月视图下面展开的面板——这样才能顺带验工具的沉浸路由。
3. **月份状态放进程级 `CalendarMonthStore`**。日历在过渡期有两个身份（主栏 tab `calendar` 与工具箱 `toolbox/calendar`），两条 route 就是两个 back stack entry；月份若放在任一 ViewModel 里，同一个日历会随着入口不同显示不同的月份。这条是第 40 轮就写下的硬规矩，本轮第一次真的需要它。
4. **系统日历单向写入**（`:core:calendar` 从空壳到可用）。`SystemCalendarGateway`（查可写日历 / 建事件 / 改事件 / 判存活）+ `Task.toCalendarDraft()`（任务→事件）+ `CalendarSync`（幂等 upsert）+ `CalendarEventLinks`（taskId→eventId 的本地兜底）。浮层里选目标日历、授权、写入、显示"新建 N / 更新 N / 跳过 N（无日期）/ 失败 N"。
5. **修 `:app` 的沉浸判断**。`showBottomBar` 原来用折算后的 `currentId` 去比 `immersiveRoutes`，而 `toolbox/calendar/day/{date}` 会被折成 `toolbox`，永远不在集合里——工具声明的沉浸路由一条都不会生效。改用 `rawRoute`。这是第 40 轮"把 toolbox/* 折回 toolbox"那条规则的漏账。
6. 设置页删掉"系统日历 · M4：单向写入与日历选择"占位行：写入目标是一次一选，不是设置项，入口应该在数据所在的地方。

**产物**

- `core/calendar/.../SystemCalendar.kt`（模型 + `label`/`accountLabel` 资源键可读化）、`SystemCalendarGateway.kt`、`TaskCalendarMapping.kt`、`CalendarEventLinks.kt`、`CalendarSync.kt`、`AndroidManifest.xml`（READ/WRITE_CALENDAR）
- `core/data/.../TaskRepository.kt`：新增 `observeDueBetween(from, to)`
- `feature/calendar/.../`：`CalendarScreen.kt`、`CalendarDayScreen.kt`、`CalendarSyncSheet.kt`、`CalendarViewModel.kt`、`CalendarMonthStore.kt`、`CalendarFeature.kt`（两条入口各注册二级页 + `immersiveRoutes`）
- `app/.../BaokuApp.kt`：沉浸判断改 `rawRoute`
- `feature/settings/.../SettingsFeature.kt`：删占位行

**怎么验的**（真机 9f0b9bce，11-24 17:4x）

1. 月视图：`2026 年 11 月`、1 号落在「日」列（11-01 是周日，`lead = 6`）、24 号高亮 + 3 个点、28 号 1 个点、卡片「把本月 6 条待办写入系统日历」。
2. 日视图：点 24 号 → `11 月 24 日 / 周二 · 今天 · 5 条待办` + 5 张卡；**dump 里没有底栏任何一项** → 沉浸生效。
3. 工具箱入口：工具箱网格 1 张卡 → `toolbox/calendar` → 点 28 号 → 同样是沉浸日视图（`Distant`）。**这是 `ToolEntry.immersiveRoutes` 聚合链路的第一次实测**（含 `toolbox/` 前缀的二级路由）。
4. 权限流：首次点写入弹系统对话框「允许"lwq的宝库"修改日历中的日程信息？」，选「仅在使用中允许」后立刻读到可写日历（CALENDAR 是同一权限组，READ 一并授予）。
5. 首写：浮层显示「新建 6 条」。直接查 provider 取证——`content query --uri content://com.android.calendar/events` 得到 7 行（1 行设备原有 + 我们 6 行），标题全对，`allDay=1`，`eventTimezone=UTC`，`dtstart=1795478400000`（= 2026-11-24 00:00 UTC）与 `1795824000000`（= 11-28 00:00 UTC），日期一致。
6. 幂等：再点一次 → 「更新 6 条」，provider 仍是 7 行。再**删掉本地映射 `shared_prefs/lwq_calendar_links.xml` 并重启进程**后写第三次 → 仍是「更新 6 条」、仍是 7 行 → 幂等靠的是事件上的 `customAppUri=lwq://task/<id>`，不是本地文件（`CUSTOM_APP_URI` 在 MIUI 日历 provider 上被保留）。
7. 浅色 + MiuiX：网格/卡片/底栏玻璃正常。Material 3 浅色：写入按钮走 M3 主色、卡片 `surfaceContainerHigh`、底栏灰胶囊（无玻璃），几何一致。
8. 贴底底栏（关闭悬浮）下再进日视图：dump 同样没有「工具箱」→ 两种底栏的隐藏都成立。
9. 复原：MiuiX + 深色 + 悬浮底栏 + 玻璃开，前台待办页；`logcat -b crash` 空。

**遗留**

- 日视图里点任务不能跳待办详情。跨模块跳转要 `:feature:calendar` 认识 `tasks/detail/{id}` 这条 route，而 feature 之间不许互相依赖——要么在 `:core:feature-api` 加一份共享 route 常量，要么接受"日历只读"。本轮选了只读。
- 已完成的任务不进月视图（`observeDueBetween` 与列表一致只查未完成）。完成了但当天仍想看到的情况，暂无表达方式。
- 在系统日历里删掉的事件不会被我们清理映射，下次写入会当"已消失"重新建一条——这正是设计的意图，但反过来说明**应用侧没有删除/撤回入口**。
- 事件只写了标题、备注、起止与全天标记；`reminderAt`/`rrule` 都还没往 `HAS_ALARM`/`RRULE` 里映射（那是 M3 的活）。
- "第二个工具"仍无实证（见 BACKLOG 第 5 节第 3 项）：本轮证明的是"工具可以自己长出二级页、容器与 `:app` 装配零改动"，不是"再加一个工具只花一行"。

**新坑（写进 ARCHITECTURE / 交接约定）**

- **别用 `Get-Content` 读源码**。本机 PowerShell 5.1 默认按 GBK 解码，UTF-8 中文读出来是「璁剧疆」「鈥?」这类串——看起来像仓库被写坏了，其实文件是好的。已用 `read` 工具做反证（`SettingsFeature.title` 是「设置」）。读源码一律用 read/grep 工具或 `[System.IO.File]::ReadAllText($p, UTF8)`。写侧的老规矩（不许 `Set-Content -Encoding UTF8`）依然有效。
- **沉浸路由必须拿原始 route 匹配**，不能用折叠后的 tab id。
- **MIUI 本地日历的 provider 值是资源键**：`calendar_displayName=calendar_displayname_local`、`account_name=account_name_local`，直接显示像我们自己的 bug。`SystemCalendar.label` 已按"形如资源标识符"判断并回退成「本地日历」。
- **全天事件必须是 UTC 午夜**：`dtstart` 传本地午夜会让事件在东八区落到前一天。已用 provider 里的毫秒数核对。
- 写入浮层里**不要用 `LwqSelectRow`**：它开 `Popup`，在 Dialog 里等于再叠一个窗口。日历选择改成四行的自绘行。

---

## 2026-11-24 · 第 42 轮｜修 LwqDialogSheet 的键盘触摸失效

第 41 轮发现的缺陷 11：键盘弹出时浮层里的点击全部失效。这轮把它定位并修掉——改动只有一行属性，但定位过程值得记。

**怎么定位的（没有靠猜）**

按"窗口级还是控件级"分叉，用一个实验判定：键盘弹出时点**蒙层**（浮层外的遮罩），如果连它都不响应，说明整个 Dialog 窗口收不到触摸；如果它响应了，问题才在卡片内的控件。

第一次实验（在 `decorFitsSystemWindows = false` 下）：点蒙层顶部，**浮层没有关闭** → 窗口级。到这一步就排除了"按钮命中失败""某个组件有问题"这类猜测。

**根因与修法**

`DialogProperties(decorFitsSystemWindows = false)` 让 Dialog 窗口 edge-to-edge，全靠 `Modifier.imePadding()` 把卡片抬起来。在这台 ROM 上，键盘一弹，**整个窗口的触摸面就和绘制脱节**——不是局部，是全部。

改成让平台自己 resize：

```kotlin
properties = DialogProperties(
    usePlatformDefaultWidth = false,
    decorFitsSystemWindows = true,   // 原来是 false
)
// 并在拿到窗口后
dialogWindow.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
```

窗口缩小 → `imePadding()` 此时读到 0（无害），`windowInsetsPadding(navigationBars)` 同理；两处保留，是为了将来若有人再改回 edge-to-edge 时不至于静默失效。

**验证**

- 深色：键盘在屏时点「保存」→ `KbTest` 出现在列表（修复前同样操作连点两次无反应）。
- 浅色：同样操作 → `LightTest` 出现在列表。
- 其他浮层（Center 位置的 `LwqSelectRow` 下拉）位置与外观正常。**这是容器级修复，编辑/下拉/删除确认一起受益**——之前只有编辑器暴露了它，因为只有它有输入框。

**代价（已确认，不是猜测）**

`decorFitsSystemWindows = true` 意味着 Dialog 窗口从状态栏下方开始，所以**蒙层不再覆盖状态栏那 70px**。像素采样：浅色 + 键盘态下，状态栏区域是 `#F7F7F7`（页面背景原色，未被 34% 黑压暗），而蒙层覆盖处应为 `#A3A3A3` 一档。

- 深色主题：看不出来（两者都接近黑）。
- 浅色主题：顶部一条亮带，可见但不刺眼。

取舍明确：主流程点不动 vs 顶部 70px 不变暗，选前者。这是标准 Android Dialog 行为，不是本项目独有的怪状。

**产物**

- `core/designsystem/.../components/LwqDialogSheet.kt`：`decorFitsSystemWindows` 改 true、窗口加 `SOFT_INPUT_ADJUST_RESIZE`、注释写清为什么不能改回去

**遗留**

- 蒙层不覆盖状态栏（见上）。若要两全，需要重新夺回 edge-to-edge 同时保住触摸——候选是 `FLAG_LAYOUT_NO_LIMITS` 或改用 `ComposeView` 上的 `AndroidDialog`，都得再验一次触摸，风险大于收益，暂不做。
- 设备上又多了两条测试任务（`KbTest`、`LightTest`）。

---

## 2026-11-24 · 第 41 轮｜M2 收尾四项：边缘滚动、日期选择器、双栏清选择、搜索防抖

ARCHITECTURE 缺陷清单里挂着的 7–10 条，一次做完，真机逐条验过。

**做了什么**

1. **拖拽边缘自动滚动**（缺陷 7）。`TaskListContent` 里加 `rememberLazyListState` 与一个帧循环：手指进到离视口上下缘 72dp 以内就开始滚，速度从边缘处的 0 线性升到 14dp/帧。
   关键不是"能不能滚"，是**滚动必须反向补偿到 `dragOffset`**：落点由 `dragOffset / rowHeight` 算出，如果列表滚了而偏移没跟着减，被拖的行会从手指下面跑掉，落点落在用户从没指过的地方。`scrollBy` 返回实际滚动量，到头时返回 0，所以不会累积漂移。
   另一个坑：手指位置**不能用 `change.position`**——被拖的行带着 `translationY`，节点内的坐标不是视觉位置。改成从 `layoutInfo` 取行顶 + 自己累加拖拽增量。
2. **截止日期选择器**（缺陷 8）。新增 `components/LwqDatePickerSheet.kt`，拆成两层：`LwqMonthGrid`（纯月历，周一起始，今天描边、选中填充）与 `LwqDatePickerSheet`（加 Dialog 外壳，给将来别处的调用方）。
   任务编辑器用**内联**的网格而不是嵌套 Dialog——外层已经是 Dialog，再套一个就是两个窗口叠着、外层还握着输入焦点，正是"键盘悬在已关闭浮层上"那类问题的配方。
   同一次改动把缺陷 8 的根因也拆了：原来 `DueChoice` 只有 无/今天/明天/后天 四个值，**更远的日期被映射成"今天"显示**，保存时会把它改写成今天。现在状态就是 `dueDate: LocalDate?`，快捷 chip 只是给它赋值；选中的日期不在三个预设里时，chips 里会多出一个只读的"11月28日"，摘要行也如实显示。
3. **双栏删掉选中项后清空右侧**（缺陷 9）。`TaskDetailContent` 新增 `onDeleted`，两栏模式传 `{ selectedId = null }`，单栏模式回落到 `onBack`（pop 掉详情页）。之前删除后右侧继续观察一个已经不存在的行，最后停在"这条待办不存在"——一次完全正常的操作却给出错误文案。
4. **搜索防抖**（缺陷 10）。`_query` 保持即时（输入框不能卡），另开一条 `debouncedQuery = _query.debounce { if (blank) 0 else 220ms }.distinctUntilChanged()` 供 DAO 使用。清空搜索框不等待——用户按了清除就该立刻看到完整列表。

**产物**

- `core/designsystem/.../components/LwqDatePickerSheet.kt`（新）
- `feature/tasks/.../TaskList.kt`：`rememberLazyListState`、`dragPointerY`、边缘滚动帧循环、两个常量
- `feature/tasks/.../TaskEditorSheet.kt`：`DueChoice` → `dueDate: LocalDate?`、内联月历、chips 与摘要重做
- `feature/tasks/.../TaskDetailScreen.kt` / `TaskListScreen.kt`：`onDeleted`
- `feature/tasks/.../TaskListViewModel.kt`：`debouncedQuery`

**怎么验的**（真机 9f0b9bce）

1. **边缘滚动**：`wm size 1120x1200` 让 4 条任务可滚。长按第一条拖到列表下缘并停住，反复补 MOVE 保持触摸活跃——截图里 `Task Alpha` 升到顶部、`Task Omega` 跟着手指到了底栏下方，松手后顺序没有变化（说明是滚动而非重排）。
2. **日期选择器**：点「选择日期」→ 月历渲染（`2026 年 11 月`、一~日、1–30 格）；点 28 号 → 日历收起、摘要变 `11月28日 · 全天`、chips 里**多出「11月28日」这一项**；保存后切到「计划」tab，列表显示 **`4天后`** —— 日期真的落库了，不再是"显示成今天"。
3. **双栏清选择**：`wm size 3200x2436` 选中 `Task Delta`，右侧显示详情；删除并确认后右侧变回 **「选一条待办 / 右侧会显示它的详情」**，列表从 5 项变 4 项。
4. **防抖**：实现完成，但**没有做行为量化**——adb 的定时精度（每条命令几十毫秒）+ 截图延迟分辨不出 220ms 的差别，而 `dumpsys gfxinfo` 在这台 ROM 上本来就没数据。只能从代码路径保证：`stateIn` 之前多了一道 220ms 的 debounce，输入框读的仍是未防抖的 `query`。
5. 复原：`wm size reset`、无崩溃。

**踩到的一个既有缺陷（不是本轮引入，但必须记下来）**

**键盘弹出时，`LwqDialogSheet` 内部的所有点击都会失效**。实测：编辑器里输入标题后（键盘在屏），点「保存」两次无反应、点「无截止」chip 也无反应；按一次 BACK 收起键盘后，同样的按钮立刻生效。dump 报的 bounds 与点击坐标一致，所以不是坐标问题——是 Compose Dialog 在 IME 弹出后触摸区域与绘制不同步。

对用户的实际影响：输入完标题想直接点保存，点不动。第 29 轮验收新建流程时没撞上，大概因为当时先收了键盘。已写进 ARCHITECTURE 缺陷清单，修法要等有空单独研究（候选：`DialogProperties(decorFitsSystemWindows = false)` + 不用 `imePadding` 而用显式 offset）。

**遗留**

- 搜索防抖没有量化证据（见上）。
- 键盘遮挡期点击失效（见上）。
- 设备上现在有两条本轮造的测试任务（`FarDate`、`Distant`），并且 `Task Delta` 被当作删除验证的对象删掉了。

---

## 2026-11-24 · 第 40 轮｜工具箱容器落地：主栏四项、网格、日历双入口

按 BACKLOG 第 5 节开工。顺序照那一节写的走：先解决底栏宽度，再加契约与容器，最后把日历搬进去。三项都完成，真机验过。

**做了什么**

1. **底栏宽度改成按 tab 收缩**。原公式 `min(TabWidth × n, 可用宽)` 在四个 tab 时是 352dp > 341dp 上限，会退化成第 26 轮被否掉的铺满形态。改成先算每格：
   ```kotlin
   val tabWidth = minOf(TabWidth, available / items.size)
   val capsuleWidth = tabWidth * items.size
   ```
   **三 tab 时这是恒等变换**（88 < 341/3），所以第 26–28 轮那套既有几何（球心、吸附点、玻璃宽度）一格没动——这也是选它而不是"把 TabWidth 降到 80dp"的理由：后者会改动已验证过的三 tab 布局。四个 tab 实测每格 85.3dp、总宽 341dp，胶囊仍不铺满。
2. **`ToolEntry` 契约**（`:core:feature-api`）：`id` / `title` / `description` / `icon` / `order` / `immersiveRoutes` / `registerGraph`。附 `ToolboxRoute` 常量与 `toolRoute(id)` 构造器——**每个工具的 route 都必须带 `toolbox/` 前缀**，因为导航图是平的，一个叫 `settings` 的工具会直接撞上真的设置页。
3. **`:feature:toolbox`**：`ToolboxFeature(tools)` 只依赖 `:core:feature-api`，**不认识任何具体工具**，渲染 2 列网格；`immersiveRoutes = tools.flatMap { … }` 自动向 `:app` 聚合，`app` 侧原有的 `featureRegistry.flatMap` 一行没改。
4. **日历双入口**：`CalendarFeature`（主栏 tab，过渡期保留）与 `CalendarTool`（`toolbox/calendar`）并存，两者渲染同一个 `CalendarScreen`。KDoc 里写死了那条规矩：**一旦日历有状态，必须进 ViewModel 或数据层，不许 `remember` 在 composable 里**——两个入口对应两个 NavBackStackEntry，状态放 screen 里就会分叉。
5. **`:app` 装配**：`toolEntries` + `ToolboxFeature(toolEntries)`，主栏四项 = 待办 0 / 日历 1 / 工具箱 2 / 设置 9。

**产物**

- `core/feature-api/.../ToolEntry.kt`（新）
- `feature/toolbox/`（新模块）：`build.gradle.kts`、`ToolboxFeature.kt`、`ToolboxScreen.kt`
- `feature/calendar/.../CalendarFeature.kt`：新增 `CalendarTool`
- `app/.../BaokuApp.kt`：`toolEntries` 装配、四项目录、`toolbox/*` 路由折叠
- `settings.gradle.kts` / `app/build.gradle.kts`：新模块
- `core/designsystem/.../LwqFloatingNavBar.kt`：宽度公式

**怎么验的**（真机 9f0b9bce）

1. 主栏四项：dump 得 tab 中心 `176 / 432 / 688 / 944`，间距 256px = 85.3dp，与 `min(88, 341/4)` 完全吻合；胶囊两侧仍留 16dp，**没有退化成铺满**。
2. 工具箱页：标题 + 「1 个」+ 2 列网格，卡片带图标/标题/描述；"工具箱"tab 选中，球停在第三格。
3. 点卡片 → `toolbox/calendar`，显示日历占位页，底栏保持显示（工具入口页不是沉浸路由）。
4. BACK 回到网格。
5. 主栏日历 tab 仍然可用（过渡期双入口）。
6. 三档两皮肤：Miuix Compact、Material 3 Compact、Medium（Rail）、Expanded（Rail）四项都不错位。

**踩到的新坑（两条，都会导致静默错误）**

1. **`toolbox/<id>` 路由会让底栏"什么都没选中"**。进到工具页后 `currentId` 变成 `toolbox/calendar`，匹配不到任何 `LwqNavItem.id`，于是 `indexOfFirst` 返回 -1：球跳回第一格、四个 tab 全灰。修法是在 `:app` 把前缀折回去——`if (rawRoute.startsWith("$ToolboxRoute/")) ToolboxRoute else rawRoute`。**规则放在一处**：不要在 nav bar 或每个 feature 里再教一遍前缀。
2. **顶层属性的初始化顺序**。`featureRegistry` 引用 `toolEntries`，而我先写了 `featureRegistry`——Kotlin 的顶层属性按**声明顺序**初始化，那样 `ToolboxFeature` 会收到一个 null（不是编译错误）。把 `toolEntries` 挪到前面并在注释里写明原因。

**遗留**

- **工具的沉浸路由没有实测**：现有工具（日历）没有二级页，所以 `immersiveRoutes` 聚合这条链路只经过类型检查，没有行为证据。等第一个带二级页的工具（M4 日历详情）再验。
- Expanded 下工具箱不分栏（按 YG 的"先按网格铺满"），留了 TODO。
- 技术债第 1 条现在真的兑现了：手写装配变成两处（`featureRegistry` + `toolEntries`），迁 DI 时要一起处理。

---

## 2026-11-24 · 第 39 轮｜嵌套 backdrop 试验：技术上成立，产品上没有对象

YG 说"试试"，指的是第 38 轮留下的那条路——把 `lwqGlassSource` 从整页容器降到列表容器，让 FAB 成为它的兄弟。这一轮把它试完了：**能跑，但没意义**，代码回滚，结论入档。

**做了什么**

1. 给 `LwqFab` 加显式的 `glass: LwqGlassController?` 参数并玻璃化（刻意**不用** CompositionLocal：控制器应当由页面显式持有，隐式下发只会在下次有人从错误的位置取值时再崩一次）。
2. `TaskListScreen` 里在列表与 FAB 的公共 `Box` 上挂第二个 `lwqGlassSource`（列表侧录制、FAB 在它外面），形成**嵌套 backdrop**：外壳给底栏录一份，列表给 FAB 录一份。
3. 装机验证——**没有崩溃**。这是本轮唯一的技术新事实：嵌套 backdrop 不会自引用，因为两个 `GraphicsLayer` 是独立的，外壳那层的合成结果虽然包含内层，但内层的采样者（FAB）不在内层里面。

**为什么最后还是回滚**

FAB 玻璃化之后**在视觉上几乎没有变化**，随即找到了原因，而且原因不在渲染里：

```kotlin
// TaskListScreen
contentPadding = PaddingValues(bottom = inset + 96.dp)   // 列表刻意避开 FAB
```

列表底部预留了 `inset + 96dp`，**行永远不会滚到 FAB 底下**。也就是说 FAB 的 backdrop 永远是同一片均匀卡片——模糊一片均匀色还是那片均匀色。玻璃在这里既看不出效果，又白付一次每帧录制 + 模糊 + 内阴影的成本。

底栏能成立，恰恰是因为内容**真的**从它下面滚过去。**"能不能采到"和"有没有东西可采"是两件事**，第 38 轮只回答了前者。

**产物**

- `core/designsystem/.../components/LwqFab.kt`：KDoc 写成两条并列发现（采样自己会崩；自带 backdrop 也没对象），代码与第 37 轮一致
- `feature/tasks/.../TaskListScreen.kt`：完全回滚
- 设备已验证复原（物理尺寸、前台正常）

**怎么验的**

1. 装机 → `am start` → 前台是 `.MainActivity`、`logcat -b crash` 无 `prepareTreeImpl` / `SIGSEGV`。这单条就否掉了第 38 轮"嵌套必然崩"的担心。
2. 物理尺寸截图：FAB 变成深蓝玻璃（tint `primary` 62% 叠在模糊上），比原来的亮蓝实心暗一档。
3. `wm size 1120x900` 时 FAB 被挤出容器（`bottom = inset + 20dp` 在极矮屏上超界），改 `1120x1500` 让它与 "Task Alpha" 卡片重叠——**即便如此，FAB 内部仍是均匀深蓝，看不到任何卡片边界**。这一帧是回滚决定的直接证据。
4. 复原：`wm size reset`、重装回滚版本、前台正常。

**遗留**

- 玻璃的可扩展表面依然只有底栏。若哪天真要在页面里做玻璃，前提是**让内容真的从那个表面下面经过**（例如把 FAB 改成列表内联的浮动工具条、或允许行滚到 FAB 下方），而不是先解决采样问题。
- 边框成本：嵌套 backdrop 每帧多录一层。真要启用必须先有帧数据，而帧数据在这台 ROM 上取不到（第 38 轮）。

---

## 2026-11-24 · 第 38 轮｜玻璃的边界：三条路都被证伪，代码全部回滚

继续玻璃。这一轮没有新增视觉特性——**三个方向各试了一次，全部证伪并回滚**。产出是三条带证据的否定结论，其中第一条修正了一个会让人反复踩的架构假设。

**试了什么、为什么不行**

1. **把玻璃扩到页面内的表面（FAB、卡片）→ 直接崩 native。**
   `Modifier.lwqGlassSource` 把整个内容 `Row` 录进 `GraphicsLayer`，FAB 就在这个 `Row` 里面。让 FAB 采样同一个 backdrop，等于**让被录制的图层包含它自己的采样者**，HWUI 的 `RenderNode::prepareTreeImpl` 与 `SkiaDisplayList::prepareListAndChildren` 交替递归，一直到栈耗尽：500+ 帧的 native 栈溢出，不是 Kotlin 异常，`logcat -b crash` 里只有 tombstone。
   **结论：玻璃表面必须是被录制容器的兄弟节点、绘制在它之上**——底栏胶囊与球正是这个位置，页面内的浮层永远不是。已回滚，回滚后装机确认前台正常、无新崩溃。

2. **胶囊随按压鼓胀（band 12→20dp）→ 深浅两色都不可测。**
   拖动时把胶囊的折射带加宽 8dp。逐像素对比拖动前后同一区域：深色平均差 0.04/255、最大 1.0；浅色平均差 0.08/255、最大 1.0，超过阈值 6 的像素 **0 个**（12375 个采样点）。
   根因比"对比度低"更具体：**加宽 band 只改变"哪些像素被搬动"，不改变"搬的是什么"**。胶囊右半背后是平整的卡片——搬一片白还是白，搬一片黑还是黑。球能看见，是因为它恰好压在"Task Alpha"那行字上。
   **结论：折射需要 backdrop 里有空间频率，光加宽 band 没用。** 已回滚，代码里留了这条结论的注释，防止以后有人再试一遍。

3. **量帧耗时 → 这台 ROM 不向 adb 暴露逐帧统计。**
   第 36 轮已知 `dumpsys gfxinfo` 是 `Total frames rendered: 0`、`framestats` 空表。这轮补试 `dumpsys SurfaceFlinger --latency`：无论静止、滚动设置页、还是先 `--latency-clear` 再滚，返回都只有**一行 `8333331`**（120Hz 的刷新周期），没有帧时间戳。三条路（`gfxinfo`、`gfxinfo framestats`、`SurfaceFlinger --latency`）全部无数据。
   **结论：要量化只能上 Perfetto + trace_processor，或高速摄像。** 顺便得到一条有用的事实：这块屏是 120Hz（8.33ms），但应用跑在 60Hz 的帧节奏上。

**产物**

- `core/designsystem/.../components/LwqFab.kt`：KDoc 增加「它是玻璃表面，而且不可能是」一段，写明自引用崩溃的现象与原因（代码本身与第 37 轮一致）
- `core/designsystem/.../navigation/LwqFloatingNavBar.kt`：`CapsuleLens` 的 KDoc 记下"press ramp 试过并移除"及实测数据
- 其余改动（CompositionLocal、FAB 玻璃化、按压鼓胀）**全部回滚**，`git diff` 只剩这两处注释

**怎么验的**

- 崩溃：装机 → `am start` → 前台变成 launcher、截图是桌面 → `logcat -b crash` 读到 500+ 帧的 `prepareTreeImpl` 递归。回滚后重新装机：`topResumedActivity` 回到 `.MainActivity`、crash buffer 无新增。
- 鼓胀：`wm size 1120x1100` 压矮让内容穿过底栏，分别抓"静止"与"拖动中"两帧（按住期间截图），逐像素统计胶囊右半（x 620–950、y 860–1010，避开球）。
- 帧数据：三条命令各试两次（静止 / 滚动中），结果一致。

**遗留**

- 玻璃的可见扩展到此为止：底栏胶囊 + 球是**唯一**合法位置。要再扩，必须先改变 source 的粒度（例如把 `LwqGlassSource` 挂到比页面更小的容器上，让浮层成为它的兄弟），那是一条独立的、有风险的重构，需要先做一次小实验确认嵌套 backdrop 不自引用。
- 重力感应高光仍卡在验证（见第 37 轮）。
- 帧耗时仍未量测（本轮确认 adb 侧拿不到，需 Perfetto）。

---

## 2026-11-24 · 第 37 轮｜球按速度拉伸、松手带惯性滑行

继续玻璃。剩下三项里做了两项（速度拉伸、fling 惯性），第三项**重力感应高光本轮不做**——原因在最后一节，不是偷懒。

**做了什么**

1. **拉伸改成按速度**。原来是"每次拖拽增量 / 格宽"再低通，等于拿**位移**冒充**速度**：慢速长拖和快速短甩在单帧里可以给出同样的 px，于是轻轻一晃也会把球拉成椭圆。现在按 `change.uptimeMillis` 算真实 px/s，除以 `FullStretchTabsPerSecond`（6 格/秒）归一化到 0..1 再驱动 `scaleX = 1 + 0.35×s`、`scaleY = 1 - 0.15×s`。6 格/秒这个满量程是按"普通拖拽就该到顶"定标的（一格子约 170ms），不是只奖励暴力甩。
2. **fling 惯性**。松手时把速度换算成"格/秒"，超过 `FlingThresholdTabsPerSecond`（1.5）就先 `animateDecay` 滑行，clamp 回边界再吸附动画。低于阈值直接吸附——用户停在哪里就是哪里，加惯性反而是抢方向盘。
3. **顺手修掉一个潜伏的坑**：`onDragEnd` 里原来用闭包捕获的 `items[target]` 取选中项，而 `pointerInput` 的 key 只有 `items.size`。列表内容变了但长度不变时，会读到手势块创建那一刻的列表。加了 `latestItems`（`rememberUpdatedState`），与 `latestCurrentId` 同一套办法——ARCHITECTURE 里那条"手势闭包读外部状态一律 rememberUpdatedState"原来只覆盖了一半。

**产物**

- `core/designsystem/.../navigation/LwqFloatingNavBar.kt`：`dragVelocity` / `lastEventTime` / `flingDecay` 三个状态；`FullStretchTabsPerSecond`、`FlingThresholdTabsPerSecond` 两个常量；手势块与 `graphicsLayer` 重写

**怎么验的**（真机 9f0b9bce，深色 + 物理尺寸，底栏 tab 中心 y=2250）

1. **速度拉伸**：同一段距离、两种速度各抓一帧对比。
   - 快速（两步到位，`296 → 395 → 488`）：球是明显的横向椭圆，量得 **275px 宽**，对应 `1 + 1.0 × 0.35`，与设计值吻合。
   - 慢速（每步 +10px、间隔 240ms，`296 → 396`）：球仍是**近正圆**，与静止基线（204px）几乎无差。
   同一位置、同一距离，只有速度不同 → 差异只能来自速度。
2. **fling**：`296 → MOVE 500 → UP`。500px 折合 0.77 格，**无惯性应该吸附到日历**（round(0.77)=1）；实测滑到了**设置**（第 3 格）并把页面切了过去——滑行至少 0.73 格。
3. 反证阈值：`296 → 345 → UP`（0.19 格，速度约 3 格/秒）滑行约 0.3 格，0.19+0.3=0.49 仍不到中点，于是回到待办。与"低于阈值直接吸附"的设计一致。
4. 无 FATAL，`wm size` 与 `animator_duration_scale` 已复原。

**踩到的新坑**

1. **`splineBasedDecay` 在这个 compose BOM 的 animation-core 里解析不到**（`Unresolved reference`）。改用 `exponentialDecay(frictionMultiplier = …)`。
2. **低通滤波器的初值是个陷阱**。原来写 `velocity = velocity*0.6 + instant*0.4`，第一次事件 `velocity` 是 0，于是**单事件甩动只报出真实速度的 40%**：44px/一帧本来是约 690px/s，算出来 275px/s，直接掉到 fling 阈值以下，球弹回原格。改成首事件直接取瞬时值。**"一甩就松手"恰恰是最少事件的手势，最需要准确的正是第一次。**
3. **fling 的速度单位是"格/秒"，不是 px/秒**。`frictionMultiplier` 必须按这个量纲定，4f 在这里约等于"滑 0.3–1 格"；照搬列表滚动的手感（同一个摩擦系数配像素速度）会让球滑好几秒。

**遗留**

- **重力感应边缘高光本轮没做，因为无法验证**：`miuix-blur:0.9.4` 只提供 `rememberTiltLight()`，它内部用 `rememberDeviceTilt()` 订阅真实重力传感器，**没有任何可以注入 `DeviceTilt` 的公开入口**（`LightSource` 构造是私有的，只有 `copy` 可用）。要验证倾斜时光斑是否移动，必须物理晃动设备——自动化做不到，我也不打算"接了就算做完"。这条留给你手动倾斜确认，或者等有录像条件时再做。
- 玻璃还没扩到 `Attached` 底栏 / `LwqDialogSheet` / 卡片。
- 帧耗时仍未量测（`gfxinfo` 在此设备不通，见第 36 轮）。

---

## 2026-11-24 · 第 36 轮｜玻璃补上 InnerShadow 与 Vibrancy，色散实测后关掉

YG 说"继续玻璃"。第 35 轮把折射的几何修对了，但上游那套 `liquid/` 还差两件没搬：内阴影（厚度）与饱和度（vibrancy）。本轮补齐，顺带把拖了两轮的"色散值不值得 7 次采样"用实测答掉。

**做了什么**

1. **移植 `InnerShadow`** → `glass/LwqInnerShadow.kt`（新，~180 行）：`LwqInnerShadow` 纯数据类 + `Modifier.lwqInnerShadow(shape) { shadow }`。实现照上游——录一个 offscreen `GraphicsLayer`、按 shape 填 `color`、再用 `BlendMode.Clear` 把偏移过的同一 shape 挖掉，剩下的月牙模糊后 clip 回 shape。**给玻璃提供"厚度"**：模糊说透了什么，折射说边缘怎么弯，内阴影才说这层玻璃有多厚。
2. **offset 方向定成负 y**（暗带落底缘）。第一版照上游默认写的 `(0, +5dp)`（暗带在顶缘），实测毫无作用：顶缘内侧只从 `#64` 掉到 `#58`，5% 的台阶，肉眼为零。原因是**胶囊的 sheen 本来就在顶部提亮**，两个都在顶部等于互相抵消。改成 `-6dp` 后暗带落到下缘，与 sheen 一上一下，立体感立刻出来。
3. **接上 Vibrance**（`colorControls(brightness=0, contrast=1, saturation=1.5)`），放在 `blur → lens` 之间，作为 `lwqGlassSurface` 的新参数 `saturation`（`1f` 关闭该 pass）。理由不是"更好看"：模糊本身就是低通，会把每个颜色拉向邻域均值，透过玻璃看到的东西自然发灰——把饱和度提回去才像"透过染色玻璃"而不是"透过雾"。
4. **色散（7 采样）实测后关闭**。同手势、同位置、0.5 vs 0 两组图逐像素比：**平均差 0.07/255，最大 8.7，9900 个采样点里只有 3 个超过阈值 6**。7 次纹理采样换来看不见的差异，关掉后球改走单采样 shader。原因是结构性的而不是调参不到位：色散强度正比于 `x*y`，峰值在四角，而四角恰好是折射位移最大的地方——split 落在已经糊掉的像素上；白底上 7 个 tap 读回来是同一个白。
5. **量测帧耗时（失败，如实记录）**：`dumpsys gfxinfo` 在这台 HyperOS + Compose 上拿不到数据——`Total frames rendered: 0`、`framestats` 表头之后没有任何一行。试了滚动设置页与拖动球两种负载都一样。**没有数字就是没有数字**，不编。

**产物**

- `core/designsystem/.../glass/LwqInnerShadow.kt`（新）
- `core/designsystem/.../glass/LwqGlass.kt`：新参数 `saturation = 1.5f` + `colorControls` 接入 + KDoc
- `core/designsystem/.../navigation/LwqFloatingNavBar.kt`：`capsuleInnerShadow()` / `ballInnerShadow()`，胶囊与球的链路各挂一个；`ballLens` 的色散归零并写进实测数据

**怎么验的**（真机 9f0b9bce）

1. 深浅两色各截图，并**取像素**而不是靠眼睛：深色胶囊内一条竖线从顶到底，`#1C1C1C`（页面）→ `#B6B6B6`（1dp rim）→ `#6C`→`#65`→`#5C`（内阴影起点）→ 底部继续压暗；球竖线 `#C1 → #95 → #82 → #71 → #6A → #5B → #52`，44% 的跨度，读得出球是个立体。
2. 色散 A/B：固定手势（DOWN 296,925 → MOVE 315/335/355/370 → 等 300ms → MOVE 372 → 截图 → UP），两次间隔只改 `chromaticAberration`，逐像素统计差异。
3. 最终浅色拖动帧确认折射仍在（球顶被拽出一排内容条带）且更透（tint 0.30）。
4. 验完复原：`wm size reset`、深色、`animator_duration_scale=1`、无 FATAL、无 shader 报错。

**踩到的新坑（两个都发生在工具链上，值得单独立规矩）**

1. **绝不能用 `Set-Content -Encoding UTF8` 改源文件**。PowerShell 5.1 这次不是加 BOM 那么简单：它把整个已存在的 UTF-8 文件按 ANSI 解码再写回，em dash `—` 变成 `鈥?`（8 处）、乘号 `×` 变成 `脳`，还吃掉了一个换行把两行并成一行。改用 `[System.IO.File]::ReadAllText($p, [Text.Encoding]::UTF8)` + `WriteAllText(..., UTF8Encoding($false))`。
2. **`[System.IO.File]` 用的是进程当前目录，不是 PowerShell 的 `cd`**。`cd D:\codex\lwq-vault` 之后用相对路径调 `[System.IO.File]::ReadAllBytes`，它去找的是 `D:\codex\...` 并报 `Could not find a part of the path`。凡是 .NET API 一律传绝对路径。
3. **`input motionevent` 之后等 800ms 就抓不到"拖动中"了**：手势被判结束、`lensProgress` 已经动画回 0，截出来是干净的静止帧（两张 A/B 一模一样，像素差 0.00，一度以为色散无效）。正确做法是 300ms 内截图，并在截图前补一个 MOVE 保持事件流活跃。
4. **内阴影的 offset 必须与 sheen 反向**，否则互相抵消——这条不只是审美，是上面那个 5% 台阶量出来的。

**遗留**（BACKLOG 第 4 节同步）

- 帧耗时改用 Perfetto 量（`gfxinfo` 这条路在这台设备上不通）。
- 色散的能力保留在 `LwqLensSpec` 与 shader 里，但默认关闭；将来有彩色背景时可重新评估。
- 速度拉伸、拖动 fling 惯性、重力感应边缘高光仍未做。
- 玻璃还没扩到 `Attached` 底栏 / `LwqDialogSheet` / 卡片。

---

## 2026-11-24 · 第 35 轮｜按上游源码重做折射：修掉三处实质错误、胶囊挂上 lens

YG 指定「参考 wxxsfxyzm/InstallerX-Revived 的液态玻璃实现来做」，所以本轮先把上游源码取回来逐条对照，而不是继续调自己的参数。

**做了什么**

1. **取源码**：`api.github.com` 在本机直连可用（715ms），据此定位默认分支 `main` 与真实路径 `app/src/main/java/com/rosan/installer/ui/library/liquid/`，拉下 `Lens.kt` / `InnerShadow.kt` / `CombinedBackdrop.kt` / `Vibrancy.kt`，外加 `page/miuix/widgets/InstallerMiuixGlassNavigationBar.kt`（底栏接线）。落在仓库外 `D:\codex\refs\installerx\`，不进版本库。
2. **对照出三处实质错误**（第 34 轮的实现虽然"能看见弧线"，但几何是错的）：
   - **`size` 没除 `downscaleFactor`**。库文档写明「模糊之后图层按 `1/downscaleFactor` 录制，shader 拿到的是降采样坐标」。我们长度都除了、唯独 `size` 没除 → SDF 的半宽高翻倍，折射带整条落在可见边缘之外，只剩角落里一点点，**这就是当初必须把参数放大到 30/60 才勉强可见的真正原因**。
   - **缺 `padding` 偏移**。`padding` 会把录制图层向外扩，shader 的 coord 空间因此比 `size` 每边多出 `padding`。上游用 `uniform float2 offset` 把它补回来（`centered = (coord + offset) - size/2`），我们直接 `coord - size/2` → 形状中心偏移 padding 像素。
   - **位移方向反了**。上游把 `refractionAmount` 以**负值**传进 shader，采样点向内移，边缘显示的是更靠内的内容，于是边缘**放大**、内容被拽向球缘；我们传正值，采样点向外，是压缩/拖影。两者都"有弧线"，但只有前者像透镜。
3. **四角半径改从 shape 读**（上游 `roundedRectCornerRadii()`）：`LwqLensSpec.cornerRadius` 删除。形状本就由 `lwqGlassSurface(shape = …)` 给出，手传一份等于允许两边漂移。改完后同一个 spec 同时适配球（四角 = 半尺寸）和胶囊（四角 = 半高），并按 `layoutDirection` 处理左右。
4. **梯度改解析式**，替换原来的中心差分（降采样后半像素采样在圆角处方向不一致）。同时给两处 `normalize` 加 0 除保护——上游直接除长度，中心点与退化梯度会得到 NaN，在屏幕上表现为闪烁黑楔。
5. **胶囊挂 lens**（常驻，无按压态）：band `12dp` / amount `10dp` / `depthEffect = false` / 无色散。参考实现底座是 24dp，但我们的胶囊只有 58dp 高——24dp 上下各一条带，中间只剩 10dp 平地，正是要避免的"波浪"。`depthEffect` 关掉是因为径向分量会让 4.5:1 的宽表面中部鼓起来。
6. **让位链扩到模糊**。球原来是 `tint 0.90→0.50`、`sheen ×0.4`，本轮发现还漏了一环：球自身 `12dp` 的模糊已经把背景糊成一片灰，位移一片灰仍然是灰。改成 `blurRadius = 12dp × (1 - 0.75×进度)`，同时 `tint` 浅色降到 `0.30`、深色 `0.12`。**挤压时更清、更透**，物理上也对。
7. **球参数按上游比例重定**：band `16→12dp`、amount `22→14dp`（上游是 56dp 球用 10/14）。

**产物**

- `core/designsystem/.../glass/LwqLens.kt`：重写。`LwqLensSpec` 去掉 cornerRadius、加四个 uniform（size/offset/cornerRadii/refractionAmount 取负）、`cornerRadiiPx()`、解析梯度 + 0 除保护、两段 AGSL 按上游权重表
- `core/designsystem/.../navigation/LwqFloatingNavBar.kt`：`CapsuleLens` 常量 + 胶囊传 lens；球 `blurRadius` 随进度让位；`ballLens()` 参数重定；`ballTint()` 让位加深
- `core/designsystem/.../glass/LwqGlass.kt`：`lens` 参数的 KDoc 从"宽胶囊上会糊"改成"带高相对短边要小"

**怎么验的**（真机 9f0b9bce，浅色 + `wm size 1120x1100` 让列表穿到底栏下）

1. 编译一次通过；装机后无 FATAL、无 shader 编译错误（logcat 只有一条正常的 `AdrenoVK` 驱动日志）。
2. **先用夸张参数判定路径**：band 30 / amount 40（球半径 34dp）→ 球内被采成旁边的空白背景、整颗发白。这证明 shader 确实在跑、坐标系与方向都通，同时反证"参数越大越明显"是错的。
3. **真实参数 A/B**（按住不动 vs 拖动到下一格，两张都在按住期间截图）：
   - A 组：球是干净白圆，球内只有图标与"待办"标签，边缘平滑；
   - B 组：球顶出现**一排被压缩的背景内容**（`Task Alpha` 的标题被拽到球缘、字形拉成竖条），球心区域不受影响。
   放大 3 倍裁剪后两者的差别一眼可辨。
4. 胶囊：深色裁剪放大后，右端圆角处能看到内容被弯折后的柔化过渡；但低对比背景下肉眼几乎不可见（与第 27/34 轮同一个物理事实）。
5. 验完复原：`wm size reset`、主题回深色、`animator_duration_scale` 仍是 1、应用重启无崩溃。

**踩到的新坑**

1. **`size` 与 shader 坐标空间差一个 padding**。这是一条必须写进文档的库语义：`BackdropEffectScope.size` 是**不含 padding** 的逻辑尺寸，而 shader 的 `coord` 空间是**含 padding** 的图层。两者不能直接相减。
2. **上游 `radiusAt(coord, …)` 用未平移的 `coord` 判象限**。四角半径相同时（球、pill）无差别，四角不同时要偏——我们改用 `centered`。
3. **参数存在"甜点区"，过了反而更差**：位移一旦超过半径，采样点整个越出表面，采到的是玻璃旁边的空白，球内被刷白，看起来比不开还平。
4. **玻璃自己的模糊会让折射失效**。位移搬的是像素，背景先被糊平，搬过来还是平的灰。所以让位的不只是 tint 与 sheen，还有 blur 半径。
5. **`wm size` 压矮会让 `LwqSelectRow` 的下拉弹层被挤出可视区**：表现是"点主题模式没反应"，其实是弹层卡片定位在行下方、超出 1000px 的屏幕。恢复物理尺寸后一次点亮。另外 `wm size` 变化会把应用踢回桌面，需要重新 `am start`。

**遗留**（BACKLOG 第 4 节同步更新）

- 色散 7 采样是否值得：深色低对比背景下基本不可见，只有浅色 + 有内容时才有彩虹；这轮没有下结论。
- 速度拉伸（按速度横纵缩放）、重力感应边缘高光（`sensor/DeviceTilt` + `highlight/GlassStroke*`）仍未接。
- **InnerShadow（内阴影）与 Vibrancy（饱和度）没移植**：上游这两个用来给玻璃做"厚度"和"透过去更鲜"，本轮只搬了 Lens。记进 BACKLOG。
- 胶囊 lens 的实际观感要在真实内容场景（列表/卡片压住底栏）下再复核一次，当前只有低对比背景的证据。

---

## 2026-11-24 · 第 34 轮｜液态玻璃实现：自研 AGSL 折射跑通

YG 说"先实现液态玻璃"，按 BACKLOG 第 4 节的方案动手。

**做了什么**

1. **`glass/LwqLens.kt`（新）**：`LwqLensSpec`（公开的纯数据参数）+ `BackdropEffectScope.lwqLens()`（internal）+ 两段 AGSL。算法照参考实现：圆角矩形 SDF → 只有边缘带参与折射 → 带内沿 SDF 梯度位移、剖面取 `1 - sqrt(1 - t²)` → `depthEffect` 混径向分量 → 色散版 7 采样、强度正比于 `x*y`（彩虹只聚在四角）。
2. **`lwqGlassSurface` 加可空 `lens` 参数**：null 时修饰符链与之前完全一致。库类型仍然不外泄（`miuix-blur` 还是 `implementation`），外部只碰 `LwqLensSpec`。
3. **球的折射进度绑拖动**：`Animatable` 0→1，用 `detectHorizontalDragGestures` 的 `onDragStart`/`onDragEnd` 驱动。静止时进度为 0 → spec 为 null → shader 不跑。用拖动而不是按压，是因为 `onDragStart` 在越过触摸阈值后才触发，弯折淡出正好与球回弹同刻发生。
4. **让 tint 和 sheen 随进度让位**（关键修正，见下）。参数定在带 16dp / 位移 22dp / 色散 0.5×进度。

**产物**

- `core/designsystem/.../glass/LwqLens.kt`（新，~230 行）
- `core/designsystem/.../glass/LwqGlass.kt`：`lwqGlassSurface` 加 `lens`，effects 里改为 `blur → lens → noiseDither`
- `core/designsystem/.../navigation/LwqFloatingNavBar.kt`：`lensProgress`、`ballLens()`、`ballTint(tokens, progress)`、`ballSheen(tokens, progress)`

**怎么验的**

1. `:core:designsystem:compileDebugKotlin` **一次通过**——第 31 轮用 javap 拿到的签名（`runtimeShaderEffect` 的四参、`RuntimeShader.setFloatUniform` 的重载）都是对的，没有靠猜。
2. 装机后拖球：无 FATAL、无 shader 编译错误（`logcat` 只多了一条 `AdrenoVK` 的正常编译日志）。
3. **先做可行性判定再调参**：把带/位移临时放大到 30dp/60dp、关掉色散，压矮屏幕让列表行落到球下方，`motionevent` 按住截图——静止是干净圆、拖动时球左边缘的文字被**吸进球内**。确认 shader 真的在跑、方向也对，才调回真实参数。
4. 真实参数下深色页效果偏弱（背景是 #000 和 #1C1C1C，几乎没对比度）。转浅色继续验，发现球的白 tint 把折射完全盖死。
5. 最终 A/B（浅色 + `wm size 1120x1000` 让 `Task Alpha/Delta` 落在球下）：A 组静止是干净白圆；B 组拖动时球左缘出现被拉出的蓝色弧线、球内部进了内容。
6. 验完 `wm size reset`、主题回深色、`animator_duration_scale` 仍是 1、无崩溃。

**踩到的新坑**

1. **tint 和 sheen 画在折射结果之上**，它们不随进度减弱就等于白做。浅色下球是 `White 0.90`，实测把折射盖得一点不剩；改成拖动时 `0.90 → 0.50`、sheen `×0.4` 之后才看得见。反过来讲这也是对的物理直觉：被挤压的液体本来就该更通透。
2. **折射只有在球背后有内容时才可见**。位移搬的是像素，搬一片纯黑还是纯黑。满屏 2436px 下三个任务只占上半屏，球下面是空白 → 什么都看不见，必须先 `wm size` 压矮屏幕让内容穿到底栏下方。这跟第 27 轮"玻璃在纯黑页面上不可见"是同一个物理事实。
3. **我拿了一张不该当基线的基线图**。中途发现底栏比"第 29 轮末"亮很多，一度以为是自己改坏了；取像素才发现：现在胶囊顶部 `#4D4D4D`，而那张 `m2-final.png` 是 `#1C1C1C`——后者正是第 27 轮记录的**玻璃关闭态**数值。也就是说那张图拍在 backdrop 还没录到内容的首帧，本来就不代表正常状态。**用来对比的基线图，本身也得是稳定态**。
4. `wm size` 改完必须等重组（2s 以上）再截图，否则会拍到布局过渡中的中间帧。

**遗留**（都已写进 BACKLOG 第 4 节）

胶囊本身还没挂 lens；色散在低对比背景下不可见，是否值得 7 次采样待定；速度拉伸只做了位移拉伸、没有按速度的横纵缩放；重力感应高光未接；拖动仍无 fling 惯性。

---

## 2026-11-24 · 第 33 轮｜工具箱三项决策落定，顺带查出底栏会顶破

YG 对上一轮的三问给了答复。仍然只改文档，没有代码。

**决策（写进 BACKLOG 第 5 节）**

| 问题 | 结论 |
|---|---|
| 工具箱放哪 | 主栏**第三格**：待办 `0` · 日历 `1` · 工具箱 `2` · 设置 `9` |
| 日历从主栏撤不撤 | **先过渡**，两边都在；撤不撤以后再定 |
| Expanded 下分不分栏 | **待定**，实现时先按"网格铺满、点进去整页"，留 TODO |

**写清单时算出来的两个坑（实现前必须先解决）**

1. **底栏宽度会顶破。** 第 26 轮定的胶囊公式是 `TabWidth(88dp) × tab 数`，上限 `maxWidth - 2×16dp`；手机可用宽 373dp → 上限 341dp。3 个 tab 是 264dp 没问题，**加到 4 个就是 352dp，直接超上限，退化成铺满整屏**——正是第 26 轮 YG 明确否掉的样子。要么把 `TabWidth` 降到 80dp（4×80=320，仍在 341 内），要么改成 `TabWidth = min(88.dp, 可用宽 / tab 数)` 自适应。后者更干净，但会改动 3-tab 时的既定宽度，得重跑第 26–28 轮那套验证（球的位置、吸附中心、玻璃宽度）。Medium/Expanded 用竖排 Rail，不受影响。
2. **日历在过渡期有两个身份。** `CalendarFeature`（route `calendar`）和 `CalendarTool`（route `toolbox/calendar`）是两条合法 route，Navigation 不允许同一 route 注册两次，所以不能合并；代价是**两个独立的 NavBackStackEntry**，状态会分叉。占位页无所谓，但日历一旦有"当前月份/选中日期"，从主栏进和从工具箱进就会各存一份。因此现在就把规矩定死：**日历状态一律放 ViewModel 或数据层、按当前月份查库，不许 remember 在 composable 里**，以后撤主栏 tab 时也不用迁移。

**产物**

- `BACKLOG.md` 第 5 节：「待 YG 定的三件事」换成「已定的三件事」，装配示例改成四项，新增「主栏变四项的连锁反应」一节（含宽度算术表），「怎么算做完」补到最后一条是"撤主栏日历 tab 不做，等 YG 再定"
- `PROGRESS.md` / `README.md` 同步

**怎么验的**

无代码改动，未构建、未装机。宽度结论是按现有常量（`TabWidth = 88dp`、`maxWidth - 2×16dp`、373dp 屏宽）直接算的，不是估的；`LwqFloatingNavBar` 里那段上限逻辑第 26 轮实现并真机验过。

**遗留**

实现随时可以开工，等你发话。开工顺序建议：先调底栏宽度并验第 26–28 轮那几项，再加 `ToolEntry` 契约与工具箱网格，最后把日历搬进去。

---

## 2026-11-24 · 第 32 轮｜把「工具箱」设计写进清单（未开工）

YG 指出日历计划表只是众多功能之一，未来还会有彼此不相关的小功能，所以要单独做成一个"工具箱"容器。同样要求**先不做**，所以本轮只写设计。

**做了什么**

把 `BACKLOG.md` 第 5 节写成可直接开工的方案。核心是承认现有模型撑不住：

> 现在"一个功能 = 一个 Gradle 模块 = 一个主底栏 tab"。底栏放不下五个以上图标，而工具只会越来越多。

于是加**第二层容器**：主栏只有「待办 · 工具箱 · 设置」，工具住在工具箱里，用一个新的 `ToolEntry` 契约（`id` / `title` / `description` / `icon` / `order` / `immersiveRoutes` / `registerGraph`）。

写清楚的几个关键决定：

- **契约放 `:core:feature-api`**，与 `FeatureEntry` 同处——两者都是"给 `:app` 装配用"的契约。
- **`:feature:toolbox` 不认识任何具体工具**，只接收 `List<ToolEntry>`，由 `:app` 装配。这样 `feature:calendar` 仍然只依赖 `core:*`，不需要反向依赖 toolbox——现有的"feature 之间不许互相依赖"规则一个字都不用改。这是整个设计能成立的前提。
- **路由必须带 `toolbox/` 前缀**（`toolbox`、`toolbox/<toolId>`、工具自己的二级页 `toolbox/<toolId>/...`）：现在所有 route 都是扁平字符串，一个叫 `settings` 的工具会直接撞车。
- **`immersiveRoutes` 由 `ToolboxFeature` 聚合后上报**，`:app` 现有的聚合机制不改。
- **日历保留独立模块**（`:feature:calendar` 只是改成实现 `ToolEntry`），因为它 M4 要碰 `CalendarContract`、月/日视图、运行时权限，体量远超"小工具"。
- **`LwqCard` 2 列网格**而不是列表：列表读起来像设置页。工具进去后自己画标题栏，工具箱不提供统一 AppBar，否则日历那种顶部要放月份切换器的工具必然打架。
- **准入标准**写进条目（自包含、共享能力只能走 `core:*`、超 1500 行或需自有依赖才拆模块），防它退化成垃圾桶。

**产物**

- `BACKLOG.md` 新增第 5 节「工具箱（Toolbox）—— 多功能容器」，原「功能路线」「技术债」顺延为 6、7
- M4 那条从"日历视图"改成"日历工具，工具箱里的第一个正式工具"
- 技术债第一条补了一句：工具箱落地后手写装配会变成两处（feature + tool），DI 迁移别只改一半

**怎么验的**

本轮无代码改动，未构建、未装机。设计里的每一条都对照了现有代码核对过：`FeatureEntry` 的 `immersiveRoutes` 形状、`:app` 里的 `featureRegistry.flatMap`、`CalendarFeature` 现在就是 `order = 1` 的主栏 tab、`FeaturePlacement` 的 Primary/Secondary 语义。

**遗留：三件要 YG 定的事（写在条目末尾）**

- 工具箱占主栏第三格，还是收进设置当二级入口？
- 日历搬走后主栏只留三项，还是过渡期四项并存？
- Expanded 双栏下工具箱要不要也分栏？

---

## 2026-11-24 · 第 31 轮｜把液态玻璃的实现写进清单（未开工）+ 更正一条错误结论

YG 明确"先不做"，只要求进清单。所以本轮**没有写任何功能代码**，产出是一份能直接开工的方案 + 一处必须纠正的判断。

**做了什么**

1. 读 `InstallerX-Revived-液态玻璃实现分析.md`（4 文件 440 行的自研实现，Apache 2.0，改编自 Kyant0/AndroidLiquidGlass），把算法、参数、坑提炼进 `BACKLOG.md` 第 4 节。
2. **取证并更正了一条错误结论**。`ARCHITECTURE.md` 缺陷清单此前写"球内折射/放大做不到，`miuix-blur` 不提供"。用 `javap` 拆 `miuix-blur:0.9.4` 的 aar 后确认：`BackdropEffectScopeKt` 里有

   ```kotlin
   fun BackdropEffectScope.runtimeShaderEffect(key, shaderString, uniformShaderName, configure)
   ```

   backdrop 会被绑成 `uniform shader content`，**自研 AGSL 可以直接注入**。同包还有 `colorControls()` / `blur()` / `progressiveBlur()` / `noiseDither()` / `effect(RenderEffect)`，以及 `RuntimeShaderCache.obtainRuntimeShader()`。

   结论：这是"未实现"，不是"做不到"。当初的判断把"库没有现成透镜效果"错当成了"库不允许自定义效果"——这个区别很关键，否则这条需求会被永久错误地判死。

**产物**

- `BACKLOG.md` 第 4 节重写：能力更正、参考实现清单、7 条算法要点、落地接线点（`LwqLens.kt` + `lwqGlassSurface` 的可选 effects + 球的 `pressProgress`）、5 条已知坑、验收标准、成本估计
- `ARCHITECTURE.md` 缺陷 2 改成"未实现"，并指向 BACKLOG

**怎么验的**

- `javap -classpath classes.jar top.yukonga.miuix.kmp.blur.BackdropEffectScopeKt` 的原始输出里有 `runtimeShaderEffect(BackdropEffectScope, String, String, String, Function1<RuntimeShader, Unit>)` —— 这是"能做"的唯一证据，不是从文档抄的结论。
- 本轮无功能改动，未构建、未装机。

**遗留**

- 实现本身按 YG 的意思押后，条目在 BACKLOG 第 4 节，验收标准已写死在那一节。
- `PROGRESS.md` 第 29 轮遗留段里"球内折射/放大做不到（0.9.4 不提供）"是按当时的认知写的，作为日志保留不改；以本轮与 ARCHITECTURE 的结论为准。

---

## 2026-11-24 · 第 30 轮｜网络镜像收尾、平板搁置、待办导入导出

YG 给了三条：往清单里加「网络拉取走国内可用源」「平板验证暂停」「待办加导入导出」。第一条先勘察了每一层下载通道，第三条做完了。

**做了什么**

1. **网络（补齐上一轮没覆盖的通道）**。逐个通道实测而不是笼统"加镜像"：
   - `services.gradle.org` 通但 2.6s，腾讯 `mirrors.cloud.tencent.com/gradle` 53ms → `gradle-wrapper.properties` 改指镜像，`retries` 从 0 调到 2。**改完真的跑了一次 `gradlew --version`**，从零下载发行包成功（此前 `wrapper/dists` 目录根本不存在——这个工程一直直接调本地 gradle，wrapper 从没被验证过）。
   - `spike/probe/settings.gradle.kts` 是独立构建，上一轮漏了，同样加阿里云镜像优先。
   - **SDK 源不用改**：`dl.google.com/android/repository/repository2-3.xml` 实测 97–412ms 可达，挂掉的只是 `/dl/android/maven2/` 那条路径。这条区分很重要——否则会顺手把一个好通道也切断。
2. **平板验证搁置**，原因与恢复条件写进 BACKLOG，不再每轮当"待验项"挂着。
3. **新建 `BACKLOG.md`**：此前"待办"散在 PROGRESS 的遗留段、ARCHITECTURE 的缺陷清单和 README 的状态表里，没有一处能一眼看全。
4. **待办导入导出**（设置页 → 数据）：
   - `core:data/TaskTransfer.kt`：编码/解析，基于平台自带的 `org.json`，不引 kotlinx.serialization（一个文件格式不值得为一个模块引入编译器插件）。
   - `TaskRepository.exportJson()` / `importJson()`：导出全部非墓碑行；导入忽略文件里的 id（由数据库重分配）、按 (标题, 截止时间) 去重、同文件内的重复也去掉。
   - `feature:settings/DataTransferSection.kt`：两个 SAF 入口（`CreateDocument` / `OpenDocument`），不需要任何存储权限，落点由用户自己选。
   - 顺带给 `LwqSettingsGroup` 补了 `modifier` 参数（此前不能从外面调间距）。

**产物**

- `BACKLOG.md`（新）
- `core/data/.../TaskTransfer.kt`（新）、`TaskRepository.kt`（加 2 个方法）
- `core/database/.../TaskDao.kt`（加 `allActive()` 与 `insertAll()`）
- `feature/settings/.../DataTransferSection.kt`（新）、`SettingsFeature.kt`、`build.gradle.kts`
- `gradle/wrapper/gradle-wrapper.properties`、`spike/probe/settings.gradle.kts`

**怎么验的**（真机 9f0b9bce）

1. wrapper 自举：`gradlew --version` 从腾讯镜像下载发行包到 100%，输出 Gradle 9.6.1 版本信息。
2. 导出：设置 → 数据 → 导出待办 → SAF 里默认文件名已是 `lwq-tasks-20261124.json` → 保存。`/sdcard/Download/` 里落地 1446 字节，格式正确，5 条任务，无 id 字段，`dueAt` 按 epoch 毫秒存。
3. 导入（全新文件重复导入）：再选同一个文件 → **「导入 0 条，跳过 5 条已存在的」**。
4. 导入（真恢复）：删掉 Task Delta（4 项 → 3 项）→ 导入 → **「导入 1 条，跳过 4 条已存在的」**，列表回到 4 项且 Task Delta 回来。
5. 错误路径：`broken.json`（非法 JSON）→「导入失败：文件不是合法的 JSON」；`foreign.json`（合法 JSON 但不是本应用格式）→「导入失败：这不是本应用的待办导出文件」。两次都无崩溃。
6. `logcat` 无 FATAL；验完删掉设备上的测试文件，`wm size` 仍是物理尺寸、`animator_duration_scale=1`。

**踩到的新坑**

1. **小米的 SAF 不是 AOSP DocumentsUI**，是「安全访问」选择器：默认停在「最近」标签，把整个 `/sdcard` 的图片按时间倒序列出来，**子目录里的文件被淹在后面**；而且它是"多选 + 确定"两步（点文件只是选中，还要点右下角确定）。要选到 `Download` 里的文件必须切「浏览」→「下载」。
2. **文件名默认值生效≠用户看得见它**。第一次打开时「保存」按钮旁边确实预填了 `lwq-tasks-20261124.json`，但「最近」列表里同一屏有几十个我的测试截图，找目标文件花的时间比功能本身还长——这也说明**验证用的临时截图要及时清**。
3. **又是目测坐标的坑**：设备上那批历史 png（`f1/g2/h1` 等）让我一度以为选择器没刷新。结论同第 29 轮：一切点击坐标以 `uiautomator dump` 的 `bounds` 为准。

**遗留**

- 导入导出见 BACKLOG 第 3 节的剩余四项（M5 合并策略、`sortOrder` 不入格式、无自动备份、去重键的局限）。
- 网络：依赖缓存仍是热的，"冷缓存从零构建一次"没做（要清 `GRADLE_USER_HOME`，成本较高），留在 BACKLOG。
- 平板验证按 YG 意见搁置。

---

## 2026-11-24 · 第 29 轮｜M2 待办核心落地（Room → 列表 → 详情 → 拖拽 → 搜索 → 软删）

**做了什么**

从零把 `:core:database` / `:core:data` / `:feature:tasks` 三个空壳填成可用的待办功能。这条链路第一次让工程有真实数据。

- **Room + KSP 工具链**：引入 `androidx.room` 2.8.5 + KSP 2.3.14。KSP 从 2.3.0 起放弃了 `<kotlin>-<ksp>` 的版本格式，现在与 Kotlin 版本独立，实测能在 Kotlin 2.4.21 下跑。schema 导出到 `core/database/schemas/` 并入库（`exportSchema = true`）。
- **数据层**：`TaskEntity`（14 个字段，按交接要求全带）+ `TaskDao`（5 个列表查询 / 搜索 / 软删 / 排序）+ `LwqDatabase`（无 destructive fallback）。`:core:data` 里做 Entity→领域模型映射、`TaskRepository` 接口 + Room 实现、`dueBucket`/`dueLabel` 两个时间语义函数。
- **排序策略**：`sortOrder` 以 1024 为间隔，拖拽只改被拖那一行（取两邻居中点）；间隙耗尽才整体重排。避免每次拖动重写整表。
- **UI**：列表（今天/计划/全部/重要/已完成 五个 tab + 搜索 + FAB）、编辑浮层（标题/备注/重要度/截止/时间）、详情页（元信息/完成/编辑/删除确认）、长按拖拽重排、Expanded 双栏。
- **顺带还的两笔债**：`FeatureEntry` 新增 `immersiveRoutes`，`:app` 不再硬编码二级页名单；`LwqButton` 第一次真正被用上（编辑浮层的保存按钮）。

**产物**

- `core/database/`：`TaskEntity.kt` `TaskDao.kt` `LwqDatabase.kt` `schemas/…/1.json`
- `core/data/`：`model/Task.kt` `TaskMapping.kt` `TaskRepository.kt`
- `core/designsystem/components/`：新增 `LwqIcon.kt`（LwqIcon + LwqIconButton）`LwqCheck.kt` `LwqTextField.kt`（含 LwqSearchField）`LwqChips.kt` `LwqDialogSheet.kt` `LwqFab.kt` `LwqEmptyState.kt`；重写 `LwqText.kt`；`LwqTokens` 加 `danger` 色
- `feature/tasks/`：`TasksFeature.kt`（两个路由）`TaskListViewModel.kt` `TaskListScreen.kt` `TaskList.kt` `TaskEditorSheet.kt` `TaskDetailScreen.kt`
- `core/feature-api/FeatureEntry.kt`：新增 `immersiveRoutes`
- 构建：`settings.gradle.kts` 加阿里云镜像、`gradle.properties` 加 HTTP 超时

**怎么验的**（真机 9f0b9bce / Android 17 / MiuiX 深色为主）

1. 新建：FAB → 键盘自动弹出且光标在标题 → 打字 → 保存。无截止任务在「今天」tab 会立即消失，所以新建时按当前 tab 预选截止（今天 tab → 今天）。
2. 完成：点圆圈 → 行变蓝底白勾 + 删除线 + 变灰 → 移入「已完成」，计数从 1 项归零。
3. 详情：点行进入 → 底栏隐藏（immersive 生效）→ 状态「已完成」→ 可标记回未完成。
4. 拖拽：`motionevent DOWN` 长按 800ms 后分步 `MOVE` 下移一行并**按住期间截图**——拖动中已显示交换后的顺序；`UP` 后顺序持久化（Beta 在上、Alpha 在下）。
5. 搜索：输 `Beta` → 只剩 Task Beta，计数 1 项，清除按钮出现；搜索忽略当前 tab。
6. 软删：详情 → 垃圾桶 → 确认浮层 → 删除 → 自动返回列表、该项消失、WAL 从 70KB 长到 156KB。
7. 皮肤：切 Google Material 3 → 列表/搜索/chips/FAB/底栏全部按 M3 配色重绘，无残留。
8. 双栏：`wm size 3200x2436` 造出 ≥1000dp → Rail + 400dp 列表 + 分隔线 + 右侧空态；点行右侧出详情且无返回按钮。验完 `wm size reset`。
9. `logcat` 无 FATAL、无 ANR。

**踩到的新坑**

1. **`dl.google.com` 在这台机器的 TLS 握手会被重置**，而 Gradle 遇到挂死的 socket 读**不报错也不超时**：第一次 `:core:database:compileDebugKotlin` 卡在 `Calculating task graph` 整整 15 分钟、daemon 日志一行不涨、缓存目录一个字节不写。取证方式是 `Invoke-WebRequest` 逐个仓库测：`dl.google.com` 直连失败、阿里云镜像 33ms 返回 room 的 POM。改 `settings.gradle.kts` 镜像优先 + `gradle.properties` 两个 20s 超时后，同一条命令 71 秒通过。
2. **KSP 的版本号在 2.3.0 之后与 Kotlin 解耦**，不再有 `2.4.21-x.y.z`。查 Maven Central 的 metadata 而不是照抄记忆，否则会去找根本不存在的版本。
3. **拖拽松手不清零顺序**：`onDragEnd` 里先把 `dragOffset` 重置为 0、再拿它算目标位置，结果 `to == from` 恒成立，拖拽永远不重排。必须先存 `val offset = dragOffset` 再清。
4. **Dialog 自带 dim + 自绘蒙层 = 关闭后主界面闪白约 1 秒**。平台的 dim 由 `FLAG_DIM_BEHIND` 控制、按系统自己的时钟淡出，与我们蒙层的 `reveal` 动画不同步。修法是 `dialogWindow.setDimAmount(0f)`，只留自绘蒙层（`LwqSelectRow` 同样处理）。
5. **Dialog 窗口持有输入焦点**，sheet 关闭后焦点交给窗口里第一个可聚焦节点——也就是搜索框，于是键盘悬在列表上方不收。只 `clearFocus()` 不够（清完窗口又把焦点还给它），要把焦点显式交回列表根节点（`focusable()` + `FocusRequester.requestFocus()`）。
6. **`LwqText` 的 `style` 参数原先只在 Material 分支生效**，Miuix 分支直接丢掉了——所以列表标题/副标题的字号层级根本做不出来。改成两皮肤共用 `BasicText` 后排版才真正统一（Miuix `Text` 有十几个内联类打包参数，靠命名参数猜必然编译失败）。
7. **编辑器浮层在小屏 + 键盘下会溢出**：Column 没有滚动，底部两行 chips 直接被裁。`LwqDialogSheet` 的内容区改可滚动才解决。
8. **不要把预览图上的目测坐标当成设备坐标**：截图 1120×2436、预览 882×1918，按比例换算后仍然会错——我在键盘弹出/收起两种状态下混用了坐标，把点击打到蒙层上，误以为是"浮层自己被关掉"。正解是 `uiautomator dump` 读真实 `bounds`（实测底栏三个 tab 是 `[164,2184][428,2358]`/`[428,2184][692,2358]`/`[692,2184][956,2358]`）。

**遗留**

- 截止时间只有「今天/明天/后天/无」+「全天/09:00/12:00/18:00/21:00」两排快捷项，没有日历选择器；超出后天的已有日期在编辑时会被显示成"今天"（保存不改则仍用原值，但选择器表达不了）。
- 球内折射/放大、拖动 fling、玻璃扩到 Attached 底栏 / Dialog / 卡片——第 25 轮起的玻璃善后项，仍未动。
- 平板 25053RP5CC 依旧未连接，Expanded 双栏只在手机上用 `wm size` 模拟验证过，没有真实平板数据。
- `LwqTextField` 用的是 `BasicTextField` 的旧重载（新 `TextFieldState` API 更好但迁移面大），编译期有 deprecation 警告。
- 提醒/重复规则字段（`reminderAt` / `rrule`）已入库但没有任何 UI，属 M3。
- 软删只做了标记，没有清理任务（`purgeDeletedBefore` 已备好但没人调用）。

---

## 2026-11-23 · 第 28 轮｜修底栏两处交互 bug

**问题**
YG 报了两条：① 待办页动画是反的；② 拖动底下那颗球划过去了，但页面没动。

**Bug ②：球滑过去了，页面不切**
根因是**闭包捕获陈旧值**。手势挂在 `Modifier.pointerInput(items.size, slotWidthPx)` 上，这个 block **只在 key 变化时重建**，而它在里面读了 `currentId`。App 启动时停在待办页（`currentId = "tasks"`），block 就在那一刻被创建并捕获了 `"tasks"`；之后切到设置页，block 并不会重建。于是拖回待办时：

```kotlin
if (items[target].id != currentId) onSelect(items[target])   // "tasks" != "tasks" -> false
```

判定为「已经在目标页」，`onSelect` 根本没被调用——但球已经 `animateTo` 过去了，于是出现「球在待办、页面还在设置」的错位。

修法：所有手势闭包里读的外部状态都改走 `rememberUpdatedState`：

```kotlin
val latestCurrentId by rememberUpdatedState(currentId)
val latestOnSelect by rememberUpdatedState(onSelect)
```

**Bug ①：回待办页时动画方向反了**
`popUpTo(start) + navigate(start)` 让 Navigation 把「跳到最左边的 tab」当成**一次 pop**（返回栈由 2 层收到 1 层）。而 `popEnterTransition` / `popExitTransition` 的方向映射是按「返回上一级」设计的，正好与 tab 语义相反，于是待办页从**右边**滑了进来。

修法：在 pop 的两条 transition 里判断目标是不是第一个 tab，是就改用与 enter/exit 一致的方向：

```kotlin
val toFirstTab = targetState.destination.route == firstTabId
val sign = if (toFirstTab) (if (forward) 1 else -1) else (if (forward) -1 else 1)
```

设置二级页的返回不受影响（它 pop 的目标是 `settings` 而不是首个 tab，仍走原映射）。

**产物**
`core/designsystem/.../navigation/LwqFloatingNavBar.kt`、`app/.../BaokuApp.kt`。

**怎么验的**（真机 9f0b9bce / Android 17）
1. 设置页 → 拖球到「待办」→ 松手：球停在待办**且页面切到待办**（修复前只有球动）。
2. `animator_duration_scale=10` 放慢后从设置点「待办」，700ms 抓中间帧：待办页从**左侧**滑入、设置页向右退出（修复前待办从右侧进来）。验完恢复 `1`。
3. 进主题设置再返回：底栏恢复、无残留，pop 方向仍正确。
4. `logcat` 无 FATAL、无 ANR。

**踩到的新坑**
**Compose 的 `pointerInput` block 不是每次重组都重建的**，它只在 key 变化时重建。在里面直接读外部变量（`currentId`、回调、列表）等于把值冻在创建那一刻。凡是要在长生命周期手势里读的状态，一律 `rememberUpdatedState`。

---

## 2026-11-23 · 第 27 轮｜让「启用模糊」真的看得出区别

**问题**
YG：关闭液态玻璃和没关没区别。

**先量，不猜**
取同一坐标采样两张截图（深色、球在「设置」时）：

| | 玻璃开 | 玻璃关 |
|---|---|---|
| 胶囊体 | `#141414` | `#1C1C1C` |

差 8/255 ≈ 3%。**YG 是对的**。

**根因**
两个独立原因叠在一起：

1. **深色页面背景就是 `#000000`**，胶囊下方又常常是空白（占位页内容少）。模糊一张黑页面得到的还是黑——「透出内容」这个玻璃特征在这些页面上根本不存在。tint 白 0.08 只能把它抬到 `#141414`。
2. 而关闭态的 `surface` 恰好是 `#1C1C1C`，**正好落在同一个区间里**。于是开与关只差 3%，肉眼不可辨。

**改法：让玻璃态具备与背景无关的质感**
- 胶囊在玻璃态下叠一层**顶部渐变亮带**（`capsuleSheen`）+ **1dp 描边**（`capsuleRim`）。纯色态两者都没有。这两样不依赖背后有什么内容。
- 浅色**反着来**：模糊 `#F7F7F7` 的页面得到 `#F7F7F7`，任何白色 tint 都只会把它推向 `#FFFFFF`——也就是它要区分的那个纯色。改成叠**暗色** tint（`Black 0.03`），让胶囊沉到纯白之下。
- 深色 sheen 顶到 0.34（不是装饰性数值：黑底上要靠它拉出可见的光泽），浅色 sheen 只留最顶部一条 specular 细线。

**改完实测**

| 模式 | 玻璃开 | 玻璃关 | 差 |
|---|---|---|---|
| 深色 顶部 | `#4D4D4D` | `#1C1C1C` | +49 |
| 深色 底部 | `#181818` | `#1C1C1C` | −4 |
| 浅色 胶囊体 | `#EEEEEE` | `#FFFFFF` | −17 |

深色从「均匀哑光板」变成「顶部受光、底部沉降」的渐变；浅色从「白板」变成「浅灰玻璃板 + 描边」。

**产物**
`core/designsystem/.../navigation/LwqFloatingNavBar.kt`（`glassTint` / `capsuleSheen` / `capsuleRim`）。

**踩到的新坑**
**白色 sheen 在浅色下会抵消暗 tint。** 第一版浅色同时用「暗 tint 0.03 + 白色 sheen 0.85」，结果 sheen 把胶囊又拉回 `#FEFEFE`，比改之前更接近纯白（差 1/255）。白上加白没有信息量，浅色只能靠「整体下沉 + 描边」，sheen 必须收到只剩顶部一线。

**遗留**
浅色差距 17/255 仍不算大，因为页面 `#F7F7F7` 与纯白只差 8。等 M2 有真实列表内容滚到胶囊下方后，模糊本身会成为主要差异，现在是最不利场景。

---

## 2026-11-23 · 第 26 轮｜浮动胶囊收窄（不再铺满整屏）

**问题**
YG：液态玻璃下悬浮底栏太长了不好看。

**根因**
第 25 轮自绘时沿用了 `fillMaxWidth() + 16dp 边距`，三个 tab 就摊在整条屏宽上——每个格子周围都是空玻璃，整条读起来是一块长板，而不是一颗悬浮的药丸。

**改法**
胶囊宽度 = `TabWidth(88dp) × items.size`，居中；上限 `maxWidth - 16dp×2`，将来加功能也不会顶出屏幕，超过时退化成等分可用宽度。
外层用 `BoxWithConstraints` 拿 `maxWidth` 算上限，内层定宽 `Box` 承载胶囊/球/手势，`slotWidthPx` 直接由胶囊宽度推出，不再依赖节点测量。

**产物**
`core/designsystem/.../navigation/LwqFloatingNavBar.kt`（文件主体重写，顺带把新增一层的括号与缩进理干净）。

**怎么验的**
真机 `motionevent` 从 tab1 拖到 tab3：拖动中球被拉成椭圆、跨在 tab 之间；松手吸附到「设置」并切页，球仍精确落在 tab 中心。三个 tab 在 373dp 宽的屏上占 264dp（71%），两侧各留 54dp。

**遗留**
`TabWidth = 88dp` 是目测估值。觉得偏宽/偏窄就改这一个常量，`slotWidthPx` 与球的位置会跟着走。

---

## 2026-11-23 · 第 25 轮｜液态玻璃选中球 + 底栏跟手拖动

**需求**
YG 给了一张参考图：底栏是一颗**凸起的玻璃球**包住选中项，球能左右滑动。

**勘察结论（决定了整个做法）**
`FloatingNavigationBarItem` 的源码里**没有任何选中指示器**——它只是 `Column { Image(icon) }`，选中态仅体现为 tint 透明度（未选中 0.4 alpha）。所以那颗球不是"改造"，是从零新增。另外 `FloatingNavigationBar` 会把胶囊裁到 pill、内容又塞在一个带 padding 的 Row 里，装不下"胶囊 → 球 → 图标"这个层次。**结论：Miuix + Floating 这一支自绘**，其余分支不动。

**做了什么**
- 新增 `navigation/LwqFloatingNavBar.kt`：自绘胶囊 + 液态玻璃球 + 等宽图标文字。
  - 层次：胶囊（玻璃） → 球（玻璃，68dp，故意高于 58dp 的胶囊） → 图标文字
  - 球位置用 `Animatable<Float>` 存"浮点 tab 索引"：`animateTo` 自身互斥取消上一次吸附，`snapTo` 取消被拖动打断的吸附，不用手工管 Job
  - 手势 `detectHorizontalDragGestures`：拖动时球跟手；`stretch` 做低通滤波后驱动 `scaleX/scaleY`，横向拉伸 20%、纵向压缩 10%，松手回弹成圆
  - 松手把拖动终点 `snapTo` 进 Animatable 再清 `dragPx`，避免球跳回按下位置；最近 tab 变化时 `onSelect`
  - tab 等宽（`weight(1f)`），所以每个 tab 中心能直接由节点宽度算出，不需要逐项 `onGloballyPositioned`
- `LwqNavBar.kt`：Miuix 的 Floating 分支改为调用它；`glassTint` 移入新文件；删掉不再用的 `FloatingNavigationBar`/`FloatingNavigationBarItem`/`Color`/`LwqTokens` import
- `BaokuApp.kt`：浮动底栏容器补 26dp 底部间距（原来由 `FloatingNavigationBar` 内建），并**把页面背景画进被录制的那一层**

**产物**
`core/designsystem/.../navigation/LwqFloatingNavBar.kt`（新增）、`navigation/LwqNavBar.kt`、`app/.../BaokuApp.kt`。

**怎么验的**（真机 9f0b9bce / Android 17）
1. 深色：球在「待办」上凸出胶囊上下、比胶囊亮一档、有描边。
2. `motionevent DOWN/MOVE×3` 分步拖动、**按住期间**截图：球已滑到「日历」上方并被**横向拉成椭圆**——跟手与液态形变同时生效。
3. `UP` 后：球吸附到「日历」并恢复圆形，页面切到日历页、选中态跟着变。
4. 点击「设置」：球滑过去、页面切换，说明拖动没有吞掉点击。
5. 浅色：白球 + 投影凸在白磨砂胶囊上，边界清楚。
6. 关掉模糊：球变成纯色高亮（`ballFallback`）仍清晰可见，胶囊回纯色。
7. Material 3 皮肤：底栏仍是原来的自绘纯色胶囊、无球、无崩溃。
8. `logcat` 无 FATAL、无 ANR。

**踩到的新坑**
1. **`Modifier.layerBackdrop` 只录它下游的绘制。** 原来 `lwqGlassSource` 挂在 `Row` 上，而页面背景色画在**父 Box** 上——`Row` 本身是透明的，于是录进 layer 的只有卡片和文字，大片空白。模糊把空白混进来，浅色下胶囊直接变成灰色，还多出一条白线。深色下"透明≈黑"，正好是底栏该有的样子，所以第 24 轮完全没暴露。修法：在 `lwqGlassSource` **之后**给容器补一层 `.background(tokens.colors.background)`，让它落进录制范围。
2. **白球叠白胶囊会消失。** 浅色页面是 `#F7F7F7`、卡片 `#FFFFFF`，胶囊 tint 0.55 白会把两者一起拉平成纯白，球再白就分不出来了。三处一起调：胶囊 tint 降到 0.34（保住背景的灰）、球 tint 抬到 0.90、给球加 `shadow(6.dp)`——最后靠**投影**而不是颜色证明球是凸起的。
3. 球的 `graphicsLayer { scaleX/scaleY }` 会让球内的 backdrop 采样错位（`drawBackdrop` 的 `layerBlock` 参数就是用来反向补偿这个的，目前没传）。因为球内只有模糊、没有可辨识结构，肉眼看不出来，先记着。

**遗留**
- 球内没有折射/放大，参考图那种"玻璃珠透镜"观感做不到（库不提供，自研 AGSL 是另一个量级）。
- 拖动只做了水平拖动 + 吸附，没有惯性甩动（fling）。
- 平板未验证。

---

## 2026-11-23 · 第 24 轮｜液态玻璃接入（Miuix 悬浮底栏）

**做了什么**
先摸清 `top.yukonga.miuix.kmp:miuix-blur:0.9.4` 的真实能力再决定路线，然后接上：

- 结论：它不是一个模糊 Modifier，是一整套 backdrop 玻璃底座——`rememberLayerBackdrop` + `Modifier.layerBackdrop` 把内容录进 `GraphicsLayer`，`Modifier.drawBackdrop` 按相对布局坐标反向采样后跑 `RenderEffect` 链（自适应降采样高斯、kernel 溢出 padding、跨降采样级别 crossfade、抗 banding 噪声），另有 `highlight/*` 玻璃描边高光（`GlassStrokeSmall/Middle/Big` × 明暗）和 `sensor/DeviceTilt` 陀螺仪倾斜光。**接官方，不自研**：这些细节逐个都会错，自研等于重写 4700 行拿一个更差的子集。
- designsystem 新增 `glass/LwqGlass.kt`：`LwqGlassSupport`（能力判定）、`rememberLwqGlassController()`、`Modifier.lwqGlassSource()`（内容容器录制）、`Modifier.lwqGlassSurface()`（浮层采样+模糊+染色+描边）。
- 悬浮胶囊接上玻璃：`LwqNavigationBar` 加 `glass` 参数，Miuix `FloatingNavigationBar` 分支把 `drawBackdrop` 通过 `modifier` 注入。
- 主题设置页加「启用模糊」开关（主标题+副标题+右侧 Switch），`LwqSettingsStore.glassEnabled` 持久化，`LwqSwitch/ LwqSwitchRow` 加 `enabled` 支持禁用态。
- 默认值 **关**。理由见下「决策」。

**产物**
`core/designsystem/.../glass/LwqGlass.kt`（新增）、`navigation/LwqNavBar.kt`、`components/LwqSettings.kt`、`settings/LwqSettingsStore.kt`、`core/designsystem/build.gradle.kts`、`core/designsystem/src/main/AndroidManifest.xml`、`gradle/libs.versions.toml`、`feature/settings/.../SettingsFeature.kt`、`app/.../BaokuApp.kt`。

**决策：默认关**
模糊是一条全新的每帧 GPU 路径（录制内容层→模糊→合成），第 23 轮验收过的基线是纯色胶囊。默认开等于把所有设备推上一条还没人盯过滚动性能的路径，同时抹掉可对照的旧观感。opt-in 让旧渲染只隔一个开关，也让这一版对"已验证什么"保持诚实。

**怎么验的**（真机 9f0b9bce / Android 17）
用 `wm size 1120x1100` 临时压高度让内容溢出、可滚到胶囊下方（验完 `wm size reset`，已确认回到 `Physical size: 1120x2436`）：

1. Miuix + 深色，开/关各截一图：开→胶囊压住「WebDAV 云同步」卡片时左半边透出被虚化的「Web」「M5：」字样；关→同一位置胶囊是纯色不透明，文字被完全挡住。
2. `input motionevent DOWN/MOVE×3` 分步拖动、**按住期间**截图：胶囊下透出的内容从「WebDAV」变成「提醒策略」，说明滚动时是实时跟随采样而不是静止快照。
3. Miuix + 浅色：白色磨砂胶囊压在白色卡片上，「提醒」「重复规则」透过胶囊虚化可见，没有"白压白看不见"。
4. Material 3 + 浅色：`启用模糊` 开关为禁用态（轨道灰 vs 上面蓝色），副标题自动变「仅 MIUIX 引擎支持液态玻璃」；返回后悬浮胶囊是纯色不透明，玻璃零介入。
5. 持久化：`run-as com.lwq.baoku cat .../lwq_settings.xml` 读到 `glass_enabled=true/false` 跟随开关。
6. 关掉「启用悬浮底栏」但**保持模糊开启**、重装后再验一遍：底栏是全宽纯色 + 分隔线，玻璃零介入、无崩溃。controller 的 `enabled` 里带了 `&& floating`，贴合态连内容层都不录制。
7. 全程 `logcat`：无 FATAL、无 ANR。

**验证环境复原**：`wm size` 已 `reset` 回 `Physical size: 1120x2436`，`animator_duration_scale` 全程未动（=1）。设备最终状态：Miuix + 深色 + 悬浮底栏 + 模糊开。

**踩到的新坑**
1. **`miuix-blur-android` 的 AAR 自己声明 `minSdkVersion="33"`**（`miuix-ui` 和 `miuix-shader` 都是 24），本工程 minSdk 26 会撞 manifest merger。解法是 `tools:overrideLibrary="top.yukonga.miuix.kmp.blur"` + 保留 26：库内部每个效果都以 `isRuntimeShaderSupported()`（= Android **API 33+**）开头，`drawBackdrop` 的 `enabled` 也与它做 AND，`draw()` 里 `!enabled` 直接退化成 `drawContent()`。我们再加一层：API < 33 时 controller 直接返回 null，连 `layerBackdrop` 都不挂。
2. **`drawBlurredBackdrop()` 只 `drawLayer()`，不按 shape 裁剪**——模糊层是矩形。必须由调用方先 `Modifier.clip(shape)`，否则玻璃片会从圆角四个角溢出去。
3. **首帧没有录到 layer 时 `drawBackdrop` 什么都不画**（`LayerBackdrop.drawBackdrop` 拿不到 `layerCoordinates` 就 `return`）。所以 Miuix 那层 `color` 必须保持不透明当兜底，否则胶囊会透明裸露一瞬。
4. `0.9.5-beta` 把 `highlight/*`、`RuntimeShaderCache`、`sensor/DeviceTilt` 整体拆到了 `miuix-glass`（只有 beta）——想拿玻璃高光就只能留在 0.9.4。这是"不要引入 beta"的额外理由，不只是版本号洁癖。
5. 验证手法本身有个坑：`wm size` 压高度后，`LwqSelectRow` 的下拉弹层按锚点定位到行下方，会掉出视口。那是验证环境造成的裁切，不是第 22 轮定位逻辑的回归——恢复正常尺寸即可。

**遗留**
- API 26–32 的降级只有代码层兜底（库守卫 + controller 返回 null），**没有对应设备做真机验证**。
- 模糊开启时每帧录制整个内容层，滚动流畅度未做量化测量（无掉帧统计）。
- 玻璃只接到悬浮底栏。`Attached` 底栏、Dialog/浮层、卡片都还没接（贴合态甚至连内容层都不录制，见验证 6）。
- 平板上未验证（`Expanded` 双栏下胶囊同样在底部，理论上采样容器覆盖范围一致）。

---

## 2026-11-23 · 第 23 轮｜修侧滑返回的页面残留

**问题**
YG：侧滑返回时会有页面残留。

**复现**
用 `input motionevent DOWN/MOVE` 按住左边缘拖动、**手势中途**截图才抓得到（普通 `input swipe` 太快，截到的都是完成态）：旧页（主题设置）半透明地叠在新页（设置首页）上面，跟着手指走。

**根因**
Android 14+ 的 predictive back 手势由**系统**绘制"返回预览"——把当前页按手指位移平移/缩放。而 Navigation 的 pop transition 也在跑，两套动画同时作用于同一页，于是旧页以半透明姿态压在新页上，看起来就是"残留"。

**修法**
`AndroidManifest.xml` 的 `<application>` 加 `android:enableOnBackInvokedCallback="false"`：关掉系统的返回预览，返回完全交给 NavHost 的 pop transition。

**产物**
`app/src/main/AndroidManifest.xml`。

**怎么验的**
同一套 motionevent 手势重放：拖动过程中页面**纹丝不动**、无叠影；松手后执行 pop 动画回设置首页，底栏恢复、无残留。

**遗留**
放弃了 Android 14+ 的系统返回预览效果。若以后要它，得把 pop 动画改成 `SeekableTransitionState` 跟随手势进度，而不是简单关掉——那是另一个量级的改造。

---

## 2026-11-23 · 第 22 轮｜选择器改成带蒙层的 Dialog

**做了什么**
按 YG 给的参考图，把「UI 引擎 / 主题模式」的选择器从 `Popup` 换成 `Dialog` + 全屏蒙层（34% 黑）：
- 打开时整页压暗，白色圆角卡片浮在上面，靠**对比**而不是描边来分层
- 卡片位置用 `onGloballyPositioned` 记录的锚点坐标算出来，贴在该行下方、右对齐
- 点蒙层关闭，选中项高亮 + 勾

**产物**
`components/LwqSettings.kt`（`LwqSelectRow` 重写）、`core/designsystem/build.gradle.kts`（加 core-ktx）。

**怎么验的**
Miuix + 浅色 / Miuix + 深色各截一图：浅色下白卡片压在暗化页面上、深色下 `#2E2E2E` 卡片压在纯黑上，两种模式都一眼能分出层次。

**遗留**
无。

**踩到的坑**
1. **Dialog 有自己的 Window**，Activity 上设的 `isAppearanceLightStatusBars` 不生效——浅色模式下状态栏图标会变白、看不见。要在 Dialog 内容里通过 `DialogWindowProvider` 拿到 dialog 的 window 再设一次。
2. `onGloballyPositioned` 的坐标首帧是 0，直接用来定位会让卡片闪到左上角；加了 `anchorBottom > 0f` 的前置判断。

---

## 2026-11-23 · 第 21 轮｜修 Miuix 浅色下下拉弹层颜色

**问题**
Miuix 主题 + 浅色模式，「UI 引擎」下拉栏的颜色不对，和背景分不开。

**根因**
弹层底色用的是 `surfaceVariant`，而这个 token 在两种模式里**方向相反**：
- 深色：`#2A2A2A` 比卡片 `#1C1C1C` **亮** → 浮起来，正常
- 浅色：`#F2F2F2` 比卡片 `#FFFFFF` **暗** → 反而"凹"进卡片里

一个 token 承担不了"永远比所在卡片亮一档"的语义。

**修法**
新增两个 token，语义与明暗无关，只与"层级方向"有关：
- `elevated`：浮层底色，浅 `#FFFFFF` / 深 `#2E2E2E`，永远比卡片亮
- `hairline`：浮层描边，浅 `#14000000` / 深 `#1FFFFFFF`，在白底和黑底上都可见（原来用 `divider`，浅色下几乎看不见）

**产物**
`theme/LwqTokens.kt`、`LwqTheme.kt`、`components/LwqSettings.kt`。

**怎么验的**
Miuix + 浅色，打开「UI 引擎」下拉截图：弹层白底、四周阴影、可见描边，压在白色设置卡片上仍能分出边界。深色逻辑不变（同一 token 给出 `#2E2E2E`）。

**遗留**
浅色下"白弹层压白卡片"仍主要靠阴影辨识。若还嫌弱，下一步可把页面底色压到 `#F2F2F2` 拉开层次，但那会改动全局观感，先不动。

---

## 2026-11-23 · 第 20 轮｜修 M3 下卡片过窄

**问题**
Material 3 皮肤下，待办与日历页的卡片比预期窄。

**根因**
`LwqCard` 内部只写了 `modifier.background(...).padding(...)`，没有宽度约束。它在 `Column` 里按**内容固有宽度**测量，于是卡片宽度由那行文字的宽度决定——文字短了卡片就窄，两套皮肤字体与内边距不同，M3 下看起来更明显。

**修法**
`LwqCard` 默认 `fillMaxWidth()`，且顺序是 `Modifier.fillMaxWidth().then(modifier)`：调用方显式给 `width(...)` 时必须能覆盖这个默认，否则将来做窄卡片就没法做了。

**产物**
`components/LwqCard.kt`。

**怎么验的**
M3 深色下待办页与日历页各截一图，卡片左右各留 16dp 后铺满；像素采样确认卡片外是页面背景 `#141218`、卡片内是 `#2B292F`。

**遗留**
无。

---

## 2026-11-23 · 第 19 轮｜Miuix 皮肤放慢动画

**问题**
YG：Miuix 主题下动画速率太快。

**改法**
`LwqMotion` 的四个令牌改成按皮肤取时长，Miuix 分支整体 ×1.4（曲线不变，只放慢时钟）：

| 令牌 | Material 3 | Miuix |
|---|---|---|
| `pageEnter` | 220ms | 308ms |
| `pageExit` | 150ms | 210ms |
| `overlay` | 180ms | 252ms |
| `content` | 200ms | 280ms |

所有调用点改为 `LwqMotion.xxx(skin)`，皮肤从 `LocalLwqSkin` 或已有的 `skin` 变量取。

**产物**
`theme/LwqMotion.kt`、`BaokuApp.kt`、`components/LwqSettings.kt`、`navigation/{LwqNavBar,LwqNavRail}.kt`。

**怎么验的**
Miuix + 放慢 10 倍，从主题设置返回设置首页，400ms 抓帧确认两页交叉、方向为反向（旧页右移淡出、新页自左进入），动画确实在跑且比之前长。

**遗留**
1.4 是估值。若仍偏快，改 `LwqMotion.MiuixScale` 一个常量即可（1.6 ≈ 350ms）；若偏慢同理往下调。

---

## 2026-11-23 · 第 18 轮｜主题设置改为二级页面（进入后隐藏底栏）

**做了什么**
把「皮肤 / 深浅模式 / 悬浮底栏」从设置首页拆到独立的二级页面 `settings/theme`：
- 设置首页只剩「外观 → 主题设置」入口行 + 「后续接入」清单
- 二级页带返回箭头 + 大标题，内容就是原来的主题相关分组
- 进入该路由时 **底栏整体隐藏**（`immersiveRoutes` 名单控制），返回后自动恢复
- 顺带修正 pop 动画方向：返回时恒为反向滑出，之前沿用 `forward` 会偶发往错方向

**产物**
`feature/settings`（拆两个页面 + 二级路由）、`BaokuApp.kt`（`immersiveRoutes` + pop 动画方向）。

**怎么验的**
真机三步：设置首页（底栏在）→ 点「主题设置」（底栏消失、出现返回箭头）→ 点返回（回到首页、底栏恢复、选中态正确）。

**遗留**
`immersiveRoutes` 目前是 `:app` 里的硬编码集合，S6 换成由各 feature 在 `FeatureEntry` 上声明。

---

## 2026-11-23 · 第 17 轮｜修切换底栏时旧底栏压住内容

**问题**
YG 抓到一张图：悬浮底栏开着，底部却是一条全宽直角底栏压着「系统日历」，像是渲染坏了。

**根因**
不是渲染错误，是切换动画的中间态。两种底栏各自用 `AnimatedVisibility` 交叉：旧的那条只是**原地淡出 + 下移一半**，在 150ms 里以接近不透明的全宽条压在内容上。悬浮胶囊的 inset 同时开始变化，内容也在动，于是这一帧看起来就像"底栏画错了"。

**修法**
让旧底栏**整条滑出屏幕**而不是半途停住：
- Attached：`slideInVertically { it }` / `slideOutVertically { it }`（完整位移一个自身高度）
- Floating 胶囊：退出同样 `{ it }`，进入 `{ it / 2 }`

这样切换过程里永远不会有一条静止的底栏盖在内容上。

**产物**
`BaokuApp.kt`（两处 AnimatedVisibility 的位移量）。

**怎么验的**
两个方向各抓 300ms 中间帧（系统动画放慢 10 倍）：floating→attached 时旧胶囊已完全消失、新条从底部滑入；attached→floating 时旧条已滑出屏幕底部、胶囊尚未进入。稳定后 `lwq_now_settings.png` 确认为正常圆角胶囊。

**遗留**
过渡中存在约 100ms 的"两者都不在"空档。接受：实际时长约 10–20ms，肉眼不可见；若要消除需要让两条共用同一个 AnimatedContent，代价大于收益。

---

## 2026-11-23 · 第 16 轮｜修切底栏时末行渲染延迟

**问题**
Material 3 皮肤下切换「启用悬浮底栏」，「系统日历」那一行渲染有延迟。

**根因（两条叠加）**
1. `LocalBottomBarInset` 原本是 **`staticCompositionLocalOf`**。static local 的值变化时，Compose 会重组 provider 下的**全部内容**而不做精确追踪——inset 动画期间每一帧都把整个设置页的 8 行重建一遍，最后一行排在绘制队列末尾，最先看出卡顿。
2. inset 本身是瞬变（120dp ↔ 0），而底栏的进入/退出有 200ms 动画。两者不同步：内容已经跳到位，底栏还在滑，末行位置在视觉上就是"突然变了一下"。

**修法**
- `LocalBottomBarInset` 改用 **`compositionLocalOf`**，只重组真正读它的那个 Spacer
- inset 用 `animateDpAsState(LwqMotion.content())` 跟着底栏一起平滑过渡

**产物**
`navigation/LwqNavBar.kt`（local 类型）、`BaokuApp.kt`（inset 动画）。

**怎么验的**
M3 + 深色，放慢系统动画后切换开关，抓 200ms 中间帧：底栏处于半透明淡出状态、内容同步上移、「系统日历」行完整可见且无空白帧。验完把 inset 切回 Floating、`animator_duration_scale` 恢复为 1。

**遗留**
无。

**踩到的坑**
`staticCompositionLocalOf` 不是"更快的 compositionLocalOf"——它换来的是"值变化时全量重组"。只适合**永不变化**的值（如常量配置）。会随动画变化的值必须用 `compositionLocalOf`。

---

## 2026-11-23 · 第 15 轮｜左右滑动切换 + 弹层卡片层次

**做了什么**
1. **页面切换从"淡入 + 缩放"改成水平位移**：新页从滑入侧进入（1/5 屏宽），旧页反向退出（1/10），叠加淡入淡出。
2. **修 Miuix 深色下弹层看不清**：下拉弹层原本用 `surface`（`#1C1C1C`），和背后的设置卡片同色，只剩阴影区分，深色下几乎融为一体。改用 `surfaceVariant`（`#2A2A2A`）+ 1dp `divider` 描边 + 加深到 20dp 阴影。

**产物**
`BaokuApp.kt`（transitions + 方向状态）、`components/LwqSettings.kt`（弹层底色/描边）。

**怎么验的**
放慢系统动画后分别抓过渡帧：向前（待办→日历）新页从右进入、旧页残影在左；向后（日历→待办）新页从左进入、旧页残影在右。弹层像素采样：弹层 `#2A2A2A`、页面 `#000000`、背后卡片 `#1C1C1C`，三层可辨。

**遗留**
无。

**踩到的坑**
**不能用 `initialState` / `targetState` 推导滑动方向。** 因为导航用的是 `popUpTo(startDestination) { saveState }` + `restoreState`，back stack 会被收起到起始页，两条 route 可能解析成同一个 id，方向判断恒为真、切换永远往右滑。改成在 `onNavSelect` 点击时就把方向记进一个 `mutableStateOf`，transition lambda 读它。

---

## 2026-11-23 · 第 14 轮｜过渡动画（HyperOS 风格）

**做了什么**
此前所有状态变化都是瞬切。新增 `LwqMotion` 动效令牌（时长 + 曲线），并接到四处：

| 位置 | 做法 | 时长/曲线 |
|---|---|---|
| 页面切换（NavHost） | `fadeIn + scaleIn(0.97)` 进入、`fadeOut` 退出 | 220 / 150ms，`cubic-bezier(0.2, 0, 0, 1)` |
| 底栏两种样式切换 | `AnimatedVisibility` + 竖直位移 | 200 / 150ms |
| 下拉弹层 | `Animatable` 驱动 `graphicsLayer` 的 alpha + scale(0.92→1)，原点在右上 | 180ms |
| 导航选中态（Rail / M3 浮胶囊） | `animateColorAsState` | 200ms |

**产物**
`theme/LwqMotion.kt`、`BaokuApp.kt`、`components/LwqSettings.kt`、`navigation/{LwqNavBar,LwqNavRail}.kt`。

**怎么验的**
没有 ffmpeg 无法抽帧，改用系统动画缩放 `animator_duration_scale=10` 把 Compose 动画一起放慢 10 倍，点击后 700ms 截屏**抓到新旧页面重叠的过渡帧**（旧页残影仍在），确认淡入淡出与缩放在跑；随后把三个 scale 全部恢复成 1。

**遗留**
皮肤 / 深浅模式切换仍是瞬变——那是整棵 UI 树重建，包 `Crossfade` 要同时渲染两份且与 CompositionLocal 冲突，暂不做。

**踩到的坑**
`animateColorAsState` 委托需要 `import androidx.compose.runtime.getValue`，漏了会报 "Type 'State<Color>' has no method 'getValue'"。

---

## 2026-11-23 · 第 13 轮｜修下拉再点不收起

**问题**
YG 反馈：第二次点击「UI 引擎」应该收起下拉，但下拉又出现。

**根因**
`Popup` 的 `onDismissRequest` 收到外部点击后**不消费该事件**，同一次点击继续传到锚点行的 `onClick`。而行的 `onClick` 原本是 `expanded = true`（幂等），于是「dismiss → 立刻又 open」在同一帧完成，看起来像没关掉。

**修法**
- 行点击改成 toggle（`expanded = !expanded`）
- `onDismissRequest` 里设 250ms 抑制窗口，窗口内忽略行点击——把这次点击的"回声"吃掉

**产物**
`components/LwqSettings.kt`（`LwqSelectRow`）。

**怎么验的**
真机三连点：第一次开、第二次关、第三次再开；每次截图采样弹层区域像素（`#1C1C1C` 有弹层 / `#000000` 已关闭），三次结果依次为 开→关→开。

**遗留**
无。

---

## 2026-11-23 · 第 12 轮｜Material 3 设置页按参考图重做

**做了什么**
按第二张参考图（M3 形态）重做设置页，并让两套皮肤各用各的语言：
- **Material 3**：每行一张独立卡片（8dp 间隙）、大标题、皮肤选择用「整行填充 `primaryContainer` + RadioButton」、行首前置图标。
- **Miuix**：整组一张卡片，皮肤选择改为行尾值 + 上下箭头下拉（HyperOS 习惯）。

新增 `LwqScreenTitle`、`LwqRadioRow`，`LwqSettingsRow` 支持 `leadingIcon`；`LwqColors` 增加 `primaryContainer`。

**产物**
`components/LwqSettings.kt`（重写）、`theme/LwqTokens.kt`、`LwqTheme.kt`（容器色）、`feature/settings`（重排）。

**怎么验的**
真机两套皮肤各截一图；像素采样确认选中行底色（M3 深色 `#3C4A6B` 柔和靛蓝，Miuix 深色 `#2E3550`）。

**遗留**
参考图的「调色板样式 / 颜色规格 / 动态颜色」属于动态取色，等接 Material You 再补。

**踩到的坑**
1. **Miuix 的 `RadioButton` 未选中态在深灰卡片上几乎不可见**——第一版两套皮肤都用 radio，Miuix 那版用户根本看不出哪行可点。改回下拉才是 HyperOS 的正确形态。
2. **M3 `darkColorScheme` 的默认 `primaryContainer` 是紫色系**，与参考图的靛蓝差一截；显式指定 `#3C4A6B / #DDE3FF`。
3. **Miuix 的 `primaryContainer` 是饱和亮蓝**，整行铺上去像告警条；同样改成自定义的柔和值。
4. 副标题过长会在开关旁换行——"在屏幕底部使用悬浮样式的导航栏"缩成"屏幕底部使用悬浮导航栏"。

---

## 2026-11-23 · 第 11 轮｜设置页重做成 Miuix 原生风格

**做了什么**
按 YG 给的参考图重做设置页：灰色分组小标题 + 圆角卡片 + 「主标题 / 副标题 / 右侧控件」行。`:core:designsystem` 新增一组设置脚手架（双皮肤）：`LwqSettingsGroup`、`LwqSettingsRow`、`LwqSwitch`、`LwqSwitchRow`、`LwqSelectRow`。设置项从"三个单选列表"压缩成"主题风格（UI 引擎 + 悬浮底栏开关）/ 外观（主题模式）/ 后续接入"三张卡。

**产物**
`components/LwqSettings.kt`；重写 `feature/settings`；`LwqText` 支持把颜色透传给 Miuix 版。

**怎么验的**
真机三个场景截图：浅色 Miuix、深色 Miuix、Material 3；下拉弹层展开截图；并用像素采样确认层次（浅色 `#F7F7F7` 页面 / `#FFFFFF` 卡片，深色 `#000000` / `#1C1C1C`）。

**遗留**
参考图里的「启用模糊」要等 blur 实现，「自定义颜色」「预测性返回」暂不做。

**踩到的坑**
1. **Miuix 浅色配色 `background` 与 `surface` 都是 `#FFFFFF`**——卡片和页面完全同色，屏幕上根本看不出卡片。像素采样确认后，改成自己定值：页面 `#F7F7F7` / 卡片 `#FFFFFF`（深色反之）。这是有意偏离上游调色板，将来接动态取色时再收拢。
2. Miuix `Card` 的内边距参数叫 `insideMargin`，不是 `padding`。
3. Miuix 没有公开的 `Dropdown` 组件——只有 `DropdownImpl` 和 `ListPopupContent` 原语，弹层得自己用 `Popup` + 自绘卡片拼。

---

## 2026-11-23 · 第 10 轮｜修悬浮底栏遮挡

**问题**
YG 反馈：用悬浮底栏时下方全被遮挡。

**根因**
之前把 120dp 的 `padding(bottom = ...)` 加在 `NavHost` 容器上。这等于把整个内容区压扁，页面底部出现一条永远用不上的死带；而滚动容器自己并不知道底栏存在，真正需要留白的内容末尾反而没留。

**修法**
改成 content inset，而不是 container inset：
- `:core:designsystem` 新增 `LocalBottomBarInset`（默认 0dp）
- `:app` 在浮动样式下 provide 120dp，`NavHost` 不再加 padding
- 各页面在自己的滚动内容**末尾**放 `Spacer(LocalBottomBarInset.current + 16.dp)`

这样滚动容器铺满全屏，内容在中途真的从胶囊下方穿过，只有滚到尽头时最后一项才停在胶囊上方。

**产物**
`navigation/LwqNavBar.kt`（新增 CompositionLocal）、`BaokuApp.kt`（provide 值）、三个 feature 页面（末尾 Spacer + 统一 `fillMaxSize` + `verticalScroll`）。

**怎么验的**
真机滚到设置页底部：最后一张卡完整可见、下方有间距、胶囊不再压字；滚到中段：卡片穿过胶囊区域，确认"穿过"成立。

**遗留**
胶囊是不透明纯色，穿过时被完全遮住、看不到内容。这不是布局问题而是材质问题——下一轮做 `miuix-blur` 毛玻璃时一并解决。

---

## 2026-11-23 · 第 9 轮｜深浅模式切换（跟随系统 / 浅色 / 深色）

**做了什么**
新增 `LwqThemeMode`（System / Light / Dark）与 `resolveDark(systemDark)`，`LwqTheme` 改成接受 `themeMode` 并在内部解析成 `darkTheme`，两个皮肤分支共用同一个结果。`LwqSettingsStore` 增加 `theme_mode`，设置页在「皮肤」与「底栏样式」之间插入「深浅模式」三选项。

**产物**
`LwqTheme.kt`（新枚举 + 解析函数 + 签名调整）、`LwqSettingsStore.kt`（`themeMode` + `setThemeMode`）、`feature/settings` 新增选项组、`BaokuApp` 传入 `themeMode`。

**怎么验的**
真机三态逐个切换并截图（浅色那版 `lwq_mode_light.png`）；`run-as cat shared_prefs/lwq_settings.xml` 依次读到 `Light` / `Dark` / `System`；force-stop 重启后仍是 `System`。状态栏图标随模式翻转（深色背景白字、浅色背景黑字），说明 `ApplySystemBarAppearance` 与新开关联动正常。

**遗留**
无功能遗留。设置页条目变多后需要滚动才能看到最后一项。

**踩到的坑**
无代码坑。操作上记一笔：两个皮肤的行高不同，按截图坐标点设置项时不能用另一套皮肤下的坐标——切完皮肤要重新截图标定。

---

## 2026-11-23 · 第 8 轮｜M0-S4 双皮肤与 tokens

**做了什么**
`LwqTheme` 变成真正的双分支：`Miuix` 走 `MiuixTheme`、`Material3` 走 `MaterialTheme`，两支发布同一套语义 tokens（`LwqColors / LwqShapes / LwqSpacing`），页面只读 `LocalLwqTokens`。新增封装组件 `LwqText / LwqButton / LwqCard`，导航栏与导航栏（Rail）都做成双皮肤实现。`LwqSettingsStore` 合并皮肤与底栏两项设置，设置页加皮肤切换。系统栏图标颜色改由 `tokens.colors.isLight` 驱动。

**产物**
`theme/LwqTokens.kt`、`components/{LwqText,LwqButton,LwqCard}.kt`、`navigation/LwqNavRail.kt`、`settings/LwqSettingsStore.kt`；重写 `LwqTheme.kt`、`LwqNavBar.kt`；三个 feature 页面改用 `LwqText`。

**怎么验的**
真机切皮肤各截一图（M3 深色 / MIUIX 深色），`run-as cat shared_prefs/lwq_settings.xml` 确认 `skin=Miuix` 落盘，切换过程无崩溃、无异常日志。系统为深色（`cmd uimode night` = auto）。

**遗留**
液态玻璃未做（`miuix-glass` 只有 0.9.5-beta，`miuix-blur` 有 0.9.4 稳定版，下一轮验证）。

**踩到的坑**
1. `MiuixTheme {}` 默认**不跟随系统深色**，必须显式传 `ThemeController(ColorSchemeMode.Dark/Light)`；否则同一台手机上 M3 变深色、Miuix 还是浅色。
2. M3 的 `colorScheme.surface` 与 `background` 几乎同色（深色下 `#1C1B1F` vs `#141218`），卡片直接看不见——改用 `surfaceContainerHigh`。
3. M3 没有悬浮导航栏原语，Material 皮肤下的 `Floating` 要自绘胶囊。
4. feature 页面里直接用 Miuix 的 `Text` 会让 Material 皮肤崩（缺 `MiuixTheme`），必须全部换成 `LwqText`。

---

## 2026-11-23 · 第 7 轮｜建立进度记录机制

**做了什么**
按 YG 要求把「每轮总结」固化成工程的一部分：新建 `PROGRESS.md` 作为唯一进度日志（倒序，最新在上），新建 `README.md` 作为工程入口并在顶部放「最新进展」+ 维护约定。前 6 轮已全部回溯补录。

**产物**
`README.md`、`PROGRESS.md`。

**怎么验的**
目录树核对两条约定都写进了 README 的「维护约定」小节，避免以后靠记忆维持。

**遗留**
无。

---

## 2026-11-23 · 第 6 轮｜悬浮底栏 + 样式切换

**做了什么**
`LwqNavBarStyle` 两种锚定方式：`Attached`（Miuix `NavigationBar`，全宽贴底）与 `Floating`（Miuix `FloatingNavigationBar`，圆角胶囊浮在内容上）。设置页加「底栏样式」切换项，选中即生效并持久化到 `SharedPreferences`。导航图标接入 `miuix-icons:0.9.4`，由各 feature 通过 `FeatureEntry.icon` 提供。

**产物**
`core/designsystem/.../navigation/LwqNavBar.kt`、`NavBarStyleStore.kt`；`feature/settings` 切换 UI；`FeatureEntry` 增加 `icon` 字段。

**怎么验的**
真机（M610BB）两种样式各截一图；点设置项切换后读 `run-as cat shared_prefs/lwq_settings.xml` 确认落盘 `Attached`/`Floating`；force-stop 重启后样式保持。

**遗留**
顺带修掉上一轮"导航项点击区不足 48dp"（换成 Miuix 组件自带命中区）。状态栏白字问题仍在。

**踩到的坑**
`FloatingNavigationBar` 不把传入的 `modifier` 用在外层——源码里外层是 `Column(Modifier.fillMaxWidth()…)`，modifier 被挂到内层胶囊 `Row`（`NavigationBar.kt:303-350`），所以 `Modifier.align(BottomCenter)` 直接失效、胶囊跑到左上角。垂直定位必须靠父容器 `Box(contentAlignment = BottomCenter)`。

---

## 2026-11-23 · 第 5 轮｜M0-S3 多模块骨架

**做了什么**
11 模块工程：`:app` + `:core:{designsystem,feature-api,database,data,sync,reminder,calendar}` + `:feature:{tasks,calendar,settings}`。建立 `FeatureEntry` 契约与手写 registry，`NavHost` 装配三个占位页。`LwqLayoutMode` 三档断点从探针搬进 `:core:designsystem`。Gradle wrapper 9.6.1 落盘，版本统一到 `libs.versions.toml`。

**产物**
`D:\codex\lwq-vault` 完整工程；`ARCHITECTURE.md`；APK 14MB，206 个构建任务全绿。

**怎么验的**
真机装机启动无崩溃；Compact 下底部导航可切页；`wm density 224` 模拟 800dp，确认 Rail 出现、底部导航消失。

**遗留**
状态栏白字、导航项点击区不足 48dp、颜色全硬编码、registry 未接 DI（已列入 ARCHITECTURE.md 缺陷清单，S4 处理）。

---

## 2026-11-23 · 第 4 轮｜三档布局断点真机验证

**做了什么**
探针实现 `Compact / Medium / Expanded` 三档，并把双栏门槛从 `WindowSizeClass` 的 840dp 提到 1000dp——平板竖屏 854dp 若按 840 判会分两栏，列表被压到 342dp 比手机还窄。

**产物**
`M0-LAYOUT.md`（设备矩阵 + 实测数据 + 断点决策）。

**怎么验的**
手机 373dp → Compact 单栏；手机 `wm density 224` 造 800dp → Medium 单栏 + 点行滑入 380dp 详情面板；平板横屏 1280dp → Expanded 三区并列；平板竖屏 854dp → 暴露上述问题。

**遗留**
Medium 档的滑入面板只是探针验证，正式实现待 S4 之后。

---

## 2026-11-23 · 第 3 轮｜Miuix 接入与构建四元组钉死

**做了什么**
打通 Gradle 9.6.1 + AGP 9.4.1 + JBR 21 + compileSdk 37.2 的构建链，Miuix 0.9.4 在真机渲染成功。

**产物**
`M0-VERSIONS.md`（版本表 + 7 条踩坑记录）。

**怎么验的**
空壳 → Compose → Miuix 组件三层递进，每层失败都记录真实报错；最后真机截图确认 `MiuixTheme` + `Text` + `Button` 正常渲染。

**遗留**
无。四个版本地雷（AGP 要求 Gradle ≥9.6、Kotlin 插件被 AGP 内置、`compileSdkMinor` 才是正确 DSL、compose-bom 2026.11 要求 SDK ≥37.1）全部有据可查。

---

## 2026-11-23 · 第 2 轮｜工具链侦察

**做了什么**
定位 Android Studio（`E:\Android Studio`，2026.1.1）与 SDK（宿主 `AppData\Local\Android\Sdk`），查明原始只有 `android-36.1` 平台、无 cmdline-tools、无 AVD、无 Gradle 可执行文件（宿主 dists 里是两个 0 字节残件）。

**产物**
构建环境描述并入 `M0-VERSIONS.md`。

**怎么验的**
逐项路径探测 + `gradle -v`；Gradle 发行包改从腾讯镜像下载（官方源实测 25KB/s，镜像 3.2MB/s）。

---

## 2026-11-23 · 第 1 轮｜需求评审与实现方案

**做了什么**
把需求文档（6 行）扩成完整方案：技术基线、四个核心难题解法（双皮肤 / 液态玻璃 / 提醒 / WebDAV 同步）、6–8 周里程碑、产物清单，并列 6 项待确认。

**产物**
对话内的方案 v1（后续逐步落地为 ARCHITECTURE.md 与各 M0 文档）。

**遗留**
MIUIX 来源、液态玻璃自研、云同步范围、日历单向、包名与语言——已按默认推进，仍可推翻。
