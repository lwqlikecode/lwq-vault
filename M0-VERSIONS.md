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
| KSP | **2.3.14** | 第 29 轮。**2.3.0 起版本号与 Kotlin 解耦**，不再有 `<kotlin>-<ksp>` 格式；实测在 Kotlin 2.4.21 下正常产出 `TaskDao_Impl` |
| Room | **2.8.5** | 第 29 轮。`room-runtime` 用 `api` 暴露，`room-compiler` 只挂 `ksp`；schema 导出到 `core/database/schemas/` 并入库 |

## 1.1 依赖源（不是版本问题，但会伪装成构建挂死）

`dl.google.com` 在本机**无法完成 TLS 握手**（`基础连接已经关闭: 发送时发生错误`），而 Gradle 遇到挂死的 socket 读**既不报错也不超时**。第一次给 `:core:database` 引入 Room 时，`:core:database:compileDebugKotlin` 在 `Calculating task graph` 卡了整整 15 分钟：daemon 日志一行不涨、`caches/modules-2` 一个字节不写、唯一可见的是 `Get-NetTCPConnection` 里一条到 Cloudflare 的 `ESTABLISHED`。

取证方式（比反复试构建快得多）：

```powershell
Invoke-WebRequest -UseBasicParsing -TimeoutSec 12 `
  -Uri "https://maven.aliyun.com/repository/google/androidx/room/room-runtime/2.8.5/room-runtime-2.8.5.pom"
```

阿里云镜像 33ms 返回、`dl.google.com` 直连失败 → 结论是网络而不是版本。修法见 `settings.gradle.kts`（镜像优先，官方留在后备）+ `gradle.properties`（`http.connectionTimeout` / `http.socketTimeout` 各 20s，让后备源快速失败而不是静默挂住）。改完同一条命令 71 秒通过。

### 另外两条通道（第 30 轮逐个实测，结论不同）

| 通道 | 源 | 实测 |
|---|---|---|
| Gradle 发行包 | 腾讯 `mirrors.cloud.tencent.com/gradle/gradle-9.6.1-bin.zip` | 官方 `services.gradle.org` 通但 **2.6s**，镜像 **53ms**。`gradle-wrapper.properties` 已改指镜像、`retries=2`；改完实跑 `gradlew --version` 确认能从零自举 |
| Android SDK（平台 / build-tools） | 官方 `dl.google.com/android/repository/` | **可达**：`repository2-3.xml` 412ms、`repository2-1.xml` 97ms。**不要顺手也加镜像**——挂掉的只是 `/dl/android/maven2/` 那条路径，把好通道切断只会引入新的不确定性 |

腾讯也有 AndroidSDK 镜像（`mirrors.cloud.tencent.com/AndroidSDK/repository2-3.xml`，实测 265ms），作为官方源将来失效时的兜底备选。

⚠️ `spike/probe` 是**独立构建**，有自己的 `settings.gradle.kts`。改镜像时两个都要改，否则探针工程会单独踩坑。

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
10. **KSP 的版本号在 2.3.0 之后与 Kotlin 解耦**，Maven Central 上不存在 `2.4.21-x.y.z`。查 `maven-metadata.xml` 的实际列表，不要按旧格式推断版本号。
11. **Gradle 的依赖解析会静默挂死**：socket 读挂住时既不抛异常也不走超时，表现为"构建无输出、无文件写入、CPU 也不动"。加了 `systemProp.org.gradle.internal.http.*Timeout` 才能让它失败得可见。

## 6. 真机

- 型号 `M610BB`（Xiaomi，代号 `hongkong`），HyperOS 4 / `OS4.0.29.0.XFRCNXM`
- Android 17，SDK 37，arm64-v8a，安全补丁 2026-09-01
- 屏幕 1120×2436，密度 480（≈373dp 宽，手机形态）

> 平板适配需要另找一台设备或建 AVD，这台只有手机形态。

## 7. 截图与坐标（自动化验证必须知道的）

- **`adb exec-out screencap -p > x.png` 会坏图**：这台机器有多个 display，`screencap` 把 `[Warning] Multiple displays were found…` 打到 stdout，PNG 头被污染。正确做法是设备端落盘再 pull：`adb shell screencap -p /sdcard/x.png` 然后 `adb pull`。另外 **Windows PowerShell 5.1 的 `>` 会把二进制当文本重编码**，即便没有警告也会坏——要么走 pull，要么 `cmd /c` 重定向。
- **不要用预览图的目测坐标点屏幕**。截图 1120×2436、工具返回的预览 882×1918，按比例换算后仍会错（键盘弹出/收起的两种状态下尤其明显）。用 `adb shell uiautomator dump /sdcard/ui.xml` + 读 `bounds` 拿真实矩形，例如底栏三个 tab 实测是 `[164,2184][428,2358]` / `[428,2184][692,2358]` / `[692,2184][956,2358]`。
- 手势/动画验证仍按第 28 轮的约定：`input motionevent DOWN/MOVE/UP` 分步 + 按住期间截图，`animator_duration_scale 10` 放慢后必须恢复 `1`。长按拖动需要 `DOWN` 之后停 700–800ms 再发 `MOVE`，否则触发不到长按。
- **`wm size` 压矮屏幕时点不开下拉选择器**：`LwqSelectRow` 的弹层卡片定位在行下方，屏幕只剩 1000px 时会整个落在可视区外，表现为"点了没反应"。要改设置项就先把 `wm size reset`。另外 `wm size` 变化会把应用踢回桌面（`topResumedActivity` 变成 launcher），截图前记得重新 `am start`。
- **`api.github.com` 在本机直连可用**（715ms），`raw.githubusercontent.com` 也可用；`ghfast.top` / `jsdelivr` 备用。取上游参考实现时先查 `/repos/<owner>/<repo>` 拿 `default_branch`，再拉 `git/trees/<branch>?recursive=1` 定位真实路径——仓库根目录可能根本没有 `README.md`，凭它判断会误以为仓库不存在。
- **绝对不要用 `Set-Content -Encoding UTF8` 改源码文件。** PowerShell 5.1 这次不是加 BOM 那么简单：它把已存在的 UTF-8 文件按 ANSI 解码再写回，em dash `—` 变成 `鈥?`（一次损坏 8 处）、乘号 `×` 变成 `脳`，还吃掉换行把两行并成一行。正确做法是 `[System.IO.File]::ReadAllText($p, [Text.Encoding]::UTF8)` + `WriteAllText($p, $t, (New-Object Text.UTF8Encoding($false)))`；改完仍要复查 BOM 与行尾（`CRLF` 应为 0，仓库统一 LF）。
- **`[System.IO.File]` 用进程当前目录，不是 PowerShell 的 `cd`。** `cd D:\codex\lwq-vault` 之后用相对路径调 .NET API，它去找 `D:\codex\...` 并报 `Could not find a part of the path`。凡是 .NET API 一律传绝对路径。
- **抓"拖动中"的截图要在 300ms 内**：`input motionevent` 最后一个 `MOVE` 之后等 800ms，手势会被判结束、折射进度已动画回 0，截出来是干净静止帧（两组 A/B 会一模一样，像素差 0.00）。截图前补一个 `MOVE` 保持事件流活跃。
