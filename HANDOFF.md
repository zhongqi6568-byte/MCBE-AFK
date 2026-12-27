# HANDOFF：be-afk 项目接手与改动指南

> 面向完全的新手：照着本文可以编译、运行、调试，并完成常见的功能修改。
> 当前版本：**0.9.61 / versionCode 73**（见 `android-compose/app/build.gradle.kts`；`minSdk = 29`，最低支持 Android 10）。
> 支持协议：**1.26.0 ~ 1.26.70 全部正式版**（协议号 924 / 944 / 975 / 1001 / 2168 / 2169 / 2193 / 2225 / 2259）。

---

## 1. 项目是干什么的、技术栈、目录结构

### 1.1 项目简介

`be-afk` 是一个 **Android 端《我的世界》基岩版（Bedrock Edition，26.x 协议）挂机 Bot App**。
它不渲染游戏画面，只用纯协议连接服务器，把一个或多个微软账号挂在服务器里，提供：

- 多账号登录（应用内 WebView 完成微软 OAuth）与独立挂机配置；
- 后台常驻前台服务（心跳、通知、掉线重连）；
- 首页账号在线状态 / 在线时长；
- 「信息」页：主信息页、聊天信息页、坐标信息页、背包信息页；
- 「日志」页：脚本日志、错误日志、详细日志（收发数据包，默认关闭，防内存爆炸）；
- 聊天抓取、翻译、屏蔽刷屏、会话落盘、发送聊天；
- 玩家坐标抓取（自己 + 视野内其他玩家真实名字）；
- 背包交互（原版背包 UI、物品贴图/数量/耐久条；点按选中，再点其他格子有物品互换/空格移动；长按拆分一半并滑动移动；切换账号卸载并重载物品图标；0.9.39）。

### 1.2 技术栈

| 层 | 技术 |
|---|---|
| Android UI | Kotlin + Jetpack Compose + COUI 组件库（`io.github.suqi8.coui.kmp` 2.3.0）+ kyant backdrop 模糊 |
| 壳层逻辑 | Kotlin（账号存储、聊天文件、日志镜像、前台服务） |
| 协议内核 | Rust cdylib（`libbe_afk.so`），tokio 异步运行时，`bedrock-rs` 协议库 |
| 跨层通信 | JNI + JSON 字符串（`NativeBridge` ↔ `jni.rs`） |
| 登录 | Kotlin `MinecraftAuth` + WebView 授权码流程 |
| 构建 | Cargo（Rust 交叉编译到 `aarch64-linux-android`）+ Gradle 9.6.1 + JDK 25 + Android SDK/NDK 26 |

### 1.3 目录结构（关键文件一句话说明）

```
<项目根>/                         # 目前是 /workspace/work/be-afk/
├─ be-afk/                        # 应用本体（也叫“项目根”，HANDOFF.md 在这里）
│  ├─ HANDOFF.md                  # 本文档
│  ├─ README.md                   # 较早的架构说明（部分内容已过时，以本文为准）
│  ├─ 接手参考.md / BE挂机Bot_开发与修复全记录.md   # 接手速览 / 历史踩坑与当前状态
│  ├─ refs内核改动说明.md          # bedrock-rs fork 相对上游的改动清单与获取方式
│  ├─ patches/bedrock-rs-afk.patch # refs 全部改动的 git 补丁（无 refs 源码时使用）
│  ├─ LICENSE                     # 本工程许可证（Apache License 2.0 全文）
│  ├─ THIRD_PARTY_LICENSES.md     # 第三方开源许可清单（英文，随源码分发）
│  │
│  ├─ rust/                       # Rust 协议内核
│  │  ├─ .cargo/config.toml       # 交叉编译 NDK 链接器/CC 路径（换机器必须改这里）
│  │  ├─ Cargo.toml / Cargo.lock  # 依赖；bedrock 用相对路径 ../../refs/bedrock-rs
│  │  └─ src/
│  │     ├─ lib.rs                # crate 入口，声明各模块
│  │     ├─ jni.rs                # JNI 导出函数（init/addBot/start/stop/command/snapshot/setLogDir/setDetailLog…）
│  │     ├─ runtime.rs            # 全局 tokio runtime、BotView 快照序列化、add_bot/start_bot/send_cmd
│  │     ├─ state.rs              # 全局 BotInfo：状态/坐标/聊天/日志/玩家表/背包；log/chat/apply_player_list/apply_inv_event 等写入口
│  │     ├─ bedrock.rs            # 协议版本分发宏 version_mod! / version_mod_old!；支持 924/944/975/1001/2168/2169/2193/2225/2259 与各版本聊天/玩家列表/位置/背包适配
│  │     ├─ bedrock_core.rs       # 所有版本共用的连接流程：登录、进服、心跳、收包 match 分发、命令处理
│  │     ├─ item_names.rs         # 物品数字 ID → 物品名静态兜底表（由 minecraft-data 1.26.70 生成）
│  │     ├─ item_stats.rs         # 物品数值表：ID → (最大堆叠, 最大耐久)（minecraft-data 1.26.70 生成）
│  │     ├─ item_data.rs          # 物品堆派生：ItemExtraData 小端 NBT 手解 Damage、耐久计算、数据指纹
│  │     ├─ file_log.rs           # Rust 侧写 be_afk.log（目录可动态更新；时间用 UTC+8）
│  │     ├─ android_log.rs        # 转发到 Android logcat，TAG = be_afk
│  │     ├─ panic_hook.rs         # 捕获 panic 写日志
│  │     ├─ auth.rs / accounts.rs # 旧登录链（现主要由 Kotlin 承担，保留未删）
│  │     └─ patch_skip_packets.py # 历史工具脚本
│  │
│  └─ android-compose/            # Android 工程
│     ├─ settings.gradle.kts / build.gradle.kts / gradle.properties
│     ├─ local.properties         # sdk.dir=/workspace/tools/android-sdk（换机器必须改）
│     ├─ beafk.keystore           # release 签名 keystore（别名 androiddebug，口令 android；仅完整版包含，精简版 norefs 已移除）
│     └─ app/
│        ├─ build.gradle.kts      # applicationId=com.be.afk、namespace=com.example.couitpl、版本号、依赖
│        └─ src/main/
│           ├─ AndroidManifest.xml # 权限（INTERNET/前台服务/通知/MANAGE_EXTERNAL_STORAGE）+ 组件声明
│           ├─ assets/inv/         # 背包贴图（icons/*.png）与物品名/中文名/贴图映射（items.json）
│           ├─ assets/licenses/    # 关于页弹窗正文：LICENSE-Apache-2.0.txt、THIRD_PARTY_LICENSES.txt
│           ├─ res/drawable-nodpi/ # 原版背包 UI 贴图（mc_inv_panel / mc_selected_slot / mc_highlight_slot）
│           ├─ jniLibs/arm64-v8a/libbe_afk.so   # 由 Rust 构建产物拷入（已从源码包排除）
│           └─ java/
│              ├─ com/be/afk/
│              │  ├─ NativeBridge.kt  # JNI external 函数声明（与 jni.rs 一一对应）
│              │  ├─ BotModels.kt     # 内核快照 JSON 解析：BotView / ChatLine / PlayerPos / InvSlot
│              │  ├─ BotStore.kt      # 快照轮询、日志镜像（按账号去重）、pushBot/startBot/stopBot
│              │  ├─ ChatStore.kt     # 聊天内存缓存、按进服会话写文件、发送聊天、最新文件路径
│              │  ├─ FileLog.kt       # LogPaths（/sdcard/BotsFile 或私有目录回退）+ Kotlin 的 app_debug.log
│              │  ├─ LogStore.kt      # 界面日志内存缓存（脚本/错误/详细三桶）
│              │  ├─ AfkConfig.kt     # 每账号挂机配置（host/port/协议/重连间隔）+ 协议版本表
│              │  └─ auth/            # AccountStore（多账号持久化）、AuthManager（微软登录）、凭证提取
│              └─ com/example/couitpl/
│                 ├─ BotApp.kt        # Application：初始化 NativeBridge/日志目录、Activity 生命周期回调
│                 ├─ MainActivity.kt  # 全部主界面：5 页（信息/首页/设置/日志/关于）、信息页子页、对话框
│                 ├─ Lang.kt          # 多语言：AppLang/LangPrefs/Strings（zh-CN、zh-TW、zh-HK、en-US）
│                 ├─ UpdateManager.kt # GitHub Release 检查更新 / 下载 MCBE-AFK-X.X.XX.apk / 调起安装
│                 ├─ InventoryPage.kt # 背包信息页（原版 UI + 耐久条 + 点按/长按拆分/滑动移动 + 详情）
│                 ├─ BotPanel.kt      # 首页账号卡片、账号挂机设置页（首页内子页）、微软登录 WebView 页
│                 ├─ BotRuntime.kt    # 运行时状态/计时辅助（历史遗留，部分已用内核快照替代）
│                 ├─ KeepAliveService.kt # 前台常驻服务与通知
│                 └─ glass/           # 底栏/毛玻璃等视觉组件
│
└─ refs/bedrock-rs/               # 协议库 bedrock-rs（Rust path 依赖，需与 be-afk 保持兄弟目录关系；完整包附带，精简包不含）
```

> 源码有两种分发包：**完整版**（`be-afk/` + `refs/bedrock-rs/`，`be-afk-source-full-<版本>.tar.gz`，本版为 `be-afk-source-full-0.9.61.tar.gz`）与**精简版**（只有 `be-afk/`，`be-afk-source-norefs-<版本>.tar.gz`，本版为 `be-afk-source-norefs-0.9.61.tar.gz`，已移除 `beafk.keystore`、`app/build.gradle.kts` 的签名配置与 refs）。精简版按 3.1.1 准备 refs 后即可正常编译。

---

## 2. 当前实现说明

### 2.1 最近改动的 7 个文件（改了什么 / 为什么）

1. **`rust/src/state.rs`**
   - 新增 `PlayerPos` 结构；`BotInfo` 新增 `player_names`（actor id → 真名）、`player_uuid`（uuid → actor id，处理移除）、`player_pos`（actor id → 坐标，最多 200 条）。
   - 新增 `apply_player_list()`、`set_player_location()`，供 `bedrock_core.rs` 收包时写入。
   - `set_status()` 在离开 Online 时清空位置与玩家表，避免跨会话脏数据。
   - 之前还加了：`chat()` 聊天写入（最多 200 条、全局自增 id）、`online_since_ms` 在线时长、`DETAIL_ENABLED` 详细日志总开关、`file_log::now_hms()` 的 UTC+8 时间。
   - 所有按账号名的查找统一改成 `eq_ignore_ascii_case`，避免大小写差异导致两个账号条目/数据串台。

