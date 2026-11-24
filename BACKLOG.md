# lwq的宝库 · 待办清单

> 这份文件只放**还没做的事**。做完的进 [PROGRESS.md](PROGRESS.md)，架构层面的约束与坑进 [ARCHITECTURE.md](ARCHITECTURE.md)。
> 每条都写清楚：为什么做、怎么算做完、被什么卡住。没有这三样的条目是愿望，不是任务。

---

## 1. 网络：中国大陆可达的下载源

**为什么**：这台机器访问 Google 的 Maven 路径会 TLS 握手失败，而 Gradle 对挂死的 socket 读既不报错也不超时——一次 `:core:database:compileDebugKotlin` 曾经静默卡死 15 分钟，daemon 日志一行不涨。不把下载源固定到可达的镜像上，构建能不能过就是运气。

**已完成**

| 通道 | 用的源 | 状态 |
|---|---|---|
| Maven 依赖（androidx / Room / KSP / AGP） | 阿里云 `repository/google` + `repository/public` | 主工程 `settings.gradle.kts` 与 `spike/probe` 都已改，镜像优先、官方留后备 |
| Gradle 发行包 | 腾讯 `mirrors.cloud.tencent.com/gradle` | `gradle/wrapper/gradle-wrapper.properties` 已改；实测官方 2.6s vs 镜像 53ms |
| Android SDK（平台 / build-tools） | 官方 `dl.google.com/android/repository` | **实测可达（97–412ms），不改**；只有 `/dl/android/maven2/` 那条路径失败 |

**怎么算做完**：`./gradlew :app:assembleDebug` 在一台**没预热过依赖缓存**的机器上也一次通过，不出现长时间的静默等待。

**余项**

- [ ] **冷缓存全链路复验**：清掉 `GRADLE_USER_HOME` 后用 `gradlew` 从零构建一次，确认没有任何一步退回官方源卡住。（当前缓存已经热了，热缓存不能证明镜像配对了。）
- [ ] **SDK 源兜底**：如果哪天 `dl.google.com/android/repository` 也不通了，腾讯有 AndroidSDK 镜像（实测 `mirrors.cloud.tencent.com/AndroidSDK/repository2-3.xml` 265ms 可用）。需要时在 `local.properties` 之外配代理或预装平台。
- [ ] **换网络环境要复核**：镜像优先级是按"本机在国内网络"这个前提定的。换公司/换网络后先跑一次上面那个探针脚本，不要假设结论还成立。

---

## 2. 平板验证（25053RP5CC）—— **已搁置**

**为什么搁置**：设备当前既没插线也没开无线调试（`adb devices` 只有手机 `9f0b9bce`，`adb mdns services` 无广播）。这一步只能人工把设备连上，没有替代路径。

**搁置期间的可信度**：`Expanded` 双栏是在手机上用 `wm size 3200x2436` 造出 ≥1000dp 宽度验的——布局、Rail、选中联动、右侧详情都正常。没验到的是**真实平板的物理特性**：大屏下的字号与留白比例、SDK 36 上液态玻璃是否同样工作、横竖屏切换。

**恢复条件**：平板连上 adb（开发者选项里需手动开「USB 安装」）。

**怎么算做完**：重装最新 APK，验 Expanded 双栏 + 新设置结构 + 自绘浮动底栏（胶囊仍按 `TabWidth × tab 数` 居中、不铺满）+ 玻璃在 SDK 36 的表现，结果记进 PROGRESS。

---

## 3. 待办导入导出 —— **已落地（第 30 轮）**

**为什么**：现在数据只活在这台设备的 `lwq-vault.db` 里。卸载重装、换机、或者只是想让 YG 在电脑上看看，都没有出口。WebDAV 同步（M5）解决的是"多端持续同步"，但它不能替代"我就要一个文件"。

**范围**

- 导出：全部任务（含已完成、含软删墓碑？**不含墓碑**——导出是给人用的，不是备份镜像）写成单个 JSON 文件，落点由用户通过系统文件选择器决定。
- 导入：读同一个格式，逐条插入为新任务；**忽略文件里的 id**，由数据库重新分配，避免撞上本地已有行。
- 去重：同 `title` + 同 `dueAt` 且都未完成 → 跳过。宁可少导入也不要制造一堆重复条目，用户分不清哪条是哪条。
- 结果要说清楚：导入了多少条、跳过多少条、失败在哪。

**格式**（`org.json`，零新依赖）

