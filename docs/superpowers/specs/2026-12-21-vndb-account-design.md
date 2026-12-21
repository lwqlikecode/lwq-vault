# VNDB 账号与个人列表设计

> 状态：设计规格已定稿，待实施。本次提交只新增本文档，不含源码、构建脚本或既有文档的改动。
> 适用分支：`feature/vndb-account`（自 `main` 的 `ac9af9a` 创建）。
> 基线：lwq-vault v0.2.0，`minSdk 26`、`compileSdk 37.2`、Kotlin 2.4.21。

## 1. 目标与范围

在工具箱内新增一个独立的 VNDB 小工具。未登录时可以公开搜索视觉小说、查看详情；用户把自己的 VNDB API token 粘贴到账号页，经 `GET /authinfo` 验证后保存；凭 `listread` 读取个人列表、标签和单条收藏状态；在详情页的编辑浮层里选择收藏状态、标签与评分，经 `PATCH /ulist/{vnId}` 写回，并在成功后重新读取服务端状态。详情页是唯一写入口。

### 1.1 纳入本次范围

- 工具箱 VNDB 入口、搜索、我的列表、账号、参数化详情五个页面。
- 公开搜索与详情读取：`POST /vn`。
- token 登录：`GET /authinfo` 校验，校验通过后保存。
- 个人列表读取：`POST /ulist` 与 `GET /ulist_labels`。
- 详情页收藏编辑：状态、其他标签、评分，经 `PATCH /ulist/{vnId}` 写回；`204` 后重新读取。
- 敏感封面默认遮罩与手动显示；剧透标签默认折叠与手动展开。
- 本地 JVM 合约测试、Robolectric 测试与纯函数测试；三皮肤、深浅色、三档布局的 UI 验收。
- 真实 token、真实 Keystore、真实账号写回另列用户验收（见第 9 节）。

### 1.2 范围之外

- 笔记 `notes`、开始日期 `started`、完成日期 `finished` 的读取与编辑。
- Release list（`/rlist`）及 Release 写回。
- 用 `DELETE /ulist/{vnId}` 把作品移出列表；首版没有移出入口。
- 离线队列、本地草稿持久化、后台同步、定时刷新、自动重试与退避。
- Room 表、数据库 schema 变更与任何数据迁移。
- 账号注册、密码登录、OAuth、多账号并存、账号切换列表。
- 封面磁盘缓存、截图、评论、角色、制作人员等详情页之外的数据库对象。
- 写回到 VNDB 以外的站点；修改既有的待办、日历、语料库、设置或 WebDAV 功能。

### 1.3 四条产品判定

1. **`PATCH /ulist/{vnId}` 是 upsert。** 对尚未在列表中的作品发起 PATCH 会把它加入列表；即使本次只清除评分或只调整标签，也会产生“加入列表”的副作用。
2. **清空标签与评分不等于删除条目。** 已有条目被清空后仍留在用户列表中，只是没有状态标签、没有评分；服务端自动维护的 `Voted` 标签随评分清除而消失。移出列表属于 `DELETE`，首版不实现。
3. **`Voted` 由服务端维护。** 客户端永远不把标签 id `7` 放进 `labels_set` 或 `labels_unset`；评分非空时服务端自动加 `Voted`，评分为 `null` 时服务端自动移除，客户端只通过重新读取确认结果。
4. **详情是唯一写入口。** 搜索、我的列表、VNDB 入口与账号页都不出现收藏编辑控件；收藏编辑浮层只从详情页打开。

## 2. 架构

### 2.1 模块独立

新增 Gradle 模块 `:feature:vndb`，命名空间 `com.lwq.baoku.feature.vndb`。模块自包含路由、UI、网络、解析、会话状态与 token 存储；只通过 `:core:feature-api` 接入工具箱，用 `:core:designsystem` 的公共组件渲染。它不成为主栏 tab。

```
:feature:vndb
├── VndbTool.kt              ToolEntry 实现：id、图标、路由注册、沉浸路由集合
├── ui/                      五个页面、编辑浮层、各页面 ViewModel
├── domain/                  收藏草稿、标签差分、权限、投票换算、遮罩判定等纯逻辑
├── data/                    VndbRepository、会话快照、请求编排与缓存
├── api/                     VndbApiClient、HttpURLConnection 传输、org.json 编解码
└── auth/                    VndbTokenStore、账号会话与代际
```

依赖方向限定为 `ui → data → api` 与 `ui → domain`，`data → auth`。界面层只调用仓库与纯函数，不直接拼 HTTP 请求；`api` 层不持有 token 生命周期，只接收一个“取当前 token”的提供者。

### 2.2 三处装配

除新增 `feature/vndb/` 自身文件与本文档外，既有文件中只改以下三处：

| 文件 | 改动 |
|---|---|
| `settings.gradle.kts` | 在既有 feature 的 `include` 之后新增 `include(":feature:vndb")` |
| `app/build.gradle.kts` | 在 `dependencies` 的 feature 依赖区新增 `implementation(project(":feature:vndb"))` |
| `app/src/main/java/com/lwq/baoku/BaokuApp.kt` | 在 `toolEntries` 列表新增 `VndbTool()` |

`toolEntries` 保持声明在 `featureRegistry` 之前；`ToolboxFeature(toolEntries)` 照旧收集工具。`:feature:toolbox` 不 import `VndbTool`，`VndbTool` 的 `order = 2`，排在既有日历与语料库之后。`feature-api`、`core:designsystem`、其他 feature 模块与 `app` 的其余代码保持原样。

### 2.3 依赖与运行时选型

- 模块插件沿用既有 feature：`android.library` 与 `kotlin.compose`；`compileSdk 37.2`、`minSdk 26`、Java 17。
- `implementation(project(":core:feature-api"))` 会以 `api` 暴露 `:core:designsystem`、Compose BOM、UI 与 Navigation Compose；另外仅挂已有的 lifecycle `viewmodel-compose`、`runtime-compose` 别名。不新增版本目录条目。
- 网络只用 JDK/Android 自带的 `HttpURLConnection`；JSON 只用 Android 平台自带的 `org.json`；封面解码只用平台 `BitmapFactory` 与 Compose 绘制。不引入 OkHttp、Retrofit、Ktor、Coil、Glide、Picasso、Gson、Moshi、kotlinx.serialization 或任何图片加载库。
- 测试只用已有的 `junit`、`robolectric` 别名；测试网络服务用 JDK 的 `com.sun.net.httpserver.HttpServer`，与 `core:sync` 的客户端测试做法一致。单元测试开启 `isIncludeAndroidResources = true`，让 Robolectric 持有真实 `org.json` 与资源。
- 模块不依赖 `:core:sync`、`:core:data`、`:core:database` 或 `:app`。所有网络、加解密、JSON 解析、Bitmap 解码都在 `Dispatchers.IO`；UI 状态更新在主线程；每个页面的异步工作绑定自己的 `viewModelScope`。