2. **`rust/src/runtime.rs`**
   - `BotView` 新增 `players: Vec<PlayerPos>`、`online_since_ms`、`chat`，并在 `From<&BotInfo>` 里组装：
     先放 bot 自己（名字 = 账号名，坐标 = `b.position`，进服时写一次），再遍历 `player_pos` 用 `player_names` 换成真实名字（没拿到名字则显示 `未知玩家(id)`）。
   - `add_bot()` 重新推送同一账号配置时，保留玩家表/聊天/在线起始时间/日志，避免运行中丢数据。
   - 账号名匹配改为大小写不敏感。

3. **`rust/src/bedrock.rs`**
   - `version_mod!` 宏新增两个参数：`$chat_ty`（各版本 TextPacketType 枚举路径）和 `$pl_ver`（PlayerListEntry 来自哪个版本 crate，v2168/v2169/v2193 用 v2168，v2225/v2259 用 v2225）。
   - 宏内生成并注入到每个版本模块的辅助函数：
     - `chat_raw()`：TextPacket → 可读文本（含 Translate 翻译）；
     - `chat_line()`：在 `chat_raw` 基础上屏蔽含「正在领地」的行；
     - `make_chat_packet()`：构造客户端发送聊天的 TextPacket；
     - `player_list_ops()`：解析 PlayerListPacket 的 Add/Remove 条目。
   - 新增 `strip_color()` 去掉 `§` 颜色码；`translate_line()` 把 `%multiplayer.player.left/joined` 翻译成「XX 离开了游戏 / XX 加入了游戏」。

4. **`rust/src/bedrock_core.rs`**
   - `pkt_desc()` 对 TextPacket 特殊处理：详细日志里记录翻译后的可读文本，不再打印原始 Translate 代码。
   - 新增 `blocked_text()`；`recv_one` / `login` / 主循环的 `packet_log` 前都判断，被屏蔽的「正在领地」包不进日志。
   - 主循环收包：处理 `PlayerListPacket`（调用 `player_list_ops` → `state::apply_player_list`）；新增 `PlayerLocationPacket` 分支（`Coordinates` → `state::set_player_location`）。
   - `Cmd::Chat` 不再被忽略：真实发送 `TextPacket`（`make_chat_packet`），实现界面发送聊天。
   - `TextPacket` 继续用 `chat_line` 写入 `state::chat`。

5. **`android-compose/.../com/be/afk/BotModels.kt`**
   - 新增 `ChatLine`、`PlayerPos` 数据类；`BotView` 新增 `onlineSinceMs`、`chat`、`players`。
   - `parseList()` 解析快照 JSON 的 `online_since_ms`、`chat[]`、`players[]`。

6. **`android-compose/.../com/be/afk/ChatStore.kt`**
   - 聊天展示与落盘：`sync(ctx, bots)` 每 2 秒随快照执行，按账号记忆已读 `line.id`；
   - 会话规则：账号进入 `online` 开始计时，满 60 秒才在 `/sdcard/BotsFile/ChatMessages/<账号名>/` 创建 `yyyy-MM-dd_HH-mm-ss.log` 并写入缓冲；不足 60 秒掉线不生成文件；文件创建后继续追加；
   - `messages`（内存最近 200 条）、`latestFiles`（最新文件路径，用于界面顶部提示）、`ensureLoaded()`（切账号时从最新文件读回）、`send()`（拼 `{"type":"Chat","value":...}` 调 `NativeBridge.command`）。

7. **`android-compose/.../com/example/couitpl/MainActivity.kt`**
   - 信息页拆成 4 个子页（主信息页 / 聊天信息 / 坐标信息 / 背包信息），由右上角悬浮下拉按钮切换（仅信息页显示）；
   - `CoordinateInfoPage()`：第一张卡片是 COUI `OverlayDropdownPreference` 切换在线账号（无小标题，样式同聊天页），第二张卡片「全部玩家位置」逐行展示 `PlayerPos`（真实名字 + X/Y/Z）；
   - `ChatInfoPage()`：切换卡片 → 发送输入卡片（透明底显示磨砂）→ 聊天内容卡片（高亮文件路径行 + 最新 20 条，时间正序）；
   - `LogPage()`：详细日志只显示最近 50 条，卡片限高 520dp 内滚动，修复日志变长后模糊失效；
   - 疑问对话框更新新的文件路径说明；去掉旧刷新按钮；模块页改名「设置」。
   - 0.9.32 起旧的全屏 `AccountDetailScreen` 与 `AfkNav` 已删除：首页改为与信息页一致的子页切换（`MainActivity.kt` 的 `HomePage` + `homeAccountId`），账号挂机设置页 `BotPanel.kt::AccountSettingsPage` 用 `key(account.id)` 隔离状态，右上角悬浮返回按钮仅在该子页显示；
   - 账号挂机设置页四张卡片均为 COUI `Group`（吃到模糊/黑白绑定）：连接设置（服务器地址 30 字、端口 10 字、协议包 `ListPreference` 列表弹窗）、重连与上线间隔（下限/上限/全部上线时每秒间隔，各 4 位数字）、四个并排 `Button`（保存/启动停止挂机/强制停止/移除账号+确认对话框）、挂机状态 + 最近 10 行输出（仅显示不落盘）；
   - 应用图标改为 `res/mipmap-*/ic_launcher.png`（按提供的 png 头像图生成，`AndroidManifest.xml` 指向 `@mipmap/ic_launcher`）。
   - 0.9.33：图标换为用户上传 zip 中的原图；修复旧协议（924~1001）`PlayerListPacket` 解码：`v662` 的 `SerializedSkin` 里 `animation_expression` 改为 float32、`PieceTintColorsEntry` 的 `colors` 改为 u32 计数 `Vec<String>`（见 `refs内核改动说明.md`）。
   - 0.9.34：账号挂机设置页四个 `Button` 改用 COUI 原生 `LocalMaterialBackdrop`：由 `MainActivity.kt::rememberFrostButtonBackdrop()` 在自定义背景下提供 provider，`BotPanel.kt` 包裹按键行；COUI 会把按钮实心填充替换为背景模糊（固定 25px，不跟「卡片模糊度」滑条走）。0.9.33 里手写的 `Modifier.frostButtonSurface()` 因按钮自身实心填充盖住模糊而失效，已删除。
   - 0.9.37：信息页下拉增加第 4 项「背包信息」，`InfoPage()` 加 `infoTab == 3 -> InventoryInfoPage()`；主信息页「支持协议」补全旧协议号 924/944/975/1001。

### 2.1.1 0.9.37 背包信息页（只读）

- **Rust 协议层**：
  - `bedrock.rs` 新增 `inv_impl_v662!`（v924/v944）、`inv_impl_v975!`（v975：Content 老布局 + Slot/MobEquipment V2）、`inv_impl_v2!`（v1001 与 v2168+），每个版本模块生成 `inventory_event(&P) -> Option<state::InvEvent>`，统一转换 `InventoryContentPacket` / `InventorySlotPacket` / `MobEquipmentPacket`。
  - `bedrock_core.rs` 收包时对每个包先调用 `inventory_event` → `state::apply_inv_event`；物品注册表 `ItemComponentPacket` 因为 refs 的 AFK 补丁被整帧降级成 `Unknown(id=162)`（避免 nbtx 崩溃），所以新增 `parse_item_registry()` 直接按协议手解 Unknown 原始 buffer（字符串名 + i16 LE runtime_id + bool + varint 版本 + 手写跳过网络 NBT），把 `component_item_name + runtime_id` 存入 `BotInfo.item_names`（现代版本物品数字 ID 由服务端注册表决定，动态表优先于内置兜底表）；`P::ItemComponentPacket` 分支保留作兜底。`pkt_desc` 对 Unknown(id=162) 只记字节数，不打印二进制。
  - `state.rs` 新增 `InvItem { id, count, aux }`、`InvEvent::{Content, Slot, Equip}`，`BotInfo` 新增 `item_names` / `containers`（0 玩家背包 36 格、119 副手、120 盔甲）/ `selected_hotbar`；`apply_inv_event` 写容器，首次收到容器 0 内容日志提示“背包内容已同步: N 格有物品”，`set_status` 离开 Online 时清空。
  - `item_names.rs` 是 `minecraft-data 1.26.70 items.json` 生成的 `i32 → 物品名` 静态表（动态 `ItemComponentPacket` 未到/缺失时兜底）。
  - `runtime.rs` 的 `BotView` 新增 `inventory: Vec<InvSlotView>`（只输出非空格，含 container/slot/id/count/aux/name，name 先查动态表再查静态表）与 `selected_hotbar`；`add_bot` 重推配置时保留背包与物品表。
- **Kotlin 层**：
  - `BotModels.kt` 新增 `InvSlot`，`BotView` 增加 `inventory`、`selectedHotbar` 解析。
  - `InventoryPage.kt`：`InventoryInfoPage()` 第一张卡片下拉切换在线账号（只列 online 账号，同聊天/坐标页），下方用原版背包面板展示：
    - 盔甲 4 格（容器 120 槽 0..3，空位显示 `empty_armor_slot_*`）、副手 1 格（容器 119 槽 0，空位显示 `empty_armor_slot_shield`）；
    - 主背包 3×9（容器 0 槽 9..35）、快捷栏 9 格（容器 0 槽 0..8，当前选中格高亮）；
    - 每个格子用原版灰底 + 左上暗边/右下亮边，物品贴图 `FilterQuality.None` 最近邻缩放，数量 >1 右下角显示白色数字；贴图缺失显示 `?`；
    - 点击任意格子选中（高亮边框），面板下方 COUI `Group("物品信息")` 显示中文名/英文名、物品 ID/数据值、数量。
  - 贴图/UI 资产：`res/drawable-nodpi/` 放用户提供的 `dialog_background_hollow_8`（九宫格拉伸）、`selected_hotbar_slot`、`pocket_ui_highlight_slot`，重命名为 `mc_inv_panel` / `mc_selected_slot` / `mc_highlight_slot`；`assets/inv/items.json` + `assets/inv/icons/*.png`（约 1900 个物品，来自 Mojang `bedrock-samples v1.26.70.3` 的 `textures/items` + `textures/blocks` 经 `blocks.json` / `terrain_texture.json` 解析，TGA 已转 PNG；中文名取自 `texts/zh_CN.lang`，缺失时回退英文名）。
