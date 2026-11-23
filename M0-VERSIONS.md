# lwq的宝库 · M0 工具链与版本锁定

> 本文件是 M0 第一阶段的实测结论。所有版本都经过一次**真机构建 + 安装 + 渲染**验证，不是抄模板。

## 1. 已验证的四元组

| 项 | 值 | 备注 |
|---|---|---|
| Gradle | **9.6.1** | AGP 9.4.1 硬性要求 ≥ 9.6.0（9.4.1 会直接报错） |
| AGP | **9.4.1** | AGP 9 起 Kotlin 内置，**不能再 apply `org.jetbrains.kotlin.android`** |
| JDK | **E:\Android Studio\jbr（21.0.10）** | 宿主 Oracle JDK 17 不用；AS 2026.1 自身要求 JDK 21 |
| Compose Compiler | `org.jetbrains.kotlin.plugin.compose:2.4.21` | 仍必须显式 apply，否则报 "Compose Compiler Gradle plugin is required" |
| compileSdk | **37** + `compileSdkMinor = 2` | 写法是 `compileSdk = 37` 后跟 `compileSdkMinor = 2`；`compileSdkSpec{}` 不存在 |
| minSdk / targetSdk | 26 / 37 | 真机是 Android 17（SDK 37） |
| Compose BOM | `androidx.compose:compose-bom:2026.11.01` | 其 foundation 1.13.0 要求编译 SDK ≥ 37.1 |
| Miuix | `top.yukonga.miuix.kmp:miuix-ui:0.9.4` | Maven Central 可用，真机渲染通过 |
| miuix-blur | `top.yukonga.miuix.kmp:miuix-blur:0.9.4` | 液态玻璃底座（第 24 轮）。**AAR 自带 `minSdkVersion=33`**，需 `tools:overrideLibrary` |

## 2. 宿主机事实

- Android Studio `E:\Android Studio`（2026.1.1，`AI-261.23567.138.2611.15503007`）
- SDK `C:\Users\Lenovo\AppData\Local\Android\Sdk`
- 原始只有 `platforms/android-36.1`；构建过程由 AGP 自动补装 `android-36`、`android-37`、`android-37.2`、`build-tools/36.0.0`
- SDK 无 `cmdline-tools`（暂时不需要：AGP 能自动装缺失平台）
- Gradle 不在 PATH；宿主 `.gradle/wrapper/dists` 里两个 dist 都是 0 字节残件，等于没有

## 3. 必须写死的环境绑定

`local.properties`（不进版本库）：

```properties
sdk.dir=C\:\\Users\\Lenovo\\AppData\\Local\\Android\\Sdk
```

`gradle.properties`：

```properties
org.gradle.java.home=E:\\Android Studio\\jbr
org.gradle.jvmargs=-Xmx3072m -Dfile.encoding=UTF-8
org.gradle.caching=true
org.gradle.parallel=true

android.useAndroidX=true
android.nonTransitiveRClass=true
```

原因：agent 的 shell 跑在 dpx 隔离环境里，`LOCALAPPDATA` / `HOME` / `USERPROFILE` 全部被重定向到环境内。不显式写 `sdk.dir` 就一定报 "SDK location not found"。

## 4. 构建命令（可复制）

```powershell
$env:JAVA_HOME="E:\Android Studio\jbr"
$env:GRADLE_USER_HOME="D:\codex\.gradle-home"     # 工程自包含，不污染宿主
& "D:\codex\tools\gradle-9.6.1\bin\gradle.bat" -p D:\codex\lwq-vault\probe :app:assembleDebug --console=plain
```

Gradle 发行包来自腾讯镜像（官方源实测 25KB/s，镜像 3.2MB/s）：
`https://mirrors.cloud.tencent.com/gradle/gradle-9.6.1-bin.zip`

## 5. 踩过的坑（每条都花了一次失败构建）

1. **AGP 9.4.1 要求 Gradle ≥ 9.6.0**。宿主缓存的 9.4.1 不行，报 `Minimum supported Gradle version is 9.6.0`。
2. **`org.jetbrains.kotlin.android` 在 AGP 9 下禁止 apply**，报 "no longer required for Kotlin support since AGP 9.0"。
3. 但 **`org.jetbrains.kotlin.plugin.compose` 仍必须 apply**，否则 `buildFeatures.compose=true` 直接失败。
4. **minor SDK 的 DSL 是 `compileSdkMinor`**；`compileSdkSpec { minorApiLevel }` 是未解析引用（Google issue tracker 里出现的名字不是公开 DSL）。
5. **compose-bom 2026.11.01 要求编译 SDK ≥ 37.1**，`compileSdk=37` 只会命中 `android-37.0`，必须 `compileSdkMinor = 2`。
6. **小米 HyperOS 4 的 adb 安装拦截**：`INSTALL_FAILED_USER_RESTRICTED`。执行
   `adb shell settings put global verifier_verify_adb_installs 0`
   `adb shell settings put global package_verifier_enable 0`
   之后 `adb install -r -t` 成功。若仍失败，需在开发者选项里手动开「USB 安装」。
7. **设备有多个 display**，`screencap` 会警告，但默认 display 就是手机屏，出图正常。
8. **`miuix-blur-android` 的 AAR 声明 `minSdkVersion="33"`**（同组的 `miuix-ui`、`miuix-shader` 都是 24），工程 minSdk 26 会直接撞 manifest merger。库内部靠 `isRuntimeShaderSupported()`（Android API 33+）逐条守卫、`drawBackdrop` 的 `enabled` 也与之做 AND，所以保留 26 是安全的：在 designsystem 的 manifest 加
   `<uses-sdk tools:overrideLibrary="top.yukonga.miuix.kmp.blur" />`
   即可。**不要**为此把工程 minSdk 抬到 33。
9. **`miuix-glass` 只有 `0.9.5-beta*`**，且 `miuix-blur` 0.9.5-beta 把 `highlight/*`、`RuntimeShaderCache`、`sensor/DeviceTilt` 整体移去了那边。想要玻璃描边高光就必须停在 `miuix-blur:0.9.4`，不能跟着 beta 升。

## 6. 真机

- 型号 `M610BB`（Xiaomi，代号 `hongkong`），HyperOS 4 / `OS4.0.29.0.XFRCNXM`
- Android 17，SDK 37，arm64-v8a，安全补丁 2026-09-01
- 屏幕 1120×2436，密度 480（≈373dp 宽，手机形态）

> 平板适配需要另找一台设备或建 AVD，这台只有手机形态。
