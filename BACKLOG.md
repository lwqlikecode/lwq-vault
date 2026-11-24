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

## 4. 液态玻璃的实现（自研 AGSL 折射）—— **未开始，参考材料已备**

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

**其它玻璃善后（与前四项独立）**

- [ ] 拖动 fling 惯性——松手目前只有 `animateTo` 吸附，没有速度延续。
- [ ] 玻璃扩到 `Attached` 底栏 / Dialog 浮层 / 卡片。

---

## 5. 功能路线（按里程碑）

- **M2 收尾**
  - [ ] 拖拽的边缘自动滚动（长列表目前只能把条目挪到当前屏内）
  - [ ] 截止时间的日历选择器（现在只有「今天/明天/后天」+ 五个时间点）
  - [ ] 双栏模式下删掉被选中条目后清空右侧选择
  - [ ] 搜索防抖
- **M3**：提醒（精确闹钟 / 通知动作 / RRULE）——`reminderAt`、`rrule` 字段已入库，无任何 UI
- **M4**：日历视图 + CalendarContract 单向写入
- **M5**：WebDAV 同步（`core:sync` 仍是空壳）
- **M6**：设置完善、迁移到 DataStore

---

## 6. 技术债

- [ ] `featureRegistry` 手写，未接 DI；`LwqDatabase.get()`、`taskRepository()`、`LwqSettingsStore` 都是进程级单例，S6 一起换 Hilt + DataStore。
- [ ] `LwqTextField` 用的是 `BasicTextField` 旧重载（编译期 deprecation 警告），迁移到 `TextFieldState` 会牵动编辑器全部状态管理。
- [ ] `purgeDeletedBefore()` 已备好但没有调用者——软删墓碑没有清理机制，会一直累积。
- [ ] `spike/probe` 是独立构建的一次性探针，与主工程共用镜像配置但版本各自维护。