## 3. 路由与导航

`VndbTool : ToolEntry`：`id = "vndb"`，`title = "VNDB"`，`description = "搜索视觉小说，管理收藏与评分"`，`order = 2`。图标使用 `miuix-icons` 现有的 `ImageVector`，只经 `LwqIcon` 绘制。

| 页面 | route | 说明 |
|---|---|---|
| 工具箱网格 | `toolbox` | 既有页面；VNDB 卡片由此进入 |
| VNDB 入口 | `toolbox/vndb` | `toolRoute("vndb")`，工具首页；三个入口：搜索、我的列表、账号 |
| 搜索 | `toolbox/vndb/search` | 公开搜索与结果列表 |
| 我的列表 | `toolbox/vndb/mine` | 当前账号的个人列表 |
| 账号 | `toolbox/vndb/account` | token 校验、保存、清除与权限状态 |
| 详情 | `toolbox/vndb/detail/{vnId}` | 参数化路由模式；实际路径示例 `toolbox/vndb/detail/v17` |

`VndbTool.immersiveRoutes` 显式包含五个模式：`toolbox/vndb`、`toolbox/vndb/search`、`toolbox/vndb/mine`、`toolbox/vndb/account`、`toolbox/vndb/detail/{vnId}`。Compact 下这五页都隐藏底栏；Medium / Expanded 保留 Rail。所有路由都以 `toolbox/vndb` 开头，避免与扁平导航图中的其他目的地冲突。

导航规则：

- 每个 VNDB 页面标题行左侧都有 `LwqIconButton`，`contentDescription = "返回"`，命中区至少 `44.dp`，点击调用 `navController.popBackStack()`；系统返回与页内返回走同一条返回栈。
- 入口页用三个可点入口分别 `navigate` 到搜索、我的列表、账号；它们各自入栈，返回回到 VNDB 入口。
- 搜索结果与我的列表条目都 `navigate` 到 `detailRoute(vnId)`；详情返回回到进入它的那一页，搜索词与结果保留在该页 ViewModel 中。
- `vnId` 在 UI 与仓库入口均按 `^v[0-9]+$` 校验；不合法的参数直接显示“条目编号无效”的错误态，不发起网络请求。
- 路由常量与 `detailRoute(vnId)` 构造器放在 `feature:vndb` 内；模块之外不依赖 VNDB 的路由，既有 `feature-api` 保持不变。

## 4. API 合约

### 4.1 传输、地址与通用规则

- 生产基址固定为 `https://api.vndb.org/kana`。基址只在测试或内部构造时注入，用来指向 `127.0.0.1` 临时端口上的本地 `http://` 服务；生产路径只接受 HTTPS。
- 每个请求新建 `HttpURLConnection`；连接超时 15 秒，读取超时 20 秒；`instanceFollowRedirects = false`，3xx 一律按 HTTP 错误处理，不把 `Authorization` 带到任何重定向目标。
- `POST` 与 `PATCH` 请求体为 UTF-8 编码的 JSON，请求头带 `Content-Type: application/json`；响应按 UTF-8 解码。JSON 响应正文上限 8 MiB，超限按解析错误处理。
- `Authorization: Token demo-demo0-demo0-demo-demo0-demo0-demo` 这类认证头只发往 `GET /authinfo`、`POST /ulist`、`GET /ulist_labels`、`PATCH /ulist/{vnId}`。`POST /vn` 是公开接口，不附带 token。封面下载是独立的无认证 GET，不带 `Authorization`。本文示例中的 token 与用户数据均为虚构值。
- 认证 token 只出现在 `Authorization` 头里，不出现在 URL、查询串、路径、请求体、日志、错误文案或 SavedState。
- 所有失败都转成显式的错误模型：`Unauthorized`（401）、`Forbidden`（403）、`RateLimited`（429）、`HttpFailure(status)`（其余非预期状态，包括 3xx、5xx 与意外 2xx）、`NetworkFailure`（DNS、TLS、连接失败、超时，保留原因类别供日志）、`ParseFailure`、`Cancelled`。错误消息只给用户可读的中文提示与必要状态码；服务端返回的错误说明若要用，先做 token 脱敏并截断。
- 不自动重试、不自动退避、不跟随重定向；重试只能由用户点“重试”或再次点“保存”触发。
- 只有 `204` 被当作 PATCH 成功；只有 `200` 被当作 GET/POST 成功。其余状态一律按失败处理。
- 解析用 `org.json` 的严格读法：JSON 的 `null`、缺失字段、类型不符分别判断，不用 `optString` 的默认值掩盖 `null`；必需字段缺失或类型错误整条响应判为 `ParseFailure`，不把坏数据当空列表。未知字段忽略。

### 4.2 `GET /authinfo`

请求只有认证头：

```
GET https://api.vndb.org/kana/authinfo
Authorization: Token demo-demo0-demo0-demo-demo0-demo0-demo
```

成功响应 `200` 形状（示例值为虚构数据）：

```json
{
  "id": "u12345",
  "username": "example_user",
  "permissions": ["listread", "listwrite"]
}
```

解析规则：`id` 为非空字符串且形如 `u` 加数字，`username` 为非空字符串，`permissions` 为字符串数组；三项任一缺失或类型不符即 `ParseFailure`。`id`、`username` 缺失时该 token 不保存。权限只识别 `listread` 与 `listwrite`，其余字符串保留但不参与门控。

能力推导：`canRead = "listread" in permissions`；`canWrite = "listwrite" in permissions && canRead`。`canRead` 门控我的列表、个人标签表、以及详情页的个人基线读取；`canWrite` 门控详情页编辑入口与写回。写回需要写后重读，缺少 `listread` 的 token 即使带有 `listwrite` 也按只读处理。

### 4.3 `POST /vn`：公开搜索与详情

**搜索**：查询词先 `trim()`；空串或纯空白不请求，回到初始提示态。去抖 300ms 后发第一页请求，不设置 `count` 键。

```json
{
  "filters": ["search", "=", "沙耶"],
  "fields": "id,title,alttitle,released,rating,votecount,image.url,image.sexual,image.violence",
  "sort": "searchrank",
  "results": 20,
  "page": 1
}
```

搜索首版只取第一页（`results = 20`、`page = 1`），不做翻页；响应中的 `more` 不驱动额外请求。`results` 数组每项解析为 `VnSummary`；`image` 为 `null` 时封面为空。

**详情**：按 `vnId` 取单条。

