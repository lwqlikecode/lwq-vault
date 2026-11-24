# lwq的宝库 · 工程结构

## 1. 模块树

```
:app                      单 Activity + NavHost + 导航壳（唯一知道全部 feature 的地方）
├── :core:designsystem    LwqTheme / LwqLayoutMode / 三档断点 / 液态玻璃（LwqGlass）/ Lwq* 组件
├── :core:feature-api     FeatureEntry 契约
├── :core:database        Room：TaskEntity / TaskDao / LwqDatabase（schema 导出并入库）
├── :core:data            领域模型 / Entity 映射 / TaskRepository / 同步元数据
├── :core:sync            WebDAV 引擎（M5）
├── :core:reminder        闹钟 / 通知 / RRULE（M3）
├── :core:calendar        CalendarContract 单向写入（M4）：可写日历、任务→事件映射、幂等 upsert
├── :feature:tasks        待办列表 + 详情（M2，已完成）
├── :feature:calendar     日历工具（M4）：月视图 / 日视图 / 系统日历写入；同时提供 `CalendarTool`
├── :feature:toolbox      工具箱容器（第 40 轮）：只认识 `ToolEntry`，不认识任何具体工具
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

> **第二层已经落地（第 40 轮）**：「工具箱」把非核心功能收进去，上面的三步只适用于**核心功能**。新增一个**小工具**走另一条路——实现 `ToolEntry`（`:core:feature-api`），在 `:app` 的 `toolEntries` 加一行，**不进底栏、不新开 Gradle 模块**。
>
> 关键约束：`:feature:toolbox` 接收 `List<ToolEntry>` 但**从不 import 任何具体工具**。如果它 import 了 `CalendarTool`，`feature:calendar` 就得反向依赖工具箱，整个"feature 之间不互相依赖"的规则立刻破功。装配只发生在 `:app`——它是唯一被允许认识所有模块的地方。
>
> 路由规则：工具的页面一律挂在 `toolbox/` 下（`ToolboxRoute` + `toolRoute(id)` 构造器），因为导航图是平的，一个叫 `settings` 的工具会撞上真的设置页。`ToolboxFeature.immersiveRoutes` 把各工具声明的前缀路由聚合后上报，`:app` 的聚合逻辑一行没改。
>
> 两个会静默出错的点：**① 工具页的 route（`toolbox/<id>`）匹配不到任何 `LwqNavItem.id`**，若直接拿它当 `currentId`，球会跳回第一格、四个 tab 全不选中——`:app` 算 `currentId` 时必须把前缀折回 `toolbox`。**② 顶层属性按声明顺序初始化**，`featureRegistry` 引用 `toolEntries` 时后者必须写在前面。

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

### 速度与惯性（第 37 轮）

**拉伸必须由速度驱动，不能由位移驱动。** 原来的写法是「每次拖拽增量 ÷ 格宽」再低通，等于拿单帧位移冒充速度：慢速长拖与快速短甩可以给出同样的 px，于是轻轻一晃也会把球拉成椭圆。现在按 `change.uptimeMillis` 算真实 px/s：

| 量 | 值 | 说明 |
|---|---|---|
| 满量程 | 6 格/秒 | 一格约 170ms 即到顶，普通拖拽就该拉满，不是只奖励暴力甩 |
| `scaleX` | `1 + 0.35 × s` | 实测快速甩 275px 宽 vs 基线 204px |
| `scaleY` | `1 - 0.15 × s` | 横向拉长、纵向压扁，读作被拖动的体积 |
| fling 阈值 | 1.5 格/秒 | 低于它直接吸附：用户停在哪里就是哪里，加惯性是抢方向盘 |

松手换算成「格/秒」，超阈值先 `animateDecay` 滑行，**clamp 回 `[0, lastIndex]` 再吸附**（decay 本身没有边界，硬甩会把球送出栏外）。

三条踩过的：

1. **低通滤波器的初值是陷阱**。`v = v0*0.6 + instant*0.4` 里 `v0` 初值为 0，于是**单事件甩动只报出 40% 的真实速度**（690px/s 算成 275px/s），正好掉到 fling 阈值以下，球弹回原格。首事件必须直接取瞬时值——"一甩就松手"恰恰是事件最少、最需要准确的手势。
2. **`splineBasedDecay` 在当前 compose BOM 的 animation-core 里解析不到**（`Unresolved reference`），用 `exponentialDecay(frictionMultiplier = 4f)`。两者在这个尺度上肉眼无差别，要点是"会滑行再吸附"，不是曲线族。
3. **速度单位是"格/秒"而不是 px/秒**，摩擦系数必须按这个量纲定。照搬列表滚动的像素手感，同一个系数会让球滑好几秒。

**玻璃态必须有与背景无关的视觉线索。** 这是第 27 轮用像素测出来的教训：深色页面是 `#000000`、胶囊下方常是空白，模糊一张黑页面仍是黑，tint 只能把它抬到 `#141414`——而关闭态的 `surface` 恰好是 `#1C1C1C`，两者差 3%，开关如同无效。所以玻璃态额外叠**顶部渐变亮带**（`capsuleSheen`）+ **1dp 描边**（`capsuleRim`），纯色态没有；这两样不依赖背后有什么。

