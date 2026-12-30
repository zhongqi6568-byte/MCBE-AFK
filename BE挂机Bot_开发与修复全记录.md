# BE 挂机 Bot 开发与修复全记录

> 安卓端 Minecraft 基岩版（BE）协议层挂机 Bot：Kotlin Compose 壳 + Rust cdylib 纯协议内核。
> **当前版本：0.9.78 / versionCode 90。** 综合交接手册见 `维护者完全指南_改动清单与协议Bug修复.md`（全部改动与协议 Bug 修复细节）。 本文历史记录保留，但涉及路径/版本/功能的部分已按 2026-12-30 当前源码更新；构建、改代码与验证以 `HANDOFF.md` 为准。
> 本文汇总**项目目标、选型决策、实现方式、已实现行为、演进改动过程、每条 bug 的现象/根因/定位手段/修复方式、编码约定、构建纪律与待办**，供接手 AI 或新对话框快速对齐。
> 状态口径：每条结论标注 **【已真机验证】/【编译通过，待真机验证】/【未完成】**，不把编译通过当成真机修好。
> 记录基准：2026-12-25 源码。

---

## 一、项目目标与范围

- **做什么**：在安卓手机上跑无 3D 世界渲染的协议层 Bot，提供 5 页界面（信息：主信息/聊天信息/坐标信息；首页：账号与在线时长；设置；日志；关于），后台低占用常驻进服保活。
- **第一阶段范围**：完成正版/离线身份握手，进服后保活不掉线；**不做走动、玩家输入、背包操作**。
- **目标服参考**：`mcywx.top:19132`（公告支持 1.21.3X–26.5X，禁用 26.6X）。
- **非目标**：不做客户端渲染、不做图形化操作模拟、不做 NEtherNet/NetherNet 语音通道（当前走 RakNet）。

---

## 二、选型与架构决策（为什么这么实现）

### 2.1 进程模型：单进程，不为每个 Bot 开进程
- 原生 Kotlin 界面、前台服务、通知、唤醒锁挂在**主进程**；Rust 内核以 `cdylib` so 同进程加载；多个 Bot 跑在同一个 tokio runtime 的异步 task 里。
- 命令与状态经 JNI / JSON 桥在壳与内核之间传递。
- **排除的方案**：
  - WebView 壳：可能额外拉起渲染进程；
  - Node.js / Python / Termux / 容器：另起解释器/虚拟机运行时，进程数和内存都更重；
  - 桌面 GUI 框架（eframe/egui 等）：是桌面壳，不能直接搬安卓。

### 2.2 运行时：Rust native 交叉编译，内存优先
- 用户以**运行内存**为第一优先、磁盘包体可放宽：选 Rust native 编译 arm64 so 内嵌 APK，而不是带解释器的脚本运行时。
- 多版本兼容**不做多份 Bot 客户端**：版本差异属于数据包 schema 与 ID 映射变化，应在协议层按握手协商结果切换规则，上层业务只碰抽象事件。
- 协议 schema、物品/实体 ID 表、资源按需加载或 mmap，不常驻内存（当前阶段未做资源打包）。

### 2.3 职责边界
| 层 | 技术 | 职责 |
|---|---|---|
| 壳层 | Kotlin / Compose | UI、微软/Xbox 登录、多账号持久化、配置持久化、日志缓冲、前台服务 |
| 内核 | Rust（tokio） | RakNet 连接、握手、进服保活、命令消费、状态/位置/日志回写 |
| 桥 | JNI + JSON | 字符串/JSON 跨层，符号名 `Java_com_be_afk_NativeBridge_*` |

---

## 三、目录与源码实现

### 3.1 目录结构
```
be-afk/
├─ HANDOFF.md / 接手参考.md / refs内核改动说明.md
├─ patches/bedrock-rs-afk.patch         refs 相对上游的全部改动补丁
├─ android-compose/                     Kotlin Compose 壳（当前主界面工程）
│  ├─ app/src/main/java/com/be/afk/     业务：账号、登录、配置、桥、日志、聊天存储（ChatStore）、文件日志（FileLog）
│  │  └─ auth/                          登录管理器 / 账号存储 / 在线凭证提取
│  ├─ app/src/main/java/com/example/couitpl/ 界面：信息/首页/设置/日志/关于 + 详情/登录页 + 服务 + 液态底栏
│  ├─ beafk.keystore                    签名密钥（仅完整版包含；精简版 norefs 已移除签名配置与 keystore，公开前请自行配置签名）
│  ├─ settings.gradle.kts / app/build.gradle.kts / gradle.properties
├─ rust/                                Rust cdylib 内核（libbe_afk.so）
│  ├─ src/                              bedrock.rs / bedrock_core.rs / state.rs / runtime.rs / jni.rs / file_log.rs ...
│  ├─ .cargo/config.toml                NDK clang/ar 链接环境变量
│  ├─ Cargo.toml / Cargo.lock
│  └─ patch_skip_packets.py             崩溃包补丁脚本（4 包 × 5 版本，可复跑）

refs/bedrock-rs/                        第三方开源协议层 bedrock-rs（Apache-2.0，path 依赖；完整包附带，精简包不含）
```
Rust 是 path 依赖：`bedrock = { path = "../../refs/bedrock-rs/bedrock", ... }`，相对 `be-afk/rust`，脱离该相对位置无法编译。**精简包（没有 refs）**需先按下节“refs 源码准备”获取。

### 3.1.1 refs 源码准备（没有 refs 时必做）

完整版源码包已带 `refs/bedrock-rs`，保持 `be-afk/` 与 `refs/` 同级即可。精简版按任一种方式补上：

```bash
cd <项目根>
mkdir -p refs
# 方式一（推荐）：上游克隆 + 应用本工程补丁
git clone https://github.com/bedrock-crustaceans/bedrock-rs.git refs/bedrock-rs
git -C refs/bedrock-rs apply "$(pwd)/be-afk/patches/bedrock-rs-afk.patch"
# 方式二：从完整版源码包拷贝 refs/bedrock-rs
```

补丁基于 2026-12-25 上游 `1b47239`；若上游更新导致冲突，可用 `git apply -3` 或按 `refs内核改动说明.md` 手工加 `SkipNbt` + 运行 `rust/patch_skip_packets.py --apply`。没有补丁会在收到 NBT 包时重新触发 SIGABRT。也可把补丁推到自己的 bedrock-rs fork 后把 `Cargo.toml` 改成 `git = "..."`，保留上游 LICENSE/NOTICE。

### 3.2 Rust 内核逐文件职责
| 文件 | 职责 |
|---|---|
| `lib.rs` | crate 入口，注册各模块、panic hook、日志初始化 |
| `bedrock.rs` | 按协议号分发到各版本 mod；每个版本 include 同一实现 |
| `bedrock_core.rs` | 连接/登录握手/保活循环实现，被各版本 mod include |
| `state.rs` | 跨层共享状态：`Status`/`Cmd`/`AuthCreds`/`BotConfig`/`BotInfo`、全局 Mutex 状态、内存日志队列 |
| `runtime.rs` | tokio runtime 持有、Bot 注册/启动/停止/命令投递、快照/账号 JSON 序列化 |
| `jni.rs` | JNI 导出符号，把壳层调用转成 runtime 调用 |
| `auth.rs` | **历史死代码**：手写 Rust reqwest 登录链（真机卡死，已停用，保留不删） |
| `accounts.rs` | 内核侧账号文件读写（当前登录以 Kotlin 侧为准，配套保留） |
| `file_log.rs` | Rust 侧 `be_afk.log` 落盘（目录可动态切换到 /sdcard/BotsFile/BotsLog；UTC+8 时间） |
| `panic_hook.rs` | 全局 OnceLock 只挂一次 panic hook，带 `Backtrace::force_capture()` 逐行落文件 |
| `android_log.rs` | 桥接 Android logcat 标签日志 |

### 3.3 Kotlin 壳逐文件职责
| 文件 | 职责 |
|---|---|
| `NativeBridge.kt` | JNI 声明，`System.loadLibrary("be_afk")`，方法名与 Rust 符号逐段对齐 |
| `BotStore.kt` | 壳层单一数据源：轮询内核快照、镜像内核日志、把账号+配置拼成 BotConfig 推给内核、启动/停止 |
| `AfkConfig.kt` | 单账号挂机配置模型、协议版本表、按账号持久化、运行时状态与在线时长计算 |
| `BotModels.kt` | 壳层视图模型（BotView / AccountView / LoginView 解析内核 JSON） |
| `FileLog.kt` / `LogStore.kt` | LogPaths（/sdcard/BotsFile 或私有目录回退）+ `app_debug.log` / 界面三桶内存日志 |
| `ChatStore.kt` | 聊天内存缓存（最近 200 条）、进服满 60 秒建会话文件并追加、发送聊天 |
| `auth/AuthManager.kt` | 微软授权码登录流程、登录状态机、协程换链、错误归类 |
| `auth/AccountStore.kt` | 多账号持久化（filesDir/xal/Accounts.json），按 gamertag/msUserId 去重覆盖 |
| `auth/OnlineCreds.kt` | 从序列化会话提取在线身份材料（P-384 私钥标量、multiplayer token、xuid、昵称） |
| `example/couitpl/BotApp.kt` | 根组合、路由分支、背景/磨砂 Provider 常驻 |
| `example/couitpl/BotPanel.kt` | 首页卡片、账号区、Bot 区、详情独占页、移除确认弹窗 |
| `example/couitpl/BotRuntime.kt` | 壳层运行时状态与时钟 |
| `example/couitpl/KeepAliveService.kt` | 前台常驻服务（specialUse 类型） |
| `example/couitpl/MainActivity.kt` | 入口 Activity |
| `example/couitpl/glass/*` | 液态底栏拖拽/动画/高光（基于 Kyant0 AndroidLiquidGlass） |

### 3.4 JNI 桥与状态模型约定
- **JNI 符号对齐**：Kotlin 类包路径 `com.be.afk.NativeBridge`，对应 Rust 导出 `Java_com_be_afk_NativeBridge_*`；段不一致则加载/调用不到。
- **命令枚举（serde）**：`#[serde(tag = "type")]` 内部标签，但每个变体写成**显式 struct**（如 `Chat { value: String }`），字段名在 Rust 与 Kotlin 两侧一致。Wire 形状：
  - `{"type":"Chat","value":"你好"}`
  - `{"type":"Goto","x":..,"y":..,"z":..}`
  - 单元变体 `{"type":"Stop"}`
- **状态枚举**：`Offline / Connecting / Online / Error`，序列化为 `offline / connecting / online / error`。
- **在线身份 `AuthCreds`**：`priv_scalar`（48 字节大端 P-384 私钥标量 base64）、`mp_token`（绑定该会话公钥的 multiplayer signedToken）、`xuid`、`name`。**判定在线**：`priv_scalar` 与 `mp_token` 都非空；任一为空回退离线身份。
- **配置 `BotConfig`**：name/edition/host/port/use_account/account/protocol/auth/diag；端口为 0 时取默认 19132，协议为 0 时回退默认最新版。

### 3.5 协议版本支持与映射
当前 `Cargo.toml` feature 编译进 so 的版本：

| 协议号 | MC 版本 | 状态 |
|---|---|---|
| 685 / 686 | 1.21.0~1.21.3 | 0.9.76 新增，真机通过（随 1.21.0~1.21.80 批次） |
| 712 / 729 / 748 / 766 / 776 / 786 | 1.21.20~1.21.70 | 0.9.76 新增，真机通过（随 1.21.0~1.21.80 批次） |
| 800 / 818 / 819 / 827 / 844 / 859 / 898 | 1.21.80~1.21.130 | 1.21.80 真机通过；1.21.90 登录 `NotAuthenticated` 已在 0.9.77 修复待复测；1.21.93~1.21.130 待逐档真机 |
| 924 / 944 / 975 / 1001 | 1.26.0~1.26.30 | 已编译 |
| 2168 | 1.26.40 | 已编译 |
| 2169 | 1.26.45 | 已编译 |
| 2193 | 1.26.50 | 已编译（目标服支持上限） |
| 2225 | 1.26.60 | 已编译（公告禁 26.6X，慎用） |
| 2259 | 1.26.70 | 已编译（实测连不上目标服） |

**1.21 全系（685~898）已在 0.9.76 适配启用，0.9.77 修复 1.21.90+ ClientData 校验**：`bedrock.rs` 用 `version_mod_121!`（三种 AuthInput 布局、v662/v898 聊天指令 Interact、v662/v800 玩家列表、v800 玩家位置、712+ LoadingScreen、v662/v712 背包与响应、v685/712/729+ 三代槽位引用、v776+ 物品注册表 runtime_id）；登录信封 `<818` 旧 `{"chain":[...]}`、`818..=898` 新证书包裹、`>=924` 仅 Token；`bedrock_core.rs` 对 `<924` 用 `prepare_client_data_121` + `client_data_json` 按版本生成 ClientData（补 `IsEditorMode`、去 1.26 字段、合法 `SelfSignedId`/`PlayFabId`、`<818` 补 `ThirdPartyNameOnly`、`>=844` 去 `PlayFabId`）；`dispatch_once`/`spawn`/`upgrade_candidates` 已含全部 24 协议。0.9.78 起 v898 指令布局（1.21.130 与 1.26 全系）的 `CommandRequestPacket.version` 设为 `"latest"`。**1.26 旧协议 924 / 944 / 975 / 1001 用 `version_mod_old!`**；选到未启用协议时内核记日志 `Protocol {other} kernel not enabled yet` 并断开。
壳层 `ProtocolVersions.all` 列出全部 1.21.x + 1.26.x 选项，默认最新 2259。

### 3.6 握手与保活流程（`bedrock_core.rs`）
**登录握手（`login`）**：
1. 发 `RequestNetworkSettingsPacket` → 收 `NetworkSettingsPacket`，协商压缩算法/阈值，启用压缩；
2. 发 `LoginPacket`（身份链）；
3. 循环收包：`ServerToClientHandshakePacket` → 完成加密握手、启用加密、回 `ClientToServerHandshakePacket`；`PlayStatusPacket.LoginSuccess` 登录成功；`PlayStatus` 其他值或 `DisconnectPacket` 即拒绝/断开。

**进服保活（`run`）**：
- 构造身份：在线（有凭证）用 P-384 私钥 + Token 构造 `ClientIdentity::online`；否则 `ClientIdentity::offline` 自签身份。
- 打开 RakNet 连接（30s 超时），跑握手；成功记 `Login successful`。
- 主循环 `tokio::select!` 同时处理收包与命令：
  - `ResourcePacksInfoPacket` → 回资源包响应 `DownloadingFinished`；
  - `ResourcePackStackPacket` → 回 `ResourcePackStackFinished`；
  - `StartGamePacket` → 记录 runtime_id、记录出生坐标，发 `RequestChunkRadiusPacket`(半径 4)；
  - `PlayStatusPacket.PlayerSpawn` → 回 `SetLocalPlayerAsInitializedPacket`，置 `Online`，记 `Spawned in the world`；
  - `DisconnectPacket` → 返回错误；
  - 命令：`Disconnect` 断开；`Stop` 忽略；其余命令在 AFK 模式记录"Command ignored"，不执行。
- 任务结束后：正常断开置 Offline；出错置 Error 并写错误日志。

### 3.7 登录与身份链路（Kotlin 侧为准）
**依赖**：`com.github.RaphiMC:MinecraftAuth:5.0.2`（JitPack）+ `net.lenni0451.commons:httpclient/gson:1.9.2`。库内部完成 MSA → Xbox 用户令牌 → XSTS(RP=multiplayer.minecraft.net) → Bedrock 链，含 PlayFab/multiplayer token/证书链及刷新方法。

**授权码流程（首选）**：
1. `MsaApplicationConfig(clientId=BEDROCK_ANDROID_TITLE_ID, scope=SCOPE_TITLE_AUTH, clientSecret=null, redirectUri=LIVE.nativeClientUrl, env=LIVE)`；
2. 拼 authorize URL（`client_id/response_type=code/response_mode=query/scope/redirect_uri/state/display=touch/prompt=select_account`），state 用 UUID 去横线随机串；
3. WebView 加载 authorize 页；`shouldOverrideUrlLoading` 拦截回跳（scheme/host/path 与 redirectUri 比对），从 query 取 `code/state/error/error_description`；
4. 先校验 state 相等、error 为空，再 `MsaAuthCodeTokenRequest` 换 MSA token → `BedrockAuthManager.create(...).msaApplicationConfig(cfg).login(token)`；
5. 主动 `upToDate` 拉取 multiplayer token 与证书链（懒加载 holder 不访问就不会换取，落盘 JSON 会空，内核只能回退离线）；
6. `BedrockAuthManager.toJson(auth)` 序列化整份 manager 落盘到 `AccountStore`。

**凭证提取（`OnlineCredsExtractor`）**：反序列化会话 → 取 `sessionKeyPair` 私钥，校验 `ECPrivateKey`、取 `getS()` 标量，去符号字节左padding 到 48 字节 base64；取 `minecraftMultiplayerToken.cached.token`、证书链 xuid/displayName。任一环节为空/异常 → `creds=null`，写诊断说明回退离线。

**登录 UI 状态机**：`Idle / Requesting / Authorizing(uri,state) / Finishing / Done(gamertag) / Error(message)`。
- 返回登录页只 `dismissUi()`（收起 UI，后台换链继续，成功自动落盘）；`backToIdle()` 才真正 cancel job 中止。
- 错误归类：UnknownHost/超时/SSL/MsaRequestException（invalid_grant、access_denied 等）分别给中文提示；XErr 2148916233/238/234 类是账号问题（未建档/未成年/未接受条款），不是代码 bug。

#### 登录实现的来源说明（参考 vs 抄袭）

- **协议链不是自研也不是 LeviLauncher 自研**：两端都调用第三方开源库 `MinecraftAuth 5.0.2`（RaphiMC，LGPL-3.0）+ `lenni0451 commons httpclient/gson`，MSA 授权码换 token → Xbox 用户令牌 → XSTS → Bedrock 登录/证书链/刷新全部在该库内部完成，本项目只负责接入。
- **接入思路参考了 LeviLauncher（Apache-2.0）**：其 `MsftAuthManager` / `MsftAccountStore` 的调用顺序与配置选择被当作参考实现，包括：
  - 应用配置：`BEDROCK_ANDROID_TITLE_ID` + `SCOPE_TITLE_AUTH` + `LIVE` 环境 + `nativeClientUrl` 回调；
  - authorize URL 参数：`response_type=code / response_mode=query / display=touch / prompt=select_account / state`；
  - 调用顺序：`MsaAuthCodeTokenRequest` 换 token → `BedrockAuthManager.create(...).msaApplicationConfig(...).login()`；
  - 字段提取：先 `upToDate` 拉 multiplayer token / 证书链，再从 profile settings 取 gamertag、xuid、displayName，最后 `toJson` 落盘；
  - 账号存储：`filesDir/xal` 目录、按 `msUserId` 去重覆盖、active 单选、空值不覆盖、UUID 作为 id。
- **代码是重写而非拷贝**：本项目为 Kotlin（协程/Job/Compose），LeviLauncher 为 Java 静态方法 + 回调风格；类名（`AuthManager` / `AccountStore` / `AuthAccount` vs `MsftAuthManager.java` / `MsftAccountStore.java`）、异常分类、UI 全部不同，未拷贝其 Java 源码文件。
- **许可证**：LeviLauncher 为 Apache-2.0，MinecraftAuth 为 LGPL-3.0；开源发布时在 `THIRD_PARTY_NOTICES` / README 中保留声明即可，无需单独向作者申请授权。
- **待对齐遗留**：`AuthManager.GAME_VERSION` 目前为 `"1.21.110"`（早期参考值），实际连接协议为 1.26.x，后续确认登录协商无影响后再对齐。

### 3.8 持久化
- **账号**：`filesDir/xal/Accounts.json`，Gson 序列化；同一 `msUserId` 重登覆盖更新令牌，不产生重复条目；记录 active 当前号。
- **挂机配置**：`filesDir/afk/<accountId>.json`，按账号 id 独立存，互不串联；含 host/port/重连区间/上线间隔/protocol。
- **内核侧账号文件**：`filesDir/accounts.json`（Rust `accounts.rs`，配套保留，当前登录以 Kotlin 为准）。

### 3.9 后台服务与权限（Manifest）
- 权限：`INTERNET`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`POST_NOTIFICATIONS`。
- 服务：`KeepAliveService`，`foregroundServiceType="specialUse"`，subtype `afk_bot`，`exported=false`。
- 应用 `allowBackup=false`；入口 `MainActivity` singleTop。
- 后台常驻还需：前台服务 + 常驻通知 + 唤醒锁 + 电池优化豁免（当前 Manifest 已声明服务与通知，唤醒锁/豁免引导按后续需要补）。

---

## 四、已实现行为清单

### 4.1 账号
- 微软账号 App 内 WebView 授权码登录；多账号列表展示；移除账号；当前号标识；同号重登覆盖；启动时从本地持久化恢复账号列表。
- 账号主键/显示名用 **gamertag**（不取自增编号）；日志、过滤、统计一律用该名字。

### 4.2 Bot 配置与运行
- 添加 Bot：填服务器地址、端口、绑定账号、选协议版本；配置按账号独立持久化。
- 启动/停止指定 Bot；壳层按 gamertag 匹配内核快照；内核日志经去重集合镜像进壳层日志缓冲。
- 协议版本下拉选择（版本号 + 协议号文案），选择结果随配置保存。

### 4.3 进服保活
- 在线/离线身份自动判定；完成网络设置协商、压缩、加密握手；资源包信息/堆栈响应；ChunkRadius 申请；Spawn 后初始化；在线状态回写。
- AFK 模式下不响应走动/聊天/指令类命令，仅记录忽略。