```json
{
  "format": "lwq-vault.tasks",
  "version": 1,
  "exportedAt": 1795503260728,
  "tasks": [
    { "title": "...", "notes": "...", "dueAt": null, "allDay": true,
      "importance": 0, "reminderAt": null, "rrule": null,
      "doneAt": null, "sortOrder": 1024,
      "createdAt": 0, "updatedAt": 0 }
  ]
}
```

**入口**：设置页新增「数据」分组（导入 / 导出两行）。放在设置而不是待办页，因为这是全局数据操作，跟当前列表/筛选无关。

**怎么算做完**：真机上导出一个含 3 条任务的文件 → 清空数据 → 导入 → 三条都回来且顺序一致；同一个文件再导入一次 → 全部被去重跳过；导入一个手工改坏的文件 → 有明确错误提示而不是崩溃。

**已落地**：`core:data/TaskTransfer.kt`（编码/解析）+ `TaskRepository.exportJson/importJson`（去重与重排 id）+ `feature:settings/DataTransferSection.kt`（SAF 两行入口）。真机验过：导出 5 条 → 删 1 条 → 导入恢复 1 条并跳过 4 条 → 再导入全跳过；非法 JSON 与"合法但不是本应用格式"各有明确错误提示，均无崩溃。

**剩余**

- [ ] 冲突策略在 M5 同步接入后重新审视：那时导入应该走与同步同一套合并逻辑，而不是现在的"跳过重复"
- [ ] 导出不含 `sortOrder`（导入时按到达顺序重新分配）；要"原样恢复顺序"就得把它加进格式并升 `version`
- [ ] 没有自动备份，只能手动导出。真正的兜底要么等 M5 同步，要么加一个定期写入固定 SAF 目录的机制
- [ ] 去重键是 (标题, 截止时间)，对"改了标题的同一件事"无能为力——文件名/内容哈希都不是更好的选择，这条需要真实的用户冲突数据才能定

---

## 4. 液态玻璃的实现（自研 AGSL 折射）—— **已落地（第 34 轮）**

**为什么做**：现在的玻璃完全由 `miuix-blur` 黑盒决定——采样、模糊、染色都是库的参数，我们只能调 tint 和描边。想要但拿不到的质感有四件：球内的折射/放大、按下去时透镜鼓胀、快速拖动时的速度拉伸、跟重力走的边缘高光。

**能力更正（重要，先看这条）**

此前 `ARCHITECTURE.md` 缺陷清单里写"球内折射/放大概念做不到，库不提供"。**这个结论是错的**，第 31 轮用 `javap` 拆 `miuix-blur:0.9.4` 取证后更正：

```kotlin
// top.yukonga.miuix.kmp.blur.BackdropEffectScopeKt
fun BackdropEffectScope.runtimeShaderEffect(
    key: String,
    shaderString: String,
    uniformShaderName: String,
    configure: RuntimeShader.() -> Unit,
)
```

已被录进 `GraphicsLayer` 的 backdrop 会绑定成 `uniform shader content`，也就是说**可以直接往玻璃里注入自研 AGSL**。同一个包里还有 `colorControls()`（对比度/饱和度，即参考实现里的 vibrancy）、`blur()`、`progressiveBlur()`、`noiseDither()`、`effect(RenderEffect)`。还有 `RuntimeShaderCache.obtainRuntimeShader(name, source)`。

结论：**缺的不是能力，是实现。** 之前"做不到"的判断把"库没有现成透镜效果"误当成"库不允许写自定义效果"。

**参考实现**

InstallerX-Revived 的 `ui/library/liquid/`（Apache 2.0，改编自 [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)），4 个文件约 440 行：

| 文件 | 行数 | 作用 |
|---|---|---|
| `Lens.kt` | 226 | 圆角矩形折射透镜 shader（含 7 采样色散），核心 |
| `InnerShadow.kt` | 154 | 内阴影（离屏合成） |
| `CombinedBackdrop.kt` | 43 | 把两个 backdrop 串成一个采样源 |
| `Vibrancy.kt` | 18 | 饱和度增强（contrast 1.0 / saturation 1.5） |

**算法要点（照这个写就够了）**

