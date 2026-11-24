# lwq的宝库 · 工程结构

## 1. 模块树

```
:app                      单 Activity + NavHost + 导航壳（唯一知道全部 feature 的地方）
├── :core:designsystem    LwqTheme / LwqLayoutMode / 三档断点 / 液态玻璃（LwqGlass）
├── :core:feature-api     FeatureEntry 契约
├── :core:database        Room（M2 起）
├── :core:data            Repository / 领域模型 / 同步元数据
├── :core:sync            WebDAV 引擎（M5）
├── :core:reminder        闹钟 / 通知 / RRULE（M3）
├── :core:calendar        CalendarContract 单向写入（M4）
├── :feature:tasks        待办列表 + 详情（M2）
├── :feature:calendar     月/日视图（M2）
└── :feature:settings     WebDAV / 皮肤 / 提醒 / 日历开关（M5-M6）
```

依赖方向单向向下：`feature:* → core:*`，`app → feature:* + core:*`。`core:*` 之间只允许 `data → database`、`sync/reminder/calendar → data`。任何 `core` 都不允许依赖 `feature`。

`core:designsystem` 用 `api` 而不是 `implementation` 暴露 Compose 与 Miuix——否则每个 feature 各自带一套 Compose 版本，两个皮肤迟早漂移。

## 2. 可扩展性契约

新增一个功能的完整动作：

```kotlin
// feature:xxx/src/main/java/.../XxxFeature.kt
class XxxFeature : FeatureEntry {
    override val id = "xxx"          // 同时也是导航路由
    override val title = "新功能"
    override val order = 5
    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(id) { XxxScreen() }
    }
}
```

然后两件事：`settings.gradle.kts` 加 `include(":feature:xxx")`，`:app` 依赖该模块，并在 `featureRegistry` 加一行。**不改任何已有页面、主题或导航代码。**

`order` 控制导航栏顺序，`placement` 决定进主栏还是设置里的二级入口（`FeaturePlacement.Secondary`）。S6 会把这份手写 registry 换成 Hilt multibinding，届时第三件事也消失。

## 3. 布局三档

定义在 `:core:designsystem` 的 `LwqLayoutMode`，所有页面只读这一层：

| 宽度 | 模式 | 导航 |
|---|---|---|
| < 600dp | Compact | 底部导航 |
| 600–999dp | Medium | 左侧 76dp Rail |
| ≥ 1000dp | Expanded | Rail + 双栏（列表 400dp 定宽） |

不用 `WindowSizeClass` 的 840dp 阈值，理由与实测数据见 `M0-LAYOUT.md`。

## 3.1 底栏两种锚定方式

`LwqNavBarStyle`（`:core:designsystem.navigation`）：

| 样式 | 组件 | 表现 |
|---|---|---|
| `Attached` | Miuix `NavigationBar` | 全宽贴底，带分隔线，图标 + 文字 |
| `Floating` | `LwqFloatingNavBar`（自绘） | 圆角胶囊浮在内容之上，内容从下方穿过；选中项上有一颗可左右拖动的玻璃球 |

**滚动页面必须给末尾留 inset，否则最后一项会被胶囊压住。** 做法是 `:app` 通过 `LocalBottomBarInset` 提供值（浮动样式 120dp，其余 0），页面在自己的滚动内容末尾放 `Spacer(Modifier.height(LocalBottomBarInset.current + 16.dp))`。

不要把这个值加在 `NavHost` 或内容容器上——那会把整个内容区压扁，底部变成一条用不上的死带，而滚动容器本身仍然不知道底栏存在。

这个 local 必须是 **`compositionLocalOf`**（动态），不能是 `staticCompositionLocalOf`：后者在值变化时会重组 provider 下的全部内容，而 inset 是跟着底栏动画逐帧变化的，用 static 等于每帧重建整页。同理 inset 本身也要用 `animateDpAsState` 与底栏动画同步，否则内容会先跳到位、底栏还在滑。

切换入口在设置页「底栏样式」，选中即生效（`NavBarStyleStore` 是个 `mutableStateOf`，改完当帧重组），并写入 `SharedPreferences` 的 `lwq_settings.xml`，重启保持。这条路径 S6 会换成 DataStore + DI。

图标来自 `top.yukonga.miuix.kmp:miuix-icons:0.9.4`（156 个图标），导航用 `MiuixIcons.Regular.{Tasks, Months, Settings}`，由各 feature 自己在 `FeatureEntry.icon` 里提供——`:app` 不需要认识任何具体图标。

### 浮动底栏为什么自绘（`LwqFloatingNavBar`）