### 4.4 界面
- 首页（账号区 + Bot 区）、账号/Bot 详情独占配置页、日志页、关于；COUI 卡片/行/按钮/下拉组件；Kyant0 backdrop 磨砂；液态玻璃悬浮底栏；深色/浅色主题适配。
- 详情页为独占整屏路由，返回回到首页。

### 4.5 日志
- Rust 侧 `be_afk.log`（私有文件落盘 + 内存队列 500 条/号）；Kotlin 侧 `app_debug.log`；壳层内存日志缓冲去重，info/error 分流。

---

## 五、演进与修改过程（行为是怎么一步步改过来的）

### 5.1 登录归属：Rust 手写链 → Kotlin MinecraftAuth
- **早期**：在 Rust 内核手写 reqwest/rustls + ECDSA 登录链（`auth.rs`）。
- **问题**：真机卡在 Requesting、无日志出口，难以定位。
- **最终**：改为 Kotlin 层接 MinecraftAuth 5.0.2 完成整条登录链；Rust 手写链保留为死代码，不参与真机流程。

### 5.2 授权方式：设备码 → OAuth 授权码
- **早期**：设备码流程（先申请 8 位码，去 microsoft.com/link 输码）。内嵌 WebView 对输码页兼容性差，反复只出 MC 风景图/空白。
- **最终**：授权码流程不显示设备码、不经过输码页，WebView 直接加载 authorize URL，回跳取 code 换 token；浏览器 `ACTION_VIEW` 作为兜底。

### 5.3 壳迁移：裸 Compose → COUI 组件体系
- 早期自写 Compose 界面；后迁移到 COUI 组件体系，业务面板复用 Group/Preference 行/磨砂卡片/对话框组件，跨文件使用时把相关 private 辅助函数放开为 internal。
- 新壳 `applicationId`、签名配置独立配置，避免覆盖其他应用包。

### 5.4 详情页形态：顶层覆盖层 → 独占整屏路由
- 早期详情页做成顶层覆盖层叠在仍渲染的主 Scaffold 上，透出主界面大标题和底部 tab，两层堆叠（被否决）。
- **最终**：根 Box 内做状态分支——详情/登录激活时整个主 Scaffold（顶栏、底栏、Pager）都不组合，页面 `fillMaxSize` 铺满；全局 `AfkNav`/holder 控制路由与返回。

### 5.5 状态模型：壳层本地占位 → 读 native 快照回写
- 早期壳层用本地 `AfkRuntime` 占位驱动按钮文案/摘要，点启动立刻置在线。
- **最终**：UI 状态与日志读内核 `snapshot()` 快照，周期 `refreshBots()` 轮询；点击启动只触发内核 start，在线/错误/离线由内核状态回写。

### 5.6 磨砂与背景：自建白卡 → 接入 backdrop
- 早期自建 androidx 原生 Card/TextButton，丢失磨砂背景、纯白无样式。
- **最终**：背景记录层（`layerBackdrop` + 背景 Image）提到最外层常驻，主界面与子页面复用同一个 backdrop；子页面经全局 holder 复用已建好的 Frost，背景透明不重复铺图。

### 5.7 协议选择：固定版本 → 可下拉选择并持久化
- 早期固定连最新版；后加协议包选择器，下拉列版本号+协议号，选择随 `AfkConfig` 持久化。

### 5.8 旧协议适配尝试与回退
- 曾尝试把 924/944/975/1001 加入 Cargo.toml feature、`bedrock.rs` 注册 mod 与 spawn 分支；`cargo check` 暴露资源包响应包型分裂（见 9.2）。
- 该改动已**全部回退**：Cargo.toml feature、bedrock.rs mod/spawn、独立 resource_response 模块、lib.rs 注册、bedrock_core 发包均还原，主版本 5 协议编译保持通过。

---

## 六、修 bug 全记录

> 每条：现象 → 根因 → 定位手段 → 修复方式 → 状态。

### 6.1 全局 Mutex 非递归重入死锁（ANR）
- **现象**：主线程等锁卡死，栈在 JNI snapshot / addBot、futex 等全局 Mutex。
- **根因**：`std::sync::Mutex` 非递归；持锁临界区内又调用会重入同一把锁的 `state::log/set_status/set_position`，二次 lock 自死锁。
- **修复**：临界区用 `{ }` 块提前放锁后再 log；避免在持锁内做日志/状态回写。
- **状态**：【已真机验证】卡死不再复现。

### 6.2 Rust 手写登录卡在 Requesting、无日志出口
- **现象**：登录一直停在 Requesting，logcat 无 App 自身日志。
- **根因**：手写 reqwest/rustls 链在真机网络/TLS/令牌环节卡住，且没有落盘日志出口，无法定位。
- **修复**：登录迁移到 MinecraftAuth（见 5.1）；手写链停用为死代码。
- **状态**：【已真机验证】登录链改走 Kotlin 后可推进到换链阶段。

### 6.3 登录弹窗关不掉 / WebView 兼容
- **现象**：Waiting 状态关不掉；授权页只出风景图/空白。
- **根因**：早期悬浮弹窗卡片式登录没有返回路径；现代微软登录页在内嵌 WebView 内兼容性差。
- **修复**：登录改独立全屏 `LoginScreen`（背景铺满 + 返回箭头 + `BackHandler`）；WebView 开 `MIXED_CONTENT_COMPATIBILITY_MODE`、第三方 Cookie、domStorage，`onPageFinished` 打 URL 日志；留浏览器 `ACTION_VIEW` 兜底。
- **状态**：【已真机验证】页面可关闭、可返回。

### 6.4 登录成功但账号未落盘显示
- **现象**：换链成功，账号列表不出现。
- **根因**：落盘/刷新链路在协程或状态时序上未回写壳层；账号读取与持久化未接通。
- **修复**：登录成功后 `AccountStore.addOrUpdate` 落盘并 `BotStore.refreshAuthAccounts` 刷新；账号读取走 Kotlin store。
- **状态**：【已真机验证】账号可显示。

### 6.5 返回误取消后台登录流程
- **现象**：返回登录页把后台换链 job 一起取消，成功也不落盘。
- **根因**：返回动作直接 cancel job。
- **修复**：返回只 `dismissUi()`（置 uiHidden + Idle，不 cancel job）；后台换链继续、成功自动落盘；`backToIdle()` 才真中止。
- **状态**：【已真机验证】收起后换链仍能完成。

### 6.6 假在线：壳层本地占位导致报错不可见
- **现象**：点一下就在线，日志无任何报错；内核拨号失败/被拒也显示在线。
- **根因**：壳层用本地占位状态驱动 UI，内核 Error 与日志存在 native 全局，界面不拉快照也不显示。
- **修复**：状态/日志改读 native 快照轮询回写（见 5.5）；内核日志用 HashSet 去重镜像。
- **状态**：【编译通过，待真机验证】快照回写链路已接通。

### 6.7 详情页两层堆叠
- **现象**：详情页透出主界面大标题和底部 tab。
- **根因**：覆盖层叠在仍渲染的主 Scaffold 之上。
- **修复**：改独占整屏路由（见 5.4）；改前先核对历史挂载结构，不凭猜测返工。
- **状态**：【已真机验证】不再堆叠。

### 6.8 磨砂卡片白、不透明
- **现象**：子页面卡片退回 COUI 默认纯白实色，模糊采样落空，被连续否定。
- **根因**：独占子页面自己 `rememberLayerBackdrop()` 新建记录层，采不到背景内容；背景层埋在会随路由销毁的 Scaffold 内容层里，切换时被一起销毁。
- **修复**：背景记录层提到外层常驻，子页面复用同一 backdrop（见 5.6）。
- **状态**：【已真机验证】磨砂正常。

### 6.9 详情页背景色槽层次错误
- **现象**：浅色下卡片死白、和背景看不出层次；深色下图标/文字看不清。
- **根因**：页面底色误用 `background`(Paper) 而非与主界面一致的 `backgroundWithCard`(Bg)；主题跟随图标未显式传 tint。
- **修复**：页面底色改回与主界面一致的 `Bg`；卡片复用 `CardDefaults.defaultColors()`；返回箭头显式 `tint=TextMain`。
- **状态**：【已真机验证】层次正常。

### 6.10 OverlayDialog / OverlayDropdown 脱离 Scaffold 弹不出
- **现象**：独占整屏页面上点下拉/确认框，选项或对话框静默不弹出，不报错。
- **根因**：Overlay 系列经 CompositionLocal 找 Scaffold 注入的 dialog 宿主；独占页拿不到宿主，内容无处挂载。
- **修复**：
  - 下拉：独占页换 `WindowDropdownPreference`（窗口级，不依赖 Scaffold 宿主），具名参数与 Overlay 版一致；
  - 弹窗：在自身 Box 内自绘半透明遮罩 + 居中 COUI Card，按钮仍用 `DialogButtonBar`；不要为弹窗硬塞空 Scaffold 当宿主（会铺满全屏吃掉点击）。
- **状态**：【已真机验证】可弹出。

### 6.11 serde 枚举 tuple 变体 JSON 反序列化失败
- **现象**：跨层命令 JSON 报 `invalid type: map, expected a string`。
- **根因**：内部标签 + 单值 tuple/newtype 变体（如 `Chat(String)`）时，serde 按字符串期望解析，Java 发来的却是对象 map。
- **修复**：枚举改显式 struct variant，字段名两侧一致（见 3.4）。
- **状态**：【已编译通过】round-trip 有单测覆盖。

### 6.12 打包误取 debug 旧包
- **现象**：交付包版本号/体积与新编译不符。
- **根因**：`find outputs/apk -name "*.apk" | head -1` 先命中 `debug/app-debug.apk`（本地旧调试包，versionCode=2/versionName=0.2）。
- **修复**：显式指向 `app/build/outputs/apk/release/app-release.apk`；交付前 `aapt dump badging` 核对 versionName/versionCode，`unzip -l` 核对内嵌 so 大小是否为新编译的 so。
- **状态**：【已落地为打包纪律】见第八节。

### 6.13 logcat 抓不到 App 日志 → 建文件落盘诊断链路
- **现象**：崩溃时 logcat 里没有 App 自身日志，无法定位。
- **根因**：logcat 缓冲/标签过滤丢失，App 日志只在内存。
- **修复**：
  - Rust：OnceLock 存 filesDir，`OpenOptions` append+create 写 `be_afk.log`，`state::log` 内存入队同时落文件；
  - Kotlin：建 `FileLog` 落 `app_debug.log`；JNI 边界调用包 `runCatching` 并写全局未捕获异常兜底；
  - panic hook 只挂 OnceLock 一次，加 `Backtrace::force_capture()` 逐行写文件；
  - release 读函数名时临时 `strip=false` 保留符号（诊断包 so 约 25MB），最终内存优先版回退 `strip=true`。
- **状态**：【已落地】诊断日志可落盘。

### 6.14 R8 minify 缺失类
- **现象**：开启混淆后 lenni httpclient 可选 ReactorNettyExecutor 引用未引入的 reactor-netty/Netty，另有 JFX WebView、javax.annotation、lombok.Generated 等缺失类，minify 失败。
- **根因**：第三方库可选/桌面端类被 R8 探测。
- **修复**：诊断期先关 `isMinifyEnabled/isShrinkResources`；登录跑通后再补 `-dontwarn`/keep 规则（当前 build.gradle 仍是关闭状态）。
- **状态**：【已落地】minify 关闭。

### 6.15 native SIGABRT（facet/nbtx 宽指针 double panic）—— 核心待验证崩溃
- **现象**：online 号进服、握手成功（日志 `Login successful`）后约 1 秒 panic，21 次 backtrace 栈一致；第一次 panic 后析构二次 panic 成 double panic → SIGABRT 拖垮进程。
- **根因**：崩溃包 ID 124 `LevelEventGenericPacket`（`event_data: nbtx::Value` 裸 NBT 树）。依赖链 nbtx(git) + facet-core 0.50.0-rc.7（预发布版）对裸 `nbtx::Value` 递归枚举做反射反序列化时，宽指针断言 `as_mut_byte_ptr called on wide pointer` 失败。**与登录/握手无关**；换任意协议号只要收到该包都崩。离线号连本机只报 Connection Failed，未 panic。
- **定位手段**：多版诊断包（0.9.9 内存埋点、0.9.10 文件落盘、0.9.11 带符号 backtrace）→ v5 真机日志拿到完整栈；核对带 NBT 的包清单，区分裸 `Value` 与 `HashMap<String,Value>`（Map 分支不崩）。
- **修复方式（最终两套规避，均属 refs/bedrock-rs fork 改动，完整清单见 `refs内核改动说明.md`）**：
  - **A 类（generated.rs 整帧跳过）**：9 份版本 `generated.rs`（v924/v944/v975/v1001/v2168/v2169/v2193/v2225/v2259）把 4 个裸 `nbtx::Value` 包的 deserialize 改为 `read_to_end` 吞帧 + `UnknownPacket{id,buf}`：124 `LevelEventGenericPacket`、190 `EditorNetworkPacket`、162 `ItemComponentPacket`、313 `JigsawStructureDataPacket`；脚本 `rust/patch_skip_packets.py`（干跑 / `--apply`）。
  - **B 类（`SkipNbt` 占位类型）**：新增 `crates/network/core/src/skip_nbt.rs`（`#[facet(nbtx::allow_unknown_fields)]`），把 26 个版本 packet/enum 文件的 NBT 字段替换为 `bedrock_network_core::SkipNbt`（StartGame player_property_data/block_definition、SyncActorProperty、BlockProperty、ItemComponent、BiomeDefinitionList、StructureDataResponse、UpdateEquip/Trade、DataItemType::NBT 等），只消费字节不反射 `Value`。
- **状态**：【已修复】此前进服后 SIGABRT 已通过上述补丁规避；聊天/坐标/玩家列表等新功能均建立在打过补丁的 refs 上，精简单包必须按 3.1.1 补 refs。

### 6.16 ANR / tombstone 抓取时序
- **现象**：复现后抓 logcat 0 条目标 App、无崩溃信号。
- **根因**：抓日志前先 `logcat -c` 清了环形缓冲，已有崩溃记录被清掉。
- **要点**：先不清缓冲 → 先复现崩溃 → 再 `logcat -d -v time` 落盘；先 grep 包名/信号/标签，0 条说明没抓到，不要基于空日志猜根因。
- **区分两类崩溃**：主线程卡 JNI 等锁属 ANR（futex_wait）；崩溃线程是 tokio worker、信号 6 SIGABRT 属 worker abort。release strip=true 后符号已去，需另编 strip=false 带符号 so 用 addr2line 反查。

### 6.17 1.26.50~1.26.70 无法连接服务器：ClientData.DeviceOS=7 被白名单拒绝（0.9.50）
- **现象**：官方 0.9.49 源码连 1.26.50~1.26.70 服务器（实测 1.26.60 / 协议 2225）进服即断开，日志：
  `PacketViolationWarningPacket { violation_type: PacketMalformed, violating_packet_id: Login, violation_context: "Connection Request invalid.\nreadNoHeader failed! packetId: 1" }`。
- **根因**：解码日志中的 LoginPacket，`connection_request` 内 ClientData JWT 载荷的 `"DeviceOS": 7`（UWP/旧 Win10）。该值来自 bedrock-rs 的 `ClientData::offline()` 固定默认 `UWP_DEVICE_OS = 7`；BDS 1.26.50+ 的 ClientData 字段校验白名单已不接受 DeviceOS=7，校验失败直接回 `Connection Request invalid.`。与 auth 类型（0/2）、证书链、Token、ServerAddress 均无关。
- **定位手段**：
  1. 解析 `be_afk.log` 第 8 行 `发送 LoginPacket connection_request`：auth 为 `{"AuthenticationType":0,"Certificate":"{\"chain\":[]}","Token":"<真实 RS256 OIDC token>"}`，ClientData 中 `DeviceOS=7`，Skin/Cape/GameVersion/ServerAddress 等其余字段均正常；
  2. 下载本地 BDS 1.26.60.6（Linux）复现：原日志包原样发送 → 同样报 `Connection Request invalid.`；仅把 ClientData 的 DeviceOS 改成 1 → 不再报该错，进入认证阶段（本地服无正版账号，返回 Disconnect `NotAuthenticated`，属预期）；
  3. GDB 断在 BDS ClientData 校验函数返回点：原包返回值 0（拒绝），DeviceOS=1 返回值 1（通过）。
- **修复**：回退到官方 0.9.49 源码后只做最小改动，[rust/src/bedrock_core.rs] 中 `run()` 在线分支与离线分支创建 `ClientData::offline(...)` 后各补一行 `client_data.device_os = 1;`（Android），在线/离线登录均生效；其余登录链路（Token/证书链/ServerAddress/协议版本映射）保持官方原样，未改动 refs。
- **验证**：
  - 源码与官方 tar 逐文件 diff：仅 `rust/src/bedrock_core.rs`（两处 `device_os = 1`）与 `app/build.gradle.kts`（版本号）有差异；
  - 本地 BDS 1.26.60.6：`DeviceOS=7` 复现 `Connection Request invalid.`，`DeviceOS=1` 通过 ClientData 校验；
  - Rust release 构建通过（`.so` 已拷入 `jniLibs/arm64-v8a/libbe_afk.so`）；Gradle `assembleRelease` 通过；`aapt2 dump badging` 确认 `versionName='0.9.50' versionCode='62'`；APK 内 `libbe_afk.so` 与编译产物 SHA-256 一致，签名校验通过。
- **状态**：【编译通过 + 本地 BDS 校验通过，待真机真实账号复测】。

### 6.18 1.26.50~1.26.70 通过包校验后仍被踹：在线认证缺少证书链（0.9.51）
- **现象**：0.9.50（DeviceOS=1）连接 1.26.60 / 协议 2225 时不再报 `Connection Request invalid.`，但服务器发 `DisconnectPacket { reason: NotAuthenticated }`，日志第 12 行。
- **排查**：
  1. 解码本次日志 LoginPacket：`AuthenticationType=0`，`Certificate="{\"chain\":[]}"`（空链），`Token` 为真实 RS256 OIDC multiplayer token（aud `api://auth-minecraft-services/multiplayer`）；
  2. 用 Mojang JWKS（kid `2785BBD8...`）验签 Token：**签名有效、exp/nbf 有效**；Token 的 `cpk` 与 ClientData JWT 头 `x5u` 完全一致；用该公钥验 ClientData JWT 的 ES384 签名：**有效**；
  3. 本地 BDS 1.26.60.6 复现同样返回 `NotAuthenticated`；对照 gophertunnel `login.Encode`（官方客户端行为）在线登录必须是 `AuthenticationType=0` + `Certificate.chain=[自签 CA, Mojang 证书, 身份证书]` + `Token`，而 bedrock-rs 的 `AuthData::Token` 只会写空链 `{"chain":[]}`。
- **根因**：在线登录只发了 Token、证书链为空；BDS 1.26.50+ 要求完整证书链，缺链直接 `NotAuthenticated`。
- **修复**：
  - Kotlin `OnlineCredsExtractor` 从 MinecraftAuth 会话的 `minecraftCertificateChain` 取出 `mojangJwt`、`identityJwt` 一并传给 Rust（缺失时明确报错并回退离线）；`BotStore` 增加 `mojang_jwt` / `identity_jwt`；
  - Rust `bedrock_core.rs` 在线分支按 gophertunnel `login.Encode` 手工拼 LoginPacket：`chain = [自签 CA(ES384, x5u=客户端公钥, identityPublicKey=Mojang 证书头 x5u, certificateAuthority=true), mojangJwt, identityJwt]`，`AuthenticationType=0`，`Token=<multiplayer token>`，ClientData 仍 `DeviceOS=1`；离线分支不变。
- **验证**：构造合成三证书链走同一构造代码，经 bedrock-rs 官方 `ConnectionRequest::parse` + `verify_chain` 验证通过（xuid/displayName 正确、DeviceOS=1）；版本号 `0.9.50 / 62` → `0.9.51 / 63`；Rust release 与 Gradle release 构建通过，APK 0.9.51 重新打包上线。
- **状态**：【编译通过 + 链结构校验通过，待真机真实账号复测】。

### 6.19 1.26.60 服务端首次 NetherNet 建连失败后退回 2259 死循环（0.9.52）
- **现象**（0.9.51 日志）：识别到服务端 MC-1.26.60 并自动切到协议 2225；首次 NetherNet 建连约 12 秒后报 `Error: NetherNet 连接失败: Connection closed`（未发 RequestNetworkSettings，属 WebRTC/UDP 建连偶发失败）；随后日志 `协议 2225 登录失败，回退到配置协议 2259`，之后一直用 2259 连接，每次都被 BDS 回 `PlayStatusPacket { status: LoginFailedServerOld }`，报 `Server sent no network settings` 无限重连。
- **根因**：
  1. `bedrock.rs` 外层重连循环里，`proto != protocol`（自动探测切到 2225、配置为 2259）在任意失败后被当成「自动适配协议失效」回退到配置协议 2259，且后续重连不再重新探测，导致永远停在服务端不接受的 2259；
  2. NetherNet 建连（WebRTC/DTLS）失败一次就直接判整次登录失败，没有内部重试。
- **修复**：
  - `bedrock.rs`：记录 NetherNet 探测到的 `server_proto`（服务端真实协议），重连循环开头若 `proto != server_proto` 则切回；探测到服务端协议时的失败不再「回退到配置协议」，而是继续按服务端协议重连；
  - `bedrock_core.rs`：NetherNet 建连改为最多 3 次尝试（每次新信令会话，间隔 1s），失败时记录 `NetherNet 连接失败（第 N 次），1s 后重试`。