```json
{
  "filters": ["id", "=", "v17"],
  "fields": "id,title,alttitle,released,rating,votecount,length_minutes,description,image.url,image.sexual,image.violence,developers.name,tags.id,tags.name,tags.rating,tags.spoiler",
  "results": 1,
  "page": 1
}
```

`results` 为空视为“条目不存在”错误态；首项 `id` 与请求的 `vnId` 不一致视为 `ParseFailure`。`description` 按纯文本显示，不用 WebView 渲染站点格式。`tags` 可缺失为空数组；单条标签缺少 `id`/`name` 视为解析失败。`spoiler` 读为整数 `0`、`1`、`2`。

### 4.4 `POST /ulist`：个人列表读取

只用 `POST /ulist` 读取个人列表，不用 `/vn` 拼个人字段。每一次请求都必须显式带上当前账号的 `user`（来自已验证 `authinfo.id`），包括翻页后的每一页；不依赖服务端“默认当前用户”。每页 `results` 固定 `100`（规格上限，始终满足 `1..100`），不设置 `count`，也不读取或展示 `count`。

列表分页请求：

```json
{
  "user": "u12345",
  "fields": "id,vote,labels.id,labels.label,added,lastmod,voted,vn.title,vn.alttitle,vn.released,vn.rating,vn.votecount,vn.image.url,vn.image.sexual,vn.image.violence",
  "sort": "lastmod",
  "reverse": true,
  "results": 100,
  "page": 1
}
```

分页算法：

1. 从 `page = 1` 开始，串行请求；同一时刻只有一个列表页请求在途。
2. 用响应的 `more` 判断是否继续：`more` 必须是布尔值，否则 `ParseFailure`；`more = true` 且 `results` 非空时把 `page` 加一并继续；`more = false` 结束。`more = true` 却返回空数组也按 `ParseFailure` 处理，避免死循环。
3. 按到达顺序合并结果，重复的 `id` 只保留最新到达的一条；响应中没有 `count` 字段时照常工作，服务端意外携带时忽略。
4. 页面离开、账号代际变化或用户触发新一轮列表读取时，取消在途请求并丢弃其响应。

响应字段：`id` 为 VN vndbid；`vote` 为 `10..100` 整数或 `null`；`labels` 为 `{id, label}` 数组（可为空，含服务端自动维护的 `Voted`，id `7`）；`vn.title` 为字符串，`vn.alttitle` 可为 `null`，`vn.image` 可为 `null`，`vn.rating`/`vn.votecount` 可为 `null`/整数。`vote` 越界或类型不符判为 `ParseFailure`，不夹取。

单条重读与编辑基线读取使用同一端点与同一套显式 `user` 规则：

```json
{
  "user": "u12345",
  "fields": "id,vote,labels.id,labels.label,lastmod,voted",
  "filters": ["id", "=", "v17"],
  "results": 1,
  "page": 1
}
```

- 进入详情页（已登录且 `canRead`）时读取该 VN 的个人基线，打开编辑浮层前以这份基线为准；`results` 为空表示该 VN 不在列表中，基线为空（无标签、无评分）。基线读取失败时，详情页个人区显示独立的错误与重试，编辑入口保持不可用，直至基线读取成功或确认条目不在列表中。
- PATCH 返回 `204` 后再次执行这条单条重读，以它的返回值作为新的唯一事实。重读结果为空按“刷新失败”处理，不伪造本地条目。
- 单条重读不带 `vn.title` 等展示字段，因此解析为单独的 `ListBaseline` 结构，不套用列表页的完整条目解析。

### 4.5 `GET /ulist_labels`：标签表与白名单

```http
GET https://api.vndb.org/kana/ulist_labels
Authorization: Token demo-demo0-demo0-demo-demo0-demo0-demo
```

只有 `canRead` 时请求；不带 `user` 查询参数，取当前 token 对应用户的标签表（含 `listread` 可见的私有标签）。不请求 `fields=count`。响应形状：

```json
{
  "labels": [
    {"id": 1, "label": "Playing", "private": false},
    {"id": 2, "label": "Finished", "private": false},
    {"id": 5, "label": "Wishlist", "private": false},
    {"id": 7, "label": "Voted", "private": false},
    {"id": 11, "label": "Custom label", "private": false}
  ]
}
```

`id` 必须是整数，`label` 必须是字符串；否则 `ParseFailure`。由标签表派生**可写标签白名单** `W`：

- 起点是本次响应中所有标签的 `id` 集合。
- 排除虚拟标签 `0`（No label）与 `7`（Voted）。
- 白名单之外没有任何其他 id 可以进入 `labels_set` 或 `labels_unset`；即使调用方传入也不发送，纯函数直接判为非法输入。

标签分组：

- **状态组**：id `1 = Playing`、`2 = Finished`、`3 = Stalled`、`4 = Dropped`。四者互斥，至多选中一个；允许一个都不选（无状态）。名称取自服务端标签表，身份只认 id；若标签表缺少某个状态 id，该项不显示也不可写。
- **其他标签**：`W` 中除状态组之外的全部标签（例如 `5 = Wishlist`、`6 = Blacklist` 与自定义标签），可任意多选。
- `7 = Voted` 只在读取结果里作为服务端维护的只读标签出现，不进入白名单，不出现在可编辑选项中。

### 4.6 `PATCH /ulist/{vnId}`：收藏写回

```http
PATCH https://api.vndb.org/kana/ulist/v17
Authorization: Token demo-demo0-demo0-demo-demo0-demo0-demo
Content-Type: application/json
```

请求体只允许出现三种键：`labels_set`（整数数组）、`labels_unset`（整数数组）、`vote`（`10..100` 整数或 `null`）。省略没有变化的键；空数组省略。**永不发送 `labels` 整体覆盖字段**，也不发送 `notes`、`started`、`finished` 或任何其他字段。

草稿到请求体的纯函数规则：

- 输入：服务端基线 `baseline`（`labels` 与 `vote`，可为空条目）、草稿 `draft`（可选状态 `S ∈ {null,1,2,3,4}`、其他标签集合 `O`、评分 `voteDraft ∈ {null} ∪ 10..100`）、白名单 `W`。
- 校验：`S` 非空时须属于 `W`；`O` 必须是 `W` 去掉状态组后的子集；`voteDraft` 为 `null` 或 `10..100` 的整数。任一校验失败则不构造请求。
- 计算：`C = baseline.labels ∩ W`（只处理白名单内标签）；`D = ({S} 若 S 非空) ∪ O`；`labels_set = sorted(D − C)`，`labels_unset = sorted(C − D)`。白名单外标签（包括 `7` Voted 与未知 id）既不加入也不移除。
- 状态互斥由客户端保证：目标状态集合 `D` 中至多包含 `1..4` 的一个；切换状态时，基线里其余已存在的状态标签一并进入 `labels_unset`。服务端不强制互斥，这一步是客户端的责任。
- 评分：UI 以 `1.0..10.0` 显示评分，保留一位小数（步进 0.1），与 API 的 `10..100` 整数一一对应，例如 UI `8.5` 对应 API `85`；`voteDraft = null` 表示未评分。仅当 `voteDraft != baseline.vote` 时包含 `"vote"` 键，`null` 表示清除评分。
- 若 `labels_set`、`labels_unset` 均为空集合，且 `voteDraft == baseline.vote`（`vote` 键无需发送），则是无变化：不发起 PATCH，保存按钮保持禁用并提示“没有可保存的更改”。