1. **圆角矩形 SDF**：`sd = length(max(abs(p) - (half - r), 0)) - r`，内负外正边界为 0。四角不同半径按象限选。
2. **只有边缘带折射**：`-sd >= refractionHeight` 的像素**原样输出**（省算力，也是静止时几乎零成本的原因）。
3. **圆弧剖面**：`circleMap(x) = 1 - sqrt(1 - x²)`，带内最外沿位移最大、向内衰减到 0。
4. **方向取 SDF 梯度**（边缘法线），所以是把背景往里"吸"。
5. **`depthEffect`**：梯度再叠一个从中心向外的径向分量，折射才像凸透镜而不是斜切。
6. **色散 = 7 次采样**（红/橙/黄/绿/青/蓝/紫）＋ 通道权重表；强度正比于 `x*y`，所以彩虹只出现在四个角、沿中轴线衰减为 0。这是全套里最贵的一步，**只在按压态启用**。
7. **参数乘以按压进度**：静止时 `refractionHeight = 0`，`lens()` 直接 return，shader 根本不跑。

**落到本项目**

- 新文件 `core/designsystem/.../glass/LwqLens.kt`：`BackdropEffectScope.lwqLens(refractionHeight, refractionAmount, depthEffect, chromaticAberration)` + 两段 AGSL 字符串（带/不带色散）。
- 接线点：`Modifier.lwqGlassSurface` 里现在固定调用库的模糊效果，改成接受一个可选的 effects lambda；球的路径传 `lwqLens(...)`，胶囊仍走原样。
- 按压进度：`LwqFloatingNavBar` 的球现在只有拖动状态，需要引入 `pressProgress`（`Animatable` 0→1），静止时保持 0 以保证不跑 shader。
- 速度拉伸：拖动速度已有（`detectHorizontalDragGestures` 可算），按参考实现 `scaleX /= 1 - v*0.75`、`scaleY *= 1 - v*0.25`。
- 重力高光：`miuix-blur:0.9.4` 自带 `sensor/DeviceTilt` + `highlight/GlassStroke*`（这正是当初不肯升 0.9.5-beta 的原因），接上即可，不用自己读传感器。

**已知坑（都来自参考实现与我们的实测）**

- `padding` 必须 ≥ `refractionAmount`，否则边缘会采到图层外的透明像素，出现一圈黑边。
- 所有尺寸 uniform 都要除以 `downscaleFactor`，否则降采样一档折射半径就翻倍。
- 形状必须是 `CornerBasedShape` 才拿得到四角半径；我们的胶囊和球都是 `RoundedCornerShape`，满足。
- backdrop 的采样坐标是**屏幕空间**，浮层自身动画时要靠库反推 transform——这点 0.9.4 已经处理，不要自己再算一遍。
- 色散 7 次 `content.eval` 只在按压态开，别给胶囊底座也开。

**验收标准**

按压球时背景被"吸"进球里、松开回弹自然；`animator_duration_scale=10` 抓中间帧能看出折射带；玻璃关闭 / M3 皮肤 / API<33 三条降级路径仍退回纯色（`isRuntimeShaderSupported()` 守卫）；连续拖动 30 次无掉帧报告、无 `logcat` 报错。

**成本与风险**

~250 行新代码 + AGSL 调试（shader 编译错误只在运行期暴露，`RuntimeShader` 抛的异常不走编译期）。主要风险是 GPU 开销与低端机表现，所以必须保留现有的"启用模糊"总开关作为逃生门。

**落地结果（第 34 轮）**

`glass/LwqLens.kt` 新增：`LwqLensSpec`（公开，纯数据）+ `BackdropEffectScope.lwqLens()`（internal）+ 两段 AGSL（无色散 / 7 采样色散）。`Modifier.lwqGlassSurface` 多了一个可空的 `lens` 参数，球在拖动时挂上它。

- 实际参数：带 `16dp`、位移 `22dp`、`depthEffect = true`、色散 `0.5 × 进度`。比参考实现（56dp 球用 10/14）更强，因为本应用深色页面几乎没有对比度，位移没有东西可搬。
- 折射进度绑的是**拖动**而不是按压：`detectHorizontalDragGestures` 的 `onDragStart` 在超过触摸阈值后才触发，用它驱动正好能让"弯折淡出"与"球回弹"同一时刻发生。静止时进度为 0 → spec 为 null → 修饰符链不变、shader 不跑。
- **两个参数必须随进度让位，否则折射白做**：球的 tint（浅色 0.90 / 深色 0.30）和 sheen 都画在折射结果**之上**。实测浅色下 0.90 的白底把折射完全盖住，改成 `0.90 → 0.50`、sheen `×0.4` 之后才看得见。物理上也说得通：被挤压的液体本来就该更通透。
- 验证方法：`wm size 1120x1000` 把页面压矮，让列表行正好落在球下面（`1120x1100` 也行），然后 `motionevent` 按住不动截图（A 组）与拖动中截图（B 组）对比——静止是干净白圆，拖动时左边缘有内容被拉出的弧线。**在满屏 2436px 的空白页面上什么都看不见**，因为球下面是空的，位移无内容可搬。