浅色要**反着来**：模糊 `#F7F7F7` 得到 `#F7F7F7`，白色 tint 只会推向 `#FFFFFF`（正是要区别于的纯色），所以浅色用**暗色** tint（`Black 0.03`）把胶囊沉到纯白之下，sheen 收成最顶部一条细高光。⚠️ 浅色下白色 sheen 会抵消暗 tint——两者同时加会把胶囊拉回 `#FEFEFE`，比不改还接近纯白。

**胶囊宽度是 `tabWidth × tab 数`，不铺满屏幕。** 三个以上 tab 摊在整条屏宽上时，每格周围都是空玻璃，整条读起来是一块长板而不是药丸。每格宽 `min(TabWidth, 可用宽 / tab 数)`（上限仍是 `maxWidth - 2×16dp`）：**加 tab 时收缩的是格子，不是把胶囊顶破**——旧式 `min(TabWidth × n, 可用宽)` 在四个 tab 时会直接退化成铺满（352dp > 341dp），正是第 26 轮被否掉的样子。三 tab 时新公式是恒等变换，既有几何不变。`slotWidthPx` 与球的位置都从 `capsuleWidth` 推出，所以跟着自动走。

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

### 玻璃只能挂在"被录制容器的兄弟位置"（第 38 轮证伪得到）

这条是**硬约束**，违反它不是渲染出错，是**进程崩溃**：

`lwqGlassSource` 把整个内容容器录进一个 `GraphicsLayer`；容器**内部**的任何表面如果采样同一份 backdrop，等于让被录制的图层包含它自己的采样者。HWUI 的 `RenderNode::prepareTreeImpl` 与 `SkiaDisplayList::prepareListAndChildren` 会交替递归，直到 native 栈耗尽——实测 500+ 帧的 tombstone，**不是可捕获的 Kotlin 异常**，`am start` 后前台直接掉回 launcher。

| 目标 | 位置 | 可行性 |
|---|---|---|
| 浮动底栏胶囊、球 | 内容 `Row` 的兄弟，绘制在其之上 | ✅ 唯二合法位置 |
| FAB / 卡片 | 内容 `Row` 内部 | ❌ 自引用崩溃（见下） |
| FAB（自带嵌套 backdrop） | 列表与 FAB 同级，各自录制 | ⚠️ 不崩溃，但**没有东西可采**：列表用 `contentPadding.bottom = inset + 96dp` 避开 FAB，行永不滚到它下面 |
| `LwqDialogSheet` | 独立 Window | ❌ 跨窗口，主窗口的 layer 不在它的绘制树里 |
| `Attached` 底栏 | 内容不穿过它 | ⚠️ 能挂但没采样对象，与纯色无差别 |

**嵌套 backdrop 是安全的**（第 39 轮实测）：外壳给底栏录一份、列表给 FAB 录一份，两个 `GraphicsLayer` 独立；外壳的合成结果虽然包含内层，但内层的采样者（FAB）不在内层里面，所以不构成自引用。**但"能不能采到"与"有没有东西可采"是两件事**——底栏成立是因为内容真的从它下面滚过去，FAB 不成立是因为设计上就没有内容经过它。

要在页面内做玻璃，唯一出路是**让内容真的从那个表面下面经过**（把浮层改成列表内联、或允许行滚到它下方），而不是继续在采样方式上打转。

`0.9.5-beta` 把 `highlight/*`、`RuntimeShaderCache`、`sensor/DeviceTilt` 整体拆去了 `miuix-glass`（beta-only）。要玻璃高光就得留在 0.9.4——这是不引入 beta 的硬理由，不只是版本号洁癖。

### 折射透镜（`glass/LwqLens.kt`）

球的"液体感"来自一段自研 AGSL，注入点是库的 `BackdropEffectScope.runtimeShaderEffect(key, shader, uniformShaderName, configure)`：已被录进 `GraphicsLayer` 的 backdrop 会绑定成 `uniform shader content`，于是可以把采样坐标怎么搬这件事完全接管。