第 25 轮换成自绘。三条都是源码核实过的事实，不是偏好：

1. **`FloatingNavigationBarItem` 没有任何选中指示器**。它只是 `Column { Image(icon) }`，选中态仅体现为 tint 透明度（未选中 0.4 alpha）。所以那颗玻璃球无论如何都得我们自己画。
2. **`FloatingNavigationBar` 会把胶囊裁到 pill**（`placeWithLayer(layerBlock = clip+shape)`），而球要比胶囊高、上下溢出，会被裁掉。
3. 它的内容塞在一个带 padding 的 `Row` 里，而我们要的层次是 `胶囊 → 球 → 图标`，插不进去。

自绘丢掉的只有 Miuix 的按压透明度（已按同样规则自己实现）与 squircle 背景；胶囊形状、阴影、尺寸本来就是我们定的。

手势：`detectHorizontalDragGestures`，球位置存成"浮点 tab 索引"的 `Animatable<Float>`——`animateTo` 自带互斥会取消上一次吸附，`snapTo` 会取消被拖动打断的吸附，不需要手工管理 Job。松手先把拖动终点 `snapTo` 进去再清 `dragPx`，否则球会跳回按下位置。tab 等宽（`weight(1f)`），所以中心位置能直接由节点宽度算出，不必逐项 `onGloballyPositioned`。

**玻璃态必须有与背景无关的视觉线索。** 这是第 27 轮用像素测出来的教训：深色页面是 `#000000`、胶囊下方常是空白，模糊一张黑页面仍是黑，tint 只能把它抬到 `#141414`——而关闭态的 `surface` 恰好是 `#1C1C1C`，两者差 3%，开关如同无效。所以玻璃态额外叠**顶部渐变亮带**（`capsuleSheen`）+ **1dp 描边**（`capsuleRim`），纯色态没有；这两样不依赖背后有什么。

浅色要**反着来**：模糊 `#F7F7F7` 得到 `#F7F7F7`，白色 tint 只会推向 `#FFFFFF`（正是要区别于的纯色），所以浅色用**暗色** tint（`Black 0.03`）把胶囊沉到纯白之下，sheen 收成最顶部一条细高光。⚠️ 浅色下白色 sheen 会抵消暗 tint——两者同时加会把胶囊拉回 `#FEFEFE`，比不改还接近纯白。

**胶囊宽度是 `TabWidth × tab 数`，不铺满屏幕。** 三个 tab 摊在整条屏宽上时，每格周围都是空玻璃，整条读起来是一块长板而不是药丸。上限仍是 `maxWidth - 2×16dp`，超过时退化成等分可用宽度，所以加功能不会顶出屏幕。调宽窄只改 `TabWidth`（现 88dp）这一个常量，`slotWidthPx` 与球的位置会跟着走。

**球必须明显比胶囊亮**：两者采样的是同一份 backdrop、同一个核，tint 接近就会糊成一片（第 25 轮第一版就是这样，球几乎看不见）。最终靠三件一起：胶囊 tint 0.34（浅色）、球 tint 0.90、球带 `shadow(6.dp)`——**浅色下真正证明"凸起"的是投影而不是颜色**，因为白球压白磨砂再怎么调色都分不开。

### Miuix FloatingNavigationBar 的坑（已核实源码，现仅作记录）

`FloatingNavigationBar` **不把传入的 `modifier` 用在最外层**。它外层是 `Column(Modifier.fillMaxWidth()…)`，传入的 modifier 被 `.then(modifier)` 挂在内层胶囊 `Row` 上（`NavigationBar.kt:303-350`）。后果：`Modifier.align(Alignment.BottomCenter)` 完全无效，组件会贴到父容器左上角。

第 25 轮起浮动底栏已自绘，这条不再影响本项目；留档是因为它同样是"为什么自绘"的理由之一。

`NavigationBar`（贴底版）没有这个问题，它的 `modifier` 正常作用于最外层 `Column`。

### 液态玻璃（Miuix 专属）

`glass/LwqGlass.kt` 封装 `top.yukonga.miuix.kmp:miuix-blur:0.9.4`。三件套：

| API | 挂在哪 | 作用 |
|---|---|---|
| `rememberLwqGlassController(enabled)` | 任意（读 skin/tokens） | 产出 controller；不满足条件时返回 **null** |
| `Modifier.lwqGlassSource(controller)` | 内容容器 | 把该容器渲染录进 `GraphicsLayer` |
| `Modifier.lwqGlassSurface(controller, shape, tint)` | 浮层（胶囊） | 采样+模糊+染色+描边；`controller == null` 时是 no-op |