**第 35 轮修正：上面那段"实际参数"与部分结论已被推翻，以这里为准**

拿到上游源码（`wxxsfxyzm/InstallerX-Revived` 的 `ui/library/liquid/`）逐条对照后查出三处实质错误，第 34 轮的"能看见弧线"是在错误的几何上凑出来的：

| 项 | 第 34 轮 | 正确做法 |
|---|---|---|
| `size` uniform | 直接用 `scope.size` | **必须除以 `downscaleFactor`**；漏了 SDF 半宽高翻倍，带落到可见边缘外 |
| shape 中心 | `centered = coord - size/2` | **`(coord - padding) - size/2`**；padding 会让 shader 坐标空间每边多一圈 |
| 位移方向 | `amount` 传正值（向外采样） | **传负值**（向内采样）才是"边缘放大"；正号是挤压/拖影 |
| 四角半径 | spec 里手传 `cornerRadius` | **从 `BackdropEffectScope.shape` 读**（`CornerBasedShape`），否则形状一改就脱节 |
| 球参数 | band 16dp / amount 22dp | band 12dp / amount 14dp（上游按 56dp 球 10/14 的比例） |
| tint 让位 | 0.90 → 0.50 | 0.90 → **0.30**（0.50 时仍读作"白盘子上有一块污"） |
| blur | 固定 12dp | **随进度降到 3dp**：背景被糊平后，位移搬的是一片灰，等于白做 |

结论：**参数不是越大越明显**。位移一旦超过半径，采样点整个越出表面，球内被刷成旁边的空白，比不开还平（实测 30/40 就是这种结局）。

**剩余**

- [x] ~~胶囊本身还没挂 lens~~ —— **第 35 轮已挂**：常驻 `CapsuleLens`（band 12dp / amount 10dp / `depthEffect=false` / 无色散）。参考实现的 24dp 不能用在这里：胶囊只有 58dp 高，上下各一条 24dp 的带会把中间压成 10dp 平地，正是要避免的"波浪"。深色裁剪放大能看到右端圆角处的内容柔化，但低对比背景下肉眼几乎不可见——**胶囊这一项还缺一次"真实内容压住底栏"场景的复核**。
- [x] ~~色散是否值得 7 次采样~~ —— **第 36 轮实测结案：不值得，已关**。同手势同位置，`chromaticAberration` 0.5 vs 0 逐像素对比：平均差 0.07/255、最大 8.7、9900 个采样点里只有 3 个超过阈值 6。原因是结构性的：强度正比于 `x*y`，峰值在四角，而四角正是折射位移最大的地方（split 落在已糊的像素上），白底上 7 个 tap 读回同一个白。能力保留在 `LwqLensSpec` 与 shader 里，默认 0。
- [x] ~~速度拉伸目前只有位移拉伸~~ —— **第 37 轮改成按速度**：`uptimeMillis` 算真实 px/s，6 格/秒为满量程，`scaleX = 1 + 0.35×s`、`scaleY = 1 - 0.15×s`。实测快速甩 275px 宽（基线 204），慢速拖仍近正圆。
- [ ] 重力感应边缘高光：**卡在验证上，不是实现上**。`miuix-blur:0.9.4` 只暴露 `rememberTiltLight()`，它内部 `rememberDeviceTilt()` 订阅真实重力传感器；`LightSource` 的构造是私有的（只有 `copy` 公开），**没有可注入 `DeviceTilt` 的入口**。倾斜时光斑动不动，只能靠物理晃动设备判断，自动化验证做不到。要做的话：先接上，再由人工晃动确认一次，并把"未自动验证"写进当轮日志。
- [x] ~~**InnerShadow（内阴影）没移植**~~ —— **第 36 轮已搬**：`glass/LwqInnerShadow.kt`（`Modifier.lwqInnerShadow(shape) { shadow }`，offscreen layer + `BlendMode.Clear` 挖内圈）。关键结论：**offset 必须与 sheen 反向**。第一版照上游默认写 `(0, +5dp)`（暗带在顶缘），实测顶缘内侧只从 `#64` 掉到 `#58`——因为胶囊 sheen 就在顶部，两者抵消。改成 `-6dp` 让暗带落底缘，球与胶囊的立体感才出来。
- [x] ~~**Vibrancy（饱和度）没接**~~ —— **第 36 轮已接**：`lwqGlassSurface` 新增 `saturation` 参数（默认 1.5，`1f` 关闭），走库的 `colorControls(brightness, contrast, saturation)`，位置在 `blur` 之后、`lens` 之前。理由：模糊是低通，天然把颜色拉向邻域均值，不提回来就像透过雾。