> 早先这里记过"球内折射做不到，库不提供"——那是把"没有现成的透镜效果"误当成"不允许自定义效果"。库不提供的是**效果**，提供的是**接口**。

| 部件 | 作用 |
|---|---|
| `LwqLensSpec` | 公开的纯数据参数（带高、位移、`depthEffect`、色散）。**不含圆角**——半径从 `shape` 读，见下。不含任何库类型，`miuix-blur` 仍是本模块的 `implementation` |
| `BackdropEffectScope.lwqLens()` | internal；把 spec 换算成 uniform 并选择"无色散 / 7 采样色散"两段 shader 之一 |
| `Modifier.lwqGlassSurface(..., lens =)` | 新增可空参数，null 时整条链与加这个特性之前逐字节一致 |

**坐标空间是三件套，缺一个就错位**（第 35 轮从库源码 `BackdropEffectScope.kt` 取证）：

| 量 | 语义 |
|---|---|
| `scope.size` | 表面的**逻辑尺寸，不含 padding** |
| `scope.padding` | 向外扩出的采样余量（px），只增不减；缩小会采到图层外的透明像素形成暗晕 |
| shader 的 `coord` | **降采样后、且含 padding** 的像素坐标 |

于是：`size` 要除以 `downscaleFactor`，中心要写成 `(coord - padding/downscaleFactor) - size/2`。第 34 轮漏掉前一个（SDF 半宽高翻倍、带落到边缘外）和后一个（中心偏移 padding 像素），两者叠加的结果是"只有把参数放大到 30/60 才勉强看见一点"。

**圆角半径取自 `shape`**（`CornerBasedShape.topStart/topEnd/bottomStart/bottomEnd.toPx`，按 `layoutDirection` 分左右，上限取 `minDimension/2`）。手传一份半径等于允许它和实际裁剪形状漂移，而漂移的表现是"折射带没贴着边"。同一条代码因此同时适配球（四角 = 半尺寸）与胶囊（四角 = 半高 = pill 半径）。

**位移取负号**。SDF 梯度指向外，`refractedCoord = coord + d * grad`：`d` 为正时采样点向外，边缘是把内容往外挤（拖影）；为负时向内，边缘显示更靠内的内容，读作**放大**。两种都"有弧线"，只有后者像透镜。

算法：圆角矩形 SDF → 只有距边小于 `refractionHeight` 的带参与 → 带内沿 SDF 梯度（边缘法线）位移，剖面取 `1 - sqrt(1 - t²)` → `depthEffect` 再混一个径向分量让表面读起来是凸的 → 色散版额外做 7 通道采样，强度正比于 `x*y`，所以彩虹只聚在四角。梯度用**解析式**而非中心差分：降采样之后半个像素的差分会让圆角处的方向与直边不一致，而那正是眼睛最先看到的地方；两处归一化都加了 0 除保护（上游直接除长度，中心点会给 NaN，表现为闪烁黑楔）。

五个实测约束：

1. **`padding` 必须 ≥ `refractionAmount`**，否则位移后的采样越出录制图层，边缘出现一圈透明/发黑的光晕。
2. **所有长度 uniform 要除以 `downscaleFactor`**（含 `size` 本身）：shader 跑在降采样纹理上，按屏幕像素给尺寸会让折射半径凭空翻倍。
3. **tint 和 sheen 画在折射之上**，不透明度不随进度让位就等于白做。浅色下球的 0.90 白把折射盖得一点不剩，实测降到 0.30 才成为"透镜"而不是"白盘子上的污渍"；sheen 同步降到 40%。
4. **模糊也要让位**。这条是第 35 轮才发现的，也是最容易被忽略的：位移搬的是像素，背景先被 12dp 糊成一片灰，搬过来还是灰。球现在 `blurRadius = 12dp × (1 - 0.75×进度)`——挤压时更清、更透，物理上也对。
5. **折射只有在背后有内容时才看得见**。深色空白页面上，位移搬的是黑色，肉眼无差别——这与第 27 轮"玻璃在纯黑页面上不可见"是同一个物理事实，不是实现缺陷。验证必须让内容穿过（`wm size` 压矮屏幕），且用"静止 vs 拖动"两帧对比。**参数不是越大越明显**：位移一旦超过半径，采样点整个越出表面，球内被刷成旁边的空白，比不开还平。

胶囊用常驻的 `CapsuleLens`（band 12dp / amount 10dp / 无色散 / `depthEffect=false`）。参考实现的底座是 24dp，但我们的胶囊只有 58dp 高，上下各一条 24dp 的带会把中间压成 10dp 平地——那就是"波浪"。`depthEffect` 关掉同理：径向分量在 4.5:1 的宽表面上会把中部顶起来。