- **0.9.37 时的限制**：只读展示；未打开容器（箱子等）时只展示玩家自身容器 0/119/120；服务器若未下发 `ItemComponentPacket` 或旧协议物品 ID 与 1.26.70 静态表不一致，物品名/贴图可能显示 `?`；教育版/化学物品未收录贴图。旧 UI 贴图（hotbar_* 等）暂未全部使用，仅用了面板与两种选中框。移动/拆分已由 0.9.38 实现，见下节。

### 2.1.2 0.9.38 背包交互：移动、长按拆分、耐久度

- **协议层（全部 9 个版本）**：
  - `state.rs`：`InvItem` 增加 `damage / net_id / net_variant / max_durability / max_stack / data_hash`；新增 `SlotRef`、`InvAction::{Take, Place, Swap}`、`InvPending`、`InvResponse*`；`Cmd` 新增 `InvTake { container, slot, amount }` / `InvPlace { container, slot }` / `InvReturn`。
  - `bedrock.rs`：`inv_send_impl!($cname, $slot_ty, $action_ty)` 按版本生成 `make_item_stack_request()`（发送单动作 `ItemStackRequestPacket`，容器枚举用 12=主背包 / 6=盔甲 / 34=副手 / 59=光标，FullContainerName 走 v729）；`inv_reply_old! / inv_reply_2168! / inv_reply_2193!` 按三套 `ItemStackResponsePacket` 布局生成 `inv_response_ops()`。旧版（v924~v1001）用 v712 槽位 info + 动作枚举；v2168+ 用 v2168 槽位 info + 各版本动作枚举；`inv_impl_v2_old!`（v1001）与 `inv_impl_v2_new!`（v2168+）分别适配 `ItemStackNetIdVariant` 与 `Option<i32>` 两种 net id 字段。
  - `state.rs` 交互规划：`inv_plan_take`（整组/拆出指定数量到光标）、`inv_plan_place`（空位放入 / 同物品合并到最大堆叠 / 不同物品交换）、`inv_plan_return`（放回原格）；规划时先做乐观本地更新并保存 `InvPending` 快照；`apply_inv_response` 成功时按服务端响应更新数量与 stack net id（光标容器 59 单独维护 `cursor_net_id`），失败回滚；`inv_timeout` 2.5 秒无响应兜底回滚。
  - `bedrock_core.rs`：`Cmd` 背包命令进入本地队列 `inv_queue`，由 `drain_inv_queue()` 串行发送（上一请求 pending 时等待 `ItemStackResponsePacket`，避免 stack net id 校验失败）；收包先调 `inv_response_ops` → `apply_inv_response`，批次结束/命令后继续发送队列。
- **耐久度**：
  - `item_stats.rs` 由 `minecraft-data 1.26.70 items.json` 生成 2109 条 `ID → (max_stack, max_durability)`；`item_data.rs::parse_extra_damage()` 在物品牌到达时手解 `ItemExtraData`（lu16 0xFFFF + u8 版本 + 小端 NBT 根 compound 的 `Damage` 整数），无 NBT 时回退旧版 aux；`make_item()` 计算 `damage/max_durability/data_hash`。只在收包时解析，不做周期计算。
  - `runtime.rs` 的 `InvSlotView` 增加 `max_stack/max_durability/damage/durability`；新增 `inventory_json(name)` 单账号轻量快照（`status/online/selected_hotbar/cursor/inventory`），并通过 JNI `NativeBridge.inventory(name)` 暴露，供背包页 150ms 轮询。
- **界面 `InventoryPage.kt`**：
  - 每个格子底部显示原版风格耐久条（红→黄→绿渐变，按剩余/上限比例），物品详情卡片增加「位置」「数量 / 最大堆叠」「耐久度 X / Y（已损耗 Z）」。
  - 面板根节点统一 `pointerInput` 手势（格子只通过 `onGloballyPositioned` 注册 bounds，不做点击，避免和页面滚动冲突）：点按拿起/放下（同物品自动合并、不同物品交换、同格放回合并）；长按（`longPressTimeoutMillis`）拆出一半（向上取整）到光标并进入拖动，滑动时悬浮物品跟手、目标格高亮，松手在目标格放下；拆完后松手在源格/外面则保持手持，可继续点按移动；手持时显示「手持物品」条和「放回」按钮；拖动前移动手指则取消手势交给页面滚动。
  - 面板数据改走 `NativeBridge.inventory` 150ms 轮询，交互反馈及时；离线时显示账号状态，不再显示旧背包。
- **验证**：`cargo +1.101.0 check --target aarch64-linux-android` 通过（仅历史警告）；release 构建并拷入 `jniLibs/arm64-v8a/libbe_afk.so`；Gradle `assembleRelease` 通过，APK 0.9.38 / versionCode 50。

### 2.1.3 0.9.39 修复：断线 / 选中移动 / 耐久范围 / 图标重载

- **修断线根因**：`bedrock-rs` 的 v2168/v2225/v2259 `ItemStackRequestActionType` 序列化会多写一个 `legacy_type_id` 字节，但实际协议动作类型只有一个 varint（经 Cloudburst Protocol v2259 对照确认），服务端解析错位后直接断线/踢出，界面因 `snap.online=false` 变成 `connecting` 状态卡。现在 `bedrock.rs::encode_item_stack_request()` 手写完整 `ItemStackRequestPacket` 负载（requests 数 / varint request_id / actions 数 / 单字节动作 ID / 槽位 info / 空过滤串 / origin=0），再包成 `P::Unknown(UnknownPacket { id: 147, buf })` 发送，绕开坏枚举仍走连接层压缩加密；旧版（924~1001）槽位 `raw_id` 用 zigzag varint，新版（2168+）用小端 i32。
- **点选交互**：点按不再立即 `InvTake`。第一次点格子只做本地选中（黄框 + 「已选中」提示 + 详情卡），再点其他格子：目标有物品发送 `Cmd::InvTransfer` → 单动作 `Swap` 整格互换；目标为空发送 `InvTransfer` → 单动作 `Place` 整组移动；再次点已选格取消。长按拆分仍走光标 `InvTake` 一半 + 拖动/点按 `InvPlace`。
- **耐久只给有耐久的物品**：服务端运行 ID 在不同服务端可能偏移，不再用数字 ID 判耐久；`item_stats.rs` 新增 `stats_by_name`（2109 条名字 → 最大堆叠/最大耐久），`item_data::resolve_stats(name, id)` 优先按注册表名字查，名字未知的自定义物品返回 `(64, 0)`；`runtime::slot_view` 按名字计算 `max_durability/damage/durability`，非耐久物品不再画条。`item_max_stack` 同样按名字查，避免合并上限错误。
- **切账号卸载图标**：`InvIcons.clear()` 清空贴图缓存与 miss 集合；`InventoryInfoPage` 在 `LaunchedEffect(current)` 切换账号时先清空再重载，并在离开页面时 `DisposableEffect` 再清空，避免旧账号图标常驻内存。
- **验证**：Rust `cargo check` / release 构建通过；Gradle `assembleRelease` 通过，APK 0.9.39 / versionCode 51。

### 2.1.4 0.9.40 修复：真机 944 断线根因与新版动作字节（更正 0.9.39 结论）

- **更正**：0.9.39 说的“v2168+ 动作枚举多写 legacy 字节”恰好说反了——按 PrismarineJS 1.26.40/1.26.70 protocol.json、CrossBind 与 Nukkit-MOT 对照，**v2168+ 的动作确实是 `variant varint + legacy_type_id(u8)` 两个字节**，0.9.39 漏发 legacy 字节才是新版协议（2168~2259）下点击无响应的原因。旧版（≤1001）动作只有 1 字节、槽位 raw_id 为 zigzag varint，这部分原本是对的。
- **真机 944 断线真正原因**：用户服务器 `mcywx.top` 是**多版本基岩服**（可同时进 944 与 2168+ 客户端，且两个账号同处一个世界/计分板）。用户配置 944（1.26.10）的账号发送 19 字节标准旧版 `ItemStackRequestPacket` 后，被服务端以 `PacketViolationWarningPacket { violating_packet_id: ItemStackRequest, violation_context: "BinaryStream read() incomplete\nreadNoHeader failed! packetId: 147" }` + `DisconnectPacket{reason: BadPacket}` 踢出。模拟 v2168+ 解析器读取这 19 字节会在 destination slot info 处耗尽字节，说明多版本转发层把旧协议负载原样转给了 ≥2168 的后端 BDS，后端按新版布局解析失败。
- **修复**：
  1. `encode_item_stack_request()` 增加 `new_fmt` 参数：新版动作类型写 `variant + legacy` 两个字节、槽位 `raw_id` 小端 i32；旧版保持单字节 + zigzag varint。单元测试 `enc_tests` 固定断言旧版 19 字节和新版 25 字节（Take/Place/Swap）。
  2. 请求 ID 改为真实客户端约定的**负奇数**（-1, -3, -5 ...）。
  3. 把 `bedrock_core.rs` 的 `spawn` 内重连循环上移到 `bedrock.rs::spawn` 外层，按协议号分发 `run_once()`；`bedrock_core.rs` 捕获 `PacketViolationWarningPacket(ItemStackRequest)` 或 BadPacket 伴随 3 秒内发过背包请求时打标记，外层在旧协议（<2168）上自动切换新协议重连：优先同服其它运行中账号的协议，再按 `2259 → 2225 → 2193 → 2169 → 2168` 探测；成功后记住 `BotInfo.proto_override`，登录失败的候选快速跳过，全部失败则回退原协议。首次自动切换会断开一次（该次背包操作作废），重连后日志提示重新点击。
- **说明**：该自动切换只在检测到服务端拒绝背包请求时触发；原生旧协议服仍用旧格式，不受影响。新版协议（2168+）修复 legacy 字节后应可直接移动/互换/拆分。
- **验证**：host 单元测试 `cargo test --lib enc_tests` 3 项通过；Android release `.so` 构建通过；Gradle `assembleRelease` 通过，APK 0.9.40 / versionCode 52（真机多版本服待用户复测）。