**其它玻璃善后（与前四项独立）**

- [ ] **让 FAB 真的有东西可采（改布局前提，不是改采样方式）**：第 39 轮证明嵌套 backdrop 不崩溃，但列表用 `contentPadding.bottom = inset + 96dp` 刻意避开 FAB，行永远不滚到它下面，玻璃无对象。要让它成立必须改交互：把「新建」从右下角 FAB 改成**列表内联的浮动工具条**，或允许最后几行滚到 FAB 下方（去掉底部留白，让 FAB 覆盖内容）。代价是内容会被遮挡、需要新的留白策略。**这是布局决定，不是渲染决定**，做之前先定交互。

- [ ] **胶囊常驻 lens + 内阴影的帧耗时没量测**：胶囊每帧跑折射 shader（264×58dp），内阴影每帧还要录一个 offscreen layer 再模糊一次。**adb 侧三条采帧路在这台 ROM 上全断**（第 36 + 38 轮实测）：`dumpsys gfxinfo` 是 `Total frames rendered: 0`、`gfxinfo framestats` 表头后无数据、`SurfaceFlinger --latency` 无论静止还是滚动中只返回一行 `8333331`（120Hz 刷新周期），`--latency-clear` 之后再滚也一样。下次只能上 Perfetto（`perfetto -c category=gfx` + trace_processor 解析）或用高速摄像，或者干脆在低端机上体感对比。**没有数字就不要写数字。**
- [x] ~~拖动 fling 惯性~~ —— **第 37 轮已做**：松手速度 ≥1.5 格/秒时先 `animateDecay(frictionMultiplier = 4f)` 滑行，clamp 回边界再吸附。注意**速度单位是"格/秒"**，摩擦系数必须按这个量纲定；照搬列表滚动的像素手感会让球滑好几秒。另：`splineBasedDecay` 在当前 BOM 的 animation-core 里解析不到，用的是 `exponentialDecay`。
- [ ] **玻璃扩到别的表面——三个目标各有一条硬障碍（第 38 轮逐个试过）**：
  - **页面内的表面（FAB / 卡片）**：第 38 轮发现"采样外壳的 backdrop"会自引用崩溃（`prepareTreeImpl` 递归 500+ 帧到 native 栈溢出）；第 39 轮试了出路——**给列表单独录一份 backdrop、让 FAB 成为它的兄弟，技术上成立、不崩溃**。但产品上不成：列表用 `contentPadding.bottom = inset + 96dp` 刻意避开 FAB，行永远不滚到它下面，FAB 采到的永远是同一片均匀卡片，玻璃看不出任何效果。**"能不能采到"和"有没有东西可采"是两件事。** 真要做，前提是让内容真的从那个表面下经过（改成列表内联的浮动工具条），而不是继续在采样方式上打转。
  - **`LwqDialogSheet`（Dialog）**：跨窗口。Dialog 内容绘制在独立 Window 里，主窗口的 `GraphicsLayer` 不在它的绘制树中，坐标反推也拿不到；要做得走 `PixelCopy` 截屏，性能与隐私代价都不值得。
  - **`Attached` 底栏**：不浮在内容上。贴底样式的页面内容不会从它下面穿过，玻璃没有采样对象，做出来与纯色几乎无差别（第 27 轮量过：纯黑页面上模糊与纯色的亮度差 3%）。

---

## 5. 工具箱（Toolbox）—— 多功能容器 —— **已落地（第 40 轮）**

**为什么**

现在的模型是"一个功能 = 一个 Gradle 模块 = 一个主底栏 tab"。对少数核心功能（待办、设置）这是对的，但 YG 的意图是**还会有很多彼此不相关的小功能**，日历计划表只是第一个。照这个模型，每加一个功能就要多一个底栏图标（底栏放不下五个以上）、多一个模块、多两处注册。

需要第二层容器：主栏上只有一个「工具箱」，工具都住在里面。

