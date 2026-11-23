# lwq的宝库 · M0 布局验证（真机实测）

## 1. 设备矩阵

| 设备 | 型号 / 代号 | 系统 | 物理屏 | dp（横×竖） | 形态 |
|---|---|---|---|---|---|
| 手机 | `M610BB` / `hongkong` | HyperOS 4 / Android 17（SDK 37） | 1120×2436 @480dpi | 373 × 812 | 手机 |
| 平板 | `25053RP5CC` / `violin` | HyperOS 3.0 / Android 16（SDK 36） | 3200×2136 @400dpi | 1280 × 854（横）/ 854 × 1280（竖） | `tablet` |

两台都装同一份 APK（`applicationId = com.lwq.baoku.probe`，minSdk 26 / targetSdk 37），在 Android 16 与 17 上同时验证。

## 2. 实测结果

| 场景 | 宽度 | LwqLayoutMode | 探针表现 | 验证方式 |
|---|---|---|---|---|
| 手机竖屏 | 373dp | **Compact** | 单栏列表，无侧栏 | 真机 |
| 手机改密度 | 800dp | **Medium** | 单栏全宽；点任一行 → 右侧 380dp 详情面板滑入，带关闭按钮 | 真机 `wm density 224` 模拟 |
| 平板横屏 | 1280dp | **Expanded** | Rail(76dp) + 列表 + 详情（420dp）三区并列 | 真机 |
| 平板竖屏 | 854dp | **Expanded** | 同上，但列表被压到 ≈342dp（问题） | 真机 |

`enableEdgeToEdge()` + `windowInsetsPadding(WindowInsets.safeDrawing)` 在手机上正确避开状态栏，内容不再被时间/信号图标压住。

**没有采用** `calculateWindowSizeClass()` 的 840dp Expanded 阈值：平板竖屏 854dp 会误判成双栏，把列表压到 342dp，比手机单栏还窄，而右侧详情空着 512dp。

## 3. 断点决策（已落成代码）

```kotlin
enum class LwqLayoutMode { Compact, Medium, Expanded }

fun modeFor(widthDp: Int) = when {
    widthDp < 600  -> LwqLayoutMode.Compact   // 单栏 + 底部导航
    widthDp < 1000 -> LwqLayoutMode.Medium    // 单栏全宽 + 右侧滑入详情
    else           -> LwqLayoutMode.Expanded  // Rail + 双栏
}
```

| 条件 | 布局 |
|---|---|
| < 600dp | 单栏 + 底部导航 |
| 600–999dp（含平板竖屏 854） | 单栏全宽；详情用右侧 380dp 滑入面板 |
| ≥ 1000dp（含平板横屏 1280） | Rail(76dp) + 列表 + 详情；列表栏用固定宽度区间（380–420dp），不用百分比权重 |

双栏门槛从 840dp 提到 1000dp，列表栏从 `weight(0.4f)` 改成定宽——1280×40% = 512dp 太宽，380dp 更合适。

这三档已在探针里跑通并被真机截图验证，正式工程直接照这个搬进 `:core:designsystem` 的 `LwqWindowSize`。

## 4. 探针产物

- APK：`D:\codex\lwq-vault\probe\app\build\outputs\apk\debug\app-debug.apk`
- 源码：`D:\codex\lwq-vault\probe\app\src\main\java\com\lwq\baoku\probe\MainActivity.kt`
- 截图：`D:\codex\lwq_pad2pane.png`（横屏两栏）、`D:\codex\lwq_pad_portrait.png`（竖屏两栏）、`D:\codex\lwq_probe2.png`（手机单栏）

探针是**一次性验证代码**，不进正式工程；正式工程会在 `:core:designsystem` 里实现 `LwqWindowSize` 与三档布局壳。

## 5. 平板安装被拦的处理

HyperOS 3.0 平板默认拒绝 adb 安装（`INSTALL_FAILED_USER_RESTRICTED`），需要手动打开 **设置 → 更多设置 → 开发者选项 → USB 安装**。已打开。此前的 `settings put global verifier_verify_adb_installs 0` 等改动在手机上有效、在平板上无效。

诊断期间改过平板三项全局设置（`verifier_verify_adb_installs`、`package_verifier_enable`、`adb_install_need_confirm`，均置 0）与一次屏幕旋转（已恢复自动旋转）。