请求体示例：

```json
{"labels_set": [2], "labels_unset": [1], "vote": 85}
```

以上示例表示把状态从 Playing 改为 Finished，并把评分设为 8.5。只改标签时省略 `vote`；只改评分时省略两个标签键。示例：

```json
{"vote": null}
```

例如基线标签为 Finished（id 2）与 Voted（id 7）、评分为 85 时，清空全部可编辑标签与评分后的请求体是：

```json
{"labels_unset": [2], "vote": null}
```

Voted（id 7）不出现在请求中，由服务端在评分清空后自动移除；条目本身仍在列表中。

**`204` 后的强制重读与结果判定：**

1. 只有 `204` 表示服务端已接受写入；收到 `204` 后不关闭浮层、不发布草稿，立即用 4.4 的单条重读请求读取该 VN 的收藏状态。
2. 重读成功后，以服务端返回的 `labels` 与 `vote` 生成新的基线快照，原子发布到当前账号会话，再进入成功态并关闭浮层。
3. 重读失败时保留“已写入、状态未核实”的状态：浮层给出说明并提供“重新读取”按钮；该按钮只重读，不重发 PATCH。返回列表或详情时该 VN 的个人状态标记为过期，等待只读刷新。
4. PATCH 的非 `204` 响应、网络失败、解析失败都视为写入未确认：浮层保持打开，草稿原样保留，给出错误文案并重新启用保存按钮，由用户手动决定是否再次保存；没有自动重试。
5. `401` 与 `403` 只显示认证或权限错误，不清除已保存 token、不自动登出；草稿保留，供用户到账号页处理 token 后返回。

**不可省略的副作用说明：**

- PATCH 是 upsert。对一个不在列表中的 VN，只改评分或只加标签也会创建列表条目；UI 在保存前用明确的提示语告知用户“保存会把该作品加入列表”。
- 清除全部标签与评分后条目仍在列表中。UI 文案明确说明“清空不等于移出列表，首版没有移出功能”；不显示移出按钮，也不调用 `DELETE`。
- `Voted`（id 7）由服务端按 `vote` 自动增删；客户端不发送 7，也不根据 `vote` 在本地臆造它的存在，只以重读结果为准。
- 任何写回都不触碰白名单外的标签；不整表覆盖 `labels` 是避免抹掉自定义标签与未知标签的关键。

### 4.7 封面读取

- 封面 URL 只取 `POST /vn` 或 `POST /ulist` 返回的 `image.url`，生产环境必须以 `https://` 开头，否则按无封面处理；只有指向本地回环地址的测试注入可以放行 `http://` 以驱动合约测试。
- 封面 GET 与 API 请求完全分离：不携带 `Authorization`，不跟随重定向，连接/读取超时同上，单张原始字节上限 5 MiB，超限或解码失败按加载失败处理。
- 只有未被遮罩的封面才发起下载；被默认遮罩的封面在用户点击“显示封面”前不请求图片字节。解码用 `BitmapFactory` 两段式读取并按目标尺寸降采样。
- 封面只做进程内有界内存缓存（LRU，总字节上限 32 MiB）；不落盘。离开页面时取消在途下载；失败显示占位与可点的重试入口。

## 5. 安全、隐私与门控

### 5.1 独立 `VndbTokenStore`

- 位于 `feature:vndb` 的 `auth` 包，独立持有凭据；与 `:core:sync` 的 `PasswordVault`、`SealedPassword`、`KeystorePasswordVault` 无代码复用、无模块依赖、无共同 prefs 文件。后三者是 `:core:sync` 的 internal 实现，本模块不使用也不把其中任何一个提升为公共 API。
- 使用独立的私有 `SharedPreferences` 文件 `vndb_account`（磁盘文件名 `vndb_account.xml`），只存一个版本化的密文信封 `token_blob`；不使用 `webdav_sync` 或其他设置文件。
- 使用独立的 Android Keystore 别名 `lwq-vault.vndb.token`，与 WebDAV 的 `lwq-vault.webdav.password` 分开；密钥为 AndroidKeyStore 中的 AES-256-GCM，`PURPOSE_ENCRYPT or PURPOSE_DECRYPT`，`BLOCK_MODE_GCM`、`ENCRYPTION_PADDING_NONE`、`setRandomizedEncryptionRequired(true)`。
- 信封格式由本模块自己定义并带版本字节：`version || ivLength || iv || ciphertext（含 16 字节 GCM 认证标签）`，整体 Base64 后写入 `token_blob`；每次保存由 Cipher 生成新的随机 IV，GCM tag 128 位。不得把 token 明文、可逆编码或任何前缀写入首选项。
- 写入用 `SharedPreferences.Editor.commit()` 并在 IO 线程检查返回值；返回 `false` 或抛异常都转为“保存失败”，界面显示未保存，不把内存状态伪装成已持久化。
- 解密失败（密钥被清除、密文损坏、GCM 校验失败、别名缺失）返回“无有效 token”，不崩溃、不把损坏密文当 token 发送；界面在账号页提示重新填写，并用一条不含密文的日志记录类别。
- 提供两个可测试缝：信封加解密纯逻辑接收一个已初始化的 `Cipher` 工厂，JVM 测试用真实 JCE `AES/GCM/NoPadding` 与普通密钥验证格式、随机 IV、篡改失败与错误密钥失败；prefs 读写由 Robolectric 验证。真实 Android Keystore 的生成、持久化与进程重启解密在设备上由用户验收。
- 清除 token 时删除密文并使旧内存 token 失效，同时递增会话代际；删除 Keystore 别名属于可选清理，不作为清除成功的必要条件。

### 5.2 token 生命周期