接官方而不是自研：这个库已经解决了几个各自都会错的地方——把 backdrop 按像素网格稳定地录进 layer、采样时反推浮层自身的 transform（所以动画中的胶囊仍读到正确像素）、模糊核自适应降采样、kernel 溢出 padding、半径变化时跨降采样级别 crossfade、抗 banding 噪声。0.9.4 还带 `highlight/*` 玻璃描边（`GlassStrokeSmall/Middle/Big` × 明暗）与 `sensor/DeviceTilt` 倾斜光。

**能力门槛是 Android 13（API 33）。** 库的每个效果都以 `isRuntimeShaderSupported()` 开头，`drawBackdrop` 的 `enabled` 与它做 AND，`draw()` 里 `!enabled` 直接退化成 `drawContent()`。但 `miuix-blur-android` 的 AAR **自己声明 `minSdkVersion="33"`**（`miuix-ui`、`miuix-shader` 都是 24），所以 designsystem 的 manifest 必须写：

```xml
<uses-sdk tools:overrideLibrary="top.yukonga.miuix.kmp.blur" />
```

我们保留 minSdk 26，并在 `rememberLwqGlassController` 里再拦一道：API < 33 直接返回 null，连 `layerBackdrop` 都不挂。

四条实测坑：

1. **`layerBackdrop` 只录制它下游的绘制。** 这是最容易踩的一条：如果被采样的容器自身透明、页面背景画在它的父级，录进 layer 的就只有卡片和文字，大片区域是空白。模糊会把空白混进来，浅色下胶囊直接发灰（还带一条莫名的白线），而深色下"空白≈黑"恰好是底栏该有的样子，问题完全被掩盖。做法：在 `lwqGlassSource` **之后**给该容器补 `.background(tokens.colors.background)`：

   ```kotlin
   Row(Modifier.fillMaxSize().lwqGlassSource(glass).background(tokens.colors.background))
   ```
2. **`drawBlurredBackdrop()` 只 `drawLayer()`，不按 shape 裁剪**，模糊层是矩形。调用方必须先 `Modifier.clip(shape)`（`lwqGlassSurface` 内部已做），否则玻璃片从圆角四角溢出去。
3. **首帧 `drawBackdrop` 什么都不画**：`LayerBackdrop.drawBackdrop` 拿不到 `layerCoordinates` 就 `return`。所以每个玻璃表面底下都必须有一层不透明兜底，不能图省事传 `Color.Transparent`，否则会透明裸露一瞬。
4. 同一份 backdrop 上挂多个表面是允许的（胶囊 + 球各一个），但 **tint 必须拉开差距**，否则两个表面糊成一片——详见 3.1「浮动底栏为什么自绘」。

`0.9.5-beta` 把 `highlight/*`、`RuntimeShaderCache`、`sensor/DeviceTilt` 整体拆去了 `miuix-glass`（beta-only）。要玻璃高光就得留在 0.9.4——这是不引入 beta 的硬理由，不只是版本号洁癖。

Material 3 皮肤下 controller 恒为 null（`rememberLwqGlassController` 里判 skin），所以 M3 分支的渲染与加这个特性之前逐像素一致；设置页的开关也据此置灰。

## 3.2 沉浸路由（隐藏底栏的二级页面）

`settings/theme` 这类二级页进入时整条底栏隐藏，页面独占屏幕。`:app` 用一个路由名单控制：

```kotlin
val immersiveRoutes = setOf(ThemeSettingsRoute)
val showBottomBar = mode == LwqLayoutMode.Compact && currentId !in immersiveRoutes
```

名单目前硬编码在 `BaokuApp.kt`，S6 会改成由各 feature 在 `FeatureEntry` 上声明（`immersiveRoutes: Set<String> get() = emptySet()`），那时新增二级页不需要动 `:app`。

底栏隐藏后 `LocalBottomBarInset` 自动归零，页面末尾的 `Spacer` 相应收起，不需要页面自己判断。

## 4. 主题层（S4 完成）

```
LwqTheme(skin, themeMode)          ← 唯一入口，页面不碰上游主题
├── themeMode.resolveDark(isSystemInDarkTheme()) → darkTheme
├── Miuix 分支    → MiuixTheme(ThemeController(Dark/Light))
└── Material3 分支 → MaterialTheme(darkColorScheme/lightColorScheme)
        ↓ 两支都发布
LocalLwqTokens (LwqColors / LwqShapes / LwqSpacing) + LocalLwqSkin
        ↓
LwqText · LwqButton · LwqCard · LwqNavigationBar · LwqNavigationRail
```