**色散（7 采样）实测后关闭。** 同手势、同位置，`chromaticAberration` 0.5 与 0 两组图逐像素比：平均差 0.07/255、最大 8.7、9900 个采样点里只有 3 个超过阈值 6。原因是结构性的——强度正比于 `x*y`，峰值在四角，而四角正是折射位移最大的地方（split 落在已经糊掉的像素上），白底上 7 个 tap 读回同一个白。能力保留在 `LwqLensSpec` 与 shader 里，默认值为 0，球走单采样版本。

Material 3 皮肤下 controller 恒为 null（`rememberLwqGlassController` 里判 skin），所以 M3 分支的渲染与加这个特性之前逐像素一致；设置页的开关也据此置灰。

### 厚度与鲜度（`LwqInnerShadow` + `saturation`）

模糊说透了什么，折射说边缘怎么弯，**只有内阴影说这层玻璃有多厚**。

`glass/LwqInnerShadow.kt`：录一个 `CompositingStrategy.Offscreen` 的 `GraphicsLayer`，按 shape 填 `color`，再用 `BlendMode.Clear` 把**偏移过**的同一 shape 挖掉，剩下的月牙模糊后 `clipPath` 回 shape 画出来。月牙宽度等于 offset，所以 offset 必须小于 radius，否则什么都不剩。

**offset 必须与 sheen 反向。** 第一版照上游默认写 `(0, +5dp)`（暗带落顶缘），实测顶缘内侧只从 `#64` 掉到 `#58`——5% 的台阶，肉眼为零；原因是胶囊的 sheen 本来就在顶部提亮，两个都在顶部等于互相抵消。改成 `-6dp` 让暗带落底缘、与 sheen 一上一下，立体感才出来（球竖线实测 `#C1 → #52`，44% 跨度）。

| 表面 | radius | offset | 浅色 | 深色 |
|---|---|---|---|---|
| 胶囊 | 12dp | `(0, -6dp)` | 黑 0.14 | 黑 0.50 |
| 球 | 9dp | `(0, -5dp)` | 黑 0.20 | 黑 0.55 |

球的 alpha 随折射进度降到 40%：内阴影说"厚"、折射说"被挤薄"，两个语义打架，让位给折射。

**Vibrancy**（`lwqGlassSurface(saturation = 1.5f)`，`1f` 关闭）走库的 `colorControls(brightness, contrast, saturation)`，位置在 `blur` 之后、`lens` 之前。理由不是审美：模糊是低通，天然把颜色拉向邻域均值，不提回来就像透过雾而不是透过玻璃。contrast 与 brightness 保持中性——在本应用这种近单色的页面上，抬它们只会把表面推离它本该落座的 token 颜色。

`Modifier.lwqInnerShadow` **必须在 `lwqGlassSurface` 之后**：修饰符链里靠前的先画（在下面），内阴影要被画在玻璃之上才看得见。

## 3.2 沉浸路由（隐藏底栏的二级页面）

`settings/theme`、`tasks/detail/{taskId}` 这类二级页进入时整条底栏隐藏，页面独占屏幕。

**名单由各 feature 自己声明**，`:app` 只做聚合（第 29 轮改的，此前是一份 `:app` 里的硬编码集合）：

```kotlin
// FeatureEntry
val immersiveRoutes: Set<String> get() = emptySet()

// 具体 feature
override val immersiveRoutes = setOf(TaskDetailRoutePattern)   // "tasks/detail/{taskId}"

// :app
val immersiveRoutes = remember { featureRegistry.flatMap { it.immersiveRoutes }.toSet() }
// rawRoute, not currentId — see the warning right below
val showBottomBar = mode == LwqLayoutMode.Compact && rawRoute !in immersiveRoutes
```

**必须拿原始 route 匹配，不能用折叠后的 tab id。** `currentId` 会把 `toolbox/<id>` 折算成 `toolbox`（第 40 轮为了 tab 高亮加的），于是工具二级页 `toolbox/calendar/day/{date}` 在比较时早就不是它自己了，而 `toolbox` 又永远不在沉浸集合里——**工具声明 `immersiveRoutes` 等于写了个死常量**，界面上没有任何异常，只是底栏一直杵在那里。第 43 轮做日历日视图时才发现：声明对、聚合对、`flatMap` 对，唯独最后一步比错了变量。反过来，tab 高亮仍然必须用 `currentId`——两个变量各有用途，不能合并。

带参数的目的地必须写**路由模式**（`"tasks/detail/{taskId}"`），因为 `NavDestination.route` 报的是模式而不是实际路径。工具的二级页同样要写模式（`"toolbox/calendar/day/{date}"`），且前缀不能省——导航图是平的。