### 2.1.5 0.9.41 修复：新版协议被拒 `FailedToValidateSrcSlot`（拆分容器 28/29 + 回包 net id 刷新 + 详细日志降噪）

- **0.9.40 真机日志现象**：CoinMage3141（协议 2168/2169/2193）不再断线，每次 `Take` 都能收到 `ItemStackResponsePacket`，请求 ID 正确回声，但结果恒为 `FailedToValidateSrcSlot(49)`、`containers: None`；请求始终是 `container: 12, slot: 13, raw_id: 1297`，随后本地回滚。
- **根因 1（主因）**：现代客户端在 HUD（未打开箱子/工作台等界面）时，`ItemStackRequest` 里的玩家背包要用**拆分容器**：`HotbarContainer(28)` 对应槽 0~8、`InventoryContainer(29)` 对应槽 9~35（槽号仍是 0~35 同一套编号）；`CombinedHotbarAndInventoryContainer(12)` 只在打开容器界面时使用（Geyser `PlayerInventoryTranslator`、Nukkit-MOT `NetworkMapping`、Dragonfly `invByID` 注释均如此）。我们一直发 container 12，BDS 在 HUD 屏下校验源槽失败，直接返回 `FailedToValidateSrcSlot`。
- **根因 2（叠加）**：现代服务端回包的 `FullContainerName` 也用 28/29，0.9.40 的 `inv_reply_*` 只映射 6/12/34/59，28/29 被映射成 -1 后丢弃；即使某次操作成功，响应里的新 stack net id 也不会写回本地，下一次请求用旧 `raw_id` 继续被拒。
- **修复**：
  1. `bedrock.rs` 新增 `wire_container_id()`：新版协议（v2168+）发送请求时把内部容器 12 按槽位换成 28（槽 0~8）/ 29（槽 9~35），旧协议仍发 12；`put_slot_ref()` 使用它，`drain_inv_queue()` 日志打印换算后的实际容器号（`wire_action_for_log`）。`enc_tests` 断言同步更新（Take 25 字节里 12→29/28）。
  2. 三套回包解析宏（`inv_reply_old/2168/2193`）的 `num()` 增加 `HotbarContainer | InventoryContainer => 12`；`state::apply_inv_response` 也兜底把 12/28/29 统一映射到本地容器 0。`InvResponse` 新增 `result: String`（`Success`/`FailedToValidateSrcSlot` 等可读结果名）。
  3. 响应日志增强：成功时输出 `背包响应 #id 成功: 槽13=646x60#1301, 光标=646x4#1302`（实际写回的 count/net_id）；失败时输出 `服务端拒绝背包操作（request -15，FailedToValidateSrcSlot），已回滚`；未匹配/无等待请求的响应进详细日志。
  4. 详细日志降噪（0.9.40 日志 9 秒 1.7MB，几乎全是世界同步包）：`pkt_desc()` 返回 `Option<String>`，过滤 `MoveActorDelta / ClientBoundMapItemData / SetActorData / NetworkChunkPublisherUpdate / BlockActorData / SetActorMotion / LevelEvent / LevelSoundEvent / LevelChunk / SubChunk / AddActor / AddPlayer / RemoveActor / UpdateBlock / SetScore …` 等高频包；心跳发送日志改为每 200 tick（10 秒）。保留登录、聊天、`InventoryContent/Slot/MobEquipment`、`ItemStackRequest/Response`、玩家列表等关键包。
  5. 背包详细诊断：`apply_inv_event` 在详细日志记录容器 0/119/120 整箱同步（`下标:id x数量 #net_id`）、单格更新与手持更新，方便对照服务端下发的 net id。
- **验证**：host `cargo test --lib` 9 项通过（含 `enc_tests` 3 项：旧版 19 字节、新版 25 字节 12→29、Swap 槽1/2→28）；Android release `.so` 与 Gradle `assembleRelease` 通过，APK 0.9.41 / versionCode 53（真机待用户复测）。若仍失败，新日志已被降噪，上传完整会话日志即可直接看到请求容器号（应为 28/29）、响应结果名与写回的 net id。

### 2.1.6 0.9.42 真机定位：没打开背包界面（缺 `InteractPacket(OpenInventory)`）+ 恢复完整详细日志

- **0.9.41 真机日志现象**：`Zhong147258369`（协议 944，旧 19 字节请求）与 `CoinMage3141`（协议 2168+，新 25 字节请求，已发 container 29/slot 13）**都**收到 `FailedToValidateSrcSlot`；老协议的 `raw_id` 416/426 与槽 15/25 差值一致、新协议 `raw_id` 467 也与槽位对应，说明解析出的 net id 本身没有错，容器 28/29 拆分也不是唯一问题。
- **根因**：真实客户端打开玩家背包时会先发 `InteractPacket(Action=OpenInventory=6, TargetRuntimeId=自己)`；服务端据此把当前 ScreenHandler 切到玩家背包并回 `ContainerOpenPacket(container_id=0)`，之后 `ItemStackRequest` 才能在该界面校验源槽/光标等容器。我们以前从未发过 OpenInventory，服务端当前没有对应的背包容器，所有版本的源槽校验都失败。Mojang 官方指南（Item stack packets disabled / OpenContainerPacket / InteractPacket 节）与 `patyhank/bedrock-library` 的 `OpenInventory()` 均证实该流程。
- **修复**：
  1. `bedrock_core.rs` 新增 `make_open_inventory()`（构造 v898 `InteractPacket<OpenInventory>`）；收到对应 `Inv*` 命令时若背包界面未打开，先发 OpenInventory，等 `ContainerOpenPacket(container_id=0)` 后再 `drain_inv_queue` 发 ItemStackRequest；`ContainerClosePacket(container_id=0)` 时重置状态并在下次操作重新打开。等待 1.2s 未回包重发一次 OpenInventory，2.5s 仍未回包则兜底直接发请求并记日志。
  2. `bedrock.rs::wire_container_id()` 改为**所有版本**都把内部容器 12 按槽位拆成 `HotbarContainer(28)`（槽 0~8）/ `InventoryContainer(29)`（槽 9~35），与 Geyser/Dragonfly/Nukkit-MOT 的现代客户端约定一致；`enc_tests` 旧协议断言同步更新（Take 槽 24→29、Place 槽 4→28）。
  3. 按用户要求恢复完整详细日志：撤销 0.9.41 的高频包过滤与 320 字符截断，心跳日志恢复每 20 tick；`pkt_desc()` 仅在「详细日志」开启时格式化（关闭时无开销），开启时记录所有收发数据包。
- **验证**：host `cargo test --lib` 9 项通过；Android release `.so`（md5 `2383647842ac59cf9170043aa6680fc8`）与 Gradle `assembleRelease` 通过，APK 0.9.42 / versionCode 54（真机待复测）。若仍失败，详细日志里应能看到 `发送 InteractPacket(... OpenInventory ...)`、`接收 ContainerOpenPacket(...)`、`背包界面已打开`，再对照后续请求/响应。

### 2.2 玩家位置这套逻辑怎么串起来的

```
服务器
  ├─ PlayerListPacket (id 63)
  │     entries: Add { target_actor_id(actor unique id), player_name, uuid } / Remove { uuid }
  │        │
  │        ▼
  │   bedrock_core.rs 主循环（Next::Batch 分支，packet_log 之后、match pk 之前）
  │       if let P::PlayerListPacket(_) = &pk {
  │           let (adds, removes) = player_list_ops(&pk);   // bedrock.rs 宏生成，按版本取 PlayerListEntry 类型
  │           state::apply_player_list(name, &adds, &removes);
  │       }
  │        │
  │        ▼
  │   state.rs: BotInfo.player_names / player_uuid 更新（Remove 时同时清掉名字与坐标）
  │
  ├─ PlayerLocationPacket (id 326)
  │     target_entity_id(= actor unique id，不是 runtime id) + update: Coordinates { position } / Hide
  │        │
  │        ▼
  │   bedrock_core.rs 主循环 match 分支：
  │       P::PlayerLocationPacket(pl) => 匹配 v2168::packets::PlayerLocationType::Coordinates
  │           → state::set_player_location(name, pl.target_entity_id, position)
  │        │
  │        ▼
  │   state.rs: BotInfo.player_pos 新增或覆盖该 id 的坐标（Vec 保持出现顺序，最多 200）
  │
  └─ StartGamePacket（bot 自己）
          进服时 state::set_position(name, sg.position) 只写一次到 BotInfo.position
          （MovePlayerPacket 在本项目里只更新本地心跳用的 player_pos，不写回 state）

快照下发（每 2 秒轮询）
   runtime.rs: snapshot_json() → BotView::from(&BotInfo)
       组装 players：
         [0] bot 自己：name = b.config.name，坐标 = b.position（若已有）
         [1..] 其他玩家：遍历 b.player_pos，用 b.player_names 查真名，缺省 "未知玩家(id)"
   Kotlin: BotStore.refreshBots(ctx) → BotView.parseList() → bots.value = list（Compose state）
   UI: MainActivity.CoordinateInfoPage()
         onlineNames 过滤 status == "online" 的账号 → 第一张卡片下拉选 current
         snap = BotStore.botByGamertag(current)
         snap.players → 第二张卡片逐行 InfoRow(名字, "X .. Y .. Z ..")
```

关键点：

- `PlayerListPacket` 与 `PlayerLocationPacket` 之间只靠 **actor unique id**（`i64`）关联；`PlayerLocationPacket.target_entity_id` 就是它。
- 两个包的到达顺序不保证：先到 Location 后到 List 时，Location 仍会先存进 `player_pos`；等 List 到了，快照组装时就能用 `player_names` 换成真名（在此之前临时显示 `未知玩家(id)`）。
- 玩家表在 bot 离开 `Online`（断开/重连）时统一清空，避免上一局的幽灵坐标。
- 从 `StartGamePacket` 开始，bot 自己坐标只在进服时读一次；其他玩家坐标取决于服务器是否发 `PlayerLocationPacket`。

---

## 3. 从零跑起来

### 3.1 环境依赖

1. **Rust**：必须用 **1.101.0**（依赖里的 `smallvec 2.0.0-rc.2` 要求 rustc ≥ 1.100，老工具链会报 `rustc X is not supported`）。
   ```bash
   rustup toolchain install 1.101.0 --profile minimal --target aarch64-linux-android
   ```
