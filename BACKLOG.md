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

## 4. 液态玻璃善后（优先级待定）

- [ ] 球内折射/放大——`miuix-blur` 0.9.4 不提供，要做得自研 RenderEffect，收益与成本都不明确。
- [ ] 拖动 fling 惯性——松手只有 `animateTo` 吸附，没有速度延续。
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