- 账号页输入 token，经 `LwqTextField` 以密码样式遮蔽显示；点击“验证并保存”先在 IO 线程调用 `GET /authinfo`。
- 只有 `200` 且响应通过解析（`id`、`username`、`permissions` 有效）才写入 `VndbTokenStore`，成功后清空输入框草稿、更新账号信息与代际。验证失败（401/403/网络/解析）不覆盖既有已保存 token，也不清空当前有效会话；界面显示失败原因，输入框保留供修改。
- token 输入草稿只存在于账号页的 UI 状态；不进入 `SavedStateHandle`、不进入日志、不进入进程外存储。
- 账号页显示当前账号的用户名、用户 id 与权限状态（`listread`、`listwrite` 及由此推导的可读/可写）；没有“查看已保存 token 明文”的入口。清除 token 是显式按钮，点击后立即递增代际、清除密文与内存 token，并清空会话快照。
- `401` 与 `403` 永不自动清除 token、不自动退出账号。界面分别提示“token 无效或已失效，请到账号页更换”与“token 权限不足或无权访问该内容”；只有用户在账号页显式清除或提交并验证通过的新 token 才会替换旧凭据。

### 5.3 会话代际与旧响应

- 账号会话持有单调递增的代际号。每次 token 验证保存成功、token 替换、token 清除时递增；登出或账号变化时代际只增不减。
- 每个异步请求在发起时捕获当前代际；响应返回后，只有代际仍等于当前值且请求未被取消时，才允许把结果写入 UI 状态、仓库快照或缓存。旧代际的响应（包括搜索、详情、标签、列表页、单条重读、PATCH 重读）一律丢弃。
- 代际变化时取消当前会话内全部在途读取与写入任务，并清空账号相关的内存快照、标签缓存、我的列表页缓存、搜索页与详情页中的个人收藏显示；公开搜索与公开详情不受 token 替换影响，但其中由旧账号加载的个人状态必须清空并重新按新权限读取。
- 未登录（无 token）是一个独立会话状态，此时不请求任何个人接口，也不复用上一次登录留下的个人状态。

### 5.4 权限门控

- 未登录：搜索、详情公开可用；我的列表显示“先到账号页登录”的引导；详情只读，编辑入口不出现并显示登录提示；账号页可输入 token。
- 已登录且 `canRead`、`canWrite` 均为真：我的列表、标签表、单条基线可读；详情页显示编辑入口。
- 已登录且 `canRead = true`、`canWrite = false`（缺少 `listwrite`）：我的列表与详情个人状态可读；详情编辑入口显示为只读提示“token 缺少 listwrite 权限”；不发起任何 PATCH。
- 已登录且 `canRead = false`（无论是否带 `listwrite`）：我的列表、标签表、单条基线一律不请求，页面显示权限说明与去账号页更换 token 的入口；详情只显示公开内容，不显示编辑入口；不发起任何 PATCH。门控既在 UI 状态层体现，也在仓库发起请求前再次校验，不得只靠隐藏按钮。

### 5.5 敏感封面与剧透标签

- **敏感封面**：判定纯函数使用 `image.sexual` 与 `image.violence`（VNDB 返回 0..2 的数值）。规格常量 `SensitiveCoverThreshold = 1.0`；当 `sexual > 1.0` 或 `violence > 1.0` 时默认遮罩。字段缺失、不是有限数值、或出现解析异常的值时按敏感处理（fail-closed）。`image` 为 `null` 或 URL 缺失时显示普通无封面占位，不进入遮罩分支。
- 遮罩状态默认开启，且默认状态下不下载该封面的图片字节；占位底色、边框与文字只用 `LwqTokens`。用户点击遮罩上的“显示封面”按钮后，才在本次页面会话中记住该 VN 的显示状态、请求图片并解开遮罩；显示状态只在内存中，不落盘，不超过当前页面 ViewModel 的生命周期。显示失败时恢复可重试的遮罩占位。
- 遮罩按钮的 `contentDescription` 说明当前作品封面被遮罩以及点击可显示；图片显示后提供作品标题作为替代文本。
- **剧透标签**：设 `tags` 为详情响应中的标签列表；`spoiler` 为 `0` 时不剧透，`spoiler` 为 `1` 或 `2` 或字段缺失/异常时归入剧透组。详情页默认只展示非剧透标签；剧透标签收在“含剧透标签（N）”的折叠入口中，折叠时不显示标签名称。用户点击后展开并显示全部剧透标签；折叠/展开状态只存在于页面内存，默认折叠，不落盘。

## 6. 状态与写回一致性

### 6.1 页面状态模型

所有页面都用显式状态驱动，UI 只有这几种可见形态：初始/空闲、加载中、内容、空态、错误（可重试或仅返回）、无权限/未登录门控。每次进入加载先进入加载态；失败显示中文错误与“重试”按钮（重试只重发当前读取请求）；空态使用 `LwqEmptyState`，加载态显示文字“加载中…”或骨架占位，且与最终布局同高以减少跳动。

| 页面 | 加载/成功/空态/错误要点 |
|---|---|
| VNDB 入口 | 静态入口；显示账号摘要（未登录/用户名）与三个入口；不发起个人数据请求 |
| 搜索 | 初始提示“输入关键词搜索”；输入去抖 300ms；有结果渲染卡片列表；空结果显示“未找到相关作品”；失败保留当前查询与输入并显示重试；清空输入立即取消请求并回到初始提示 |
| 我的列表 | 未登录显示登录引导；无 `listread` 显示权限说明；受权后加载第 1 页并串行用 `more` 翻完；列表为空显示空态；首页失败显示整页错误与重试；后续页失败在列表底部显示“加载失败，点击重试”，已加载条目保留，重试只重请求失败的那一页 |
| 账号 | 显示 token 状态、已验证账号与权限；验证请求在途时按钮显示“验证中…”并禁用；失败显示原因并保留输入；成功显示“已保存”并清空输入 |
| 详情 | 公开详情与个人基线分别独立加载；公开详情成功即可显示内容；个人部分未登录/无权限时显示提示；任一部分失败各自提供可重试错误，不把公开数据失败伪装成空详情 |

搜索防抖与取消：

- 输入变化时取消上一个待触发的去抖任务与上一个在途搜索 Job，再启动 300ms 去抖计时；只对非空 `trim()` 后的查询发请求。
- 每次搜索请求带本地请求序号；只有序号最新且未被取消的响应可以写入结果；旧请求迟到的成功、错误与解析异常一律丢弃，不覆盖新查询的结果。
- 清空输入立即取消去抖与在途请求，显示初始提示，不等待计时结束。
- 搜索进入详情再返回时，保留输入与结果，不自动重发；页面销毁后不保留。

### 6.2 写回状态机

详情页的收藏编辑是唯一写回路径。状态机如下：