- **验证**：Rust `cargo build --release` 通过；Gradle release APK 0.9.52/64 构建完成；版本 `0.9.51 / 63` → `0.9.52 / 64`。
- **状态**：【编译通过 + 线上包校验通过，待真机真实账号复测】。

### 6.20 NetherNet 探测只在启动时做一次，首次失败后整局误用 RakNet（0.9.53）
- **现象**（0.9.52 日志）：启动后没有任何「检测到 NetherNet 服务端」日志，直接用 RakNet 连接 `mc.u4265364.nyat.app:11749`，每次约 10 秒报 `RakNet Error: Client Error: Connection Failed`，随后 5s/3s/2s 无限重连；NetherNet 服务端不监听 RakNet，永远连不上。
- **根因**：`bedrock.rs` 的 `probe_nether`（`GET https://host:port/v1/join`，4 秒超时）只在 `spawn` 启动时探测一次；App 刚启动/网络未就绪或一次超时导致返回 `None` 后，`net_https` 永久为 `None`，外层重连循环一直走 RakNet，且失败时不重新探测。
- **修复**：
  - 把 NetherNet 探测移入外层重连循环：只要还没确认 NetherNet（`net_https.is_none()`）且协议在 2168+ 范围，每次重连前都重新探测；探测成功后记录 `https/http`、按 MOTD 自动切换服务端协议（并设置 `server_proto`），失败时只记一次日志 `未探测到 NetherNet 信令，先用 RakNet 尝试（重连时会继续探测）`；
  - 探测 HTTP 超时由 4s 放宽到 6s。
- **验证**：Rust release 与 Gradle release 构建通过，APK 0.9.53/65 重新打包并更新下载页；版本 `0.9.52 / 64` → `0.9.53 / 65`。
- **状态**：【编译通过 + 线上包校验通过，待真机真实账号复测】。

### 6.21 服务端为内网穿透/高延迟链路：放宽 NetherNet 建连与探测超时（0.9.54）
- **背景**：用户说明目标服务器是内网穿透（`mc.u4265364.nyat.app:11749`），信令与 WebRTC/UDP 都经过隧道，RTT 与建连耗时明显高于直连；0.9.51 日志中首次 NetherNet 建连约 12 秒报 `Connection closed` 即与此相关（默认 establish 仅 5s+5s=10s）。
- **修复**：
  - `bedrock_core.rs`：NetherNet `Timeouts` 由默认（negotiation 15s / start 5s / channel 5s）放宽为 negotiation 20s / start 15s / channel 15s；单次 `connect_with` 外层超时 25s → 55s，内部重试 3 次改为 2 次（每次新信令会话，间隔 1s）；建信令用 HTTPS 客户端超时 15s → 20s；
  - `bedrock.rs`：`probe_nether` 超时 6s → 8s。
- **验证**：Rust release 与 Gradle release 构建通过，APK 0.9.54/66 重新打包并更新下载页；版本 `0.9.53 / 65` → `0.9.54 / 66`。
- **状态**：【编译通过 + 线上包校验通过，待真机真实账号复测】。

### 6.22 NetherNet 信令 a=identity 未携带真实 MultiplayerToken，导致 BDS 拒绝登录（0.9.55）
- **现象**（0.9.54 日志）：NetherNet 建连、协议 2225、LoginPacket 发送全部正常，但 BDS 立即回 `DisconnectPacket { reason: NotAuthenticated }`（reason 46），日志与本地 BDS 1.26.60.6 均复现。
- **排查（参考 github.com/acacia-rs/acacia）**：
  - 用 acacia 的 `login::verify` + 线上 JWKS 验证 0.9.54 发出的 LoginPacket（chain 3 段 + Token 形式、DeviceOS=1）：**校验通过**（authenticated=true，xuid/名称匹配），说明登录包本身与签名、token、证书链都有效；
  - acacia `docs/research/nethernet-wire.md` §2 与实测结论（对 BDS 26.5x）：
    - NetherNet 客户端信令 offer 的 SDP 必须带 `a=identity`，其断言 token 必须是**真实的 MultiplayerToken**（RS256、`cpk` 指向客户端登录 P-384 公钥），`idp.domain` 为 token 的 issuer（`https://authorization.franchise.minecraft-services.net/`），指纹 detached JWS 用**同一把登录私钥** ES384 签名；
    - **自签 token 会被 BDS 拒绝（error 37），即使 `online-mode=false` 也一样**；
  - acacia `docs/auth.md` + `docs/research/vanilla-capture-2026-10-01.md`：vanilla 1.26.52 客户端在线登录的信封是**仅 Token**：`{"AuthenticationType":0,"Token":"<multiplayer token>"}`，不带 `Certificate` 字段；ClientData 采用 Android 默认字段。
  - 根因：原实现（bedrock-rs/nethernet-tokio）在信令层用 `ServerIdentity::generate("self", ..)` 生成**自签身份**（新随机钥匙 + 自签 ES384 token），与真实账号/token 无关；BDS 1.26.5x+ 用信令身份绑定玩家，自签身份会让后续 Login 被判 `NotAuthenticated`。这也解释了为什么本地 BDS 连 acacia 的标准 offline 登录包都拒绝（测试脚本同样用了自签信令身份）。
- **修复**：
  - vendor `nethernet 0.1.1`（`rust/vendor/nethernet-0.1.1`，`[patch.crates-io]`）：新增 `ServerIdentity::from_token(signing, domain, token)`，`token_at` 直接返回传入 token，不再自签；
  - `bedrock_core.rs`：在线登录时用客户端登录私钥（`auth.priv_scalar`，与 token.cpk 对应）+ 真实 `mp_token` + token 的 `iss` 作为 NetherNet 信令身份（`ServerIdentity::from_token`）；离线仍用自签身份；
  - 在线 LoginPacket 改为 vanilla 1.26.52 同款仅 Token 信封 `{"AuthenticationType":0,"Token":tok}`（去掉 Certificate 链；不再需要 mojang_jwt/identity_jwt）；
  - ClientData 对齐 Android 官方客户端默认值：DeviceOS=1、DeviceModel `SAMSUNG SM-S918B`、CurrentInputMode/DefaultInputMode=2、UIProfile=1、PlatformType=1、GraphicsMode=1、MaxViewDistance=22、MemoryTier=4、LanguageCode en_GB、SelfSignedId/ProfileHash/PlatformOfflineId/PlatformOnlineId/PlayFabId/PartyId 置空、IsPartyLeader=false、CompatibleWithClientSideChunkGen=true。
- **验证**：`cargo build --release`、Gradle release APK 0.9.55/67 构建通过；线上包与源码包 SHA 校验一致；vendor nethernet 单测 `identity::server::tests::a_fixed_client_token_is_sent_verbatim_and_validates` 通过（固定 token 原样发送、idp.domain=issuer、指纹 JWS 用客户端私钥签名并用 token.cpk 验签通过）。
- **状态**：【编译通过 + 线上包校验通过，待真机真实账号复测（需要真实 Microsoft 账号，本地 BDS 无法端到端验证信令身份）】。

### 6.23 认证通过后：NetherNet 握手不能启用 Bedrock 层加密 + ServerIdConflict 处理（0.9.56）
- **0.9.55 实测结果**（用户日志）：协议 2225 / NetherNet 正常，LoginPacket 为仅 Token 信封（`{"AuthenticationType":0,"Token":...}`，ClientData 已对齐 Android 字段）；服务器回复由 `NotAuthenticated` 变为 `DisconnectPacket { reason: ServerIdConflict }`，说明**认证与信令身份已经通过**，当前只剩同账号会话冲突（该账号在服务器上已有在线会话，或之前强制停止留下的旧会话还没释放；acacia 脚本也记录过被杀进程的玩家会残留、下一次加入被 ServerIdConflict 踢）。
- **顺手修复的两个问题**：
  1. **NetherNet 登录握手**：BDS 在 NetherNet 上仍会发 `ServerToClientHandshakePacket`，但底层 DTLS 已加密，客户端**不能**再启用 Bedrock 层加密（acacia 实测否则后续包全失效）。原代码对所有传输都 `enable_encryption`，现改为仅 RakNet 启用；NetherNet 只回 `ClientToServerHandshakePacket` 保持明文。
  2. **ServerIdConflict 重连**：日志会明确提示“该账号已在服务器在线（或上次会话未释放）：请先退出其它设备上的游戏/挂机，旧会话超时后会自动重连”，并把该情况下的重连等待固定为 30s（避免 2~5s 频繁顶号）；Disconnect 错误文本也带上 reason 便于排查。
- **状态**：【编译通过 + 线上包校验通过，待旧会话释放后真机验证进入游戏】。

### 6.24 真 BDS 的 /v1/join 返回 200 空 body 导致 NetherNet 探测失败 + 协议不匹配自动反推（0.9.57）
- **现象**：用户进不了同版本（1.26.60）的另一台服务器 `103.39.66.144:19132`，日志显示“未探测到 NetherNet 信令，先用 RakNet 尝试”，随后 `RakNet Error: Client Error: Connection Failed` 循环。
- **根因**：`probe_nether` 把 `/v1/join` 的响应必须解析出 JSON 的 protocol/version/name 才判定为 NetherNet；但真 BDS（本地 1.26.60.6 实测 + acacia 文档）的 `GET /v1/join` 返回 `HTTP/1.1 200 OK`、`Content-Length: 0`（空 body）。之前那台 `nyat.app` 服务器是带 JSON 的代理所以能识别；真 BDS 就被误判成“不是 NetherNet”→ 回退 RakNet → 连不上。
- **修复**：
  1. `probe_nether`：只要 `/v1/join` 返回 2xx 就判定为 NetherNet 信令端口；body 有 JSON 就取 protocol/version/name，没有则视为未知（用用户配置协议），不再丢弃 200 空 body；
  2. 协议不匹配自动反推：`NetworkSettings` 阶段若收到 `PlayStatus(LoginFailedServerOld / LoginFailedClientOld)`，返回 `ProtocolMismatch` 错误；外层按方向（ServerOld 优先向下、ClientOld 优先向上）依次尝试已启用协议（2259/2225/2193/2169/2168），成功后记住协议（`proto_override`+`server_proto`）。这样 NetherNet 探测拿不到版本号、用户配置协议又不是服务器版本时也能自动连上。
- **状态**：【编译通过 + 线上包校验通过，待真机复测】。

### 6.25 仍未进入第二台服务器：探测失败原因可观测 + 版本号进日志 + NetherNet 兜底（0.9.58）
- **现象**：用户安装 0.9.57 后仍反馈“依旧”，日志仍是 `未探测到 NetherNet 信令，先用 RakNet 尝试` → `RakNet Error: Client Error: Connection Failed`（10 秒超时循环），目标 `103.39.66.144:19132`。
- **本地复核（证明 0.9.57 代码本身对真 BDS 有效）**：
  1. 本地 BDS 1.26.60.6（`transport=nethernet`，TCP 19482 + UDP 7551）：用与 App 相同的 `reqwest + tls_certs_only(cacert)` 8s 客户端请求 `GET http://127.0.0.1:19482/v1/join` → `200 OK`、`Content-Length: 0`，探测逻辑能正确判定 NetherNet；
  2. 用同一库 `NetherClient::connect_with` + NetherNet 信令 `POST /v1/join/<id>` 对本地 BDS 建连并进到登录阶段（自签身份被回 `NotAuthenticated`，属预期），说明 NetherNet 建连与登录链路可用；
  3. 把本地 BDS 切到 `transport=raknet`（UDP 19482）后，App 同款 `bedrock::network::tokio::Client::connect` 11ms 即 `RAKNET CONNECT OK`，说明 RakNet 客户端实现也没问题；
  4. 因此 `103.39.66.144:19132` 在用户手机上 TCP 19132 与 UDP 19132 均无响应，或用户实际未装上 0.9.57（旧日志文本与新版本一致，截图无法区分版本）。
- **修复（可观测性 + 兜底）**：
  1. Rust 包版本改为 `0.9.58`，每次启动挂机在日志首行打印 `BE挂机Bot v0.9.58 开始连接 host:port（协议 N）`，一眼确认手机上装的版本；
  2. `probe_nether` 失败时返回并打印具体原因：`HTTPS 无法连接，HTTP 无法连接`（TCP 不通）/ `HTTP 超时` / `HTTP 返回 404` 等（仅在原因变化时打印一次），便于直接判断服务器是否在线/端口是否正确；
  3. 若端口有 HTTP 响应但不是 2xx（探测未确认），RakNet 失败后自动兜底再试 NetherNet HTTP → HTTPS 信令，覆盖非标准信令实现；
  4. 协议反推、空 body 探测、ServerIdConflict 等 0.9.56/0.9.57 修复全部保留。
- **状态**：【本地 BDS 验证逻辑通过 + 线上包校验通过，待真机复测】。

---

### 6.26 双版本源码分发（full / norefs）与 refs 改动复核（0.9.58）
- 用户要求把源码分成两个 tar.gz 版本并保持全部 md 文档最新：
  - `be-afk-source-full-0.9.58.tar.gz`：`be-afk/` + `refs/bedrock-rs/`（保留 `android-compose/beafk.keystore` 与原签名配置）；
  - `be-afk-source-norefs-0.9.58.tar.gz`：仅 `be-afk/`，不含 refs；**移除 `android-compose/beafk.keystore`、删除 `app/build.gradle.kts` 中 `signingConfigs` 块与 `release` 的 `signingConfig = signingConfigs.getByName("beafk")`**，release 构建产出未签名 APK（供发布者自行配置签名）。
- 两个包均排除：`rust/target/`、`rust/vendor/nethernet-0.1.1/target/`、`android-compose/app/build/`、`android-compose/.gradle/`、`android-compose/.kotlin/`、`android-compose/app/src/main/jniLibs/arm64-v8a/*.so`、`android-compose/local.properties`（机器相关，按 HANDOFF 3.1 重建）。
- **refs 改动复核（2026-12-27）**：`patches/bedrock-rs-afk.patch` 相对 2026-12-25 上游提交 `1b47239`，共 39 个文件；对当前 `refs/bedrock-rs` 反向 `git apply -R --check` 通过（补丁与当前 refs 完全一致）；A 类在 9 个版本 `generated.rs` 共 36 处（LevelEventGeneric/EditorNetwork/ItemComponent/JigsawStructureData 整帧吞成 Unknown），B 类 `SkipNbt` 出现在 27 个 `.rs` 文件（含 `skip_nbt.rs`、`start_game` 等），另含 v662 `serialized_skin.rs` 线格式修正；refs 自 2026-12-25 起未再改动。
- **没有 refs 源码时**：上游克隆 + `git -C refs/bedrock-rs apply <项目根>/be-afk/patches/bedrock-rs-afk.patch`，或从完整版源码包拷贝 `refs/bedrock-rs`；细节与手工改法见 `refs内核改动说明.md` 零章与 `HANDOFF.md` 3.1.1（两处均已同步更新）。
- **文档同步**：`HANDOFF.md`（版本 0.9.49→0.9.58、源码包说明、0.9.50~0.9.58 变更汇总）、`接手参考.md`（版本、第 13 节）、`README.md`（版本号 0.9.58）、`refs内核改动说明.md`（源码包名与复核结论）、本文件（6.26 / 9.2.29）。
- **状态**：【已打包并校验】。

---

### 6.27 首次启动全屏使用须知 + 同意后再申请权限（0.9.59）
- **背景**：用户新注册的 Microsoft 账号刚注册就用于挂机，被微软风控锁定；同时希望首次启动时明确告知权限需求、新号风险与免责声明，并把「启动即申请存储权限」改为「点同意后再去授权」。
- **实现**（`android-compose/app/src/main/java/com/example/couitpl/MainActivity.kt`、`Lang.kt`）：
  - 新增 `StatementPage`：使用 COUI `FullPageStatement` 全屏组件（`title/content/primaryButtonText/onPrimaryButtonClick/secondaryButtonText/onSecondaryButtonClick`，外层 `Box` 铺 `Paper` 背景并处理状态栏/导航栏 insets），展示三部分内容：① 需要「所有文件访问」权限（日志目录 `/sdcard/BotsFile/BotsLog`）；② 请勿使用刚注册的 Microsoft 账号登录或挂机（容易被风控锁定，建议注册 2~3 个月后再用）；③ 无视提示造成的一切后果与作者无关。
  - 按钮：主按钮「同意并前往授权」，次按钮「不同意并退出」。不同意时 `finishAndRemoveTask()` + `exitProcess(0)` 退出；同意时写入 `UiPrefs.acceptStatement`（`SharedPreferences("ui")` 的 `statement_accepted=true`）再调用 `openStoragePermissionPageIfNeeded()`（Android 11+ `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` 跳转所有文件访问页；Android 10 申请 `READ/WRITE_EXTERNAL_STORAGE`）。
  - 原 `onCreate` 中「启动即申请存储权限」逻辑抽成 `openStoragePermissionPageIfNeeded()`，仅在已同意须知（`statement_accepted=true`）时按原有条件自动触发；未同意的新用户不会提前跳权限页。已同意过的老用户升级后不会再次看到须知。
  - `Lang.kt` 新增 `statementTitle / statementAgree / statementDisagree / statementContent`，四套语言（zh-CN / zh-TW / zh-HK / en-US）齐全。
  - 版本 `0.9.58 / versionCode 70` → `0.9.59 / versionCode 71`；Rust 内核未改，`libbe_afk.so` SHA-256 不变（`5dad6bec0bf3ea50189bd8c71837d3eef0d244667590bc1241ba239e82387e06`）。
- **验证**：Gradle `assembleRelease` 成功（`BUILD SUCCESSFUL`）；产物 `be_afk_0.9.59_fixed.apk`（74,596,168 字节，SHA-256 `004e4fa15d30618530f8e3fdad450971ffd4e7f5b04f3604e9c98aad8e6b179f`）；未接真机/模拟器，UI 实际显示效果待用户安装回归。
- **文档同步**：`HANDOFF.md`、`接手参考.md`、`README.md`（三语）、`refs内核改动说明.md`、本文件（6.27 / 9.2.30）全部更新到 0.9.59；重新打两个源码包 `be-afk-source-full-0.9.59.tar.gz` 与 `be-afk-source-norefs-0.9.59.tar.gz`（norefs 继续去除 keystore 与签名配置）。
- **状态**：【已构建/待真机验证】。

---

### 6.28 使用须知改为原生对话框，关闭窗口视为不同意（0.9.60）
- 用户反馈全屏 `FullPageStatement` 不合适（截图里正文被截断、免责声明看不到），要求改用原生对话框、关闭窗口自动视为不同意。
- 实现（`MainActivity.kt`）：删除 `StatementPage` 与 COUI `FullPageStatement` / `AnnotatedString` 依赖；新增 `showStatementDialog()`，使用 `android.app.AlertDialog.Builder(this)` 展示标题 `Strings.statementTitle` 与正文 `Strings.statementContent`，正按钮「同意并前往授权」→ `UiPrefs.acceptStatement` + `openStoragePermissionPageIfNeeded()`，负按钮「不同意并退出」→ `exitApp()`；`setOnCancelListener { exitApp() }` + `setCanceledOnTouchOutside(true)` 使返回键与点击外部关闭也视为不同意并退出；`exitApp()` 统一 `finishAndRemoveTask()` + `exitProcess(0)`。首次启动时 `App()` 正常渲染在对话框后方，未同意前被模态对话框阻断操作；已同意用户不再弹出。
- 版本 `0.9.59 / 71` → `0.9.60 / 72`；Rust 内核未改。Gradle `assembleRelease` 通过；产物 `be_afk_0.9.60_fixed.apk`（74,596,168 字节，SHA-256 `095627846522682b7aa3bc8666ab9c975be5594252b13b9b012c245c7dbd0d87`）。
- 源码包同步为 `be-afk-source-full-0.9.60.tar.gz` 与 `be-afk-source-norefs-0.9.60.tar.gz`；文档全部同步到 0.9.60。
- **状态**：【已构建/待真机验证】。

---

### 6.29 使用须知改为 COUI 原生 OverlayDialog（0.9.61）
- 用户澄清「换成 COUI 原生」：不是 Android 系统 `AlertDialog`，而是 COUI 组件库的 `OverlayDialog`。
- 实现（`MainActivity.kt`）：移除 `showStatementDialog()` 与系统 `AlertDialog`；`App()` 新增参数 `statementAccepted/onAcceptStatement/onExitStatement`，在 Scaffold 内容层与其它 COUI 弹窗并列渲染 `OverlayDialog(outsideMargin = dialogOutsideMargin(barMode), show = !statementAccepted, title = Strings.statementTitle, summary = Strings.statementContent, onDismissRequest = onExitStatement)`，内部 `DialogButtonBar`：负按钮「不同意并退出」→ `onExitStatement`；正按钮「同意并前往授权」（recommended = true）→ 写入 `UiPrefs.acceptStatement`、更新状态并调用 `openStoragePermissionPageIfNeeded()`。返回键/点弹窗外部触发 `onDismissRequest` → `exitApp()`，视为不同意并退出。`setContent` 用 `remember { mutableStateOf(UiPrefs.statementAccepted.value) }` 驱动，已同意用户不渲染弹窗。
- 版本 `0.9.60 / 72` → `0.9.61 / 73`；Rust 内核未改。Gradle `assembleRelease` 通过；产物 `be_afk_0.9.61_fixed.apk`（74,596,168 字节，SHA-256 `c08ae29b5683011e57a2b8bc5a4bcfaed9962ac501a0af778cfb5f0cb422344e`）。
- 源码包同步为 `be-afk-source-full-0.9.61.tar.gz` 与 `be-afk-source-norefs-0.9.61.tar.gz`；文档全部同步到 0.9.61。
- **状态**：【已构建/待真机验证】。