```
主栏（FeatureEntry）      待办 · 工具箱 · 设置
                                 ↓
工具箱内部（ToolEntry）    日历 ·（以后：计算器、单位换算、二维码、白噪音…）
```

**第二层契约**（放 `:core:feature-api`，与 `FeatureEntry` 同处——两者都是"给 `:app` 装配用"的契约，不该散落）

```kotlin
interface ToolEntry {
    val id: String                    // 工具箱内唯一，也是它的 route 段
    val title: String
    val description: String           // 工具箱列表里的副标题：这工具是干什么的
    val icon: ImageVector
    val order: Int
    val immersiveRoutes: Set<String> get() = emptySet()   // 工具自己的二级页
    fun registerGraph(builder: NavGraphBuilder, navController: NavHostController)
}
```

与 `FeatureEntry` 的差异都是必要的：没有 `placement`（工具不进主栏），多一个 `description`（网格卡片要告诉用户这工具做什么）。

**装配（关键：不新增任何模块依赖边）**

`:feature:toolbox` **不认识任何具体工具**，只接收 `List<ToolEntry>`：

```kotlin
// :app —— 和现在收集 FeatureEntry 完全同构
val tools = listOf<ToolEntry>(CalendarTool())
featureRegistry = listOf(
    TasksFeature(),      // order 0
    CalendarFeature(),   // order 1 —— 过渡期保留
    ToolboxFeature(tools), // order 2
    SettingsFeature(),   // order 9
)
```

于是 `feature:calendar` 仍然只依赖 `core:*`，**不需要**依赖 `feature:toolbox`——现有的"feature 之间不许互相依赖"规则一个字都不用改。这是本设计成立的前提，别用"工具箱直接 import 各工具"的办法走捷径。

**路由**

| 目的地 | route |
|---|---|
| 工具箱列表 | `toolbox` |
| 单个工具 | `toolbox/<toolId>` |
| 工具的二级页 | 工具自己注册，必须带 `toolbox/<toolId>/` 前缀 |

⚠️ 前缀不是可选的：现在所有 route 都是扁平字符串，一个叫 `settings` 的工具会直接和主 feature 撞车。

**沉浸路由**：`ToolboxFeature.immersiveRoutes = tools.flatMap { it.immersiveRoutes }`，由它统一往上报。`:app` 现有的聚合（`featureRegistry.flatMap { it.immersiveRoutes }`）不需要改。

**UI**

工具箱列表用 **2 列网格**（`LwqCard` + 图标 + 标题 + 描述）。不用列表——列表读起来像设置页，网格才像工具箱；工具少时两列也不会显得空。

工具进去之后自己画标题栏，工具箱**不提供统一 AppBar**：日历那种顶部要放月份切换器的工具，跟容器提供的固定标题栏必然打架。

**日历怎么搬**

`CalendarFeature`（现为主栏 tab，`order = 1`）**过渡期原样保留**，同时新增一个 `CalendarTool : ToolEntry`（`order = 0`，`id = "calendar"`，route 为 `toolbox/calendar`），两者渲染**同一个** `CalendarScreen`。工具箱占 `order = 2`，不等于"日历让位"——四个 tab 并存，撤不撤主栏那个以后再定。

`:feature:calendar` **保留为独立模块**，不并进 toolbox：M4 它要碰 `CalendarContract`、月/日视图、运行时权限，体量会远超一个"小工具"，独立模块才留得住它的边界。

**准入标准（防止工具箱退化成垃圾桶）**

- 工具必须自包含：不读写待办数据、不依赖其他工具。
- 工具需要共享能力（设置、数据库、主题）时，只能通过 `:core:*` 拿。
- 工具超过约 1500 行、或需要自己的依赖时，才拆成独立 Gradle 模块；在那之前同一模块内按 `tool/<name>/` 分包足够。

**怎么算做完**

1. 主栏变成「待办 · 工具箱 · 设置」，日历从主栏消失。
2. 工具箱网格里能看到日历，点进去可用（先仍是占位页也行）。
3. 再加一个"示例工具"（哪怕只显示一行字），验证扩展成本 = **一个 `ToolEntry` 实现 + registry 加一项，不改任何既有代码**。
4. 工具声明的 `immersiveRoutes` 生效：进它的二级页时底栏隐藏。
5. 两皮肤 × Compact/Medium/Expanded 都不错位。

**已定的三件事（YG 第 33 轮拍板）**