页面只用 `Lwq*` 组件，禁止直接 import `top.yukonga.miuix.*` 或 `androidx.compose.material3.*` 的可视组件——那样另一个皮肤下必然崩（缺对应上游主题）。

`LwqCard` 默认 `fillMaxWidth()`，且写成 `Modifier.fillMaxWidth().then(modifier)`：**没有这条，卡片在 Column 里会按文字宽度收缩**；而 `then(modifier)` 放后面是为了让调用方显式 `width(...)` 仍能覆盖默认值。

三条实测结论：

1. `MiuixTheme {}` 默认不跟随系统深色，必须显式传 `ThemeController(ColorSchemeMode.Dark/Light)`，否则同一台手机上两支皮肤一深一浅。
2. M3 的 `colorScheme.surface` 与 `background` 几乎同色（深色下 `#1C1B1F` vs `#141218`），卡片会消失；卡片色改用 `surfaceContainerHigh`。
3. M3 没有悬浮导航栏原语，Material 皮肤下的 `Floating` 是自绘胶囊。

### 层级类 token（与明暗无关，只与"层级方向"有关）

| token | 浅色 | 深色 | 语义 |
|---|---|---|---|
| `background` | `#F7F7F7` | `#000000` | 页面底 |
| `surface` | `#FFFFFF` | `#1C1C1C` | 卡片 |
| `surfaceVariant` | `#F2F2F2` | `#2A2A2A` | 卡片内的次级块 |
| `elevated` | `#FFFFFF` | `#2E2E2E` | 浮层（弹窗/菜单），**永远比卡片亮** |
| `hairline` | `#14000000` | `#1FFFFFFF` | 浮层 1dp 描边，白底黑底都可见 |

不要用 `surfaceVariant` 当浮层色：它在浅色下比卡片**暗**、深色下比卡片**亮**，方向相反，浅色时会"凹"进卡片里。同理浮层描边不要用 `divider`——浅色下几乎不可见。

## 4.1 设置类界面

`components/LwqSettings.kt` 提供一整套设置脚手架，两套皮肤共用布局，只有容器与尾部控件分支：

| 组件 | Miuix | Material 3 |
|---|---|---|
| `LwqScreenTitle` | `BasicText` 27sp SemiBold（两侧通用） | 同左 |
| `LwqSettingsGroup(title)` | `SmallTitle` + 一张 `Card`（整组合并） | `Text` + 每行独立卡片、8dp 间隙 |
| `LwqSettingsRow(title, subtitle, icon, trailing)` | 行背景透明，由 Card 提供 | 行自带 `surface` 底 + 16dp 圆角 |
| `LwqRadioRow` | **不使用**（未选中态不可见） | 整行填充 `primaryContainer` + `RadioButton` |
| `LwqSelectRow` | 行尾当前值 + `ArrowUpDown`；点开 `Dialog` + 蒙层，卡片定位到行下方 | 同左（本页 M3 用 radio，不用它选皮肤） |
| `LwqSwitch` / `LwqSwitchRow` | Miuix `Switch` | M3 `Switch` |

`LwqSwitchRow(enabled = false)` 除了把 Switch 置灰，还会把整行的 `onClick` 撤掉——否则行点击是第二个入口，开关灰着却还能切换。

三条实测约束：

1. **Miuix 浅色的 `background` 与 `surface` 都是 `#FFFFFF`**，卡片会彻底隐形。`LwqTheme` 因此自己定页面/卡片色（浅 `#F7F7F7`/`#FFFFFF`，深 `#000000`/`#1C1C1C`），不取上游值。
2. **`primaryContainer` 也必须自定义**：M3 深色默认是紫色系、Miuix 是饱和亮蓝，做整行高亮都过艳。现用 `#3C4A6B`（深）/`#DCE3FF`（浅）一类的柔和靛蓝。
3. **Miuix 的 `RadioButton` 未选中态在深灰卡片上几乎不可见**，所以 Miuix 侧的选择控件用下拉/开关，不用 radio。
4. Miuix `Card` 的内边距叫 `insideMargin`；Miuix 只暴露 `DropdownImpl` / `ListPopupContent` 原语，下拉弹层用 `androidx.compose.ui.window.Popup` 自己拼。
5. **`Popup` 的 `onDismissRequest` 不消费那次点击**——同一击会继续传给锚点行的 `onClick`，导致「点一下关掉又立刻打开」。`LwqSelectRow` 的处理：行点击用 toggle，且 dismiss 后开 250ms 抑制窗口吃掉这次回声。