---

### 6.30 信息页服务器状态卡片（0.9.62）
- **需求**：主信息页玩家信息卡片下方新增「服务器状态」卡片（行内无小字）：第一条「增加服务器信息」点击用 COUI `OverlayInputDialog`（标题「服务器」，输入框预览改成「格式为192.168.0.1:19132」）；下面列出已添加服务器的状态；每秒刷新一次，退后台立即停止；查询仅作服务器状态查询，不登录、不加其它功能；同步更新第三方开源许可。
- **实现**：
  - 新增 `android-compose/app/src/main/java/com/example/couitpl/ServerStatus.kt`：`ServerStore`（`SharedPreferences("servers")` 的 `list`，每行一个地址；`normalize` 校验 `host:port`）、`ServerPingState`、`pingServers`。查询为自实现 RakNet **Unconnected Ping**（UDP `0x01` + 时间戳 + magic `00ffff00fefefefefdfdfdfd12345678` + GUID，接收 `0x1c` 后按偏移 33 取 2 字节大端长度、偏移 35 取 UTF-8 MOTD JSON，解析 `players.online/max`），单次超时 800ms、多地址并发，纯 UDP 查询，不触发登录/微软认证/入服。
  - `MainActivity.kt`：`MainInfoPage` 新增参数 `active`、`onAddServer`；在账号卡片下方渲染第三张 `Group` 卡片：首行 `BasicComponent(title = Strings.addServerInfo, onClick = onAddServer)`；随后每个地址一行 `InfoRow`，值按状态显示「查询中… / 在线 x/y / 在线 / 离线」（在线 `Accent`、离线 `Bad`），无 summary 小字。`LaunchedEffect(servers, active, foreground)` 仅在 `active = selected == 0` 且 `AppVisibility.visible.value` 时循环，每轮记录开始时间，`delay(1000 - 耗时)` 保持约 1s 一次；离开信息页或退后台协程即取消；`servers` 为空时清空结果。
  - `App()` 增加 `addServerDialog/addServerValue/addServerError` 状态与 `OverlayInputDialog`（在 Scaffold 内容层、与其它 COUI 弹窗并列）：`title = Strings.serverDialogTitle`（「服务器」）、`label = Strings.serverDialogPlaceholder`（「格式为192.168.0.1:19132」）、`value/onValueChange`、`negative = 取消`、`positive = 确认`（非法格式时 `summary` 显示红色 `Strings.serverAddressInvalid` 并保持弹窗；合法则 `ServerStore.add` 后关闭）、`onDismissRequest` 关闭。`onCreate` 增加 `ServerStore.load(this)`。
  - `Lang.kt` 新增四语言文案：`addServerInfo / serverDialogTitle / serverDialogPlaceholder / serverAddressInvalid / serverQuerying / serverOnline / serverOffline / serverOnlineWithPlayers`。
  - **第三方开源许可**：`THIRD_PARTY_LICENSES.md` 与 `assets/licenses/THIRD_PARTY_LICENSES*.txt` 更新，新增第 13 项 `Android Platform JSON (org.json)`（Apache-2.0，用于解析 Ping 响应）；同时重写四语言 license 文本与 `THIRD_PARTY_LICENSES.txt`，修复中文文件缺失 NetherNet/WebRTC、Mozilla CA 条目及 zh-CN 头部截断问题。
- **版本/产物**：`0.9.61 / 73` → `0.9.62 / 74`；Rust 内核未改，`libbe_afk.so` 不变。Gradle `assembleRelease` 成功；`be_afk_0.9.62_fixed.apk`（74,629,372 字节，SHA-256 `50e5c4ae6a521a3f2561e8d84284937f395eecb96e583012855b820626211c7d`）。
- **源码包/文档**：`be-afk-source-full-0.9.62.tar.gz` 与 `be-afk-source-norefs-0.9.62.tar.gz`；HANDOFF、接手参考、README（三语）、refs内核改动说明、本文件（6.30 / 9.2.33）同步到 0.9.62。
- **状态**：【已构建/待真机验证】。

---

### 6.31 服务器状态卡片补全完整信息（0.9.63）
- 用户在真机看到 `mcywx.top:19132` 只显示「在线」，反馈要完整版信息。
- 解析增强（`ServerStatus.kt`）：`ServerPingState` 增加 `motdLines / version / protocol / gamemode / edition / levelName / serverId / latencyMs`；Pong 不再依赖 33/35 固定偏移和长度字段，改为从载荷定位首个 `{` 到最后一个 `}` 后解析 JSON；`JSONObject` 失败时 `salvageJson` 正则兜底（第三方服 MOTD 可能有未转义字符）；统计 ping 往返毫秒数。仍为纯 RakNet Unconnected Ping，无登录/入服。
- 展示（`MainActivity.kt`）：服务器行改 `BasicComponent`，标题=地址，右侧=在线/离线/查询中；summary 展示 MOTD、版本（协议）、玩家 x/y、模式、类型（edition）、世界、服务器ID、延迟；离线无详情；无字段时显示「响应无详细信息」。`Lang.kt` 新增 9 条四语言文案（含归属标签）。
- 版本/产物：`0.9.62 / 74` → `0.9.63 / 75`；`be_afk_0.9.63_fixed.apk`（74,645,756 字节，SHA-256 `afdaf9b551d01617773a61064fa948955228f497c41ff2170d13438173b61067`）；Rust 内核未改。源码包与全部 md 同步到 0.9.63。
- 状态：【已构建/待真机确认】。

---

### 6.32 服务器信息补全协议/人数 + 点击删除（0.9.64）
- 用户反馈 0.9.63 延迟已显示但人数和协议没有；另要求点击服务器行弹出 COUI `OverlayDialog` 标题「删除此服务器信息？」左取消右删除。
- **解析补全**（`ServerStatus.kt`）：
  - 新增 `anyInt/anyStr` 解析数字/字符串兼容，`fromJsonObj` 支持别名：`protocol/protocolVersion/protocol_version`、`players.{online,max}` 与顶层 `playersOnline/playersMax/onlinePlayers/maxPlayers`、`levelName/worldName`、`gamemode/gameMode` 等；人数有一项即显示（`玩家：x/?`）。
  - `parsePong` 无论 `JSONObject` 成功与否都再跑 `salvageJson` 并合并缺失字段；`protocol` 仍为空时用 `protocolForVersion(version)` 按 1.26.x → 924/944/975/1001/2168/2169/2193/2225/2259 映射。
  - Ping 响应缺 `protocol/playersOnline/playersMax` 时调用 `httpProbe`：只读 `GET /v1/join`（https 后 http，500ms 超时，不带 Token、不登录），解析返回 JSON 的 `protocol/version/players/gamemode/edition/levelName/serverId` 并 `mergeExtra` 合并；空 body 或失败不影响原 Ping 结果。仍是纯查询。
- **删除交互**（`MainActivity.kt` + `ServerStore.remove`）：服务器行 `BasicComponent` 增加 `onClick = { onDeleteServer(address) }`；`App()` 增加 `deleteServerTarget` 状态与 `OverlayDialog`（`title = Strings.deleteServerTitle`「删除此服务器信息？」/ `negative = 取消` 左 / `positive = 删除` 右 / `onDismissRequest` 关闭），确认后 `ServerStore.remove(ctx, address)` 并从 `SharedPreferences("servers")` 的 `list` 删除保存；`InfoPage/MainInfoPage` 增加 `onDeleteServer` 回调；`Lang.kt` 新增 `deleteServerTitle/delete`，`serverInfoPlayers` 接受可空人数。
- **版本/产物**：`0.9.63 / 75` → `0.9.64 / 76`；Gradle `assembleRelease` 成功；`be_afk_0.9.64_fixed.apk`（74,645,756 字节，SHA-256 `4dba7ff72d0316d1d6caf3280a75077094bbd07f12ce987e099c84d96b642c74`）；Rust 内核未改。源码包与全部 md 同步到 0.9.64。
- 状态：【已构建/待真机确认】。

---

### 6.33 修复服务器状态卡片只用 JSON 解析导致人数/协议丢失（0.9.65）
- **根因**：Bedrock 标准 `Unconnected Pong`（0x1c）的载荷是分号格式 `MCPE;MOTD1;protocol;version;online;max;serverId;MOTD2;gamemode;gamemodeId;port4;port6`，不是 JSON；0.9.63/0.9.64 只按 JSON 解析，因此只拿到在线与延迟，人数/协议永远为空（`mcywx.top:19132` 实为 1.26.20 / 协议 975 / 1/19970）。
- **修复**：`ServerStatus.kt::parsePong` 优先 `parseSemicolonPong`（定位 `MCPE;` 后按 `;` 拆分，取 MOTD1/MOTD2、protocol、version、online、max、serverId、gamemode、edition，protocol 缺失按 version 映射）；`payload` 不是分号格式且以 `{` 开头才走 JSON 解析 + `salvageJson` 兜底；缺字段时仍可只读 `GET /v1/join` 补充。`MainActivity.kt::serverDetailLines` 对 MOTD 去掉 `§x` 颜色码。删除确认框、每秒刷新、后台停止、纯查询不登录等保持不变。
- **版本/产物**：`0.9.64 / 76` → `0.9.65 / 77`；`be_afk_0.9.65_fixed.apk`（74,645,756 字节，SHA-256 `7e248f19af13d1f24c00121d4bc6a5e4c3f6d909794dc6168a5f4d4a530000a5`）；Rust 内核未改。源码包与全部 md 同步到 0.9.65。
- 状态：【已构建/待真机确认】。

---

### 6.34 背包物品名/图标修复 + 原版触屏交互（0.9.66）
- **现象**：背包页所有物品显示 `?`，名称为原始 `oak_planks`。
- **根因**：`android-compose/app/src/main/assets/inv/` 整个目录在源码/APK 中缺失（`items.json`、`icons/*.png` 均无），`InvAssets.load` 得到空表，`metas[it.name]` 恒为 null。
- **资产重建**：从 Mojang `bedrock-samples v1.26.70.3-full.zip` 取 `textures/items`、`textures/blocks`、`texts/zh_CN.lang`、`texts/en_US.lang`、`blocks.json`、`textures/item_texture.json`、`textures/terrain_texture.json`，配合 `minecraft-data 1.26.70 items.json`，生成 `assets/inv/items.json`（2110 键，含 `item.*` 别名，字段 `zh/en/tex`）与 `assets/inv/icons/`（1639 个物品图标 + 5 个 `empty_armor_slot_*`，统一 16×16 PNG optimize，约 0.67MB）。中文名优先 `item.<n>.name`/`tile.<n>.name`，补充木板/原木/树叶/树苗/羊毛/地毯/墙/石头等 legacy 规则（`oak_planks` → 橡木板），缺失回退英文名。`InventoryPage.kt` 新增 `invMetaOf()` 兼容 `minecraft:` 前缀/`item.` 别名。
- **原版触屏交互**（ItemStackRequest Take/Place/Swap）：点按物品格 `InvTake` 整组到光标；光标有物品时点格子 `InvPlace`（空位放入/同类合并/异类互换），手持时按住拖到目标格松手也可放下；长按物品进入拆分选数量，顶部浮层显示 `数量 x/N`，左右滑动按面板宽度 45% 映射 1..N（默认一半），松手 `InvTake` 选中数量到光标再点目标格放下；「放回」走 `InvReturn`；手持卡片加图标；移除旧 `activeKey` 选中/`InvTransfer` 与长按拆一半直接拖逻辑；四语言 `inventoryGestureHint` 同步重写。
- **许可**：`THIRD_PARTY_LICENSES.md` 与 `assets/licenses/THIRD_PARTY_LICENSES*.txt` 新增 14. Mojang bedrock-samples（Minecraft EULA）与 15. PrismarineJS minecraft-data（MIT）。
- **版本/产物**：`0.9.65 / 77` → `0.9.66 / 78`；`be_afk_0.9.66_fixed.apk`（75,645,854 字节，SHA-256 `90132555df2e8b606b7312967a11d74470c21c6a696589c779c87f29e376e05d`，已确认含 1639 个背包图标）；Rust 内核未改。源码包与 md 同步到 0.9.66。
- 状态：【已构建/待真机确认】。

---

### 6.35 背包图标全量补全（0.9.67）
- **现象**：0.9.66 仍有不少物品图标缺失（食物、工具、盔甲、刷怪蛋、书、弓、船、告示牌、桶、染料、唱片等显示 `?`）。
- **根因**：上一版图标解析仅做同名匹配，未覆盖资源包里的历史别名与直接文件名差异：`wooden_*`→`wood_*`、`golden_*`→`gold_*`、`beef`→`beef_raw`、`cooked_beef`→`beef_cooked`、`*_dye`→`dye_powder_*`、`<mob>_spawn_egg`→`spawn_egg_<mob>`/`spawn_egg`、`*_sign`→`sign_*`/`sign`、`*_boat`→`boat_*`、`*_bucket`→`bucket_*`、`music_disc_*`→`record_*`、`book`→`book_normal`、`empty_map`→`map_empty`、`firework_rocket`→`fireworks`、`compass`→`compass_item`、`clock`→`clock_item` 等，及 `textures/items|blocks|ui` 下文件名与逻辑名不一致。
- **修复**：重跑资产生成（源：bedrock-samples v1.26.70.3-full.zip + minecraft-data 1.26.70），增加完整别名候选 + 直接文件（items/blocks/ui）扫描 + blocks/terrain_texture 兜底；图标由 1639 增至 **1972**（含 5 空位底图，16×16 optimize）；`items.json` 2110 键全部 `tex` 非空；仅剩 127 个无原版贴图的教育/化学/技术物品（`element_0~118`、`chemical_heat`、`lab_table`、`material_reducer`、`air`、`unknown`、`invisible_bedrock`、`moving_block`、`client_request_placeholder_block`、`camera`/`item.camera` 等）统一用 `_fallback.png`（paper），界面不再出现 `?`。
- **版本/产物**：`0.9.66 / 78` → `0.9.67 / 79`；`be_afk_0.9.67_fixed.apk`（75,819,920 字节，SHA-256 `b1a51bdbc1a291b48f0f92663478141f9fb0d7483b43d9b807a0a964caf86323`，含 1972 个 `assets/inv/icons/`）；Gradle 构建通过，Rust 内核未改；源码包/文档同步 0.9.67。
- 状态：【已构建/待真机确认】。