底栏隐藏后 `LocalBottomBarInset` 自动归零，页面末尾的 `Spacer` 相应收起，不需要页面自己判断。

## 3.3 待办数据层（M2）

三层，职责单向：

```
TaskEntity + TaskDao + LwqDatabase     :core:database   只认识 SQL
Task + Importance + TaskFilter         :core:data       只认识语义
TaskRepository (接口 + Room 实现)       :core:data       唯一的写入口
TaskListViewModel                      :feature:tasks    只认识 StateFlow
```

`Task` 与 `TaskEntity` **有意分开**：实体可以为了同步自由加列，而列表页/详情页只面对领域模型，屏幕上不会出现 Room 类型。

**列表是 (filter, query) 的单一派生流**：切 tab 与打字都是把同一条 Flow 指向另一个 DAO 查询，不存在"重新加载"这条会和别处打架的路径。搜索激活时**忽略当前 tab**（搜一个词就是搜这个词，不是"这个词在今天的部分"）。`stateIn(WhileSubscribed(5_000))` 让旋转屏幕不重开查询，页面真正离开才停。

**"今天"是设备时区的自然日**，不是从当前时刻往前推 24 小时——否则 00:30 到期的任务会算进昨天。

**排序用稀疏整数**：新行 = `MAX(sortOrder) + 1024`；拖拽只写被拖那一行，取新位置前后邻居的中点；只有间隙耗尽（相邻差 < 2）才整体重排成 `index * 1024`。代价是一次拖拽一条 UPDATE，而不是整表重写。**前提是行等高**（`TaskRowHeight = 64dp`），因为落点算的是 `startIndex + round(dragOffset / rowHeight)`；标题因此在列表里单行截断，全文在详情页看。

**软删是真删的替代**：`deletedAt` 非空即隐藏，行留着当同步墓碑。所有查询都显式带 `deletedAt IS NULL`（没用 Room `@View`，为了把条件写进能直接读到的地方）。`purgeDeletedBefore` 已备好但还没人调用。

**没有 `fallbackToDestructiveMigration()`**：弄丢用户的待办必须是明确动作，所以每次升版本都要配 Migration，schema 导出到 `core/database/schemas/` 一起入库。

### 构建工具链（Room + KSP）

| 组件 | 版本 | 说明 |
|---|---|---|
| `androidx.room` | 2.8.5 | runtime 走 `api` 暴露给 `:core:data`，compiler 只挂 `ksp` |
| KSP | 2.3.14 | **2.3.0 起版本号与 Kotlin 解耦**，不再是 `<kotlin>-<ksp>` 格式；实测可在 Kotlin 2.4.21 下运行 |

实体/DAO 改动后如果 KSP 没重新跑，`TaskDao_Impl` 会是旧的——症状是运行期 `IllegalStateException: Method not found`。改 DAO 后确认 `:core:database:kspDebugKotlin` 真的执行了。

### 导入导出（文件格式）

`TaskTransfer`（`:core:data`）把任务列表写成单个 JSON，`TaskRepository.exportJson/importJson` 负责取数与落库，`feature:settings` 的两个 SAF 入口负责选文件。

用平台自带的 `org.json`，不引 kotlinx.serialization：一个文件格式不值得为整个 data 模块引入编译器插件与生成的序列化器。

三条设计约束：

1. **文件里没有 id**。导入时一律由数据库重新分配主键，否则把同一个文件导进第二台设备就会撞上本地已有的行。
2. **去重键是 (标题, 截止时间)**，不是内容哈希。用户心里"同一件事"是它的名字和什么时候到期，备注或重要度改过仍然是同一件。同一文件内重复出现也按同一规则去掉，所以连导两次不会翻倍。
3. **`org.json` 的两个默认值都是坑**：`optString()` 对 JSON null 返回字面量 `"null"`，`optLong()` 返回 0。两者都会静默产生脏数据，所以全部读值都过一层 `stringOrNull` / `millisOrNull`。

导出的行**不含软删墓碑**：这是给人用的数据副本，不是数据库备份。`sortOrder` 也不导出——导入时按到达顺序重新分配，所以"导出再导入"会保留相对顺序但重置间距。

## 3.4 日历工具与系统日历（M4）

日历是工具箱里的第一个正式工具，同时过渡期仍占着主栏第 1 格。它有两层要分开看：**日历自己的视图**（`:feature:calendar`）与**系统日历的边界**（`:core:calendar`）。

### 视图：一个月只查一次