2. **Android SDK + NDK 26.3.11579264**
   - `android-compose/local.properties` 里 `sdk.dir=...` 指向本机 SDK；
   - `rust/.cargo/config.toml` 里 `ar` / `linker` / `CC_aarch64_linux_android` 等路径指向本机 NDK（当前是 `/workspace/tools/android-sdk/ndk/26.3.11579264/...`），换机器必须改。
3. **JDK 25 + Gradle 9.6.1**（当前环境：`/root/.local/share/mise/installs/java/25`、`/workspace/tools/gradle/gradle-9.6.1/bin/gradle`）。
4. 目录结构要求：`be-afk/` 与 `refs/bedrock-rs/` 必须是兄弟目录（`rust/Cargo.toml` 写了 `path = "../../refs/bedrock-rs/bedrock"`）。
5. Rust 需 **1.101.0**（依赖 `raknet 0.1.1`/`smallvec 2.0.0-rc.2` 要求 rustc ≥ 1.95/1.100）。若默认 rustup 镜像没有 1.101，用官方 dist 安装：`RUSTUP_DIST_SERVER=https://static.rust-lang.org rustup toolchain install 1.101.0 --profile minimal` 以及 `RUSTUP_DIST_SERVER=https://static.rust-lang.org rustup target add aarch64-linux-android --toolchain 1.101.0`。

#### 3.1.1 refs 源码准备（精简版 / 没有 refs 时必看）