```
Closed
  └─ 点击编辑（已登录、canRead 且 canWrite、基线已就绪、当前代际白名单已加载）→ Editing
Editing（本地草稿，未改服务端状态）
  ├─ 取消 / 关闭（无写回在途）→ Closed，丢弃未保存草稿
  └─ 保存（校验通过且至少一个键需要发送）→ Saving
Saving（唯一在途写回；PATCH 请求进行中）
  ├─ 收到 204 → Rereading（单条 POST /ulist 进行中）
  ├─ 非 204 / 网络 / 解析失败 → Failed（草稿保留，浮层保持打开）
  └─ 401 / 403 → AuthFailed（草稿保留，浮层保持打开，token 保持）
Failed / AuthFailed
  ├─ 用户手动再次保存 → Saving
  └─ 用户显式关闭 → Closed，丢弃草稿
Rereading（唯一在途读取）
  ├─ 返回有效基线 → 原子发布新快照，进入 Succeeded，随后关闭浮层 → Closed
  └─ 读取失败或结果为空 → RefreshFailed（已写入未核实；草稿保留；只提供“重新读取”）
RefreshFailed
  ├─ 重新读取成功 → 发布快照并关闭
  └─ 用户显式关闭 → Closed；对应 VN 的个人状态标记为过期
```

硬性规则：

- **单一在途**：同一账号会话同一时刻最多一个写回（PATCH 与其后的重读算同一轮写入）。当状态是 `Saving` 或 `Rereading` 时，保存按钮、方法入口与重复点击全部拦截；保存按钮显示“保存中…”并处于禁用态。不得出现两个并行 PATCH。
- **悲观更新**：草稿输入只改变浮层内状态；详情页的收藏徽标、标签、评分与我的列表条目在重读成功前保持旧的服务端快照，不做乐观改写。草稿值在重读成功前不进入任何页面显示。
- **失败保留草稿**：除用户显式关闭或成功完成外，`Failed`、`AuthFailed`、`RefreshFailed` 都保留草稿中的状态、标签与评分文本以及错误说明。`Failed` 与 `AuthFailed` 重新启用保存按钮，由用户手动决定是否再次保存；`RefreshFailed` 的保存按钮保持禁用，只保留只读的“重新读取”按钮。没有自动重试、没有退避、没有离线队列、没有后台续写。
- **在途期间不可关闭**：`Saving` 与 `Rereading` 时，系统返回、页内返回、点蒙层与关闭按钮都不关闭浮层；浮层内交互控件禁用。`RefreshFailed` 之后可以用“重新读取”或在确认文案中选择关闭，关闭后该 VN 标记为过期。
- **成功条件**：只有 `204` 之后的单条重读成功并发布快照才算成功；仅收到 `204` 不得提前视为成功，也不得把草稿直接写入本地快照。
- **重读失败不重发 PATCH**：`204` 已证明服务端接受写入，后续只重读。界面文案区分“写入未确认”（可以手动再保存）与“已写入、状态读取失败”（只重读）。

### 6.3 成功后跨页一致

- 会话级 `VndbRepository` 是当前代际下个人状态的唯一来源：按 `vnId` 保存已确认的 `ListEntrySnapshot`，并保存标签表白名单与我的列表快照。页面 ViewModel 从仓库派生态，不各自保存一份收藏事实。
- 写回成功时，仓库用重读得到的 `ListBaseline` 原子替换该 `vnId` 的已确认快照，并递增写回版本号。详情页据此更新收藏显示；任何进入别的详情页或重新进入详情页的读取都使用该快照或更新后的服务端值。
- 我的列表观察写回版本号与快照：若该 VN 已在当前列表快照中，就地用重读结果更新条目的评分、标签与 `Voted`；若基线原本为空（本次 upsert 新加入列表），则把列表标记为过期并从第 1 页重载。由于列表按 `lastmod` 倒序，新写入或更新的条目会出现在重载后的第一页。
- 写成功后从详情返回我的列表时，列表必须显示重读后的状态；不要求用户手动下拉或重新进入页面。若列表重载失败，显示错误与重试，不显示过期数据冒充最新值。
- 标签表在账号代际内可缓存并复用；每次进入我的列表或编辑前若缓存缺失则重新读取 `GET /ulist_labels`，读取失败时我的列表进入错误重试，详情编辑入口显示标签表加载失败，不用旧账号或空表构造写回请求。

## 7. 三皮肤 UI 硬约束

### 7.1 约束

1. 全部界面元素复用 `:core:designsystem` 的 `Lwq*` 公共组件与 `LwqTokens`。`feature:vndb` 不直接实例化 Material3、MIUIX、Blue Archive 专属的输入框、按钮、卡片、弹层、选择控件；不调用 `MaterialTheme`、`MiuixTheme`、`BaTheme` 或任何皮肤枚举分支。
2. 颜色、间距、圆角、字号与描边只读 `LocalLwqTokens.current` 的 `colors`、`spacing`、`shapes`；不使用十六进制颜色字面量、不硬编码皮肤配色、不用 `when (skin)` 分支。错误强调用 `tokens.colors.danger`，主操作与选中用 `primary`/`primaryContainer`，浮层底色由 `LwqDialogSheet` 自己读取 token。
3. Material3、MIUIX、Blue Archive 三套皮肤都要适配**搜索、详情、账号、我的列表、编辑浮层**；每套皮肤都要验收深浅色、Compact / Medium / Expanded 三档布局、长文本、空态、禁用态、44dp 触控、键盘、滚动与返回。
4. 交互命中区最小 `44.dp × 44.dp`，三套皮肤一致。`LwqButton` 通过 `Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)` 保证；`LwqIconButton` 显式传 `size = 44.dp` 或更大；状态四选一与标签多选使用整行可点区域（行高至少 44dp），评分与 token 输入用 `LwqTextField`（最小高度 48dp）。搜索框用 `LwqTextField` 搭配独立的 `LwqIconButton`（44dp）清除按钮，避开 `LwqSearchField` 内部 24dp 的清除命中区。

### 7.2 组件映射

| 用途 | 使用的公共组件或令牌 |
|---|---|
| 文本、标题、提示、错误 | `LwqText`（页面大标题可用 `LwqScreenTitle`），颜色取 `tokens.colors.textPrimary`、`textSecondary`、`danger` |
| 搜索输入、评分输入、token 输入 | `LwqTextField`（搜索 `imeAction = Search`；评分 `keyboardType = Decimal`；token `visualTransformation = PasswordVisualTransformation()`） |
| 按钮与图标按钮 | `LwqButton`、`LwqIconButton`（含返回、清除、重试、显示封面） |
| 卡片与分组 | `LwqCard`、`LwqSettingsGroup`、`LwqSettingsRow` |
| 状态四选一 | 四行 `LwqRadioRow`（整行可点；再点已选状态即可回到未设置） |
| 其他标签多选 | 每个标签一行 `LwqSettingsRow`，行尾放 `LwqCheck`，整行与勾选框都触发同一切换；行点击区不小于 44dp |
| 空态 | `LwqEmptyState` |
| 加载、加载更多失败、过期提示 | `LwqText` 或 `LwqCard` 内的文本加 `LwqButton`；不引入皮肤专属的进度或提示组件 |
| 编辑浮层 | 只用 `LwqDialogSheet`（`LwqSheetPosition.Bottom`）+ `LwqSheetHeader` + `LwqButton` 等 `Lwq*` 组件；不直接用 `Dialog`、`Popup`、`ModalBottomSheet`、`AlertDialog` |
| 图标 | 仅 `LwqIcon` / `LwqIconButton` 包装的 `ImageVector` |
| 封面图 | Compose foundation 的 `Image`/`Box` 布局绘制，遮罩、占位、边框全部取 `LwqTokens` |