### 6.36 多语言语言包接入（0.9.68）
- **需求**：用户上传 AI 精简语言包（29 种语言的 items/blocks/messages/deaths + language_names），要求补齐物品中文、按包内语言扩展应用语言选择，并修复切换语言后日志仍残留中文的问题。
- **语言与界面**：`AppLang` 扩展到 30 项（包内 29 语言 + zh-HK），显示名取 `language_names.json`，旧语言代号兼容，系统 Locale 自动匹配；设置页语言弹窗 `maxHeight=420.dp`；新增 `ExtraUi` 加载 `assets/lang/ui_extra.json`（25 种新语言核心 70 条标签，未覆盖长文本回退英文）。
- **物品名**：以用户包为主，合并 `bedrock-samples v1.26.70.3` 29 个 `texts/*.lang` 与 `chemistry/texts/*.lang`、别名/英文名匹配生成 `assets/lang/items/<pack>.json`（29×2110 键），回填 `items.json` 的 `zh`；原先 765 个英文回退物品全部补齐中文（仅 TNT 与极少元素名与英文相同）；`InventoryPage.kt` 新增 `InvI18n` 按当前语言懒加载并随切换刷新。
- **消息互译**：由 `messages_all.json` 生成 `assets/lang/messages.json`（77 类模板 ×29 语言 + 1964 条模板反推正则；按占位符数量优先匹配，并补 Rust 内核 `加入了游戏`/`离开了游戏` 变体）；新增 `MessageTranslator.kt` 对聊天页/详细日志的服务器进服、退服、聊天、死亡、成就等消息按当前语言重排。
- **日志本地化**：新增 `LogLocalizer.kt` 在展示层翻译 Rust 中文日志模板（连接、NetherNet、协议切换、重连、背包界面/请求/响应/回滚、玩家列表、物品注册表、坏包、探测详情、背包内部错误等）和旧 Kotlin 中文日志；详细日志的 `TextPacket(聊天: …)`、物品注册表/背包请求包描述同步处理；`BotApp`、`AuthManager`、`OnlineCreds`、`BotStore` 的硬编码中文改 `Strings`；覆盖已有日志条目，切换语言即时重译；原始日志文件与 Rust 内核未改。
- **许可/文档**：`THIRD_PARTY_LICENSES.md` 与 APK 内四语言许可更新第 14 条（29 语言 texts/*.lang、用户语言包与 assets/lang/* 产出），补齐英文许可 14/15 条并修复此前 zh-TW/zh-HK 许可头部错位/截断。
- **版本/产物**：`0.9.67 / 79` → `0.9.68 / 80`；APK `be_afk_0.9.68_fixed.apk`（76,544,956 字节，SHA-256 `cc34ae90291833b2ffa7629cb64e4bf2d672c2a57dfde202e20af85173178214`，含 29 份物品名、messages.json、ui_extra.json 与 1972 个图标）；Gradle 构建通过，Rust 内核未改；源码包与 md 同步 0.9.68。
- 状态：【已构建/待真机确认】。

---

### 6.37 语言文件更新（0.9.69）
- **更新来源**：用户上传 `语言文件_AI精简版1.26.70更新.zip`（基于 bedrock-samples commit `8f675ac`，29 语言；每语言 15 聊天 + 62 死亡 + 698 物品 + 1380 方块，较旧包新增 184 个名称键，修正 32 条物品/方块译名与 6 条 Realm 消息）。
- **重生成**：更新语言资产生成器，重生成 `assets/lang/items/*.json`×29、`assets/lang/messages.json`（77 类模板 / 1964 条正则），回填 `assets/inv/items.json` 中文。可见修正：简体 7 项（海晶石砖块、石砖块、錾制/裂纹/苔/虫蚀石砖块、荧光展示框）、繁體 2 项（中繼器、比較器）、日本語 8 项（墙用告示牌与红石中继器/比较器）、en_GB 2 项；bg/cs/pl Realm 消息更新。
- **许可**：`THIRD_PARTY_LICENSES.md` 与 APK 内五份 `THIRD_PARTY_LICENSES*.txt` 第 14 条补充 1.26.70 更新版语言包来源。
- **版本/产物**：`0.9.68 / 80` → `0.9.69 / 81`；APK `be_afk_0.9.69_fixed.apk`（76,545,196 字节，SHA-256 `fa5b0281cb3b28b73be784cd8f03d88262e805512e899f7e2b878c36d42b0529`）；Rust 内核与 Kotlin 代码未改；源码包与 md 同步 0.9.69。
- 状态：【已构建/待真机确认】。

---

### 6.38 修复非中国语言崩溃（0.9.70）
- **现象**：简体中文以外语言选择偶发崩溃、启动挂机 100% 崩溃。
- **根因**：`LogLocalizer` 对未匹配规则的日志调用 `MessageTranslator.translate`。中文 `Strings.logStartAfk/startedAfk` 会被日志规则命中提前返回；非中文变成英文后全部进入消息互译，首次在主线程懒编译并扫描 29 语言 1964 条正则，Android 上造成主线程卡死/ANR。
- **修复**：`LogLocalizer` 移除普通日志消息翻译（聊天页/详细 TextPacket 仍独立调用）；`MessageTranslator` 改为 `init()` 后后台低优先级线程预编译正则（`ConcurrentHashMap`，编译完成前先返回原文，完成后用 Compose 状态触发重组重译），翻译循环与本地化均加异常兜底；`LangPrefs.current()` 为主线程读 Compose 状态、后台读 `@Volatile` 快照，`ExtraUi.lookup` 容错；`InvI18n.load` IO 读取、主线程 `apply` 写状态；`LogStore` 去除共享 `SimpleDateFormat` 并加锁。
- **版本/产物**：`0.9.69 / 81` → `0.9.70 / 82`；APK `be_afk_0.9.70_fixed.apk`（76,545,196 字节，SHA-256 `bfe30acda689076f99117ac7879c1e7d0674855024dc92efe4143bc88429b298`）；Rust/语言资源/许可未改；源码包与 md 同步 0.9.70。
- 状态：【已构建/待真机确认】。

---


### 6.39 补齐 25 种语言完整界面与日志文案（0.9.71）
- **问题**：非中文/英文语言大部分 `Strings` 文案仍回退英文。
- **改动**：`assets/lang/ui_extra.json`（仅 70 条核心标签）替换为 `assets/lang/ui/<pack>.json`×25，每语言 232 条覆盖全部 `Strings` 英文模板（含 `{0}`/`{1}`… 占位符、长文本与换行）；新增 `assets/lang/logs/<pack>.json`×25，每语言 78 条日志规则英文模板翻译（保留 `{1}`…`{4}` 占位符）。`ExtraUi` 支持精确与 `{n}` 模板匹配（长模板优先、结果缓存、懒加载、线程安全），`Strings` 与 `LogLocalizer` 接入；25 种语言界面与日志不再回退英文。更新根许可与 APK 内 5 份许可的语言资源路径说明。
- **版本/产物**：`0.9.70 / 82` → `0.9.71 / 83`；APK `be_afk_0.9.71_fixed.apk`（76,780,041 字节，SHA-256 `dfe457535f315f0df094ef258b328ee74f25d32fb2c543cfea5c2e2951185c02`）；Rust 内核未改；源码包与 md 同步 0.9.71。
- 状态：【已构建/待真机确认】。

---

### 6.40 修复 0.9.71 启动崩溃（0.9.72）
- **问题**：0.9.71 无法打开应用、无限崩溃。
- **修复**：`ExtraUi` 移除运行时正则编译/匹配，改用纯字符串模板分段匹配，整个 lookup 使用 `runCatching` 兜底并缓存空包防止资源加载失败反复重试；`BotApp.onCreate` 在 `FileLog.init` 后立即安装未捕获异常处理器，并 try-catch `LangPrefs.load`/`MessageTranslator.init`，失败写 `app_debug.log` 并继续启动。保留 25 语言完整界面/日志资源。
- **版本/产物**：`0.9.71 / 83` → `0.9.72 / 84`；APK `be_afk_0.9.72_fixed.apk`（76,780,041 字节，SHA-256 `58291c84c3ee4c0a08c2be0b8b0fea59fbec2170a404468e79751d115ed7e1af`）；Rust 内核未改；源码包与 md 同步 0.9.72。若仍崩溃，`/sdcard/BotsFile/BotsLog/app_debug.log` 含堆栈。
- 状态：【已构建/待真机确认】。

---

### 6.47 输入 `/` 指令被踢（`CommandRequestPacket.version`，0.9.78 / versionCode 90）

- **现象**：1.26.20（协议 975，mcywx.top:19132）聊天框输入 `/gc`，日志发送 `CommandRequestPacket { command: "/gc", command_origin: CommandOriginData { command_type: Player, command_uuid: ..., request_id: "", player_id: 4254162 }, internal: false, version: "" }` 后立刻收到 `PacketViolationWarningPacket { violation_type: PacketMalformed, violation_severity: TerminatingConnection, violating_packet_id: CommandRequest, violation_context: "Command exceeds maximum size of 512 characters.\nreadNoHeader failed! packetId: 77" }`，随后 `DisconnectPacket { reason: BadPacket, message: "Connection closed" }`，账号被踢并重连（应用本身不崩溃）。
- **根因**：不是命令超长。`CommandRequestPacket` 的 `version` 在 1.21.130（v898）起由 `int32 varint` 改为字符串；1.26.x 服务端只接受字符串 `"latest"`，传空串或数字字符串都会触发终止性包校验失败，且该警告文案固定为「Command exceeds maximum size of 512 characters.」造成误导（参考 PrismarineJS bedrock-protocol `docs/API.md` 实测说明）。`bedrock.rs` 的三处指令包构造（`version_mod!`、`version_mod_old!`、`make_command_121!(v898)`）此前都写 `version: String::new()`。
- **修复**（`rust/src/bedrock.rs`）：上述三处全部改为 `version: "latest".to_string()`。1.21.0~1.21.120 仍走 v662 旧布局（`version: 0`），1.21.130 与 1.26 全系（924~2259）发 `"latest"`。`refs` 未改。
- **产物**：`0.9.77 / 89` → `0.9.78 / 90`；Rust release 与 Gradle `assembleRelease` 通过；APK `/workspace/be_afk_0.9.78_fixed.apk`（73,065,145 字节，SHA-256 `0d8acb5e898aafe5a46475faaa93894d9fcad10dda87394c404d7a2bfa41ee9f`）；全部 md 与站点同步 0.9.78。
- 状态：【已编译/打包，待 1.26.20 真机复测发送指令】。

### 6.46 1.21.90（协议 818）登录 `NotAuthenticated` 修复（0.9.77 / versionCode 89）

- **现象**：用户真机反馈 1.21.0~1.21.80 全部通过；1.21.90 连 `mouse.aternos.host:43255`（Bedrock, online，协议 818）约 2 秒后被踢：`Error: Server disconnected (NotAuthenticated): Some(DisconnectMessage { kick_message: "disconnectionScreen.notAuthenticated", filtered_message: "" })`，每 3~5 秒重连循环。
- **排查结论**：0.9.76 已把 818 的外层信封切到 `{"AuthenticationType":0,"Certificate":"{\"chain\":[...]}","Token":""}`（与 gophertunnel 1.21.90 `login.Encode` 一致）；问题在 `ClientData`。`refs/bedrock-rs` 的 `ClientData` 按 1.26 建模，直接序列化用于 1.21.90 会：
  1. 缺少 1.21 官方必填的 `IsEditorMode`（`pmmp/BedrockProtocol 39.0.0+bedrock-1.21.90` 的 `ClientData` 标 `@required`；1.26 由 `ClientIsEditorCapable/ClientEditorConnectionIntent` 取代，refs 因此没有该字段）；
  2. 多发 1.26 字段 `FilterProfanity`、`ClientEditorConnectionIntent`、`ClientIsEditorCapable`、`ProfileHash`、`PartyId`、`IsPartyLeader`（1.21.90 官方模型无这些字段；gophertunnel 1.21.90 `login.Encode` 也不发）；
  3. 在线分支把 `SelfSignedId` 清空成 `""`（1.21.90 要求可解析为合法 UUID，gophertunnel `ClientData.Validate` 直接校验）；
  4. 1.21.0~1.21.80 官方带 `ThirdPartyNameOnly=false`、1.21.90 起移除（gophertunnel PR #324 正是为此把该字段改为 omitempty）；`PlayFabId` 在 1.21.111+ 官方模型中移除。
  - 1.21.0~1.21.80 旧登录解析宽松，所以 0.9.76 能过；1.21.90 重写认证后严格校验 ClientData，直接返回 `notAuthenticated`。
- **修复**（`rust/src/bedrock_core.rs`）：
  - `prepare_client_data_121(cd)`（`PROTOCOL < 924`）：`self_signed_id` 为空时补 UUID；`play_fab_id` 为空时用 UUID 前 16 位小写 hex；`client_random_id <= 0` 时取绝对值/置 1。
  - `client_data_json(cd, protocol)`：`serde_json::to_value` 后，`< 924` 移除 `FilterProfanity/ClientEditorConnectionIntent/ClientIsEditorCapable/ProfileHash/PartyId/IsPartyLeader/Nonce`，插入 `IsEditorMode:false`；`< 818` 插入 `ThirdPartyNameOnly:false`；`>= 844` 移除 `PlayFabId`；`>= 924` 原样返回。
  - 在线：`< 924` 用 `client_data_json` 结果签 `client_data_jwt`；`>= 924` 仍清 `self_signed_id/profile_hash` 后签原结构（保持 1.26 已验证行为）。
  - 离线：`< 924` 用修正后的 ClientData 手动签名；`< 818` 旧信封 `{"chain":[...]}`，`818..=898` 发 `{"AuthenticationType":2,"Certificate":"{\"chain\":[...]}","Token":""}`；`>= 924` 保持 `ClientIdentity::offline`。
  - `refs/bedrock-rs` 与 `patches/bedrock-rs-afk.patch` 未改。
- **产物**：`0.9.76 / 88` → `0.9.77 / 89`；Rust release 与 Gradle `assembleRelease` 通过；APK `/workspace/be_afk_0.9.77_fixed.apk`（73,048,761 字节，SHA-256 `66481b98a35992d6514306b4e697afb98a4fdb37eada0b418531610d246b9647`）；全部 md 与站点同步 0.9.77。
- 状态：【已编译/打包，待 1.21.90 真机复测】；1.21.0~1.21.80 仅 ClientData 对齐官方字段与补必填项，预期保持通过。

### 6.45 1.21 全系协议适配（0.9.76 / versionCode 88）

- **需求**：适配 Minecraft 基岩版 1.21 全系协议（685/686/712/729/748/766/776/786/800/818/819/827/844/859/898），对比 1.21 与 1.26 的协议差异后逐项处理。
- **协议差异与实现**：
  - `PlayerAuthInputPacket` 三代：v685~729 用 v662（u64 flags、`vr_gaze_direction`、无 interact_rotation/camera）；v748（u64 flags + `interact_rotation`/`camera_orientation`）；v766~v898（u128 flags、bits 48/50、`raw_move_vector`，与 1.26.0~1.26.30 相同）。1.21.0~1.21.30 无 bits 48/50，修复模式只发 bit37。
  - 聊天/指令/Interact：685~859 用 v685 `TextPacket`（`filtered_message: String`）、v662 `CommandRequestPacket`（无 player_id、`version: i32=0`）、v662 `InteractPacket`（`InteractAction::InteractUpdate` 带三坐标 / `OpenInventory`）；898（1.21.130）切 v898 布局（`Option<String>`、字符串 origin/version/player_id、`mouse_position: Option`），与 1.26 相同。
  - 玩家列表：685~786 用 v662 枚举；800+ 用 v800 枚举。玩家位置：685~786 无该包（helper 返回 None）；800+ 用 v800 `Coordinates { target_entity_id, position }`。LoadingScreen：685/686 无该包（跳过）；712+ 用 v712 包。
  - 背包：685/686 为 v662 全套（`InventorySlot.container_id` 是 `ContainerID` 需 `.0`）；712 `InventorySlot.container_id` 变 i32、`InventoryContent` 加 dynamic id；729+ 沿用 v748 布局（数值 container_id + v662 物品堆）；响应 685/686 用 v662 `container_net_id: i8`，712+ 用 `FullContainerName.container`（v712 ContainerEnumName）；`MobEquipmentPacket` 全 1.21 用 v662 物品堆。
  - `ItemStackRequest` 槽位引用三代：685/686 无 dynamic_id（container+slot+zigzag varint raw_id）；712 固定 LE i32 dynamic_id（4 字节 0）；729+ `Option<i32>`（1 字节 0）；补 `v685_v686_no_dynamic_bytes`、`v712_dynamic_i32_bytes` 单测。
  - 物品注册表：1.21.0~1.21.50 `ItemComponentPacket` 只有名称+NBT 无 runtime_id（忽略，UI 退回 1.26.70 静态编号表，存在名称/图标错位限制）；1.21.60+ 带 runtime_id 可正常映射。
  - 登录信封三段：`<818` 在线/离线旧 `{"chain":[...]}`（在线 `[自签 CA(identityPublicKey=mojangJwt 头 x5u), mojangJwt, identityJwt]`）；`818..=898` 在线 `{"AuthenticationType":0,"Certificate":"{\"chain\":[...]}","Token":""}`、离线现代自签；`>=924` 保持仅 Token。
  - `dispatch_once`/`spawn`/`upgrade_candidates` 接入 24 协议；Kotlin 列表、`ServerStatus.protocolForVersion`、支持协议文案 `1.21.0~1.26.70` 同步。
- **产物**：`0.9.75 / 87` → `0.9.76 / 88`；Rust release 与 Gradle `assembleRelease` 通过；APK `be_afk_0.9.76_fixed.apk`（72,999,609 字节，SHA-256 `6d7f01db766126545c837a395c4bbae1637d46ab8443fc3de0716b4feee3be36`）；`refs/bedrock-rs` 未改；全部 md 同步 0.9.76。
- 状态：【已编译/打包，待逐版本真机验证】。

### 6.44 Rust 内核改动明细（0.9.73 ~ 0.9.76）

> 本节汇总自研 Rust cdylib 内核 `be-afk/rust`（`libbe_afk.so`）在 0.9.73~0.9.76 的详细改动；`refs/bedrock-rs` 与 `patches/bedrock-rs-afk.patch` 在此期间未改动。0.9.76 的 1.21 全系适配见 6.45。完整结构化版本同时维护在 `HANDOFF.md` 附录 A。

#### 6.44.1 0.9.73 `/` 指令：`CommandRequestPacket`
- `rust/src/bedrock.rs`：`version_mod!`（v2168+）与 `version_mod_old!`（v924/944/975/1001）各新增 `make_command_packet(command, player_unique_id)`，使用 `v898::packets::CommandRequestPacket::<P>`：
  - `command` 保留前导 `/`；`command_origin = CommandOriginData { command_type: Player, command_uuid: Uuid::new_v4(), request_id: "", player_id: runtime_id as i64 }`；`internal=false`、`version=""`。
- `rust/src/bedrock_core.rs`：`Cmd::Chat` 去换行/trim 后以 `/` 开头发 `make_command_packet`，否则发 `TextPacket`（`make_chat_packet`）；`Cmd::Command` 自动补 `/` 后发指令包。

#### 6.44.2 0.9.74 史蒂夫皮肤与 Android ClientData
- 新增 `rust/assets/steve_skin.rgba`（64×64 RGBA，16,384 字节）、`skin_geometry.json`（acacia-auth MIT 经典 humanoid 几何）、`skin_resource_patch.json`；`steve_skin_fields()` 用 `OnceLock` 缓存三者 Base64。
- `bedrock_core.rs` `apply_steve_skin(cd)` 写入：`skin_data`（RGBA Base64）、64×64、`skin_geometry`（完整 JSON Base64）、`skin_geometry_version=Base64("0.0.0")`、`skin_resource_patch`、`skin_id = Uuid::new_v4().to_string()`（不再用 `_Steve`）、`skin_colour=""`、`arm_size="wide"`、`persona/trusted/premium/override=false`，清空披风/动画/Persona 字段。
- `apply_android_client_data(cd)` 在线/离线都调用：`device_os=1`、`device_model="SAMSUNG SM-S918B"`、`current/default_input_mode=2`、`ui_profile=1`、`platform_type=1`、`graphics_mode=1`、`max_view_distance=22`、`memory_tier=4`、`language_code="en_GB"`、`compatible_with_client_side_chunk_gen=true`，并清空平台/PlayFab/Party 字段。
- 在线分支：`ClientData::offline(P::GAME_VERSION,...)` → `apply_android_client_data` → `apply_steve_skin` → 清 `self_signed_id/profile_hash` → P-384 ES384 签 `client_data_jwt`，外层 Token-only 信封；离线分支同样应用 Android + 史蒂夫皮肤后走 `ClientIdentity::offline`。9 个协议版本使用同一套经典皮肤格式，仅 `P::GAME_VERSION` 随版本变化。

#### 6.44.3 0.9.74 手持物品同步
- `bedrock.rs` 四个 backpack 宏（`inv_impl_v662/v975/v2_old/v2_new`）各实现 `make_mob_equipment(runtime_id, slot, item)`：`MobEquipmentPacket { target_runtime_id: ActorRuntimeID(runtime_id), item: 对应版本 NetworkItemStackDescriptor/V2（空物品发 id=0）, slot, selected_slot: slot, container_id: ContainerID::INVENTORY }`；`make_mouse_over_nothing()` 发 `InteractPacket { action: InteractPacketAction::InteractUpdate(数值 4=MouseOverEntity), target_runtime_id: ActorRuntimeID(0), mouse_position: None }`。
- `state.rs`：`selected_hotbar: i32` + `equip_snapshot(name)` + `set_selected_hotbar`（clamp 0..8）；`InvEvent::Equip` 同步服务端选中格。
- `bedrock_core.rs`：`same_equip_content` 比较 id/count/aux/damage/data_hash；`sync_held_item(conn,name,runtime_id,&mut last_sent_equip,force)` 在槽位或物品变化/强制时发送：槽位或 item.id 变化先发 `Interact(InteractUpdate/4)` 再发 `MobEquipmentPacket`，更新基线并记录「手持物品已更新」；服务端自身 MobEquipment 应用后重置基线避免回声；`PlayerHotbarPacket(should_select_slot && container_id==0)` 更新选中格并置 `equip_force=true`；每个 Batch 末尾调用同步，`StartGame` 清空基线。

#### 6.44.4 0.9.75 手持物品选择格
- `state.rs` `Cmd::SelectHotbar { slot: u32 }`；`bedrock_core.rs` 处理时 `slot.min(8)` → `state::set_selected_hotbar` → 立即 `sync_held_item(force=true)` → 日志「切换手持物品槽: N」。
- `InventoryPage.kt` 经验卡下方新增 COUI `TextField` 卡片（数字键盘、单行、`raw.filter { it in '1'..'9' }.takeLast(1)` 仅单个 1~9、与旧值变化时才发 `{"type":"SelectHotbar","slot":n-1}`；在线回填 `selectedHotbar+1`，离线禁用）；`Lang.kt` + 25 个 `assets/lang/ui/*.json` 补齐标题/标签。

#### 6.44.5 0.9.74 无法被攻击开关与修复流程
- `BotConfig.fix_attackable`（serde 默认 false）；Kotlin `BotOptions.unattackable`（SharedPreferences `bot_options/unattackable`，默认 true=不修复）→ `pushBot` 写 `fix_attackable=!unattackable` → `NativeBridge.setFixAttackable` → `state::set_fix_attackable_all`；`state::fix_attackable(name)` 在 StartGame/Tick AuthInput/MovePlayer/Respawn 实时读取。
- 修复开启（开关关闭）时：
  - `StartGame`：`make_loading_screen(true)`（v712 `ServerBoundLoadingScreenPacket { StartLoadingScreen, None }`），置 800ms 定时与 `loaded=false`，请求 `RequestChunkRadius(4)`，暂缓 `SetLocalPlayerAsInitialized`，`PlayStatus::PlayerSpawn` 加载中不重发；Tick 到点发 `make_loading_screen(false)` + `SetLocalPlayerAsInitialized`，置 `loaded=true`；
  - `PlayerAuthInput`：旧版 v766 位掩码 `bit48|bit50|(teleported? bit37:0)`、`velocity` 站立 `(0,-0.0784,0)`/传送确认 tick 或未修复 `(0,0,0)`；新版 v2168+ `Vec<PlayerAuthInputData>` 含 `BlockBreakingDelayEnabled`、`VerticalCollision`、按需 `HandleTeleport`，`pos_delta` 同上；`play_mode = Screen`（仅 fix&&loaded，否则 Normal）、`interaction_model = Touch`（否则 Crosshair）、`camera_orientation` 按 `(-sin(yaw)cos(pitch), -sin(pitch), cos(yaw)cos(pitch))` 计算；
  - `MovePlayerPacket`：仅自身 runtime_id 更新坐标/朝向并 `state::set_position`，修复模式置 `teleport_pending`，下一 Tick AuthInput 带 `HandleTeleport`+零速度后清除；
  - 重生：`make_respawn_ready`（`RespawnPacket`，`ClientReadyToSpawn`，位置 0,0,0）；`make_player_action_respawn` 手写 `UnknownPacket{id:36}`（var_u64 runtime_id + var_i32 7 + 3 个 varint 0 + 3 个 varint 0 + var_i32 -1），规避 v2259 独立 `PlayerActionPacket` 类型；`ReadyToSpawn` 置 `respawn_ready_seen` 并在 `respawn_requested` 时更新坐标、置 `teleport_pending`、修复模式发 `PlayerAction(Respawn)`；`SearchingForSpawn` 仅在见过 Ready 且修复开启时发 `Respawn(ClientReadyToSpawn)`。
- 修复关闭（默认开关开启）时保持旧行为：无 LoadingScreen、立即初始化、AuthInput 空标志/零速度/Normal/Crosshair/零视线向量、MovePlayer 仅本地更新。

### 6.43 背包页新增手持物品选择格（0.9.75 / versionCode 87）

- **需求**：背包页面经验卡片下面增加「手持物品选择格」卡片，使用 COUI `TextField`，输入限制 1~9（1=物品栏/快捷栏第一格）。
- **实现**：`InventoryPage.kt` 新增 COUI `TextField` 卡片（`Group(Strings.hotbarSelectTitle)`，数字键盘、单行、仅保留单个 1~9 字符；在线预填 `selectedHotbar + 1`，离线禁用）；输入有效数字发送 `SelectHotbar { slot: n-1 }`；`state.rs` 新增 `Cmd::SelectHotbar { slot: u32 }`；`bedrock_core.rs` 限制 0~8 后更新选中格并立即 `sync_held_item(force=true)` 发 `MobEquipmentPacket`；Lang 与 25 语言 UI 文案补齐；重编 `libbe_afk.so`。
- **版本/产物**：`0.9.74 / 86` → `0.9.75 / 87`；Rust release 与 Gradle `assembleRelease` 通过；APK `be_afk_0.9.75_fixed.apk`（77,046,457 字节，SHA-256 `2ae51e0bc0116ff750381112720ddbd505719a5b47d657f6f91425c62d514a11`）；`refs/bedrock-rs` 未改；全部 md 同步 0.9.75。

### 6.42 史蒂夫皮肤、手持物品同步与「无法被攻击」开关（0.9.74 / versionCode 86）

- **皮肤**：新增用户提供史蒂夫皮肤资源（`rust/assets/steve_skin.rgba` 64×64 RGBA、`skin_geometry.json`、`skin_resource_patch.json`），`bedrock_core.rs` 的 `apply_steve_skin` 在在线/离线登录、9 个协议版本统一写入完整 `ClientData` 皮肤字段；在线/离线统一 Android ClientData 字段。
- **手持物品**：`bedrock.rs` 各协议宏新增 `make_mob_equipment`/`make_mouse_over_nothing`；`bedrock_core.rs` 在选中格内容/选中格变化及 `PlayerHotbarPacket` 后发送 `Interact(MouseOverEntity,0)`（需要时）与 `MobEquipmentPacket`。
- **无法被攻击开关**：设置页挂机服务卡片新增 COUI Switch 开关「无法被攻击」，默认开启（不修复），持久化 `bot_options/unattackable`；关闭时启用 LoadingScreen、PlayerAuthInput 标志/速度/Screen/视线、MovePlayer HandledTeleport 与死亡 Respawn 修复。
- **版本/产物**：`0.9.73 / 85` → `0.9.74 / 86`；Rust release 与 Gradle release 构建通过；APK `be_afk_0.9.74_fixed.apk`（77,012,769 字节，SHA-256 `fdf75c9544ce597c9699705b309fa019e7100ce6313b6e62f5417501baf0e273`）；`refs/bedrock-rs` 未改；25 语言 UI 文案与第三方许可已更新；全部 md 同步 0.9.74。

### 6.41 聊天框 `/` 指令按 CommandRequestPacket 发送（0.9.73 / versionCode 85）
- **问题**：聊天框输入 `/指令` 后被当成纯文本聊天显示，服务端不执行。
- **修复**：`rust/src/bedrock.rs` 的 `version_mod!`/`version_mod_old!` 各新增 `make_command_packet`，用 v898+ 的 `CommandRequestPacket`（`command` 带前导 `/`、`CommandOriginType::Player`、随机 UUID、`player_id=runtime_id`、`internal=false`、`version=""`）构造指令包；`bedrock_core.rs` 中 `Cmd::Chat` 以 `/` 开头时改发指令包，普通消息仍发 `TextPacket`；同时实现 `Cmd::Command`（自动补 `/`）。重新编译 `libbe_afk.so` 并替换 `jniLibs/arm64-v8a/libbe_afk.so`；`refs/bedrock-rs` 未改。
- **版本/产物**：`0.9.72 / 84` → `0.9.73 / 85`；Rust release 构建与 Gradle `assembleRelease` 通过；APK `be_afk_0.9.73_fixed.apk`（77,124,105 字节，SHA-256 `aa27f186ac41d6e6e20d67cc6de9af4caa008884d94817fad2d532eb07fd36e9`）；源码包与 md 同步 0.9.73。
- 状态：【已构建/待真机确认】。

---

## 七、编码与对接约定（接手必须遵守）

1. **JNI 符号对齐**：Kotlin 包路径/类名/方法名与 Rust `Java_...` 导出逐段匹配；R8 前保留 NativeBridge 及数据模型类名/方法。
2. **跨层枚举**：显式 struct variant + 固定字段名，不用 tuple/newtype 变体配内部标签。
3. **UI 状态只认 native 快照**：不在壳层本地置在线；报错/离线由内核回写。
4. **复用 COUI 组件**：优先 COUI Group/Preference/Button/Card，不自建纯白卡片；下拉/弹窗注意宿主依赖。
5. **协议版本在上层抽象**：业务逻辑不碰裸包，版本差异收敛到协议层。
6. **改动方式**：排查/实现前先分析原因、确认库与截图依据，不直接重构；改代码前确认控件/参数；单变量修改，避免一次改多项；要求先回答判断时不急着改代码；回退时严格回到指定版本。
7. **Rust 持锁纪律**：临界区内不得重入同一把锁；提前放锁再做日志/状态回写。
8. **多账号主键**：用 gamertag，不用自增编号；同号重登覆盖令牌。

---

## 八、构建链与打包纪律

### 8.1 工具链（当前环境已验证）
- JDK 25：`/root/.local/share/mise/installs/java/25`
- Gradle 9.6.1：`/workspace/tools/gradle/gradle-9.6.1/bin/gradle`（工程未带 gradle wrapper，换环境需同版本或自行 `gradle wrapper`）
- SDK：`/workspace/tools/android-sdk`（见 `android-compose/local.properties`）
- NDK 26.3.11579264：`/workspace/tools/android-sdk/ndk/26.3.11579264`，clang/ar 在 `toolchains/llvm/prebuilt/linux-x86_64/bin`（见 `rust/.cargo/config.toml`）
- Rust 1.101.0，target `aarch64-linux-android`；依赖 `smallvec 2.0.0-rc.2` 要求 rustc ≥ 1.100
- refs 依赖：`../../refs/bedrock-rs/bedrock`；完整包附带，精简包按 3.1.1 准备

### 8.2 Rust 产物
```bash
cd be-afk/rust
cargo +1.101.0 build --release --target aarch64-linux-android
# so 拷到：android-compose/app/src/main/jniLibs/arm64-v8a/libbe_afk.so
cp target/aarch64-linux-android/release/libbe_afk.so \
   ../android-compose/app/src/main/jniLibs/arm64-v8a/libbe_afk.so

cd ../android-compose
export JAVA_HOME=/root/.local/share/mise/installs/java/25
export PATH="$JAVA_HOME/bin:$PATH"
/workspace/tools/gradle/gradle-9.6.1/bin/gradle assembleRelease --no-daemon
# 产物：app/build/outputs/apk/release/app-release.apk
```
- 当前诊断包 `strip=false`（带符号，so 约 25MB）；最终内存优先版回退 `strip=true`、`lto=fat`、`codegen-units=1`、`opt-level=s`。
- `Cargo.toml`：当前 opt-level=1、lto=false、codegen-units=16、panic="unwind"（单任务 panic 只中止该 task，不拖垮整个 App）。

### 8.3 Android 包
- 签名：`android-compose/beafk.keystore`，别名 `androiddebug`，密码 `android`（**公开仓库前请移除或换新密钥**）。
- 版本：versionCode 90 / versionName 0.9.78；`minSdk = 29`（Android 10+）（以 `app/build.gradle.kts` 为准）。
- 打包纪律：显式取 `app/build/outputs/apk/release/app-release.apk`；交付前 `aapt dump badging` 核对版本、`unzip -l` 核对内嵌 so；禁止 `find outputs/apk | head -1`。
- 本机相关、需按环境修改：`local.properties`（sdk.dir）、`rust/.cargo/config.toml`（NDK 路径）。当前 `settings.gradle.kts` 无外部 composite build。

### 8.4 诊断日志导出
- 先授予「所有文件访问」，日志直接位于 `/sdcard/BotsFile/BotsLog/`：`app_debug.log`（Kotlin 始终写）、`be_afk.log`（Rust 详细日志，需开日志页「详细日志」开关）；未授权回退 `filesDir/BotsFile/BotsLog/`。
- 聊天记录：`/sdcard/BotsFile/ChatMessages/<账号名>/<yyyy-MM-dd_HH-mm-ss>.log`（进服在线满 60 秒才创建）。
```bash
adb shell ls -l /sdcard/BotsFile/BotsLog/
adb pull /sdcard/BotsFile/BotsLog/app_debug.log .
adb pull /sdcard/BotsFile/BotsLog/be_afk.log .   # 需先开启详细日志
```
全量 logcat：`adb logcat -d -s be_afk be_afk_auth AndroidRuntime`（先复现，后落盘，勿先清缓冲）。

---

## 九、未完成 / 待办 / 卡点

### 9.1 已完成（原待验证项）
- [x] NBT 崩溃补丁：A 类 generated.rs + B 类 SkipNbt，真机不再因 NBT 包 SIGABRT。
- [x] 正版身份进服保活、50ms PlayerAuthInput 心跳、前后台通知/间隔同步、掉线重连、多号错峰上线。
- [x] 聊天抓取/翻译/屏蔽/落盘/发送、玩家列表与坐标信息、详细日志开关、在线时长、信息/聊天/坐标/背包页（背包展示 0.9.37；物品移动/长按拆分/耐久 0.9.38）。

### 9.2 旧协议适配（924/944/975/1001，0.9.30 已完成）
- 卡点：新版（v2168+）资源包响应是独立 enum；旧版复用 v662 struct `{ response: V::ResourcePackResponse, downloading_packs: Vec<String> }`，且心跳/玩家列表/玩家位置布局也不同。
- 解决：`bedrock.rs` 新增 `version_mod_old!`，四个旧版本各自确定 `P`，分别构造旧版资源包响应 struct，心跳用 v766 `PlayerAuthInputPacket`，玩家列表按 v800 `PlayerListPacket::Add/Remove` 解析，玩家位置按 v800 `PlayerLocationType::Coordinates { target_entity_id, position }` 解析；`bedrock_core.rs` 改为调用每版本 helper（`make_rp_downloading_finished` / `make_rp_stack_finished` / `player_location_op`），不再硬编码 v2168 类型。
- 旧版 `generated.rs` 已补 A 类 4 包补丁，StartGame 的 NBT 字段由 v924/v944/v1001 的 `SkipNbt` 覆盖（975 复用 v944）。`cargo +1.101.0 check` 与 `build --release --target aarch64-linux-android` 均通过，APK 0.9.30 已内嵌新 so。
- **0.9.30 实测修复**：1001 进服能完成登录与资源包握手，但在 `CraftingDataPacket`(id 52) 解码处报 `parse value -14 to enum variant for ItemDescriptorType` 并断开（旧版复用 v662 的旧 ItemDescriptorType 定义）。`bedrock_core.rs` 改用 `conn.recv_each()`，单个包解码失败时记日志 `忽略无法解析的数据包 id=...` 并继续处理同批其他包，不再断线；其余正常包照常解析。

### 9.2.1 玩家名字解析与坏包日志去重（0.9.31 已完成）
- 现象：先于 bot 进服的玩家在坐标信息页显示“未知玩家”，后进服的玩家名字正常；日志持续刷 `忽略无法解析的数据包 id=67: ClientBoundMapItemDataPacket ... varint length exceeds the 5 byte limit`。
- 原因：名字只来自 `PlayerListPacket`（unique id → 名字），先于 bot 进服的玩家服务端不一定给 PlayerList 条目，只发 `PlayerLocationPacket`（unique id+坐标）；代码此前完全没有解析 `AddPlayerPacket`（运行时 id、名字、uuid、坐标）。坏包容错每个包都写一条日志，服务器周期重发的地图包导致刷屏。
- 修复：`state.rs` 新增 `runtime_names` / `uuid_runtime` / `runtime_pos` / `unique_runtime` 及 `apply_add_player`，`bedrock_core.rs` 主循环处理 `P::AddPlayerPacket`；同一 uuid 或坐标（±0.05）匹配后把 unique id 与运行时 id 关联，`PlayerLocationPacket` 到达时即可解析出名字（兼容先到/后到顺序）；`state::log_bad_packet` 按 (bot, 包 ID) 每个会话只记第一条（带“同类错误后续不再重复”），`set_status` 非 Online 时清空去重表。`cargo +1.101.0 check` 通过，APK 0.9.31 已打包。

### 9.2.2 首页账号挂机设置页重做 + 应用图标（0.9.32 已完成）
- 废弃旧的全屏 `AccountDetailScreen` / `AfkNav` 覆盖层，改为与信息页一致的页内子页切换：`MainActivity.kt` 新增 `homeAccountId` 状态与 `HomePage`，右上角仅在该子页显示返回悬浮按钮；`BotPanel.kt` 重写为 `BotHomePanel(onOpenAccount)` + `AccountSettingsPage(account, onBack)`。
- 设置页四张卡片均使用 COUI `Group`，自动带模糊与黑白绑定：
  1. 连接设置（无分类小字）：服务器地址 `InputView` 30 字、端口 `InputView` 10 字（仅数字）、协议包(MC版本) `ListPreference` 列表弹窗（选项沿用 `ProtocolVersions.labels`）；
  2. 重连/上线参数：下限(秒)、上限(秒)、全部上线时，每秒间隔(秒)，`InputView` 各 4 位数字；
  3. 四个并排 COUI `Button`（文字自动缩放适配）：保存 / 启动·停止挂机 / 强制停止（无条件停止当前账号进程，含被拒后的自动重连等待）/ 移除账号（`OverlayDialog` 确认框，文案与清理动作沿用旧代码并额外停掉运行中的 bot）；
  4. 挂机状态 + 最近 10 行输出（内核日志 + 本次页面操作提示，仅内存显示不落盘）。
- 应用图标替换为用户提供的方块头像 PNG：生成 `res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png`，`AndroidManifest.xml` 改为 `@mipmap/ic_launcher`，删除旧矢量 `res/drawable/ic_launcher.xml`。
- Gradle `assembleRelease` 通过，APK 0.9.32 / versionCode 44 已打包（图标资源已确认打进 APK）。

### 9.2.3 旧协议玩家名解析修复 + 按钮固定模糊 + 真图图标（0.9.33 已完成）
- 现象：1.26.00~1.26.30（协议 924~1001）进服时 `PlayerListPacket (id: 63)` 解码失败（`invalid utf-8 sequence ... index 84`），先于 bot 在线的玩家名字全部未知；后续单个加入的玩家包恰好可解，所以名字正常。
- 根因：`refs/bedrock-rs/.../v662/src/types/serialized_skin.rs` 与 1.21.80~1.26.30 真实线格式不符：`animation_expression` 实际是 float32（写成了 u32 枚举）、`PieceTintColorsEntry` 实际是 `piece_type + colors(Vec<String>)`（写成了单个字符串），带 persona 配色的皮肤会让整包错位。
- 修复：按 minecraft-data 协议定义改 `v662/src/types/serialized_skin.rs`（`animation_expression: f32`、`PieceTintColorsEntry.colors: #[vec_repr(u32)] Vec<String>`），Rust 重编后 PlayerList 正常解析出所有在线玩家名字。
- 账号挂机设置页四个按钮加固定磨砂（0.9.33 用 `Modifier.frostButtonSurface()` 写在按钮外层，但被按钮自身 `squircleSurface` 实心填充盖住，真机看不到效果，0.9.34 已删）。
- 图标改用用户 zip 里提供的原始 1024 png 重新生成五档 mipmap。
- 重新生成 `patches/bedrock-rs-afk.patch` 并校验可干净应用；APK 0.9.33 / versionCode 45。

### 9.2.4 按键模糊改用 COUI 原生 materialBackdrop（0.9.34 已完成）
- 0.9.33 手写模糊无效的原因：`Button` 内部 `.squircleSurface(color = containerColor)` 用实心 `secondaryButton` 颜色盖住了外层模糊。
- 改用 COUI 提供的原生机制：`LocalMaterialBackdrop` 非空时，`Button` 通过 `ButtonMaterialAuto -> ContentButtonMaterialType.Secondary` 取固定 `backdropSpec`，把 `surfaceColor` 设为透明并把填充替换成 `provider.materialBackdrop(spec, shape)`。
- `MainActivity.kt` 新增 `rememberFrostButtonBackdrop()`：仅自定义背景（`LocalFrostCard != null`）、可见且支持 runtime shader 时返回 provider；模糊半径固定 `BUTTON_FROST_BLUR_PX = 25f`（不跟卡片模糊度滑条），描边层沿用 COUI spec。
- `BotPanel.kt` 在四个并排 `Button` 外包 `CompositionLocalProvider(LocalMaterialBackdrop provides rememberFrostButtonBackdrop())`；非自定义背景 provider 为 null，按钮保持原实心样式。
- Gradle `assembleRelease` 通过，APK 0.9.34 / versionCode 46。

### 9.2.5 下放支持 Android 11（0.9.35 已完成）
- `android-compose/app/build.gradle.kts`：`minSdk` 从 33 降到 30（Android 11）；targetSdk 仍 37。
- RuntimeShader 模糊需要 API 33：`MainActivity.kt` 里 `frost` 只在 `isRuntimeShaderSupported()` 时才启用，Android 11/12 自定义背景仍显示但卡片、按钮、磨砂底栏、顶栏凝光全部走实心/降级回退（COUI 与 kyant backdrop 内部本身也按 `isRuntimeShaderSupported()`/`isRenderEffectSupported()` 关门）。
- 通知权限：`ModulePage` 里前台服务开关在 `SDK_INT < TIRAMISU` 时直接 `KeepAliveService.start(ctx)`，不再去请求 Android 13 才有的 `POST_NOTIFICATIONS`（旧逻辑在 Android 11 会一直查不到权限而启动不了服务）。
- Android 11 自身可用的 API 已核对：`Environment.isExternalStorageManager()` / `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` 都是 API 30 引入；`MANAGE_EXTERNAL_STORAGE` 生效；`specialUse` 前台服务属性/权限在低版本被忽略，2 参 `startForeground` 可用；通知渠道 API 26+、`PendingIntent.FLAG_IMMUTABLE` API 23+、`ImageDecoder` API 28+ 均满足。
- Gradle `assembleRelease` 通过，APK 0.9.35 / versionCode 47。

### 9.2.6 下放支持 Android 10（0.9.36 已完成）
- `build.gradle.kts`：`minSdk` 从 30 降到 29（Android 10）；versionCode 48 / 0.9.36。
- Android 10 没有 `MANAGE_EXTERNAL_STORAGE` / `isExternalStorageManager()` / `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`（均为 API 30 引入）：
  - `AndroidManifest.xml` 增加 `READ_EXTERNAL_STORAGE`、`WRITE_EXTERNAL_STORAGE`（`maxSdkVersion="29"`）与 `android:requestLegacyExternalStorage="true"`；
  - `MainActivity.onCreate` 按 `SDK_INT >= R` 分支：Android 11+ 仍跳「所有文件访问」设置页，Android 10 调 `requestPermissions` 申请旧版读写权限（`STORAGE_PERMISSION_REQUEST = 1002`）；
  - `LogPaths.hasPublicAccess(ctx)` 统一判断权限：API 30+ 用 `Environment.isExternalStorageManager()`，API 29 检查 `WRITE_EXTERNAL_STORAGE` 已授权；`LogPaths.root()` 改用它。
- 授权回来由 `BotApp.onActivityResumed → syncLogDir()` 重新同步内核日志目录；Android 10 上同样生效。
- Android 10 无 `RenderEffect`（API 31）/RuntimeShader（API 33），模糊统一走已有的实心回退；通知权限已有 `<33` 分支直接启动前台服务；2 参 `startForeground` 正好 API 29 可用；`specialUse` 前台服务属性/权限被低版本忽略；`coui-blur` 继续通过 `tools:overrideLibrary` 放行并关闭磨砂。
- Gradle `assembleRelease` 通过，APK 0.9.36 / versionCode 48（待 Android 10 真机验证存储授权与进服流程）。

### 9.2.7 背包信息页（只读）（0.9.37 已完成）
- 需求：信息页增加「背包信息」子页，使用我的世界原版背包 UI，显示物品贴图与数量，可切换在线账号；先只读展示，物品移动留到 Phase 2。
- 协议层：`bedrock.rs` 按版本拆成 `inv_impl_v662!`（v924/944，v662 物品堆）、`inv_impl_v975!`（v975：Content 老布局 + Slot/MobEquipment V2）、`inv_impl_v2!`（v1001 与 v2168+），统一产出 `state::InvEvent::{Content, Slot, Equip}`；`bedrock_core.rs` 收包调用 `inventory_event` → `state::apply_inv_event`。
- 物品注册表：现代 Bedrock 物品数字 ID 由服务端 `ItemComponentPacket` 下发；因 refs 的 AFK 补丁把该包降级成 `Unknown(id=162)` 以避免 nbtx 崩溃，`bedrock_core.rs` 新增 `parse_item_registry()` 按线格式手解 Unknown buffer（varuint 条目数 → 字符串名 → i16 LE runtime_id → bool → varint 版本 → 手写跳过网络 NBT），写入 `BotInfo.item_names`；`rust/src/item_names.rs` 是 minecraft-data 1.26.70 生成的静态兜底表。
- 状态/快照：`state.rs` 新增 `InvItem`、`containers`（0 玩家背包 36 格、119 副手、120 盔甲）、`selected_hotbar`，离开 Online 清空；`runtime.rs` 的 `BotView` 新增 `inventory`（只含非空格，已解析物品名）与 `selected_hotbar`；`add_bot` 重推配置时保留。
- UI：`InventoryPage.kt` 实现 `InventoryInfoPage()`：顶部下拉切换在线账号；原版 `dialog_background_hollow_8` 九宫格面板（`mc_inv_panel`）；上方 4 格盔甲 + 副手（空位使用原版 `empty_armor_slot_*` 底图）、中间主背包 3×9（槽 9..35）、底部快捷栏 9 格（槽 0..8，当前选中格用 `mc_selected_slot` 高亮）；每格灰底/明暗 3D 边，物品贴图最近邻缩放，堆叠 >1 显示右下角白色数量；点击格子用 `mc_highlight_slot` 高亮并在下方显示中文名/英文名、`ID : 数据值`、数量。
- 资产：`assets/inv/items.json` + `assets/inv/icons/*.png` 由 Mojang `bedrock-samples v1.26.70.3`（`textures/items`、`textures/blocks` 经 `blocks.json`/`terrain_texture.json` 解析、TGA 转 PNG、`texts/zh_CN.lang` 中文名）与 `minecraft-data 1.26.70` 生成，约 1900 个物品、0.72MB；`res/drawable-nodpi/` 放用户 zip 里的面板与选中框（重命名 `mc_*`）。
- 验证：`cargo +1.101.0 build --release --target aarch64-linux-android` 通过并拷入 `jniLibs/arm64-v8a/libbe_afk.so`；Gradle `assembleRelease` 通过，APK 0.9.37 / versionCode 49；主信息页「支持协议」补全 924/944/975/1001/2168/2169/2193/2225/2259。

### 9.2.8 背包交互：移动 / 长按拆分 / 耐久度（0.9.38 已完成）
- 需求：像游戏一样点按拿放、长按拆一半并滑动移动；显示耐久度并完善背包页。
- 协议：`Cmd` 新增 `InvTake{container,slot,amount}` / `InvPlace{container,slot}` / `InvReturn`；`bedrock.rs` 生成 `make_item_stack_request()`（单动作 `ItemStackRequestPacket`：Take/Place/Swap；容器枚举 12/6/34/59；旧版 v712 与新版 v2168/2225/2259 动作枚举分别适配）和 `inv_response_ops()`（v662、v2168 双层 Option、v2193+ 单层 Option 三套响应布局）；`bedrock_core.rs` 本地 `inv_queue` 串行发送请求，收到响应才发下一条。
- 状态：`InvItem` 新增 durability/net_id/data_hash 等字段；`state.rs` 实现 `inv_plan_take/place/return` 乐观更新 + `InvPending` 快照，`apply_inv_response` 按响应更新数量与 stack net id，失败回滚，`inv_timeout` 2.5 秒兜底；`MobEquipment` 无 net id 时保留已有 net id。`runtime.rs` 新增 `inventory_json(name)` 轻量快照与 `BotView.cursor`，JNI 新增 `inventory(name)`（`InventoryPage` 150ms 轮询）。
- 耐久：`item_stats.rs`（minecraft-data 1.26.70 生成 2109 条最大堆叠/最大耐久）与 `item_data.rs`（手解 `ItemExtraData` 小端 NBT 的 `Damage`，无 NBT 回退 aux）只在物品包到达时解析；格内画红→黄→绿耐久条，详情显示剩余/上限/损耗。
- UI：`InventoryPage.kt` 重写为根节点统一手势：点按拿放（同物品合并、不同物品交换、点原格合并放回）、长按拆分一半并滑动移动（跟手悬浮物品、目标格高亮，松手源格保持手持可继续点按移动）、拖动前移动手指交还页面滚动；新增手持物品条「放回」、离线状态与位置/数量/耐久详情。
- 验证：Rust `cargo +1.101.0 check` 与 release 构建通过；Gradle `assembleRelease` 通过，APK 0.9.38 / versionCode 50。

### 9.2.9 背包修复：断线 / 点选互换 / 耐久误标 / 图标重载（0.9.39 已完成）
- 现象与根因（断线）：真机点物品后账号从 online 变 connecting，背包页变状态卡。定位：点击直接发 `ItemStackRequest`；refs 的 v2168/v2225/v2259 `ItemStackRequestActionType` 序列化多写 `legacy_type_id` 字节，而 Cloudburst Protocol v2259 确认动作类型只有单个 varint（0/1/2 单字节），服务端解析错位后断线/踢出，自动重连时状态为 Connecting。
- 修复：`bedrock.rs` 新增 `put_var_u32/put_var_i32/put_slot_ref/encode_item_stack_request` 手写整个 `ItemStackRequestPacket` 负载（旧版 raw_id zigzag varint、新版 LE i32），通过 `P::Unknown(UnknownPacket{id:147})` 发送；不改 refs、不需要重新生成 patch。`pkt_desc` 为 id=147 增加可读日志。
- 点选交互：取消点按即 `InvTake`。点按第一下只本地选中（黄框 + 已选中提示 + 详情）；再点其他格：目标有物品发 `Cmd::InvTransfer` → 单动作 `Swap` 整格互换；目标为空 → 单动作 `Place` 整组移动；再点已选格取消。`inv_plan_transfer` 做乐观更新并记录 pending，响应更新 net id，失败/超时回滚。长按拆分与拖动仍走光标 `InvTake`/`InvPlace`。
- 耐久误标：根因是不同服务端物品运行 ID 与静态表不一致，用 ID 查 `item_stats` 会把非耐久物品误判成工具有耐久；改为 `item_stats::stats_by_name` + `item_data::resolve_stats(name,id)` 按 `ItemComponentPacket` 解析出的名字查（未知自定义物品 `(64,0)`），`runtime::slot_view` 统一按名字计算耐久/堆叠并清零 `damage`（非耐久物品不画条）；`state.rs` 合并上限也用名字查。
- 图标重载：`InvIcons.clear()` 清空图标缓存与 miss；`InventoryInfoPage` 在 `LaunchedEffect(current)` 切换账号时清空并重置快照后重新加载，离开页面 `DisposableEffect` 再清空。
- 验证：Rust `cargo check` / release 构建通过；Gradle `assembleRelease` 通过，APK 0.9.39 / versionCode 51（真机断线修复与手势效果待用户复测）。

### 9.2.10 真机 944 断线根因更正 + 新版动作字节 + 多版本服自动升级协议（0.9.40）
- 更正 0.9.39 结论：PrismarineJS 1.26.40/1.26.70 `protocol.json`、CrossBind、Nukkit-MOT 一致表明 v2168+ 动作是 `variant varint + legacy_type_id(u8)`，0.9.39 反而漏了 legacy 字节；旧版≤1001 才是单字节动作 + zigzag varint raw_id（19 字节 Take）。
- 真机日志：用户服务器 mcywx.top 是多版本基岩服（944 与 2168+ 两个账号同世界在线）。944 会话发送标准 19 字节 `ItemStackRequest` 后服务端回 `PacketViolationWarning(ItemStackRequest, "BinaryStream read() incomplete\nreadNoHeader failed! packetId: 147")` + `DisconnectPacket{BadPacket}`。模拟 v2168+ 解析器读 19 字节确实在 destination slot info 处 EOF，说明多版本转发层把旧负载透传给 ≥2168 后端。
- 修复：`encode_item_stack_request(..., new_fmt)` 新版写 variant+legacy 两字节与 LE i32 raw_id（25 字节 Take），旧版保持旧布局；`enc_tests` 3 项单元断言通过。请求 ID 改成负奇数（-1,-3,...）。`bedrock_core.rs` 去掉内层 `spawn`，改为 `run_once` 单次连接，`bedrock.rs::spawn` 统一负责外层重连与协议分发；收到 `PacketViolationWarningPacket(ItemStackRequest)` 或 BadPacket 伴随 3 秒内发过背包请求时标记不兼容，旧协议（<2168）自动切换新协议重连（优先同服其它运行中账号协议，再 2259→2225→2193→2169→2168 探测），成功后写 `BotInfo.proto_override`，失败候选快速跳过、全部失败回退原协议；首次切换断开的那次背包操作作废，日志提示重新点击。
- 验证：host `cargo test --lib enc_tests` 通过；Android release `.so` 与 Gradle `assembleRelease` 通过，APK 0.9.40 / versionCode 52。

### 9.2.11 新版协议 `FailedToValidateSrcSlot`：拆分容器 28/29 + 回包 net id + 日志降噪（0.9.41）
- **现象**：0.9.40 真机日志（CoinMage3141，协议 2168/2169/2193）不再断线，每次点背包发 25 字节 `ItemStackRequest`（Take 4，`src: container 12, slot 13, raw_id 1297`），服务端都正常回 `ItemStackResponsePacket`（request id 正确回声），但 `result: FailedToValidateSrcSlot(49)`、`containers: None`，随后回滚；请求 ID 已是负奇数 -15/-17/-19/-21。
- **定位**：Cloudburst Protocol v2168/v2193、Nukkit-MOT、Dragonfly 对照确认 25 字节布局（含 `variant+legacy` 动作类型、LE i32 raw_id）无误；问题在容器语义。现代客户端处于 HUD（未打开容器）时用拆分容器 `HotbarContainer(28)`（槽 0~8）和 `InventoryContainer(29)`（槽 9~35），`CombinedHotbarAndInventoryContainer(12)` 只在打开箱/工作台等界面时使用。BDS 校验源槽时拒绝 HUD 下的 12 号容器 → `FailedToValidateSrcSlot`。另外回包里的 28/29 在 0.9.40 被 `num()` 映射成 -1 丢弃，成功响应的新 net id 无法写回，会导致后续 raw_id 过期。
- **修复**：`bedrock.rs::wire_container_id()` 让 v2168+ 请求把内部容器 12 按槽位改写为 28/29（旧协议保持 12）；`put_slot_ref` 使用它，日志打印实际容器号；三套回包解析宏把 28/29 归并为 12，`state::apply_inv_response` 将 12/28/29 统一映射到本地容器 0，并把 `InvResponse.result`（Success/FailedToValidateSrcSlot…）与写回的槽位 count/net_id 打进日志。`pkt_desc()` 过滤 MoveActorDelta/ClientBoundMapItemData/SetActorData/NetworkChunkPublisherUpdate 等高频包（0.9.40 日志 9 秒 1.7MB），心跳日志降到每 10 秒；详细日志补充容器 0/119/120 整箱同步与单格/手持更新的 `#net_id`。
- **验证**：host `cargo test --lib` 9 项通过（`enc_tests` 更新断言新版 Take 源容器 29、Swap 热栏槽 28）；Android release `.so` 与 Gradle `assembleRelease` 通过，APK 0.9.41 / versionCode 53（真机待复测）。

### 9.2.12 真机仍 `FailedToValidateSrcSlot`：缺 `InteractPacket(OpenInventory)`；恢复完整详细日志（0.9.42）
- **现象**：0.9.41 日志中旧协议 944（`Zhong147258369`，19 字节请求，raw_id 416/426）与新协议 2168+（`CoinMage3141`，25 字节请求，container 29/slot 13，raw_id 467）**都**被拒 `FailedToValidateSrcSlot`；raw_id 与槽位差值吻合（416/426 对应槽 15/25，差 10），net id 解析无误。
- **根因**：打开玩家背包界面不是纯客户端行为。真实客户端先发 `InteractPacket(Action=OpenInventory(6), TargetRuntimeId=自己 RuntimeID)`，服务端回 `ContainerOpenPacket(container_id=0)` 并切换 ScreenHandler 到玩家背包，之后 `ItemStackRequest` 才能在对应界面校验源槽/光标。之前从未发 OpenInventory，服务端没有可校验的背包容器，任何协议/容器号都失败。依据：Mojang 官方指南（OpenContainerPacket/InteractPacket 节）与 `patyhank/bedrock-library` 的 `provider.OpenInventory()`。
- **修复**：`bedrock_core.rs` 增加 `make_open_inventory()`；用户触发背包命令且界面未开时先发 OpenInventory，等 `ContainerOpenPacket(container_id=0)` 再发请求；1.2s 重发一次、2.5s 兜底直接发；`ContainerClosePacket(0)` 重置。`wire_container_id()` 改为所有版本都把 12 拆成 28（槽 0~8）/29（槽 9~35），与 Geyser/Dragonfly/Nukkit-MOT 一致；`enc_tests` 旧协议断言同步更新。
- **详细日志**：按用户要求撤销 0.9.41 的高频包过滤和 320 字符截断，恢复心跳每 20 tick 记录；`pkt_desc()` 仅在详细日志开启时格式化，关闭时零开销。
- **验证**：host `cargo test --lib` 9 项通过；Android release `.so` md5 `2383647842ac59cf9170043aa6680fc8`，Gradle `assembleRelease` 通过，APK 0.9.42 / versionCode 54（真机待复测）。

### 9.2.13 界面整理、多语言、许可与信息卡片增强（0.9.43 / versionCode 55）
- **信息页**：移除「应用信息」分类小字；主卡片依次为 版本 / 日志目录 / 信息聊天目录（锁定文本 `/sdcard/BotsFile/ChatMessages/账号名字`，不替换实际账号）/ 支持协议 `1.26.00~1.26.70` / 日志大小（列出 `BotsFile` 下文件与大小）/ 记录大小（列出 `ChatMessages` 下账号目录与大小）/ 前台挂机服务（运行中/已停止）；新增第二张卡片列出全部已保存账号（含离线）及挂机状态；全部卡片走 `Group` 的磨砂模糊。文件大小 3 秒 IO 刷新，不占主线程。
- **前台服务自动启动**：`App()` 2 秒刷新循环里检测 `BotStore.bots.any { it.running } && !BotState.running` 时自动 `KeepAliveService.start(ctx)`。
- **首页**：移除账号卡片分类小字；在登录/账号卡片与挂机卡片之间新增按钮卡片，两个 COUI `Button`：全部上线（按各账号 `joinDelay` 顺序启动）/ 全部下线（强制停止 `BotStore.stopBot`）；按钮使用 `ButtonDefaults.buttonColorsTransparent()` + `ButtonMaterial.Auto` + `materialBackdrop = true` + `pressScaleEnabled = true`，并接入 `rememberFrostButtonBackdrop()` 实现自定义背景下毛玻璃模糊。
- **设置页**：删除「示例设置」「下拉与状态」示例卡片及示例弹窗；关于页的「外观」卡片整体移到设置页「挂机服务」下面（底栏样式/背景/更换背景图/卡片模糊度/卡片黑白值）；新增语言设置，点击弹出 COUI `OverlayListPopup`（`ListPopupColumn` + `DropdownImpl`），四个选项固定展示名 `简体中文大陆` / `繁體中文台灣` / `繁體中文香港` / `English (US)`，代号 `zh-CN` / `zh-TW` / `zh-HK` / `en-US`，首次进入按系统 Locale 取默认语言；`LangPrefs` 存 `ui` prefs，`Strings` 覆盖 5 页、聊天/坐标/背包、弹窗、状态与前台服务通知，切换语言后日志/聊天等界面文案立即重组更新。
- **关于页**：删除第一张信息卡片与「更新」卡片；移除外观卡片；剩余一张卡片无分类小字/无摘要：关于作者点击跳转 `https://github.com/zhongqi6568-byte`；新增开源许可（Apache-2.0，点击弹长消息 `OverlayDialog`，仅一个「确认」按钮）；新增 `Third-Party Open Source Licenses`（英文，点击同样弹长消息 `OverlayDialog`，仅一个「确认」按钮）。
- **许可与源码包**：新增根目录 `LICENSE`（Apache-2.0 全文）与 `THIRD_PARTY_LICENSES.md`（英文第三方许可清单：AndroidX/Compose、Kotlin/kotlinx、COUI、Kyant0 Backdrop/Shapes、MinecraftAuth LGPL-3.0、lenni0451 commons MIT、Gson、bedrock-rs、Rust 依赖、LeviLauncher 参考）；APK 内 `assets/licenses/LICENSE-Apache-2.0.txt` 与 `assets/licenses/THIRD_PARTY_LICENSES.txt` 供关于页弹窗读取。两份源码压缩包均包含这些文件。
- **验证**：Gradle `assembleRelease` 通过；APK 0.9.43 / versionCode 55（真机待验证）。

### 9.2.14 图标、更新检查、许可本地化与 README（0.9.44 / versionCode 56）
- **应用图标**：按上传 zip 内的 Steve 头像，用 PIL LANCZOS 生成 mdpi 48 / hdpi 72 / xhdpi 96 / xxhdpi 144 / xxxhdpi 192 五套 `mipmap-*/ic_launcher.png`。
- **语言**：中文语言展示名改为 `简体中文中国大陆` / `繁體中文中國台灣` / `繁體中文中國香港`，语言代号仍为 `zh-CN` / `zh-TW` / `zh-HK`；`en-US` 保持 `English (US)`。
- **关于页**：
  - 关于作者行右侧显示作者名 `zhongqi`，点击仍跳转 `https://github.com/zhongqi6568-byte`；
  - 第三方开源许可标题与正文随语言切换：`Strings.thirdPartyLicense` 四语言 + `assets/licenses/THIRD_PARTY_LICENSES_{zh-CN,zh-TW,zh-HK,en-US}.txt`，`AboutPage` 按 `LangPrefs.lang.value.code` 加载；
  - 恢复「检查更新」卡片，显示状态（当前版本 / 发现新版本 / 已是最新 / 检查中）。