`refs/bedrock-rs` 是第三方协议库 [bedrock-rs](https://github.com/bedrock-crustaceans/bedrock-rs)（Apache-2.0）的本地副本，本工程对它打了 NBT 崩溃规避补丁（详见 `refs内核改动说明.md`）。两种分发包处理方式：

- **完整版（`be-afk-source-full-0.9.61.tar.gz`）**：已自带 `refs/bedrock-rs`，解压后保持 `be-afk/` 与 `refs/` 同级即可，直接跳到 3.2 构建。
- **精简版（`be-afk-source-norefs-0.9.61.tar.gz`，不含 refs，且已去除 keystore 与 release 签名配置）**：先任选一种方式把 refs 放到 `<项目根>/refs/bedrock-rs/`（与 `be-afk/` 同级）：

```bash
cd <项目根>
mkdir -p refs

# 方式一（推荐）：从上游克隆，再套上本工程的补丁
git clone https://github.com/bedrock-crustaceans/bedrock-rs.git refs/bedrock-rs
git -C refs/bedrock-rs apply "$(pwd)/be-afk/patches/bedrock-rs-afk.patch"

# 方式二：从完整版源码包中拷贝
# cp -a /path/to/完整版/refs/bedrock-rs refs/bedrock-rs
```

> 补丁 `patches/bedrock-rs-afk.patch` 基于 2026-12-25 上游提交 `1b47239` 生成；若上游已更新导致 `git apply` 冲突，可试 `git apply -3`，或按 `refs内核改动说明.md` 手工增加 `SkipNbt`（B 类）并运行 `be-afk/rust/patch_skip_packets.py --apply`（A 类）。
> 没有打这个补丁就编译运行，收到含 NBT 的包时会重新触发 facet/nbtx 宽指针 SIGABRT。
> 若想改用 Cargo git 依赖：需先把补丁推到自己的 bedrock-rs fork，再把 `rust/Cargo.toml` 里的 `bedrock = { path = "../../refs/bedrock-rs/bedrock", ... }` 改成 `git = "你的 fork 地址"`；同时保留上游 `LICENSE` / `NOTICE`。

### 3.2 构建（推荐顺序）

```bash
# 1) 编译协议内核（约 1 分钟；首次会下载依赖/编译较久）
cd <项目根>/be-afk/rust
cargo +1.101.0 build --release --target aarch64-linux-android
# 产物：rust/target/aarch64-linux-android/release/libbe_afk.so

# 2) 把 .so 拷进 Android 工程（不拷的话 APK 里还是旧内核！）
cp target/aarch64-linux-android/release/libbe_afk.so \
   ../android-compose/app/src/main/jniLibs/arm64-v8a/libbe_afk.so

# 3) 构建 release APK
cd ../android-compose
export JAVA_HOME=/root/.local/share/mise/installs/java/25   # 按本机实际路径
export PATH="$JAVA_HOME/bin:$PATH"
/workspace/tools/gradle/gradle-9.6.1/bin/gradle assembleRelease --no-daemon
# 产物：android-compose/app/build/outputs/apk/release/app-release.apk
```

> 改了功能/发版时，顺手把 `android-compose/app/build.gradle.kts` 的 `versionCode` +1、`versionName` 递增。

### 3.3 安装与运行

```bash
adb install -r android-compose/app/build/outputs/apk/release/app-release.apk
adb shell am start -n com.be.afk/com.example.couitpl.MainActivity
```

首次启动会弹出 COUI 原生 `OverlayDialog` 使用须知（权限说明 / 不要使用刚注册的 Microsoft 账号登录 / 免责声明）：点「不同意并退出」、按返回键或点窗口外部关闭都视为不同意并直接退出应用；点「同意并前往授权」后才会跳转公共存储权限页（Android 11+ 为「所有文件访问」设置页，Android 10 为读写权限弹窗），**必须授权**；同意记录保存在 `SharedPreferences("ui").getBoolean("statement_accepted")`，老用户升级后不会再次弹出。否则日志/聊天会退回私有目录
`/data/user/0/com.be.afk/files/BotsFile/...`（界面「信息 → 日志目录」会显示实际位置）。
- Android 11+：跳到系统「所有文件访问」（`MANAGE_EXTERNAL_STORAGE`）授权页。
- Android 10：系统没有「所有文件访问」，改为弹出旧版 `READ/WRITE_EXTERNAL_STORAGE` 运行时权限（Manifest 已加 `maxSdkVersion="29"` 与 `requestLegacyExternalStorage="true"`），授权后同样可写 `/sdcard/BotsFile/`。

### 3.4 调试手段

- **logcat**：Rust/壳层都打 `be_afk` TAG，登录有 `be_afk_auth`：
  ```bash
  adb logcat -s be_afk be_afk_auth AndroidRuntime
  ```
- **设备日志文件**（需「所有文件访问」）：
  - `/sdcard/BotsFile/BotsLog/app_debug.log`：Kotlin 壳层日志（启动、pushBot、异常等），始终写；
  - `/sdcard/BotsFile/BotsLog/be_afk.log`：Rust 详细日志，**只有日志页打开「详细日志」开关才写**；
  - `/sdcard/BotsFile/ChatMessages/<账号名>/<yyyy-MM-dd_HH-mm-ss>.log`：聊天会话文件。
  ```bash
  adb shell ls -l /sdcard/BotsFile/BotsLog /sdcard/BotsFile/ChatMessages/*
  adb pull /sdcard/BotsFile/BotsLog/be_afk.log .
  ```
- **界面内**：日志页可切脚本/错误/详细；「清除日志」会删掉 `/sdcard/BotsFile/BotsLog/` 下所有文件。
- **校验 APK**：
  ```bash
  aapt dump badging app-release.apk | head -1        # 看 versionCode/versionName
  unzip -l app-release.apk | grep libbe_afk.so       # 确认新内核打包进去了
  ```

### 3.5 常见报错与处理

| 现象 | 原因 / 处理 |
|---|---|
| `rustc 1.94.1 is not supported by smallvec ...` | 工具链太老，按 3.1 安装 1.101.0 并用 `cargo +1.101.0`。 |
| `can't find crate for core` / `target may not be installed` | 少装 Android 目标：`rustup target add aarch64-linux-android --toolchain 1.101.0`。 |
| 链接器 `aarch64-linux-android34-clang: not found` | `.cargo/config.toml` 里的 NDK 路径与本机不符，改成自己的 NDK 路径。 |
| Gradle 报 `Trust store file /etc/ssl/certs/java/cacerts does not exist` 或插件下载 SSL 失败 | 给系统补证书链接：`mkdir -p /etc/ssl/certs/java && ln -sf "$JAVA_HOME/lib/security/cacerts" /etc/ssl/certs/java/cacerts`。 |
| Gradle 下载依赖超时（当前环境走本地代理） | 在 `-Dorg.gradle.jvmargs` 追加 `-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=18080 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=18080`，并加 `-Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts`。 |
| 编译通过但功能没变 | 忘了把 `libbe_afk.so` 拷到 `jniLibs/arm64-v8a/`，或安装的是旧 APK / 旧版本覆盖安装缓存（可 `adb uninstall com.be.afk` 重装）。 |
| 日志目录变成 `/data/user/0/com.be.afk/files/BotsFile/...` | 没给公共存储权限；Android 11+ 去系统设置 → 应用 → 所有文件访问里放开，Android 10 在首次启动的弹窗里给读写权限；回 App 会自动重设目录并重新同步给内核。 |
| 详细日志一直空 | 「详细日志」开关默认关闭；它会同时影响 `be_afk.log` 与页面详细日志，开之前会弹「日志内存爆炸?」确认框。 |
| 改了 Kotlin 但 APK 没更新 | 确认 Gradle 输出用的是 `app/build/outputs/apk/release/app-release.apk`，并核对 `aapt dump badging` 的版本号。 |

---

## 4. 需求变更指南（典型改法示例）

> 通用原则：**协议收包/状态改动在 Rust，展示/文件在 Kotlin**；改完 Rust 一定重新执行「编译 → 拷 .so → Gradle」。

### 示例 A：给快照新增一个字段（以“显示 bot 当前饥饿值”为例，先打通链路）

1. **Rust 状态**：`rust/src/state.rs`
   - `BotInfo` 加字段（初始值在 `BotInfo::new`）：
     ```rust
     pub struct BotInfo {
         // ...
         pub hunger: Option<f64>,
     }
     impl BotInfo {
         pub fn new(config: BotConfig) -> Self {
             Self {
                 // ...
                 hunger: None,
             }
         }
     }
     ```
   - 增加写入口：
     ```rust
     pub fn set_hunger(name: &str, v: f64) {
         let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
         if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
             b.hunger = Some(v);
         }
     }
     ```
   - 若该字段应随断线清零，在 `set_status()` 的 `if status != Status::Online { ... }` 里清空。
   - 若希望 `add_bot` 重推配置时保留，在 `runtime.rs::add_bot` 的 `keep_*` 里按 `keep_player_pos` 的写法处理。

2. **快照下发**：`rust/src/runtime.rs`
   ```rust
   pub struct BotView {
       // ...
       pub hunger: Option<f64>,
   }
   // From<&BotInfo> 里：
   hunger: b.hunger,
   ```

3. **Kotlin 解析**：`android-compose/.../com/be/afk/BotModels.kt`
   ```kotlin
   data class BotView(
       // ...
       val hunger: Double?,
   )
   // 解析处：
   hunger = if (o.has("hunger") && !o.isNull("hunger")) o.optDouble("hunger") else null,
   ```

4. **界面显示**：`MainActivity.kt` 的 `CoordinateInfoPage()` 或 `BotPanel.kt::AccountSettingsPage`
   ```kotlin
   val snap = BotStore.botByGamertag(a.gamertag)
   InfoRow("饥饿值", snap?.hunger?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "—")
   ```

5. 按第 3 节重新编译 .so + 打包 APK。

### 示例 B：修改坐标来源（让 bot 自己坐标实时刷新）

现在只读进服时的 `StartGamePacket`（`bedrock_core.rs:329-336` 里调 `state::set_position`）。
如果想让服务器每次 `MovePlayerPacket` 都更新自己坐标：

- 文件：`rust/src/bedrock_core.rs`，主循环 match 里 `P::MovePlayerPacket(mp)` 分支。
- 改前：
  ```rust
  P::MovePlayerPacket(mp) => {
      player_pos = mp.position;
      player_rot = mp.rotation;
  }
  ```
- 改后（注意 `mp.runtime_id`/字段名以 bedrock-rs 实际定义为准；移动包只应处理自己的包才更新）：
  ```rust
  P::MovePlayerPacket(mp) => {
      player_pos = mp.position;
      player_rot = mp.rotation;
      state::set_position(
          name,
          (mp.position.0 as f64, mp.position.1 as f64, mp.position.2 as f64),
      );
  }
  ```
- `runtime.rs::BotView::from` 里 bot 自己那一条已经读取 `b.position`，Kotlin 无需改，等下一轮 2 秒轮询就会刷新。
- 注意：若包的运行时 id 字段能区分自己与别人，建议先判断，否则会把别的实体的坐标写成自己的。

### 示例 C：新增一个数据包解析（以 `RespawnPacket` 更新自身坐标为例，或改成解析别的包）

1. 在 `refs/bedrock-rs/crates/network/versions/<版本>/src/packets/` 找到包结构（字段名）；确认它在哪个版本 crate 定义：
   - 例如 `PlayerLocationPacket` 是 v2168 定义，v2259 通过 `type PlayerLocationPacket = bedrock_network_version_v2168::packets::PlayerLocationPacket` 复用；
   - `PlayerListPacket` 在 v2168 与 v2225 各定义一份（所以 `bedrock.rs` 里用宏参数 `$pl_ver` 区分）。
2. 若包是**结构体字段直接可取、且各版本共用同一实现**，直接在 `rust/src/bedrock_core.rs` 主循环 match 加分支（参考 `PlayerLocationPacket`）：
   ```rust
   // 改前：没有该分支，走 _ => {}
   // 改后：
   P::RespawnPacket(rp) => {
       state::set_position(
           name,
           (rp.position.0 as f64, rp.position.1 as f64, rp.position.2 as f64),
       );
   }
   ```
3. 若包内部是**版本各异的枚举/泛型结构**（像 TextPacketType、PlayerListEntry）：
   - 在 `rust/src/bedrock.rs` 的 `version_mod!` 宏里增加生成函数（参考 `player_list_ops`）；
   - 宏定义参数增加一个版本标识（参考 `$pl_ver:ident`），并给 5 处 `version_mod!(v2168/v2169/v2193/v2225/v2259, ...)` 调用补参数；
   - 在 `bedrock_core.rs` 里匹配 `if let P::XxxPacket(_) = &pk { ... }` 调宏生成的辅助函数（此写法可在 `match pk` 前安全借用 `&pk`）。
4. 若需要写入新状态：在 `state.rs` 加 `BotInfo` 字段 + setter（同示例 A 第 1 步），再在 `runtime.rs::BotView` 暴露。
5. 编译时若报 `mismatched types ... PlayerListEntry<V2225> ... a different ...`，说明宏参数传错版本 crate：检查该版本 `generated.rs` 里 `type XxxPacket = ...` 指到哪个 crate。

### 示例 D：新增聊天翻译或屏蔽词

- 文件：`rust/src/bedrock.rs`
- **新增翻译 key**：改 `translate_line()`（约第 116 行起）：
  ```rust
  match key {
      "multiplayer.player.left" => format!("{first} 离开了游戏"),
      "multiplayer.player.joined" => format!("{first} 加入了游戏"),
      // 新增：
      "multiplayer.player.joined.renamed" => {
          format!("{} 加入了游戏（曾用名 {}）", first, params.get(1).map(|s| strip_color(s)).unwrap_or_default())
      }
      _ => { /* 原有兜底 */ }
  }
  ```
  第二个参数用 `params.get(1)`；无需改 `bedrock_core.rs`，聊天和详细日志都会自动用翻译后的文本。
- **新增屏蔽词**：改宏内 `chat_line()`（约第 57 行）：
  ```rust
  fn chat_line(tp: &bedrock::protocol::v898::packets::TextPacket<P>) -> Option<String> {
      let line = chat_raw(tp)?;
      if line.contains("正在领地") { return None; } // 已有
      if line.contains("你想屏蔽的关键词") { return None; } // 新增
      Some(line)
  }
  ```
  `blocked_text()` 依赖 `chat_raw` 有值但 `chat_line` 为 None，因此日志也会自动跳过该包，无需再改 `bedrock_core.rs`。

### 示例 E：调整界面展示（聊天 20 条 / 路径提示行 / 详细日志 50 条 / 卡片高度）

- 文件：`android-compose/.../com/example/couitpl/MainActivity.kt`
- **聊天显示条数**：`ChatInfoPage()` 约第 1255 行
  ```kotlin
  // 改前
  val msgs = ChatStore.messages.value[current].orEmpty().takeLast(20)
  // 改后（例如 30 条）
  val msgs = ChatStore.messages.value[current].orEmpty().takeLast(30)
  ```
  顺序保持 `messages` 的追加顺序（旧在上、新在下）；不要加 `.reversed()`。
- **顶部文件路径提示行**：同函数 `headerText`；要改路径展示格式只改这里：
  ```kotlin
  val path = ChatStore.latestFiles.value[acc]?.takeIf { it.isNotEmpty() }
      ?: (LogPaths.chatDir(ctx, acc).absolutePath + "/yyyy-MM-dd_HH-mm-ss.log")
  "聊天记录文件存放于$path"
  ```
- **详细日志条数**：`LogPage()` 里
  ```kotlin
  else -> LogStore.detailed().takeLast(50)   // 改数字即可
  ```
- **卡片模糊与最大高度**：聊天/日志卡片都有 `.heightIn(max = 520.dp).frostSurface()`，内容放进 `.verticalScroll(rememberScrollState())`；不要去掉限高，否则日志很长时 GPU 模糊层会被撑爆导致模糊失效。
- **聊天落盘规则**：`ChatStore.kt`
  - `SESSION_MIN_MS = 60_000L`：进服满多久才建文件；
  - `createSessionFile()`：文件名 `yyyy-MM-dd_HH-mm-ss`（用会话开始时间）；
  - `LogPaths.CHAT_DIR_NAME` / `DIR_NAME`（`FileLog.kt`）：路径常量，改目录只改这里；
  - `ensureLoaded()` 从最新文件读回界面（最多 `MAX_MEMORY=200` 条）。

---

## 5. 已知限制和坑

1. **其他玩家坐标不保证实时**：`PlayerLocationPacket` 是否发送、频率如何完全取决于服务器；很多服务器只在进服/特定时刻发一次，所以「全部玩家位置」可能是进服时的快照，之后不变。
2. **真名依赖 PlayerList**：如果服务器没发 `PlayerListPacket`（或玩家在列表之后才出现），界面会先显示 `未知玩家(<actor id>)`；两包到达顺序不定，本文逻辑允许先到先存、后到补名。
3. **bot 自己坐标只读一次**：仅 `StartGamePacket`（以及之后若你自己按示例 B/C 加逻辑）会更新 `BotInfo.position`；`MovePlayerPacket` 目前只用于本地心跳。
4. **数据包结构跨版本不同**：同一语义包在不同协议版本可能来自不同 crate（见 `refs/bedrock-rs/crates/network/versions/*/src/generated.rs` 的 `type XxxPacket = ...`）。`bedrock.rs` 里 `$chat_ty` / `$pl_ver` 就是为此存在；加新包时先查 generated.rs，别硬套错版本类型。
5. **Rust 工具链必须 ≥1.100**：依赖 `smallvec 2.0.0-rc.2`；本机用 `1.101.0`（与 `rust-toolchain.toml`/README 中旧的 1.100.1 写法都能用，关键是 `+1.101.0` 或默认切到 1.101）。
6. **`.so` 不会自动进 APK**：每次改 Rust 都必须手动 `cp` 到 `app/src/main/jniLibs/arm64-v8a/libbe_afk.so` 再 Gradle。源码包里这个 .so 和 `target/` 已被排除。
7. **Android 10/11（API 29/30）兼容**：`minSdk = 29`。RuntimeShader 模糊要 API 33，`isRuntimeShaderSupported()` 为 false 时：自定义背景仍显示，但 `frost` 置空（卡片/按钮/底栏走实心回退），`frostSurface` / `rememberFrostButtonBackdrop` 不再挂模糊；通知权限只在 API 33+ 请求（低版本直接 `KeepAliveService.start`）；`MANAGE_EXTERNAL_STORAGE` / `isExternalStorageManager()` / `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` 均为 API 30 可用，Android 10 走旧版存储分支；`specialUse` 前台服务类型与权限在低版本被忽略，2 参 `startForeground`（API 29）可用。
8. **公共存储权限**：Android 11+ 写 `/sdcard/BotsFile/` 需要 `MANAGE_EXTERNAL_STORAGE`；Android 10 用 `READ/WRITE_EXTERNAL_STORAGE`（`maxSdkVersion=29`）+ `android:requestLegacyExternalStorage="true"`，`LogPaths.hasPublicAccess(ctx)` 按 `SDK_INT >= R` 分支判断。`BotApp.onCreate` 先应用私有目录，授权回来由 `onActivityResumed → syncLogDir()` 重新同步给内核（内核 `file_log.rs` 的目录已从 `OnceLock` 改成 `RwLock` 才能切换）；Kotlin `FileLog` 每次写都实时算目录，不能缓存旧值。
8. **详细日志默认关闭**：`state.rs::DETAIL_ENABLED` 为 false 时 `be_afk.log` 与 `detail` 桶都不写、`packet_log` 直接 return，避免内存/磁盘爆炸；开开关前有确认弹窗。
9. **时间**：Rust `file_log::now_hms()` 使用 UTC+8 偏移，Kotlin 用系统本地时区；不要在 Rust 里再用 `secs % 86400`（那是 UTC，会慢 8 小时）。
10. **多账号隔离**：
    - Rust 侧所有按名字查 bot 的地方用 `eq_ignore_ascii_case`，避免大小写差异生成重复条目或串日志；
    - Kotlin `BotStore.mirrorNativeLogs` 的 `seenLogs/seenDetail` 已按账号分开（以前是全局 HashSet，两个账号内容相同时会互相吞日志）；
    - 账号挂机设置子页 `key(account.id)` 隔离 `remember` 状态；
    - `ChatStore` 按账号名分目录、分 `lastSeenId`/`sessions`。
11. **消息去重依赖 id**：聊天用全局自增 `CHAT_SEQ` 的 `id` 增量镜像；不要清空或复用 id，否则界面会漏消息。
12. **模糊层上限**：日志/聊天卡片内容过长会导致 GPU 模糊层失效，所以详细日志只展示最近 50 条、聊天最近 20 条、卡片限高 520dp 内部滚动；别同时去掉这些限制。
13. **聊天文件 1 分钟规则**：在线不足 60 秒掉线的会话不生成文件（内存缓冲丢弃）；满 60 秒才落盘；文件内容是当时缓冲 + 后续追加。
14. **`refs/bedrock-rs` 目录位置**：Rust 依赖用相对路径 `../../refs/bedrock-rs/bedrock`，移动/解压源码包时必须保持 `be-afk/` 与 `refs/bedrock-rs/` 的兄弟关系。
15. **背包物品名/贴图来源与差异**：物品数字 ID 在现代 Bedrock 由服务端 `ItemComponentPacket` 下发注册表决定（本工程因 AFK 补丁把它降级成 Unknown(id=162)，由 `bedrock_core.rs::parse_item_registry()` 手解 raw bytes），`state.rs` 优先用动态表；`rust/src/item_names.rs` 的 1.26.70 静态表仅兜底。修改解析脚本后可用日志里的「物品注册表已同步: N 项」确认是否解析成功；解析失败不会断线，只是回退静态表。`assets/inv/items.json` + `assets/inv/icons/` 来自 `Mojang/bedrock-samples v1.26.70.3`（物品/方块贴图 + zh_CN.lang）和 `minecraft-data 1.26.70`（物品列表）；公开分发前请确认这些 Mojang 资源的使用条款，或用自己的资源替换。背包物品格布局按 Bedrock 容器约定：容器 0 槽 0..8 快捷栏、9..35 主背包，容器 120 槽 0..3 为头盔/胸甲/护腿/靴子，容器 119 槽 0 为副手。
16. **背包移动依赖服务端 net id，且必须手写请求字节**：移动/拆分通过 `ItemStackRequestPacket`（容器枚举 12 主背包 / 6 盔甲 / 34 副手 / 59 光标）发送，槽位里的 `raw_id` 必须等于服务端在物品堆里下发的 stack net id，因此：物品包解析必须保留 `net_id`（`MobEquipment` 没带时保留旧值）；一次只发一个请求（连接循环 `inv_queue` 串行），收到 `ItemStackResponsePacket` 再发下一条；响应失败或 2.5 秒超时回滚本地乐观状态。**手写负载必须区分协议**：旧版（≤1001）动作类型 1 字节、槽位 `raw_id` 为 zigzag varint（19 字节 Take）；v2168+ 动作是 `variant varint + legacy_type_id(u8)` 两个相同字节（0/1/2）、槽位 `raw_id` 为 LE i32（25 字节 Take），漏掉 legacy 字节会导致服务端字段错位。统一用 `P::Unknown(id=147)` 发手写字节并走连接层压缩加密；请求 ID 用负奇数（-1/-3/...）。**多版本服务端（如 mcywx.top）的 944 会话**会把旧格式负载透传给 ≥2168 后端导致 `BinaryStream read() incomplete` 断线，外层 `bedrock.rs::spawn` 会检测 `PacketViolationWarningPacket(ItemStackRequest)`/BadPacket 并自动切换新协议重连（优先同服其它账号协议，再按 2259→2225→2193→2169→2168 探测），日志会提示首次断开的那次操作需重新点击。若服务器不启用服务端权威背包（不下发 net id 或拒绝 ItemStackRequest），移动会提示「服务端拒绝背包操作」并回滚，只读展示仍正常。耐久只解析物品牌 NBT 的 `Damage`（`item_data.rs`，无 NBT 回退旧 aux），并且必须按 `ItemComponentPacket` 解析出的名字查 `item_stats::stats_by_name`（不要按数字 ID 判断，否则运行 ID 偏移会让所有物品误显示耐久条），不进行每秒计算，性能开销可忽略。

---

## 6. 验证清单（改完怎么确认生效）

### 6.1 构建产物检查

- [ ] `cargo +1.101.0 build --release --target aarch64-linux-android` 输出 `Finished`。
- [ ] `ls -l android-compose/app/src/main/jniLibs/arm64-v8a/libbe_afk.so` 时间/大小已更新（与 `rust/target/.../libbe_afk.so` 一致）。
- [ ] Gradle `assembleRelease` 成功，产物在 `android-compose/app/build/outputs/apk/release/app-release.apk`。
- [ ] `aapt dump badging app-release.apk | head -1` 里 `versionName/versionCode` 是本次新版本。
- [ ] `unzip -l app-release.apk | grep libbe_afk.so` 存在且大小接近新 `.so`。

### 6.2 设备功能检查（安装后）

- [x] 首次启动先弹出 `FullPageStatement` 使用须知，同意后跳转公共存储授权（Android 11+ 为「所有文件访问」设置页，Android 10 为读写权限弹窗）；授权后「信息 → 主信息页 → 日志目录」显示 `/sdcard/BotsFile/BotsLog`。
- [ ] 底栏 5 页顺序为：信息 / 首页 / 设置 / 日志 / 关于（没有「模块」字样）。
- [ ] 右上角没有旧刷新按钮；仅信息页右上角有悬浮圆形下拉按钮，点开有 主信息页 / 聊天信息 / 坐标信息 / 背包信息。
- [ ] 登录两个账号，各配不同服务器/配置，确认首页卡片状态、在线时长（`HH:mm:ss`，每秒走）各自独立、不串台。
- [ ] 日志页：没有自动刷新；「清除日志」会删除 `/sdcard/BotsFile/BotsLog/` 下文件；「详细日志」默认关，点击先弹「日志内存爆炸?」，「确认」后才写 `be_afk.log`；「疑问」弹窗包含新路径与第五条聊天文件说明。
- [ ] 打开详细日志后：时间戳与手机本地时间一致（东八区，不再差 8 小时）；`be_afk.log` 里出现的 TextPacket 为翻译后的可读文本。
- [ ] 背包信息页：点按物品只选中（黄框 + 已选中提示），再点其他格子——有物品则整格互换、空格则移动；再点已选格取消。长按可堆叠物品拆出一半（悬浮物品跟手、目标格黄框），滑到目标格松手完成移动，松手在源格/外部保持手持；拆完后点目标格可移动；手持时有「手持物品」条与「放回」按钮。只有工具/武器/盔甲等真正有耐久的物品显示耐久条（圆石/石头等不能有），详情显示「耐久度 X / Y」与位置/数量上限。切换账号时旧物品图标先卸载再加载新账号图标；点击物品不应导致 bot 掉线（状态变 connecting）。
- [ ] 聊天页：
  - 第一张卡片点击可切换在线账号（下拉项只含在线账号）；
  - 输入卡片在「切换卡片」与「聊天内容卡片」中间，有磨砂模糊；右侧是灰色/绿色「发送」悬浮键（不是清除键），输入内容点击发送后清空，目标为当前查看账号；
  - 聊天内容卡片第一行是高亮「聊天记录文件存放于…/<时间>.log」，后面严格是按时间正序的最新 20 条（旧在上、新在下）；
  - 进服消息显示为 `XX 加入了游戏` / `XX 离开了游戏`，不再出现 `%multiplayer.player.*` 和 `§` 颜色码；
  - 含「正在领地」的消息在聊天卡片和详细日志里都不出现；
  - 成功进服满 1 分钟：`/sdcard/BotsFile/ChatMessages/<账号名>/` 出现以时间命名的 `.log` 文件，内容持续追加；不足 1 分钟掉线不产生文件。
- [ ] 坐标页：
  - 第一张卡片是下拉切换在线账号（同聊天页样式）；
  - 第二张卡片「全部玩家位置」列出 bot 自己与服务器发来的其他玩家，显示真实名字 + `X/Y/Z`；服务器发 `PlayerListPacket` 后不再显示「未知玩家」。
- [ ] 背包页：
  - 信息页下拉切到「背包信息」，第一张卡片可切换在线账号；
  - 面板为原版灰色背包样式：上方 4 格盔甲 + 1 格副手（空位有对应底图），中间 3×9 主背包，底部 9 格快捷栏（当前选中格有原版高亮框）；
  - 物品显示原版贴图与堆叠数量（>1 时右下角白字），无贴图物品显示 `?`；
  - 点击任意物品格出现选中边框，下方「物品信息」卡片显示中文名、`物品名`、`ID : 数据值`、数量；
  - 日志里首次同步时有「物品注册表已同步: N 项」「背包内容已同步: N 格有物品」提示（需服务器下发对应包；`ItemComponentPacket` 在详细日志里显示为 `ItemComponentPacket(物品注册表, N 字节)` 属正常）。
- [ ] 聊天长内容/日志很多时，卡片仍保持模糊（不失真/不失效）。
- [ ] 多账号同线时，日志与聊天均带各自账号前缀/分目录，未出现 A 的数据出现在 B 的情况。

### 6.3 日志文件检查命令

```bash
adb shell ls -l /sdcard/BotsFile/BotsLog/
adb shell tail -n 50 /sdcard/BotsFile/BotsLog/app_debug.log
adb shell tail -n 50 /sdcard/BotsFile/BotsLog/be_afk.log      # 需开启详细日志
adb shell ls -lR /sdcard/BotsFile/ChatMessages/
adb logcat -d -s be_afk be_afk_auth AndroidRuntime | tail -n 100
```


---

## 0.9.47 / versionCode 59（经验值卡片 + 登录凭证静默刷新）

- **经验值链路（Rust）**：`state.rs` 新增 `PlayerExp`（`level` / `progress`，默认 `None`）并挂到 `BotInfo.player_exp`；`bedrock_core.rs` 处理 `UpdateAttributesPacket`，只接受 `target_runtime_id == runtime_id` 的 bot 自身属性，解析 `minecraft:player.level`（兼容 `player.level`）与 `minecraft:player.experience`（兼容 `player.experience`）；`StartGamePacket` 与离开 Online 时清空旧经验；`runtime.rs` 的 `inventory_json` 增加 `exp_level`、`exp_progress` 字段；`add_bot` 替换同账号时保留 `player_exp`。
- **经验值卡片（Kotlin）**：`BotModels.kt` 的 `InvSnapshot` 解析 `exp_level` / `exp_progress`，`expTotal` 按原版经验曲线计算（升级所需：0-14 级 `2L+7`、15-29 级 `5L-38`、30 级起 `9L-158`；累计：≤16 级 `L²+6L`、17-31 级 `2.5L²-40.5L+360`、≥32 级 `4.5L²-162.5L+2220`）；`InventoryPage.kt` 在切换账号卡片与背包 UI 之间新增 `Group(Strings.experienceTotal)`，显示等级、百分比、总数值；`LaunchedEffect(current, active, foreground)` 驱动 150ms 轮询，切到其他信息卡片（`infoTab` 变化）/其他页面（`selected != 0`）或退后台（`AppVisibility.visible` 为 false）即取消并清空 `invSnap`，回来重载；`MainActivity.InfoPage` 增加 `active` 参数传入。
- **登录凭证静默刷新**：`OnlineCreds.kt` 的 `fromSerialized` 改为反序列化后对 `minecraftCertificateChain` 与 `minecraftMultiplayerToken` 调用 `upToDate`，过期时由 MinecraftAuth 自动使用保存的 refreshToken 完成 MSA→Xbox→Minecraft 换链，未过期直接用缓存；`ExtractionResult` 增加 `updatedSerialized` / `refreshed`；`AccountStore.updateSerialized` 回写新会话；`BotStore.refreshCredentials` + `pushBot(ctx, account, cfg)` 在启动/全部上线前自动静默刷新；账号设置页进入时自动刷新一次，并新增「刷新登录凭证」`ArrowPreference` 手动入口。
- **多语言**：`Lang.kt` 增加经验卡片与刷新登录凭证的四语言文案（zh-CN / zh-TW / zh-HK / en-US）。
- **验证**：Rust `cargo +1.101.0 check --target aarch64-linux-android` 通过，release `libbe_afk.so`（34M，已拷入 `jniLibs/arm64-v8a`）；Gradle `assembleRelease` 通过，APK `0.9.47 / versionCode 59`。


---

## 0.9.48 / versionCode 60（更换 u.png 图标）

- 解压用户上传的 `u.zip`，核对文件名为 `u.png`（600×600 RGB，绿色/棕色像素底 + 白色终端提示符），按要求替换应用图标；
- 图标资源改名为新的 `@mipmap/ic_launcher_u`：`mipmap-*/ic_launcher_u.png` 为 48/72/96/144/192 传统图标，`mipmap-*/ic_launcher_u_foreground.png` 为 108dp 画布中央 90dp 前景（透明背景），`mipmap-anydpi-v26/ic_launcher_u.xml` 使用背景色 `#86D562`（取自 u.png 左上角绿色 #86D562），Manifest `icon`/`roundIcon` 同步指向新资源；删除上一版 `ic_launcher_mcbe*` 资源；
- 版本迭代：`0.9.47 / 59` → `0.9.48 / 60`，README 与三份文档同步更新；功能无改动，精简版源码仍去除签名与 keystore；
- 验证：Gradle `assembleRelease` 通过，APK `0.9.48 / versionCode 60`。


---

## 0.9.49 / versionCode 61（NetherNet 传输支持与自动协议/MOTD 识别）

- **根因**：Minecraft Bedrock 26.60（1.26.60）起客户端改为强制 NetherNet（HTTPS/HTTP 信令 + WebRTC/UDP 媒体），旧 RakNet 不再可用。用户服务器 `mc.u4265364.nyat.app:11749` 的 `https://.../v1/join` 返回 `{"name":"MC-1.26.60","protocol":2225,...}`，原内核只走 RakNet 必然 10 秒超时 `Client Error: Connection Failed`；
- **修复**：
  - `rust/Cargo.toml` 为 `bedrock` 开启 `network-nethernet-tokio`，新增 `nethernet-tokio 0.1.1`、`rustls 0.23`；
  - `bedrock_core.rs` 的 `run_once/run` 增加 NetherNet 分支：使用 `HttpSignaling + NetherClient::connect_with`（HTTPS 优先）与 `NetherNetConnection::accepted` 构造 `Connection<P>`，`ClientData.ServerAddress` 使用 `https://host:port:port` 格式；
  - `bedrock.rs` 新增 `probe_nether(host, port)`：并发探测 `https://host:port/v1/join` 与 `http://.../v1/join`，识别 NetherNet 服务端并从 MOTD 自动取服务端协议（如 2225/1.26.60），解决默认 1.26.70/2259 配置连 1.26.60 服务端的协议不匹配；老协议/非 NetherNet 服务器回退原 RakNet；
  - 首次探测定时 4 秒，NetherNet 建链超时 25 秒；日志新增「检测到 NetherNet 服务端 …」「按服务端协议 2225 自动切换」「使用 NetherNet（https 信令）建立连接」；
- **依赖/许可**：`THIRD_PARTY_LICENSES.md` 增加 NetherNet/WebRTC (`nethernet`, `nethernet-tokio`, `rtc`) Apache-2.0 / MIT 条目；
- **版本**：`0.9.48 / 60` → `0.9.49 / 61`；`Cargo.lock` 同步更新；精简版源码仍去除签名与 keystore。


---

## 0.9.50 ~ 0.9.61 / versionCode 62 ~ 73（1.26.50~1.26.70 真机登录与 NetherNet 修复、首次启动须知；详细过程见 `BE挂机Bot_开发与修复全记录.md` 6.19~6.29 / 9.2.22~9.2.32）

- **0.9.50~0.9.54 登录链**：`ClientData` 对齐 Android 官方字段（`device_os = 1` 等）；客户端升级到 1.26.52+ 的仅 Token 登录信封；NetherNet 信令 `a=identity` 携带真实 MultiplayerToken（与登录同一把 P-384 私钥签名、`idp.domain` 为 token issuer）；`ServerAddress` 改为 NetherNet URL 格式；`nethernet` 以 vendor 方式接入并修复服务端 `ServerToClientHandshake` 保持明文。
- **0.9.55~0.9.56 协议/传输**：`ServerIdConflict`（同账号已有会话）识别并提示、重连间隔改为 30s；NetherNet 收到握手包不再启用 Bedrock 层加密。
- **0.9.57 探测与协议反推**：`probe_nether` 对 `/v1/join` 任意 2xx（含真 BDS 的 200 空 body）都判定为 NetherNet；`NetworkSettings` 前收到 `LoginFailedServerOld/ClientOld` 时按方向自动轮试其它协议并记住成功协议（`proto_override` + `server_proto`）。
- **0.9.58 可观测性**：日志首行打印 `BE挂机Bot v0.9.58 开始连接 host:port（协议 N）`；探测失败带 `HTTPS/HTTP 超时/无法连接/状态码` 明细；端口有 HTTP 响应但非 2xx 时 RakNet 失败后自动兜底尝试 NetherNet HTTP → HTTPS。
- **本地验证结论**：BDS 1.26.60.6（`transport=nethernet`）`GET /v1/join` 为 `200` 空 body，App 同款探测/NetherNet 建连/登录链路可用；另将本地 BDS 切到 `transport=raknet` 时 App 同款 RakNet 客户端 11ms 握手成功（仅验证客户端实现，1.26.60 BDS 官方只支持 NetherNet）。
- **源码分发（0.9.58 起）**：`be-afk-source-full-0.9.61.tar.gz`（`be-afk/` + `refs/bedrock-rs/`，保留原调试 keystore）与 `be-afk-source-norefs-0.9.61.tar.gz`（仅 `be-afk/`，已移除 `android-compose/beafk.keystore`、`app/build.gradle.kts` 的 `signingConfigs` 块与 `signingConfig` 赋值，release 产出未签名 APK；需自行配置签名，refs 需按 3.1.1 获取）。`refs/bedrock-rs` 相对上游的改动见 `refs内核改动说明.md`（补丁 `patches/bedrock-rs-afk.patch`，2026-12-27 复核与当前 refs 完全一致）。
- **0.9.59~0.9.61 首次启动使用须知**：`MainActivity.kt` 使用 COUI 原生 `OverlayDialog` + `DialogButtonBar`（放在 `App()` 的 Scaffold 内容层，与其它 COUI 弹窗一致）在首次启动时弹出权限说明、禁止使用刚注册 Microsoft 账号登录（建议注册 2~3 个月后再用）与免责声明；`不同意并退出`、返回键、点对话框外部关闭（`onDismissRequest`）均视为不同意，调用 `exitApp()`（`finishAndRemoveTask()` + `exitProcess(0)`）退出；「同意并前往授权」写入 `UiPrefs.acceptStatement`（`SharedPreferences("ui")` 的 `statement_accepted`）后调用 `openStoragePermissionPageIfNeeded()` 跳转/申请存储权限。原本启动即申请权限的逻辑改为仅已同意用户启动时按未授权情况触发；已同意用户不再弹窗。文案位于 `Lang.kt` 的 `statementTitle/statementContent/statementAgree/statementDisagree`（四语言）。历程：0.9.59 COUI `FullPageStatement` 全屏页 → 0.9.60 系统 `AlertDialog` → 0.9.61 改回 COUI 原生 `OverlayDialog`。版本 `0.9.58 / 70` → `0.9.61 / 73`。