月视图与日视图共用 `CalendarViewModel`，按"当前月"查一次 `TaskRepository.observeDueBetween(月初, 下月初)`（`to` 为开区间，跨月边界不重不漏）。**日视图不另开查询**——从网格点进去的日子一定落在当月，共用一份列表意味着网格上的点和日视图里的行不可能互相矛盾。

当前月份存在进程级的 `CalendarMonthStore`，不在 ViewModel 里：日历有两条 route（`calendar` 与 `toolbox/calendar`）就是两个 back stack entry，月份放进任一 ViewModel 会随着入口不同显示不同月份。这是 BACKLOG 第 5 节在工具箱落地时定下的硬规矩的第一次真实使用。

月视图用**点**而不是数字徽标：格子只有 48dp 宽，两位数会和日号抢位置，而月视图要回答的只是"这天有没有事"。

### 单向写入：只推不拉

`SystemCalendarGateway`（`:core:calendar`）是唯一碰 `CalendarContract` 的地方，四个动作：列可写日历、建事件、改事件、判事件是否还在。**不读系统日历的内容**——双向同步需要一套"用户在别的日历应用里改了这一行"的冲突模型，那是 M5 的题目。

这套接口是**阻塞**的（`ContentResolver` 本来就是），由调用方放到 IO 线程，所以 `:core:calendar` 不依赖协程。

### 幂等靠事件上的标记，不靠本地文件

同一条待办写两次不能变成两条事件。识别顺序：

1. `CalendarEventLinks`（`SharedPreferences`，`taskId -> eventId`）——本地兜底；
2. 事件自带的 **`CUSTOM_APP_URI = lwq://task/<id>`**——重装也还在；
3 都没有才算新建。

第 43 轮实测过这条链真的成立：删掉 `lwq_calendar_links.xml`、重启进程、再写一次，仍然是**更新 6 条**、provider 里仍是 6 行，`customAppUri` 全部保留。也就是说 MIUI 的日历 provider 不会丢掉未知列。本地映射存在的意义只是那些会丢列的 provider。

用 `SharedPreferences` 而不是 Room 表：这张映射丢了最多多写一条事件，而加一张表要付一个 schema 版本和一次迁移。

更新前必须 `eventExists`：用户在自己的日历应用里删掉过的事件，下次写入应该**重建**，而不是对着一个死 id 静默失败。

### 两条时间规则

**全天事件必须锚在 UTC 午夜。** `CalendarContract` 就是这么定义全天事件的，传本地午夜会让事件在东八区落到前一天。实测核对：2026-11-24 的任务写进去是 `dtstart=1795478400000`，正好是 11-24 00:00 UTC。

**定时任务保留原来的 instant**，不重新取整——事件落在应用认为到期的那一刻。没有时长字段，给 30 分钟。

### provider 会给资源键

MIUI 的本地日历返回 `calendar_displayName=calendar_displayname_local`、`account_name=account_name_local`（直接查 provider 取证过，不是我们的解析问题）。原样显示会被当成我们自己的 bug，所以 `SystemCalendar.label` 把"形如资源标识符"的值（全小写 + 数字 + 下划线）回退成「本地日历」，账号行同理隐藏。

### 权限

`READ_CALENDAR` + `WRITE_CALENDAR` 声明在 `:core:calendar` 的 manifest 里，**只在日历页点"写入"时请求**，不在启动时请求。这台 ROM 上弹一次对话框（"修改日历中的日程信息"）就把整组授予了——CALENDAR 是同一权限组。

写入浮层里的日历选择**不用 `LwqSelectRow`**：它开 `Popup`，在 Dialog 里等于再叠一个窗口。改成几行自绘的可点行，代价是四行代码，换来不碰那类窗口问题。

## 4. 主题层（S4 完成）

```
LwqTheme(skin, themeMode)          ← 唯一入口，页面不碰上游主题
├── themeMode.resolveDark(isSystemInDarkTheme()) → darkTheme
├── Miuix 分支    → MiuixTheme(ThemeController(Dark/Light))
└── Material3 分支 → MaterialTheme(darkColorScheme/lightColorScheme)
        ↓ 两支都发布
LocalLwqTokens (LwqColors / LwqShapes / LwqSpacing) + LocalLwqSkin
        ↓
LwqText · LwqButton · LwqCard · LwqIcon · LwqIconButton · LwqCheck · LwqFab
LwqTextField · LwqSearchField · LwqChips · LwqDialogSheet · LwqEmptyState
LwqNavigationBar · LwqNavigationRail
```

页面只用 `Lwq*` 组件，禁止直接 import `top.yukonga.miuix.*` 或 `androidx.compose.material3.*` 的可视组件——那样另一个皮肤下必然崩（缺对应上游主题）。`androidx.compose.foundation` 的原语（`BasicText`、`BasicTextField`、`LazyColumn`、`Canvas`）**不受此限**，它们是跨皮肤中性的。