- **在线更新**：新增 `UpdateManager.kt`，调用 `https://api.github.com/repos/zhongqi6568-byte/MCBE-AFK/releases/latest`，比较语义版本，只在新版本高于当前版本时返回；优先匹配资源 `MCBE-AFK-<version>.apk`，无匹配时回退同名下载链接。每次进入应用自动检查一次，发现新版本弹 COUI `OverlayDialog`：左侧「浏览器」用默认浏览器打开 Release 页面，右侧「更新」在应用内下载到 `filesDir/updates/` 并调起系统安装器；新增 `REQUEST_INSTALL_PACKAGES` 权限与 `androidx.core.content.FileProvider`（`${applicationId}.fileprovider`，`res/xml/file_paths.xml` 共享 `updates/`），未授权时跳转「安装未知应用」设置页并提示返回后再次点击更新（已下载文件自动复用）。依赖新增 `androidx.core:core:1.17.0`。
- **首页按钮**：浅色模式下「全部上线 / 全部下线」从透明材质切换为 `ButtonDefaults.buttonColors()`（可见配色），深色模式继续 `buttonColorsTransparent()`；保持 `ButtonMaterial.Auto`、背景模糊与按压缩放。
- **README / 文档**：`README.md` 重写为 GitHub README 模板，顶部含 简体中文 / 繁體中文 / English 三个跳转按键与徽章，三语内容完整；两份源码包（full/norefs）内全部文档与 README 完全一致并均为最新版。
- **验证**：Gradle `assembleRelease` 通过；产物命名 `MCBE-AFK-0.9.44.apk`。