| 问题 | 结论 |
|---|---|
| 工具箱放哪 | **主栏第三格**。序号：待办 `0` · 日历 `1` · 工具箱 `2` · 设置 `9` |
| 日历要不要从主栏撤 | **先过渡**：日历暂时两边都在（主栏一个 tab + 工具箱里一个入口），撤不撤以后再定 |
| Expanded 下是否分栏 | **待定**。实现时先按「网格铺满、点进去整页」做，留 TODO 等真实平板数据再定 |

⚠️ 过渡期有个必须绕开的坑：**日历会同时有两个身份**——`CalendarFeature : FeatureEntry`（主栏 tab，route `calendar`）和 `CalendarTool : ToolEntry`（route `toolbox/calendar`）。两条 route 各自合法（Navigation 不允许同一个 route 注册两次，所以不能共用一条），但它们会对应**两个独立的 NavBackStackEntry**。占位页无所谓；一旦日历有状态（当前月份、选中的日期），从主栏进和从工具箱进就会各自一份。

因此过渡期就定下一条硬规矩：**日历的滚动/选择状态一律放 ViewModel 或数据层，按"当前月份"从数据库查，不许 remember 在 composable 里**。这样两个入口看到的永远是同一份事实，以后撤掉主栏那个 tab 时也不用迁移状态。

**主栏变四项的连锁反应 —— 已解决（第 40 轮）**

第 26 轮 YG 专门要求过浮动胶囊"收窄、不要铺满整屏"，当时定的公式是 `TabWidth(88dp) × tab 数`，上限 `maxWidth - 2×16dp`。手机可用宽 373dp → 上限 341dp：

| tab 数 | 88dp × n | 结果 |
|---|---|---|
| 3 | 264dp | 药丸形，正常 |
| **4（加了工具箱）** | **352dp** | **超上限，退化成铺满 341dp** |
| 5 | 440dp | 同样退化，且更挤 |

已改成**先算每格**：`tabWidth = min(88.dp, 可用宽 / tab 数)`，胶囊 = `tabWidth × n`。

```kotlin
val available = maxWidth - NavBarHorizontalMargin * 2
val tabWidth = minOf(TabWidth, available / items.size)
val capsuleWidth = tabWidth * items.size
```

**三 tab 时这是恒等变换**（88 < 341/3 = 113.7），所以第 26–28 轮那套既有几何（球心、吸附点、玻璃宽度）一格没动——这正是选它而不是"把 `TabWidth` 降到 80dp"的理由：后者会改动已验证过的三 tab 布局。四个 tab 实测每格 85.3dp、总宽 341dp，胶囊两边仍留 16dp，**没有退化**。

Medium / Expanded 用的是竖排 Rail，四个格子本来就不构成问题。

**怎么算做完（第 40 轮结果）**

1. ✅ 主栏变成「待办 · 日历 · 工具箱 · 设置」，工具箱排在第三格（tab 中心 176 / 432 / 688 / 944）。
2. ✅ 工具箱网格里能看到日历，点进去可用；它和主栏那个日历 tab 渲染同一个 `CalendarScreen`。
3. ⚠️ **"第二个工具"仍然没加**：扩展成本还是推理（一个 `ToolEntry` + 一行 registry）。第 43 轮能证到的是更弱但同向的一条——日历**自己长出二级页**（`toolbox/calendar/day/{date}`）时，`:feature:toolbox` 与 `:app` 的 `toolEntries` 一行没改。真正要证"加一个工具只花一行"，得等下一个真工具，别为空证而塞一个假工具。
4. ✅ **工具的 `immersiveRoutes` 已实测**（第 43 轮）：日历日视图两条入口都声明了沉浸路由，`toolbox/calendar/day/{date}` 进入后底栏确实隐藏。**过程中发现这条链路此前是死代码**：`:app` 拿折叠后的 `currentId`（`toolbox`）去比集合，永远不命中，已改用原始 route——详见 ARCHITECTURE 3.2。
5. ✅ 两皮肤 × Compact/Medium/Expanded 都不错位；Expanded 下不分栏（留 TODO 等真实平板数据）。
6. ✅ 撤主栏日历 tab 这件事没做，等 YG 再定。

**落地结果（第 40 轮）**