**排版也走 foundation，不走上游 `Text`。** 第 29 轮把 `LwqText` 改成 `BasicText`：字号层级不属于皮肤差异（列表标题在两边必须一样大），而旧版本把 `style` 前向到 Material 分支、在 Miuix 分支直接丢掉，导致正文根本做不出层次。附带好处是不用去猜 Miuix `Text` 那十几个内联类打包参数的名字。同理 `LwqTextField` / `LwqSearchField` 建在 `BasicTextField` 上，只有文字与光标来自 foundation，外壳（颜色、圆角、焦点环）全是我们的。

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

### 浮层：`LwqDialogSheet` 与它的两个非显然的坑

所有浮层走 `LwqDialogSheet`（`Dialog` + `tokens.colors.elevated` + `hairline` 描边 + 自绘蒙层），`LwqSelectRow` 的下拉同源。**不要用 `Popup`**：Popup 只能画自己的卡片，压在同色卡片上会消失；也**不要用 `surfaceVariant` 当浮层色**（浅色下比卡片暗、深色下比卡片亮，方向相反）。

1. **平台的 dim 与自绘蒙层会打架。** `Dialog` 默认给背后窗口加 `FLAG_DIM_BEHIND`，那份 dim 由系统按自己的时钟淡出，与我们蒙层的 `reveal` 动画不同步——实测表现为 sheet 关闭后主界面**闪白约 1 秒**。修法是在拿到 `DialogWindowProvider` 的窗口后 `setDimAmount(0f)`，只留自绘那一层。
2. **Dialog 窗口持有输入焦点。** sheet 关闭、窗口销毁时，窗口会把焦点交给第一个可聚焦节点——在这个 app 里就是搜索框，于是键盘悬在列表上不收，看起来像"浮层没关掉"。只调 `FocusManager.clearFocus()` 没用（清完窗口又把焦点还回去），必须把焦点**显式交回**列表根节点：根 `Column` 加 `focusable()` + `FocusRequester`，关闭浮层时 `requestFocus()`。

内容区必须可滚动（`verticalScroll`）：键盘弹起后编辑浮层（标题 + 备注 + 两排 chips）比剩下的屏幕高，不滚动就只是把底部裁掉、够不着。

`imePadding()` 要加在 sheet 卡片上，否则键盘会盖住输入框。**副作用**：sheet 会随键盘上下移动，所以自动化测试里不能沿用"键盘未弹出时"的坐标——要么先收键盘，要么每次重新 `uiautomator dump` 取 `bounds`。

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

**`pointerInput` 的 block 只在 key 变化时重建，不是每次重组都重建。** 在里面直接读 `currentId`、回调或列表，等于把值冻结在创建那一刻——第 28 轮那个「球滑过去了页面不动」就是这么来的：启动时 block 捕获 `currentId = "tasks"`，之后切到设置页 block 不重建，拖回待办时 `items[target].id != currentId` 恒为 false，`onSelect` 被跳过。凡是长生命周期手势里要读的外部状态，一律 `rememberUpdatedState`。第 37 轮发现这条只落实了一半：`items` 本身仍是闭包捕获，而 key 只有 `items.size`——列表内容变了但长度不变时会读到旧列表，于是补了 `latestItems`。**按 size 做 key 不等于按内容做 key。**

**系统返回预览已关闭**（`android:enableOnBackInvokedCallback="false"`）。Android 14+ 的 predictive back 会让系统自己绘制返回预览，与 NavHost 的 pop transition 叠加成"旧页半透明压在新页上"的残留。要重新启用它，必须把动画改成跟随手势进度的 `SeekableTransitionState`，不能只是把开关打开。

验证手法（没有录屏工具时）：`settings put global animator_duration_scale 10` 会把 Compose 动画一起放慢，点击后延时截屏即可抓到过渡中间帧；验完记得把三个 scale 都恢复成 1。

## 5. 当前已知缺陷