### 9.2.15 图标重新打包与版本迭代（0.9.45 / versionCode 57）
- 按用户反馈「图标并未更改」，本版仅迭代版本号（56 → 57，0.9.44 → 0.9.45）并重新用上传 zip 内的 Steve 头像生成图标后重新构建 APK；核对 APK 内 launcher 图标均为 zip 头像像素（中心像素 RGB 148,95,70）。
- 后续按反馈「图标还是没有」排查发现旧版桌面可能缓存了同名 `@mipmap/ic_launcher`（0.9.29 曾为自适应矢量图标，0.9.34+ 改为 PNG 时资源名未变），遂将图标资源改名为 `@mipmap/ic_launcher_afk`：新增 `mipmap-*/ic_launcher_afk.png`（传统兜底）与 `ic_launcher_afk_foreground.png`（108dp 自适应前景，zip 头像按 80dp 居中）、`mipmap-anydpi-v26/ic_launcher_afk.xml`、`values/ic_launcher_colors.xml`（背景 `#FEFEFE`），Manifest 的 `icon`/`roundIcon` 同步指向新资源，并删除旧 `ic_launcher.png`。版本号保持 0.9.45 / versionCode 57 不迭代，其余功能未改。
- 精简版源码（`be-afk-source-norefs-0.9.45.tar.gz`）已移除 `android-compose/beafk.keystore` 及 `app/build.gradle.kts` 中的 `signingConfigs` 与 `signingConfig`，`assembleRelease` 产出未签名 APK，供发布者自行配置签名；完整版源码仍保留原调试签名。
- 提醒：若安装后桌面仍显示旧图标，可先卸载旧版或重启桌面/清除桌面缓存后再安装。

### 9.2.16 更换为新图标.zip 图标并迭代版本（0.9.46 / versionCode 58）
- 用户重新上传 `新图标.zip`：解压后唯一文件名为 `新图标.png`（扩展名小写 png，而非大写 `新图标.PNG`，已核对并反思记录）；图片 144×144 RGBA，绿色/棕色像素底 + 白色 `>`/`=` 终端提示符。
- 图标资源改名为 `@mipmap/ic_launcher_mcbe`（避免桌面缓存旧资源）：`mipmap-*/ic_launcher_mcbe.png` 为整图按 48/72/96/144/192 最近邻缩放；`mipmap-*/ic_launcher_mcbe_foreground.png` 为 108dp 透明画布中央放置 90dp 图标，保证自适应裁切后白色符号完整可见；`mipmap-anydpi-v26/ic_launcher_mcbe.xml` 使用背景色 `#86D562`（取自图标绿色底）+ 前景；`values/ic_launcher_colors.xml` 同步改名；Manifest `icon`/`roundIcon` 指向新资源；删除上一版 `ic_launcher_afk*` 资源。
- 版本迭代：`0.9.45 / 57` → `0.9.46 / 58`；README 与三份文档版本号同步更新，功能未改动；精简版 norefs 源码继续去除签名与 keystore。

### 9.2.17 经验值卡片与登录凭证静默刷新（0.9.47 / versionCode 59）
- **经验值卡片**：Rust 内核监听 `UpdateAttributesPacket` 中 bot 自身的 `minecraft:player.level` / `minecraft:player.experience`，经 `PlayerExp` 状态写入 `inventory_json`（`exp_level` / `exp_progress`）；背包信息页在切换玩家卡片与背包 UI 之间新增「经验总数值」卡片，显示等级、百分比、按原版经验曲线换算的总数值，150ms 实时轮询；切到其他信息卡片、其他页面或退后台时取消轮询并清空加载，回来重载。
- **登录凭证静默刷新**：`OnlineCredsExtractor` 反序列化会话后对证书链与 multiplayer token 调用 `upToDate`，过期自动用 refreshToken 换链并回写 `AccountStore`；进入账号页自动刷新一次，账号页新增「刷新登录凭证」入口，启动挂机/全部上线前也会自动静默刷新，无需再在微软页面重选账号。
- 多语言新增四套文案；版本 `0.9.46 / 58` → `0.9.47 / 59`，APK 与两份源码包同步更新。

### 9.2.18 更换 u.png 图标（0.9.48 / versionCode 60）
- 解压 `u.zip` 得到 `u.png`（600×600），生成 `@mipmap/ic_launcher_u` 五套传统图标与自适应前景（108dp 画布中央 90dp，背景 `#86D562`），Manifest 更新并删除旧 `ic_launcher_mcbe*`；版本 `0.9.47 / 59` → `0.9.48 / 60`，仅图标与版本/文档更新。

### 9.2.19 NetherNet 传输与自动协议识别（0.9.49 / versionCode 61）
- 现象：进入 1.26.60 服务器报 `RakNet Error: Client Error: Connection Failed`（10 秒超时），凭证正常；实测 `https://mc.u4265364.nyat.app:11749/v1/join` 返回 `MC-1.26.60 / protocol 2225`，为 NetherNet 服务端（26.60 起 RakNet 被弃用）。
- 修复：内核接入 `nethernet-tokio`（HTTPS 信令优先，兼容 HTTP），启动时探测 MOTD 并自动切换服务端协议；RakNet 保留给老协议/老服务端；修正 `ClientData.ServerAddress` 为 NetherNet URL 格式；补充第三方许可与文档。版本 `0.9.48 / 60` → `0.9.49 / 61`。

### 9.2.20 修复 1.26.50~1.26.70 登录被拒（0.9.50 / versionCode 62）
- 现象：1.26.50~1.26.70 连接服务器报 `Connection Request invalid.\nreadNoHeader failed! packetId: 1`；
- 根因与修复见 6.17：ClientData 的 `DeviceOS` 由库默认 7 改为 1（Android），仅改 `bedrock_core.rs` 在线/离线两处；
- 版本 `0.9.49 / 61` → `0.9.50 / 62`；APK 与完整源码包（含 refs）同步更新；本地 BDS 1.26.60.6 实测原包复现、改 DeviceOS=1 后通过校验。