### 7.3 布局、长文本与系统交互

- **Compact**：单列铺满可用宽，页面左右留 `tokens.spacing.large`；五页都处于沉浸路由，底栏隐藏；页内返回键在标题行左侧。内容滚动容器末尾保留系统导航与输入法安全间距。
- **Medium / Expanded**：单列居中，搜索、我的列表、详情内容最大宽度 720dp，账号页最大宽度 560dp，页面左右留 `tokens.spacing.xlarge`；不新增分栏或另一套导航，Rail 照旧由外壳提供。卡片、输入框与弹层随容器宽度自适应，不出现被拉成长条的输入框。
- **编辑浮层**：三档均用 `LwqDialogSheet` 底部位置；内容区最大宽度 640dp 居中，纵向由浮层自身滚动承接键盘；键盘弹出时保存按钮与当前输入项可达。IME 返回先收键盘，再收浮层，最后才退回页面；`Saving`/`Rereading` 期间系统返回与点蒙层不关闭浮层。关闭由 `LwqDialogSheet` 的 `visible` 驱动，退场动画结束后才卸载内容，草稿在退场期间仍可见。
- **长文本**：列表标题最多两行、超出省略并保留完整内容在详情；详情标题、别名、简介、标签名与错误文案按可用宽度换行，不截断按钮文字；评分与用户名等短文本不挤压按钮。文本字体大小、行高与最大行数通过 `LwqText` 参数和 token 控制，不固定像素高度裁切内容。
- **空态与禁用态**：空态用 `LwqEmptyState` 在三种皮肤与三档下都居中且可读；禁用态保留可读对比，仅降低视觉权重，语义上标记为不可用并拦截点击；加载中状态与内容状态在同一布局槽位切换。
- **返回与滚动**：所有列表可滚动到末尾条目与底部错误/重试；键盘弹出时输入框、浮层保存按钮不被遮挡；系统返回与页内返回逐级一致；浮层退场中不响应保存或关闭的重复触发。
- **深色与浅色**：`LwqTheme` 的 `LwqThemeMode` 决定明暗；页面不自行判断系统深色，不使用 `isSystemInDarkTheme`；遮罩、占位、错误、选中与禁用态在明暗两套 token 下都保持可读。

## 8. 测试与验证

### 8.1 TDD 纪律

每个可测单元先写失败测试，再写最小实现使其通过，最后在测试保护下整理。测试只针对本地合约与纯逻辑；所有 HTTP 测试指向 `127.0.0.1` 的 `HttpServer`，token 使用虚构测试值，账号 id/用户名使用虚构值。任何自动化测试都不访问 `api.vndb.org`、真实 VNDB 账号、真实 token 或真实 PATCH；测试基址通过内部构造注入，生产基址仍固定为 HTTPS。

### 8.2 测试分层与必备用例

**A. 本地 `HttpServer` API 合约测试（纯 JUnit，真实 `HttpURLConnection`）**

- `GET /authinfo`：方法、路径、`Authorization` 头为 `Token ` 加测试 token；200 解析 id/username/permissions；401、403、5xx、超时、非 JSON、缺字段分别映射到对应错误；失败时不保存 token（用假的 token 存储观察无写入）。
- `POST /vn` 搜索：方法、路径、JSON 正文含 `filters = ["search","=",查询词]`、`sort = "searchrank"`、`results = 20`、`page = 1`；`count` 键缺失；不带 `Authorization`；响应解析结果；空结果与错误。
- `POST /vn` 详情：按 `vnId` 过滤、`results = 1`、字段覆盖封面敏感度与剧透标签；错误 id、空结果、错误类型、`id` 不匹配的响应处理。
- `POST /ulist`：每个请求都带显式 `user`，翻页后的每一页也带；`results <= 100`；请求体没有 `count` 键，响应不含 `count` 也能完成；第一页 `more = true` 时请求第 2 页并带相同 `user`，`more = false` 时停止且总请求数正确；`more` 类型错误、`more = true` 却空页判为解析错误；单条基线与 204 后重读带 `filters` 与 `results = 1`。
- `GET /ulist_labels`：带认证头；不请求 `count`；解析标签表；重复标签与未知 id 的处理；白名单派生结果。
- `PATCH /ulist/{vnId}`：方法、路径、认证头、`Content-Type`；正文只出现允许的键；断言不含 `labels`、`notes`、`started`、`finished`；状态切换时 `labels_set`/`labels_unset` 正确且互斥；`vote` 为 `10..100` 或 `null`；无变化时不发请求；`204` 之后确实发起了单条重读且未发第二个 PATCH；重读成功后返回新快照；重读失败保留“已写入未核实”；非 204 不触发重读；服务端收到 401 或 403 后 token 存储仍保有原 token，且没有 DELETE 请求。
- 安全合约：任何请求的 URL 都不含测试 token；服务端回显 token 的错误正文在错误文案中被替换为脱敏标记；封面请求不携带 `Authorization`；3xx 不跟随且目标地址收不到第二个请求；所有测试请求中不出现 `DELETE`。

**B. Robolectric 与真实 `org.json`**

- 覆盖 `AuthInfo`、搜索摘要、详情（含标签与封面字段）、列表页、单条基线、标签表、错误体与请求体编解码。
- 覆盖 `null`、缺字段、类型错误（字符串当数字、数字当字符串、数组当对象）、`vote` 越界、`spoiler` 异常、嵌套 `image`/`tags`/`labels` 字段；断言严格失败路径，不出现静默默认值。

**C. `VndbTokenStore`**