1. ~~状态栏图标颜色与浅色背景冲突~~ —— S4 已修：`ApplySystemBarAppearance` 用 `tokens.colors.isLight` 设置 `isAppearanceLightStatusBars/NavigationBars`。
2. 液态玻璃只接了悬浮底栏——**而且只能接在这里**（第 38 轮证伪：页面内表面自引用崩溃、Dialog 跨窗口、Attached 无采样对象，见 3.1「玻璃只能挂在"被录制容器的兄弟位置"」）。API 26–32 的降级只有代码兜底、无对应设备可验；模糊开启时每帧录制整个内容层，滚动流畅度未量化——**adb 侧三条采帧路在这台 ROM 上全断**（`gfxinfo` 空表、`gfxinfo framestats` 无数据、`SurfaceFlinger --latency` 只回一行刷新周期），要量化只能上 Perfetto。折射**已挂到球与胶囊**，内阴影与 Vibrancy 也已接（第 34–36 轮，见 3.1「折射透镜」与「厚度与鲜度」），色散实测后默认关闭；按速度的拉伸与 fling 惯性见 3.1「速度与惯性」（第 37 轮）。剩余：重力感应高光未接——**卡在验证上，不是实现上**：库只暴露 `rememberTiltLight()`，它内部 `rememberDeviceTilt()` 订阅真实重力传感器，`LightSource` 构造私有（只有 `copy` 公开），没有可注入 `DeviceTilt` 的入口，倾斜时光斑动不动只能靠物理晃动设备判断，自动化做不到。
3. ~~`LwqButton` 建而未用~~ —— 第 29 轮起用于编辑浮层的保存按钮与详情页操作。
4. `featureRegistry` 仍然手写，未接 DI。
5. `LwqSettingsStore` 是进程级单例 + SharedPreferences，没有 ViewModel 隔离，也尚未与其他设置项统一。`LwqDatabase.get()` 与 `taskRepository(context)` 同样是无 DI 的单例，S6 一起换掉。
6. **平板尚未验证（按 YG 指示搁置，见 BACKLOG 第 2 节）。** `Expanded` 双栏与 Rail 皮肤切换只在手机上用 `wm size 3200x2436` 造宽屏验过，没有真实平板（25053RP5CC）数据；玻璃在 SDK 36 上是否同样工作也未验证。
7. ~~拖拽没有边缘自动滚动~~ —— 第 41 轮已修：`TaskListContent` 里的帧循环，手指进到离视口上下缘 72dp 内就滚，速度线性加速到 14dp/帧。**要点是把滚动量反向补偿到 `dragOffset`**（落点由它算出），并自己累加手指位置而不是读 `change.position`（被拖行带着 `translationY`，节点内坐标不是视觉位置）。
8. ~~截止时间没有日历选择器~~ —— 第 41 轮已修：`LwqMonthGrid`（可内联的月历）+ `LwqDatePickerSheet`（加 Dialog 外壳）。顺带拆掉了"远期日期显示成今天"的根因：状态从 `DueChoice` 四值枚举改成 `dueDate: LocalDate?`，快捷 chip 只是给它赋值，远期日期在 chips 里多一个只读项、摘要行如实显示。
9. ~~双栏模式下删掉被选中的条目，右侧停在"这条待办不存在"~~ —— 第 41 轮已修：`TaskDetailContent` 新增 `onDeleted`，两栏传 `{ selectedId = null }`，单栏回落到 `onBack`。
10. ~~搜索没有防抖~~ —— 第 41 轮已加 220ms（清空时不等待）。**没有量化证据**：adb 的定时精度与截图延迟分辨不出 220ms 的差别。
11. ~~键盘弹出时 `LwqDialogSheet` 内的点击全部失效~~ —— **第 42 轮已修**。根因：`DialogProperties(decorFitsSystemWindows = false)` 让窗口 edge-to-edge、靠 `imePadding()` 抬起卡片，在这台 ROM 上键盘一弹**整个窗口的触摸面就和绘制脱节**（判定方法：键盘在屏时点蒙层，连它都不响应 → 窗口级问题，不是控件级）。修法是让平台 resize 窗口：`decorFitsSystemWindows = true` + `dialogWindow.setSoftInputMode(SOFT_INPUT_ADJUST_RESIZE)`。**代价**：窗口不再覆盖状态栏，蒙层少了顶部约 70px（深色看不出，浅色是顶层一条亮带；实测状态栏区域仍是页面原色 `#F7F7F7`，未被压暗）。**不要把它改回 false**——那会静默地把所有浮层的点击重新弄坏。
12. `LwqTextField` 用的是 `BasicTextField` 的旧重载，编译期有 deprecation 警告；迁移到 `TextFieldState` 会牵动编辑器全部状态管理，留到需要 IME 组合输入优化时再做。

## 5. 构建

```powershell
$env:JAVA_HOME="E:\Android Studio\jbr"
$env:GRADLE_USER_HOME="D:\codex\.gradle-home"
.\gradlew :app:assembleDebug
```

工程内已生成 wrapper（Gradle 9.6.1），版本统一在 `gradle/libs.versions.toml`。SPIKE 工程在 `spike/probe`，独立构建，不参与本工程。