## 4.2 动效

`theme/LwqMotion.kt` 是唯一的来源，页面不得自己写 `tween(...)` 的数字：

| 令牌 | Material 3 | Miuix | 用途 |
|---|---|---|---|
| `pageEnter` | 220ms | 308ms | 页面进入（水平位移 1/5 屏宽 + 淡入） |
| `pageExit` | 150ms | 210ms | 页面退出（反向 1/10）、底栏退出 |
| `overlay` | 180ms | 252ms | 弹层展开（scale 0.92→1，原点在右上角） |
| `content` | 200ms | 280ms | 底栏进入、选中色渐变、inset 动画 |

曲线统一 `CubicBezierEasing(0.2f, 0f, 0f, 1f)`（快出慢收，不弹跳）。HyperOS settle 得比 Material 晚，所以 Miuix 分支整体 ×1.4——**同一个编舞，只换时钟**，不要为某个皮肤单独改位移量或曲线。

调节节奏只有一个旋钮：`LwqMotion.MiuixScale`。

**滑动方向必须在点击时记录**，不要在 transition lambda 里比较 `initialState` / `targetState`：`popUpTo(start) { saveState }` + `restoreState` 会把 back stack 收起到起始页，两条 route 可能解析成同一个 id，方向判断会恒真。

**但「回到第一个 tab」是例外，必须特判。** `popUpTo(start) + navigate(start)` 让 Navigation 把这次跳转当成 **pop**（栈由 2 层收到 1 层），于是走 `popEnter/popExit`，而这两条的方向映射是按「返回上一级」写的，会让第一个 tab 从右边滑进来——看起来就像动画反了。所以 pop 的两条 transition 里先判断 `targetState.destination.route == firstTabId`，命中则改用与 enter/exit 一致的方向映射。二级页返回（pop 目标是 `settings` 之类）仍走原映射。

**`pointerInput` 的 block 只在 key 变化时重建，不是每次重组都重建。** 在里面直接读 `currentId`、回调或列表，等于把值冻结在创建那一刻——第 28 轮那个「球滑过去了页面不动」就是这么来的：启动时 block 捕获 `currentId = "tasks"`，之后切到设置页 block 不重建，拖回待办时 `items[target].id != currentId` 恒为 false，`onSelect` 被跳过。凡是长生命周期手势里要读的外部状态，一律 `rememberUpdatedState`。

**系统返回预览已关闭**（`android:enableOnBackInvokedCallback="false"`）。Android 14+ 的 predictive back 会让系统自己绘制返回预览，与 NavHost 的 pop transition 叠加成"旧页半透明压在新页上"的残留。要重新启用它，必须把动画改成跟随手势进度的 `SeekableTransitionState`，不能只是把开关打开。

验证手法（没有录屏工具时）：`settings put global animator_duration_scale 10` 会把 Compose 动画一起放慢，点击后延时截屏即可抓到过渡中间帧；验完记得把三个 scale 都恢复成 1。

## 5. 当前已知缺陷

1. ~~状态栏图标颜色与浅色背景冲突~~ —— S4 已修：`ApplySystemBarAppearance` 用 `tokens.colors.isLight` 设置 `isAppearanceLightStatusBars/NavigationBars`。
2. ~~液态玻璃尚未实现~~ —— 第 24 轮已把 `miuix-blur` 0.9.4 接到悬浮底栏（见 3.1「液态玻璃」）。剩余：只接了悬浮底栏，`Attached` 底栏 / Dialog 浮层 / 卡片都没接；API 26–32 的降级只有代码兜底、无真机验证；模糊开启时每帧录制整个内容层，滚动流畅度未量化。
3. `LwqButton` 目前没有用到，属于先建后用；样式细节未打磨。
4. `featureRegistry` 手写，未接 DI。
5. `LwqSettingsStore` 是进程级单例 + SharedPreferences，没有 ViewModel 隔离，也尚未与其他设置项统一。
6. 平板上尚未重装验证双皮肤（`Expanded` 双栏 + Rail 的皮肤切换）。

## 5. 构建

```powershell
$env:JAVA_HOME="E:\Android Studio\jbr"
$env:GRADLE_USER_HOME="D:\codex\.gradle-home"
.\gradlew :app:assembleDebug
```

工程内已生成 wrapper（Gradle 9.6.1），版本统一在 `gradle/libs.versions.toml`。SPIKE 工程在 `spike/probe`，独立构建，不参与本工程。