- `:core:feature-api/ToolEntry.kt`：契约 + `ToolboxRoute` 常量 + `toolRoute(id)` 构造器（前缀强制）。
- `:feature:toolbox`：`ToolboxFeature(tools)` 只依赖 `:core:feature-api`，2 列网格，`immersiveRoutes` 自动聚合。
- `:feature:calendar`：新增 `CalendarTool`，与 `CalendarFeature` 并存。
- `:app`：`toolEntries` 装配 + 四项 `featureRegistry`；**`toolbox/*` 路由在算 `currentId` 时折回 `toolbox`**（否则进工具页后四个 tab 全不选中、球跳回第一格）。
- 实际成本与预估接近：契约 60 行、toolbox 模块约 180 行、日历 25 行、`app` 20 行。

---

## 6. 功能路线（按里程碑）

- **M2 收尾** —— **四项全部完成（第 41 轮）**
  - [x] ~~拖拽的边缘自动滚动~~ —— 帧循环 + 滚动量反向补偿 `dragOffset`；实测拖到列表下缘时列表自动滚动、被拖行跟随手指。
  - [x] ~~截止时间的日历选择器~~ —— `LwqMonthGrid` 内联月历；远期日期不再冒充"今天"，实测 28 号存成"4天后"。
  - [x] ~~双栏模式下删掉选中条目后清空右侧选择~~ —— `onDeleted` 回调；实测右侧变回「选一条待办」。
  - [x] ~~搜索防抖~~ —— 220ms，清空不等待。**没有量化证据**（adb 定时精度不足）。
  - [x] ~~从四项里新发现的一条：键盘弹出时 `LwqDialogSheet` 内点击全部失效~~ —— **第 42 轮已修**（`decorFitsSystemWindows = true` + `SOFT_INPUT_ADJUST_RESIZE`）。代价是蒙层不再覆盖状态栏的 70px，深色看不出、浅色一条亮带，取舍已写进 ARCHITECTURE 缺陷 11。
- **M3**：提醒（精确闹钟 / 通知动作 / RRULE）——`reminderAt`、`rrule` 字段已入库，无任何 UI
- ~~**M4**：日历工具~~ —— **已完成（第 43 轮）**：月视图（周一起始、有任务的日子打点、今天高亮）+ 日视图（沉浸二级页，两条入口各自的 route）+ 系统日历单向写入（权限流、可写日历选择、幂等 upsert、四类结果）。剩余项在下面单列。
  - [ ] **日视图点任务不能跳待办详情**：要跳就得让 `:feature:calendar` 认识 `tasks/detail/{id}`，而 feature 之间不许互相依赖。两条路——在 `:core:feature-api` 加一份共享 route 常量（谁都可以 navigate，但契约里就多了"待办"这个概念），或维持只读。选哪条要等"日历里的任务点开看一看"这个真实需求出现。
  - [ ] **已完成的任务不进月视图**：`observeDueBetween` 与列表一致只查未完成。若要做"这天做完了几件"，得给 DAO 加一个包含 `doneAt` 的查询，并在网格上用第二种点表示。
  - [ ] **没有撤回/删除入口**：应用侧不删系统日历里的事件。用户在系统日历里删掉后，下次写入会当"已消失"重建一条（这是故意的），但想"从系统日历里清掉我的待办"就没有办法。要做就得存 eventId 并提供逐条删除。
  - [ ] **`reminderAt` / `rrule` 没有映射到 `HAS_ALARM` / `RRULE`**：等 M3 定了提醒语义再补，否则会写出一堆系统会自己响铃的事件。
  - [ ] **多日历写同一任务**：映射是 `taskId -> eventId`（一对一），先写 A 日历再写 B 会更新 A 的那条（`updateEvent` 不带 `CALENDAR_ID`，事件不会搬家）。要让用户换日历就得删旧建新，目前没做。
- **M5**：WebDAV 同步（`core:sync` 仍是空壳）
- **M6**：设置完善、迁移到 DataStore

---

## 7. 技术债

- [ ] `featureRegistry` 手写，未接 DI；`LwqDatabase.get()`、`taskRepository()`、`LwqSettingsStore` 都是进程级单例，S6 一起换 Hilt + DataStore。**工具箱落地后这份手写装配会变成两处**（feature 列表 + tool 列表），迁移时一起处理，别只改一半。
- [ ] `LwqTextField` 用的是 `BasicTextField` 旧重载（编译期 deprecation 警告），迁移到 `TextFieldState` 会牵动编辑器全部状态管理。
- [ ] `purgeDeletedBefore()` 已备好但没有调用者——软删墓碑没有清理机制，会一直累积。
- [ ] `spike/probe` 是独立构建的一次性探针，与主工程共用镜像配置但版本各自维护。