- 纯 JVM：用真实 JCE `AES/GCM/NoPadding` 与测试密钥验证信封往返、每次保存 IV 不同、篡改密文或 IV 失败、错误密钥失败、截断/空信封失败、版本字节不符失败；明文 token 不出现在信封字符串中。
- Robolectric：写入 `vndb_account` 后直接从 SharedPreferences 读取，断言 XML 中无 token 明文；重新构造存储实例仍可解密；清除后密文消失且返回空；损坏密文得到“无有效 token”而不崩溃；prefs 文件名、键名与 Keystore 别名常量都与 WebDAV 的 `webdav_sync` 与 `lwq-vault.webdav.password` 不同。
- 架构断言：`feature:vndb` 不依赖 `:core:sync`，源码不引用其中任何密码类；真实 Android Keystore 用例只放设备验收。

**D. 路由、权限、写回与状态纯函数**

- 路由：`VndbTool.id == "vndb"`；五个路由常量与 `detailRoute` 构造正确；`immersiveRoutes` 精确等于五个模式且全部带 `toolbox/vndb` 前缀；入口、搜索、我的列表、账号、详情注册一一对应；非法 `vnId` 不进入网络层。
- 权限：`permissions` 到 `canRead`/`canWrite` 的真值表覆盖无权限、仅 `listread`、仅 `listwrite`、两者都有、带未知权限；门控在仓库层拦截未授权请求的用例。
- 投票：`1.0 ↔ 10`、`8.5 ↔ 85`、`10.0 ↔ 100` 边界往返；`1.5` 的 UI 输入得到 API 值 `15`；`0`、`10.1`、`10.01`、负数、非数字、多位小数都被校验拦截；空输入与清除映射为 `null`；API 返回 `9` 或 `101` 判解析错误。
- 标签差分：设置/切换/清空状态；多选其他标签；自定义标签；基线含多个状态时的规范化；白名单外 id 被拦截；`0` 与 `7` 永不进入 set/unset；`labels` 整体覆盖键永不出现；清空全部标签与评分时只生成 `labels_unset` 与 `vote: null`，不生成 DELETE；无变化不生成请求；白名单外标签保持在基线中不被触碰。
- 状态机：`Saving`/`Rereading` 期间第二次保存被拦截；失败保留草稿；204 后必须先 `Rereading` 才能进入成功；`RefreshFailed` 只重读；取消/显式关闭的转换。
- 会话代际：旧代际的搜索、列表、基线与重读响应被丢弃；token 替换或清除后代际变化，旧快照被清空。
- 展示纯函数：敏感阈值边界（`1.0` 不遮罩、`1.0001` 遮罩、`violence > 1.0` 遮罩、缺失/非有限值遮罩、`null` 图片走无封面）；剧透标签分组（0 可见，1、2、缺失均折叠）；搜索去抖取消与旧请求序号丢弃（使用可注入时钟/调度器断言，不引入额外运行时依赖）。

### 8.3 最终门禁命令

实现完成时在仓库根目录依次执行并全部通过：

```powershell
.\gradlew testDebugUnitTest
.\gradlew :app:assembleDebug
.\gradlew lintDebug
```

`testDebugUnitTest` 必须覆盖 `:feature:vndb` 的全部 JVM 单测（包括 Robolectric 用例）；`assembleDebug` 产出可安装调试包；`lintDebug` 通过且不新增与 VNDB 模块相关的错误。以实际退出码、测试报告与任务输出为准；局部任务通过不替代三项门禁。本次文档提交不运行这些构建命令，也不宣称它们已通过。

### 8.4 三皮肤 UI 验收矩阵

实现完成后在设备或模拟器上验收，并保留对应截图、界面树或录屏证据；未执行的项目如实记为未验收。对 Material3、MIUIX、Blue Archive 三套皮肤，每套分别覆盖浅色与深色，并在 Compact、Medium、Expanded 三档下检查搜索、详情、账号、我的列表、编辑浮层：

- 布局：无重叠、无裁切、无被底栏或 Rail 遮住的条目；宽屏内容遵守最大宽度；长标题、长标签名、长简介、长错误文案正常换行或省略。
- 状态：加载中、内容、空态、错误与重试、未登录、缺少权限、只读、禁用态都可见且可读；禁用控件点击无效果且有无障碍禁用语义。
- 触控：返回、清除、显示封面、保存、重试、状态行、标签行、清除评分等所有可点目标命中区至少 44dp。
- 输入与导航：弹出键盘时输入框与保存按钮可达；浮层内滚动可到所有标签与底部按钮；系统返回按“键盘 → 浮层 → 页面”逐级消费；页内返回与系统返回一致；`Saving`/`Rereading` 时浮层不会因返回或点蒙层而关闭。
- 视觉：遮罩封面、剧透折叠、错误色、选中态、禁用态、深色与浅色在三种皮肤下层次清楚；搜索、列表、详情、账号、编辑浮层五处均已覆盖，不以其中一处代表其余。

## 9. 用户验收：真实环境

以下各项依赖真实 VNDB 账号、真实 token、真实 Android Keystore 与真实网络写回，不在自动化测试中执行，也不在交付说明里冒充已完成。每项在用户自己的设备与账号上由用户执行或确认，结果单独记录；未执行即保持未验收状态。

1. **真实 token 与 Keystore**：用户在账号页输入自己的真实 token，验证成功并显示用户名与权限；强制停止进程后重新打开，应用能从 Android Keystore 解密 token 并保持已登录；检查 `vndb_account.xml` 中只有密文，明文 token 不出现在首选项、日志与错误提示中；清除 token 后需要重新输入。
2. **真实权限门控**：使用仅有 `listread` 的 token 时，我的列表可读、详情编辑入口只读；缺少 `listread` 的 token 不触发个人接口；401（无效 token）与 403（权限不足）后已保存 token 仍在，直到用户手动清除或替换。
3. **真实读取**：个人列表通过 `more` 翻页完整读取，页面与 VNDB 网站上的列表、标签、评分一致；私有标签按 `listread` 可见；敏感封面默认遮罩，点击后才显示；剧透标签默认折叠。
4. **真实写回**：用户选一个自有账号下的 VN，在详情页修改状态、其他标签与评分并保存；观察到 `204` 后重读，详情与我的列表同步更新；在 VNDB 网站上核对状态互斥、标签、评分与 Voted 自动变化；随后清空标签与评分并确认条目仍留在列表中（验证 upsert 与“清空不等于删除”），且全程没有 DELETE 请求。
5. **真实失败路径**：至少在设备上制造一次网络中断或服务端错误，确认草稿保留、无自动重试、手动重试行为符合状态机；有条件时验证 204 后重读失败只触发“重新读取”。

## 10. 交付边界清单

- 新增文件只来自 `feature/vndb/` 模块自身与本文档；既有文件只修改 2.2 节列出的三处装配。
- 不新增第三方运行库，不修改版本目录、镜像配置、数据库 schema、既有机型配置或既有测试。
- 不把本文档的实现计划、任务拆分或代码改动带入本次提交；本次只交付这一份设计规格。