### 9.2.21 修复 1.26.50~1.26.70 在线认证 NotAuthenticated（0.9.51 / versionCode 63）
- 现象：DeviceOS 修复后服务器返回 `Disconnect NotAuthenticated`；
- 根因与修复见 6.18：在线登录补全证书链（MinecraftAuth `mojangJwt`/`identityJwt` + 自签 CA），Certificate chain 与 Token 同时发送；
- 版本 `0.9.50 / 62` → `0.9.51 / 63`；APK 与完整源码包同步更新。

### 9.2.22 修复 NetherNet 首次建连失败后回退错误协议的死循环（0.9.52 / versionCode 64）
- 现象：1.26.60 服务端首次 NetherNet 建连失败后回退到配置协议 2259，之后一直 LoginFailedServerOld / Server sent no network settings；
- 根因与修复见 6.19：保留探测到的服务端协议并在重连时切回，NetherNet 建连内部最多重试 3 次；
- 版本 `0.9.51 / 63` → `0.9.52 / 64`；APK 与完整源码包同步更新。

### 9.2.23 修复 NetherNet 首次探测失败后整局误走 RakNet（0.9.53 / versionCode 65）
- 现象：启动时无 NetherNet 探测日志，一直用 RakNet 连接报 Connection Failed；
- 根因与修复见 6.20：探测移入重连循环，未确认 NetherNet 前每次重连都重新探测，超时 4s→6s；
- 版本 `0.9.52 / 64` → `0.9.53 / 65`；APK 与完整源码包同步更新。

### 9.2.24 内网穿透链路放宽 NetherNet/探测超时（0.9.54 / versionCode 66）
- 背景与修复见 6.21：目标服务器为内网穿透，放宽 NetherNet negotiation/start/channel 超时与信令、探测超时；
- 版本 `0.9.53 / 65` → `0.9.54 / 66`；APK 与完整源码包同步更新。

### 9.2.25 NetherNet 信令携带真实 MultiplayerToken + 仅 Token 登录信封（0.9.55 / versionCode 67）
- 参考 acacia：BDS 1.26.5x+ 要求信令 `a=identity` 携带真实 MultiplayerToken（自签身份会被判 NotAuthenticated）；vanilla 1.26.52 登录只发 `{"AuthenticationType":0,"Token":...}`；
- 修复见 6.22：vendor nethernet 增加 `ServerIdentity::from_token`，在线用客户端私钥+真实 token+iss 作为信令身份，Login 改仅 Token 信封，ClientData 对齐 Android 默认值；
- 版本 `0.9.54 / 66` → `0.9.55 / 67`；APK 与完整源码包同步更新。

### 9.2.26 NetherNet 握手保持明文 + ServerIdConflict 提示与 30s 重连（0.9.56 / versionCode 68）
- NetherNet 收到 ServerToClientHandshake 时不再启用 Bedrock 层加密（DTLS 已加密），只回 ClientToServerHandshake；
- Disconnect 错误带 reason；ServerIdConflict 时提示账号已在别处在线并等待 30s 再重连；
- 见 6.23；版本 `0.9.55 / 67` → `0.9.56 / 68`；APK 与完整源码包同步更新。

### 9.2.27 NetherNet 探测接受 200 空 body + 协议不匹配自动尝试（0.9.57 / versionCode 69）
- `probe_nether` 对 `/v1/join` 任意 2xx（含空 body）判定为 NetherNet；JSON 字段可选；
- `NetworkSettings` 前收到 `LoginFailedServerOld/ClientOld` 时自动按方向轮试其它协议并记住成功的协议；
- 见 6.24；版本 `0.9.56 / 68` → `0.9.57 / 69`；APK 与完整源码包同步更新。
- 产物：`be_afk_0.9.57_fixed.apk`（74,596,168 字节，SHA-256 `9e9c3d8d2d786aa6c6a24b29586ad017a772f88f4407d270f5358af713f42759`，内置 `libbe_afk.so` SHA-256 `378befb495c86ecaaa26908a9c8b6b306984fc32bfa5aab0f2a749b08bbe1911`）；`be_afk_0.9.57_fixed_source.zip`（12,043,535 字节，SHA-256 `6a3c502b9cf2af768d9b900f4d41359d9b28779cde03a1c58e14f34001d21f98`）；部署 `dep_6b30656065eef3160a8f9ffd`（站点 37s6fa60xahk3xdccws），线上页面与两个资源 SHA 已回读校验一致。
- 注：新服务器 `103.39.66.144:19132` 从构建沙箱直连超时/经代理 502，无法本地端到端验证，需真机回归。

### 9.2.28 探测失败明细 + 版本号日志 + NetherNet 兜底（0.9.58 / versionCode 70）
- 日志首行打印 `BE挂机Bot v0.9.58 ...` 用于确认安装版本；探测失败日志带 `HTTPS/HTTP 超时/无法连接/状态码` 明细；
- 端口有 HTTP 响应但非 2xx 时，RakNet 失败后自动兜底尝试 NetherNet HTTP → HTTPS；见 6.25；
- 版本 `0.9.57 / 69` → `0.9.58 / 70`；APK 与完整源码包同步更新。
- 产物：`be_afk_0.9.58_fixed.apk`（74,596,168 字节，SHA-256 `e3d7bd53b5faae356e1c5bad34548e3e2303f5bf3bde6f37a5b7e691e3ac3d9c`，内置 `libbe_afk.so` SHA-256 `5dad6bec0bf3ea50189bd8c71837d3eef0d244667590bc1241ba239e82387e06`）；`be_afk_0.9.58_fixed_source.zip`（12,045,890 字节，SHA-256 `8b453d38da0615b06483c44986abd64e98b2a8c7bff21f1232e2fdac7cb12ff8`）；部署 `dep_6b306b6da142ef8a18b2c36f`，线上页面与两个资源 SHA 已回读一致。
- 本地 BDS 1.26.60.6 另有重要结论：`transport=raknet` 时服务器启动报 `TRANSPORT TYPE ERROR ... In this release, NetherNet is the only supported transport type`，即 1.26.60 BDS 只能用 NetherNet；App 的 RakNet 客户端对本地 `transport=raknet` 的 UDP 握手 11ms 通过（仅验证客户端实现无误）。

### 9.2.29 双版本源码包（full / norefs）与文档同步（0.9.58）
- 产出 `be-afk-source-full-0.9.58.tar.gz`（be-afk + refs，保留签名）与 `be-afk-source-norefs-0.9.58.tar.gz`（仅 be-afk，删除 `beafk.keystore` 与 gradle `signingConfigs`/`signingConfig`，未签名 release）；
- refs 改动复核：补丁 39 文件与当前 refs 反向校验一致，A 类 36 处 / B 类 27 文件（SkipNbt）/ v662 serialized_skin；无 refs 时的准备步骤见 `refs内核改动说明.md` 零章与 HANDOFF 3.1.1；
- 全部 md（HANDOFF、接手参考、README、refs内核改动说明、全记录）同步更新至 0.9.58；见 6.26。

### 9.2.30 首次启动 FullPageStatement 使用须知（0.9.59 / versionCode 71）
- 用户账号因刚注册就用于挂机被微软风控锁定；按需求新增首次启动 COUI `FullPageStatement` 全屏须知（权限说明 / 不要使用刚注册账号 / 免责声明），不同意退出、同意后才跳转权限页；原「启动即申请权限」改为仅在已同意用户启动时检查。详见 6.27。
- 版本 `0.9.58 / 70` → `0.9.59 / 71`；APK `be_afk_0.9.59_fixed.apk`（74,596,168 字节，SHA-256 `004e4fa15d30618530f8e3fdad450971ffd4e7f5b04f3604e9c98aad8e6b179f`）。
- 源码包同步为 `be-afk-source-full-0.9.59.tar.gz` 与 `be-afk-source-norefs-0.9.59.tar.gz`；全部 md 更新至 0.9.59。

### 9.2.31 使用须知改原生 AlertDialog（0.9.60 / versionCode 72）
- 按用户反馈去掉全屏 `FullPageStatement`，改为系统原生 `AlertDialog`；「不同意并退出」、返回键、点外部关闭均视为不同意并退出应用；同意后才跳权限页。详见 6.28。
- 版本 `0.9.59 / 71` → `0.9.60 / 72`；APK `be_afk_0.9.60_fixed.apk`（74,596,168 字节，SHA-256 `095627846522682b7aa3bc8666ab9c975be5594252b13b9b012c245c7dbd0d87`）；源码包 full/norefs 同步为 0.9.60，全部 md 更新。

### 9.2.32 使用须知改为 COUI 原生 OverlayDialog（0.9.61 / versionCode 73）
- 按用户澄清改为 COUI 原生 `OverlayDialog` + `DialogButtonBar`（放在 `App()` Scaffold 内容层）；关闭/返回/点外部（`onDismissRequest`）视为不同意并退出应用；同意后才跳权限页。详见 6.29。
- 版本 `0.9.60 / 72` → `0.9.61 / 73`；APK `be_afk_0.9.61_fixed.apk`（74,596,168 字节，SHA-256 `c08ae29b5683011e57a2b8bc5a4bcfaed9962ac501a0af778cfb5f0cb422344e`）；源码包 full/norefs 同步为 0.9.61，全部 md 更新。

### 9.3 功能待补
- [x] 背包 Phase 2：物品移动/拆分（ItemStackRequest，0.9.38 已完成）；
- [ ] 背包后续：容器页（箱子等）、丢弃/导出、双击收集同类物品；
- [ ] `AuthManager.GAME_VERSION`（当前 "1.21.110"）与实际 1.26.x 对齐验证；
- [ ] NetherNet（26.60+）接入评估；
- [ ] 唤醒锁、电池优化豁免引导；
- [ ] R8 minify 与 keep/dontwarn 规则补全；
- [ ] 清理 Rust 旧登录死代码（auth.rs / accounts.rs）。

### 9.4 已知遗留（需对齐）
- **版本上报不一致**：`AuthManager.GAME_VERSION` 与 `OnlineCreds.GAME_VERSION` 硬编码 `"1.21.110"`，实际连服是 1.26.x；不造成 native panic，但后续需与所选协议版本对齐。
- 内核 `auth.rs` 手写链为死代码；`version()` 等函数有死代码警告，可在定稿时清理。

---

## 十、合规与风险

- 挂机 Bot 可能违反服务器规则与 Mojang 协议，有封号风险，建议小号使用。
- 本工程仅用于个人学习与研究；协议层身份、令牌只存本地私有目录，不向第三方上传。
- **开源/许可证**：本工程以 Apache-2.0 发布（根目录 `LICENSE`）；第三方组件清单见根目录 `THIRD_PARTY_LICENSES.md` 与 APK 内 `assets/licenses/`，包括 AndroidX/Compose、Kotlin/kotlinx、COUI、Kyant0 Backdrop/Shapes、MinecraftAuth（LGPL-3.0）、lenni0451 commons（MIT）、Gson、bedrock-rs（Apache-2.0）、Rust 依赖与 LeviLauncher（仅接入思路参考，Apache-2.0）。公开仓库前移除 `beafk.keystore` 与目标服/调试凭据等个人敏感信息。

---

## 附录 A：协议号对照表

| 协议号 | MC 版本 | 当前是否编译进 so |
|---|---|---|
| 924 | 1.26.0 | 是 |
| 944 | 1.26.10 | 是 |
| 975 | 1.26.20 | 是 |
| 1001 | 1.26.30 | 是 |
| 2168 | 1.26.40 | 是 |
| 2169 | 1.26.45 | 是 |
| 2193 | 1.26.50 | 是 |
| 2225 | 1.26.60 | 是 |
| 2259 | 1.26.70 | 是 |

### 9.2.39 多语言语言包接入（0.9.68 / versionCode 80）
- 应用语言扩展为 30 种；接入用户语言包与 bedrock-samples 29 语言文本生成 `assets/lang/items/*.json`、`assets/lang/messages.json`、`assets/lang/ui_extra.json`；补齐 `items.json` 中文（765 个英文回退清零）；`MessageTranslator` + `LogLocalizer` 实现聊天/死亡消息与 Rust/Kotlin 日志按当前语言本地化并可重译旧日志；许可更新并修补 zh-TW/zh-HK 许可文件；版本 0.9.67/79 → 0.9.68/80；APK `be_afk_0.9.68_fixed.apk`（76,544,956 字节，SHA-256 `cc34ae90291833b2ffa7629cb64e4bf2d672c2a57dfde202e20af85173178214`）；源码包与 md 同步。详见 6.36。

### 9.2.40 语言文件更新（0.9.69 / versionCode 81）
- 接入 1.26.70 更新版语言包（bedrock-samples commit `8f675ac`），重生成 29 份物品名、messages.json 并回填 items.json 中文；修正简/繁/日/英等若干译名与 Realm 消息；许可更新；版本 0.9.68/80 → 0.9.69/81；APK `be_afk_0.9.69_fixed.apk`（76,545,196 字节，SHA-256 `fa5b0281cb3b28b73be784cd8f03d88262e805512e899f7e2b878c36d42b0529`）；源码包与 md 同步。详见 6.37。

### 9.2.41 修复非中国语言崩溃（0.9.70 / versionCode 82）
- 修复 `MessageTranslator` 主线程懒编译 1964 条正则造成的非中文语言选语言偶崩/启动挂机必崩；正则改后台预编译，`LogLocalizer` 普通日志不再触发消息翻译，并补充线程安全/容错；版本 0.9.69/81 → 0.9.70/82；APK `be_afk_0.9.70_fixed.apk`（76,545,196 字节，SHA-256 `bfe30acda689076f99117ac7879c1e7d0674855024dc92efe4143bc88429b298`）；源码包与 md 同步。详见 6.38。

### 9.2.42 补齐 25 种语言完整界面与日志文案（0.9.71 / versionCode 83）
- 25 种非中文/英文语言新增完整 `Strings` 232 条界面文案（`assets/lang/ui/*.json`）与 78 条日志模板翻译（`assets/lang/logs/*.json`）；`ExtraUi` 支持占位符模板匹配与缓存；更新许可路径。版本 0.9.70/82 → 0.9.71/83；APK `be_afk_0.9.71_fixed.apk`（76,780,041 字节，SHA-256 `dfe457535f315f0df094ef258b328ee74f25d32fb2c543cfea5c2e2951185c02`）；源码包与 md 同步。详见 6.39。

### 9.2.43 修复 0.9.71 启动崩溃（0.9.72 / versionCode 84）
- `ExtraUi` 改纯字符串匹配并全局容错、空包缓存；`BotApp` 提前安装异常处理器并兜底语言/翻译初始化；版本 0.9.71/83 → 0.9.72/84；APK `be_afk_0.9.72_fixed.apk`（76,780,041 字节，SHA-256 `58291c84c3ee4c0a08c2be0b8b0fea59fbec2170a404468e79751d115ed7e1af`）；源码包与 md 同步。详见 6.40。

### 9.2.46 背包页手持物品选择格（0.9.75 / versionCode 87）
- 经验卡片下方新增 COUI TextField「手持物品选择格」，限单个 1~9（1=快捷栏第 1 格），在线回填当前选中格；输入后发 `SelectHotbar`，Rust 更新选中格并立即同步 `MobEquipmentPacket`；25 语言文案补齐。
- 版本 0.9.74/86 → 0.9.75/87；APK `be_afk_0.9.75_fixed.apk`（77,046,457 字节，SHA-256 `2ae51e0bc0116ff750381112720ddbd505719a5b47d657f6f91425c62d514a11`）；`refs/bedrock-rs` 未改；全部 md 同步。详见 6.43。

### 9.2.45 史蒂夫皮肤、手持物品与无法被攻击开关（0.9.74 / versionCode 86）
- 皮肤：内置用户提供 64×64 史蒂夫皮肤（RGBA + 完整 geometry/resource patch），在线/离线、9 个协议版本统一写入 login ClientData，对齐 Android ClientData 字段。
- 手持物品：补发 MobEquipment（选中格/物品变化先发 Interact 4）并处理 PlayerHotbar。
- 开关：设置页挂机服务卡片新增 COUI Switch「无法被攻击」，默认开启（不修复），SharedPreferences 持久化；关闭时启用 LoadingScreen/PlayerAuthInput/MovePlayer HandledTeleport/Respawn 修复。
- 版本 0.9.73/85 → 0.9.74/86；APK `be_afk_0.9.74_fixed.apk`（77,012,769 字节，SHA-256 `fdf75c9544ce597c9699705b309fa019e7100ce6313b6e62f5417501baf0e273`）；`refs/bedrock-rs` 未改；许可与 25 语言文案更新；全部 md 同步。详见 6.42。

### 9.2.44 聊天框 `/` 指令修复（0.9.73 / versionCode 85）
- `Cmd::Chat` 以 `/` 开头改发 `CommandRequestPacket`（`CommandOriginType::Player`、随机 UUID、`player_id=runtime_id`），并实现 `Cmd::Command`；重新编译 `libbe_afk.so` 替换 `jniLibs`，`refs/bedrock-rs` 未改；版本 0.9.72/84 → 0.9.73/85；APK `be_afk_0.9.73_fixed.apk`（77,124,105 字节，SHA-256 `aa27f186ac41d6e6e20d67cc6de9af4caa008884d94817fad2d532eb07fd36e9`）；源码包与 md 同步。详见 6.41。

## 附录 B：现场账号说明
- online 号：凭证提取成功（priv_scalar + mp_token 均非空）；
- offline 号：multiplayer token 为空，回退离线身份；旧账号必须在 App 内退出重登一次才带得上 multiplayer token。

### 9.2.33 信息页服务器状态卡片（0.9.62 / versionCode 74）
- 主信息页玩家信息卡片下方新增服务器状态卡片：首行「增加服务器信息」弹 COUI `OverlayInputDialog`（标题「服务器」/ 输入提示「格式为192.168.0.1:19132」），下方显示已添加服务器状态；每秒刷新一次，退后台/切页停止；仅 RakNet Unconnected Ping 纯查询，不登录不加其它功能；第三方许可新增 org.json 并补齐四语言许可文本。详见 6.30。
- 版本 `0.9.61 / 73` → `0.9.62 / 74`；APK `be_afk_0.9.62_fixed.apk`（74,629,372 字节，SHA-256 `50e5c4ae6a521a3f2561e8d84284937f395eecb96e583012855b820626211c7d`）；源码包 full/norefs 同步为 0.9.62，全部 md 更新。

### 9.2.34 服务器状态完整信息（0.9.63 / versionCode 75）
- `ServerPingState` 与 `SalvageJson` 补全 MOTD/版本/协议/人数/模式/类型/世界/ID/延迟；状态行 summary 全量展示；版本 0.9.62/74 → 0.9.63/75；APK `be_afk_0.9.63_fixed.apk`（74,645,756 字节，SHA-256 `afdaf9b551d01617773a61064fa948955228f497c41ff2170d13438173b61067`）；源码包 0.9.63，md 同步。详见 6.31。

### 9.2.35 服务器协议/人数补全与删除交互（0.9.64 / versionCode 76）
- 服务器 Ping 解析新增类型/别名容错、正则兜底合并、version→protocol 映射，缺字段时只读 GET /v1/join 补充（无登录）；点击服务器行弹 COUI `OverlayDialog`「删除此服务器信息？」左取消右删除，确认后持久化删除。版本 0.9.63/75 → 0.9.64/76；APK `be_afk_0.9.64_fixed.apk`（74,645,756 字节，SHA-256 `4dba7ff72d0316d1d6caf3280a75077094bbd07f12ce987e099c84d96b642c74`）；源码包 0.9.64，md 同步。详见 6.32。

### 9.2.36 修复 Pong 分号格式解析（0.9.65 / versionCode 77）
- Bedrock Pong 标准载荷为分号字符串而非 JSON；新增 `parseSemicolonPong` 优先解析，JSON 仅作自定义服务端兜底；MOTD 去颜色码；人数/协议/版本/MOTD/模式/世界/ID 恢复正常显示。版本 0.9.64/76 → 0.9.65/77；APK `be_afk_0.9.65_fixed.apk`（74,645,756 字节，SHA-256 `7e248f19af13d1f24c00121d4bc6a5e4c3f6d909794dc6168a5f4d4a530000a5`）；源码包 0.9.65，md 同步。详见 6.33。

### 9.2.37 背包资产重建与原版触屏交互（0.9.66 / versionCode 78）
- 重建缺失的 `assets/inv/items.json` + 1639 图标（bedrock-samples v1.26.70.3 + minecraft-data 1.26.70），修复 `?` 与原始英文 ID；手势改为原版触屏（点按拿整组/点或拖放下合并互换/长按左右滑动选拆分数量/放回）；许可新增两款来源条目；版本 0.9.65/77 → 0.9.66/78；APK `be_afk_0.9.66_fixed.apk`（75,645,854 字节，SHA-256 `90132555df2e8b606b7312967a11d74470c21c6a696589c779c87f29e376e05d`）；源码包 0.9.66，md 同步。详见 6.34。

### 9.2.38 背包图标全量补全（0.9.67 / versionCode 79）
- 修复 0.9.66 遗漏的工具/食物/刷怪蛋/染料/船/告示牌/桶/唱片等别名与直连贴图解析，图标 1639 → 1972；全部 2110 个物品键均有 `tex`（127 个教育/化学/技术物品用 `_fallback.png`），界面不再 `?`；版本 0.9.66/78 → 0.9.67/79；APK `be_afk_0.9.67_fixed.apk`（75,819,920 字节，SHA-256 `b1a51bdbc1a291b48f0f92663478141f9fb0d7483b43d9b807a0a964caf86323`）；源码包与 md 同步。详见 6.35。
