# refs 内核源码改动说明（bedrock-rs fork）

> 核对基准：2026-12-25，`refs/bedrock-rs` 当前源码。
> 自研 Rust/Kotlin 全部改动与协议 Bug 修复综合手册见 `维护者完全指南_改动清单与协议Bug修复.md`。
> 本文只记录第三方协议层（`refs/bedrock-rs`）相对原版的改动；`be-afk/rust`、`be-afk/android-compose` 属于自研工程，不在本文范围。
> 上游项目：`https://github.com/bedrock-crustaceans/bedrock-rs`（Apache-2.0，原 `LICENSE` / `NOTICE` 保留）。

## 零、怎么给上游原版打上这些改动（精简包没有 refs 时）

完整版源码包（`be-afk-source-full-0.9.78.tar.gz`）已带打好补丁的 `refs/bedrock-rs`；**精简包（`be-afk-source-norefs-0.9.78.tar.gz`）只有 `be-afk/`（且已移除 keystore 与 release 签名配置），需按下面先准备 refs**（保持 `<项目根>/be-afk` 与 `<项目根>/refs/bedrock-rs` 同级）：

```bash
cd <项目根>
mkdir -p refs
git clone https://github.com/bedrock-crustaceans/bedrock-rs.git refs/bedrock-rs
git -C refs/bedrock-rs apply "$(pwd)/be-afk/patches/bedrock-rs-afk.patch"
```

- 补丁文件：`be-afk/patches/bedrock-rs-afk.patch`（相对 2026-12-25 上游提交 `1b47239` 生成，`git apply --check` 已验证可干净应用；共 39 个文件，含新增 `skip_nbt.rs` 与 `v662/src/types/serialized_skin.rs`）。
- 若上游已更新导致 `git apply` 冲突：先试 `git -C refs/bedrock-rs apply -3 <patch>`；仍失败则按本文手工修改（A 类可运行 `be-afk/rust/patch_skip_packets.py --apply`，B 类按下表逐项改）。
- 也可从完整版源码包直接拷贝 `refs/bedrock-rs`。
- 不想保留本地 path 依赖时：把补丁推到自己的 bedrock-rs fork，再把 `be-afk/rust/Cargo.toml` 的 `bedrock = { path = "../../refs/bedrock-rs/bedrock", ... }` 改成 `git = "你的 fork 地址"`；须保留上游 `LICENSE` / `NOTICE`。

## 一、改动范围概览

`refs/bedrock-rs` 的改动全部是为了规避依赖链 `nbtx + facet-core 0.50.0-rc.7` 对 NBT 字段反射反序列化时的宽指针崩溃，分两类：

| 类别 | 内容 | 位置 |
|---|---|---|
| A. 解码层整帧跳过裸 NBT 包 | `LevelEventGenericPacket`、`EditorNetworkPacket`、`ItemComponentPacket`、`JigsawStructureDataPacket` 不再解析 NBT，整帧吞成 `UnknownPacket` | 9 个版本的 `generated.rs`（v924/v944/v975/v1001 + v2168/v2169/v2193/v2225/v2259，每版本 4 处，共 36 处） |
| B. `SkipNbt` 占位类型 | 新增 `bedrock_network_core::SkipNbt`；把各版本包里挂机用不到的 NBT 字段类型从 `nbtx::Value` / `HashMap<..., nbtx::Value>` 换成 `SkipNbt` | `crates/network/core/src/skip_nbt.rs`、`core/src/lib.rs` 及 26 个版本 packet/enum 文件 |

> 说明：`refs/bedrock-rs` 目录内不含 `.git`，无法再给出 `git diff --stat` 行数；下面按当前源码中实际引用位置逐项列出（`grep -rl SkipNbt` 共 27 个 `.rs` 文件含新增的 `skip_nbt.rs` 本身）。

## 二、A 类：`generated.rs` 解码层跳过 NBT 包

每个版本 `crates/network/versions/<版本>/src/generated.rs` 里，4 个包的反序列化分支从「解析 NBT 树」改成「`read_to_end` 吞掉整帧 → 返回 `UnknownPacket { id, buf }`」：

| 包 ID | 包名 | 原字段 | 处理 |
|---|---|---|---|
| 124 | `LevelEventGenericPacket` | `event_data: nbtx::Value` | 整帧吞成 `Unknown`，不解析 NBT |
| 190 | `EditorNetworkPacket` | `binary_payload: nbtx::Value` | 同上 |
| 162 | `ItemComponentPacket` | `component_data: nbtx::Value` | 同上 |
| 313 | `JigsawStructureDataPacket` | `jigsaw_structure_data_tag: nbtx::Value` | 同上 |

覆盖版本：`v924`、`v944`、`v975`、`v1001`、`v2168`、`v2169`、`v2193`、`v2225`、`v2259`（共 9 个版本 × 4 包 = 36 处）。

### 改动前（原版形态示例）
```rust
match <<V2168 as ProtoVersionPackets>::EditorNetworkPacket as ProtoCodec>::deserialize(stream, ) {
    Ok(pk) => V2168::EditorNetworkPacket(Box::new(pk)),
    Err(err) => { /* 返回 InvalidPacket 错误 */ }
}
```

### 改动后（补丁形态示例）
```rust
// AFK patch: this packet carries a bare nbtx::Value; the nbtx/facet
// 0.50.0-rc.7 reflect decoder panics on its wide pointer. The AFK shell
// never uses this payload, so swallow the whole frame as Unknown instead
// of decoding the NBT tree.
let mut buf = Vec::new();
stream
    .read_to_end(&mut buf)
    .map_err(|e| /* InvalidPacket 错误，沿用原包名/包 ID */)?;
V2168::Unknown(
    Box::new(bedrock_network_core::UnknownPacket {
        id: <<V2168 as ProtoVersionPackets>::EditorNetworkPacket as Packet>::ID,
        buf: buf.into_boxed_slice(),
    }),
)
```

## 三、B 类：新增 `SkipNbt` 占位类型并替换 NBT 字段

### 3.1 新增文件与导出

- 新增 `crates/network/core/src/skip_nbt.rs`：

```rust
//! Placeholder type for NBT packet fields the AFK shell never reads.
//!
//! Many packets carry `HashMap<String, nbtx::Value>` / `nbtx::Value` fields.
//! Deserialising those reflects into the recursive `nbtx::Value` enum, which
//! facet-core 0.50.0-rc.7 cannot materialise (it panics with
//! "as_mut_byte_ptr called on wide pointer"). `SkipNbt` opts into
//! `allow_unknown_fields`, so nbtx parses and *discards* the whole compound
//! with its manual parser instead of reflecting `Value`, while consuming the
//! exact same bytes from the stream.

use facet::Facet;

#[derive(Facet, Clone, Debug, Default)]
#[facet(nbtx::allow_unknown_fields)]
pub struct SkipNbt;
```

- `crates/network/core/Cargo.toml` 的 `[dependencies]` 增加：
```toml
facet.workspace = true
```

- `crates/network/core/src/lib.rs` 增加：
```rust
mod skip_nbt;
pub use skip_nbt::*;
```

### 3.2 各版本替换为 `SkipNbt` 的字段

| 版本目录 | 文件 | 原 NBT 字段（改为 `bedrock_network_core::SkipNbt`） |
|---|---|---|
| v662 | `packets/start_game.rs` | `player_property_data`、`block_definition`（`BlockProperty`） |
| v662 | `packets/sync_actor_property.rs` | `property_data` |
| v662 | `packets/level_event_generic.rs` | `event_data` |
| v662 | `packets/editor_network.rs` | `binary_payload` |
| v662 | `packets/item_component.rs` | `component_data` |
| v662 | `packets/add_volume_entity.rs` | `components` |
| v662 | `packets/available_actor_identifiers.rs` | `actor_info_list` |
| v662 | `packets/biome_definition_list.rs` | `biome_definition_data` |
| v662 | `packets/block_actor_data.rs` | `actor_data_tags` |
| v662 | `packets/position_tracking_db_server_broadcast.rs` | `position_tracking_data` |
| v662 | `packets/structure_data_response.rs` | `structure_nbt: Option<SkipNbt>`，读取改为 `nbtx::from_varint_bytes::<bedrock_network_core::SkipNbt>(stream)` |
| v662 | `packets/update_equip.rs` | `data_tags` |
| v662 | `packets/update_trade.rs` | `data_tags` |
| v662 | `enums/data_item_type.rs` | `NBT(#[nbt] bedrock_network_core::SkipNbt) = 5` |
| v712 | `packets/editor_network.rs` | `binary_payload` |
| v712 | `packets/jigsaw_structure_data.rs` | `jigsaw_structure_data_tag` |
| v776 | `packets/start_game.rs` | `player_property_data`、`block_definition` |
| v776 | `packets/item_component.rs` | `component_data` |
| v827 | `packets/start_game.rs` | `player_property_data`、`block_definition` |
| v898 | `packets/start_game.rs` | `player_property_data`、`block_definition` |
| v924 | `packets/start_game.rs` | `player_property_data`、`block_definition` |
| v944 | `packets/start_game.rs` | `player_property_data`、`block_definition` |
| v1001 | `packets/start_game.rs` | `player_property_data`、`block_definition` |
| v2168 | `packets/start_game.rs` | `player_property_data`、`block_definition`（`BlockProperty`） |
| v2168 | `enums/data_item_type.rs` | 手写 codec 的 `NBT(bedrock_network_core::SkipNbt)` 变体 |
| v2259 | `packets/start_game.rs` | `player_property_data`（`block_definition` 复用 v2168 的 `BlockProperty`，已由 v2168 覆盖） |

> v2169 / v2193 / v2225 的 `StartGamePacket` / NBT 字段复用 v2168 或 v2259 的定义，不需要重复改文件；它们自己的 `generated.rs` 由 A 类补丁覆盖。

### 3.3 旧协议 `SerializedSkin` 线格式修正（0.9.33，非 NBT 崩溃相关）

文件：`crates/network/versions/v662/src/types/serialized_skin.rs`（被 v662~v1001 共用，即 1.26.00~1.26.30 实际使用；v2168+ 用各自的新版皮肤结构，不受影响）。

对照真实 1.21.80~1.26.30 皮肤线格式（minecraft-data `Skin` 定义），上游原版有两处不一致，导致 `PlayerListPacket (id=63)` 整包解码失败（表现为先于 bot 进服的玩家名字全是「未知玩家」）：

| 位置 | 原版 | 修正后 |
|---|---|---|
| `SerializedSkinAnimationFrame.animation_expression` | `V::AnimationExpression`（u32 LE 枚举） | `f32`，`#[endianness(le)]`（线上是 `lf32`） |
| `PieceTintColorsEntry` | `piece_type` + `piece_tint_color: String` | `piece_type` + `colors: Vec<String>`，`#[vec_repr(u32)] #[vec_endianness(le)]`（li32 个数的字符串数组） |

`PlayerListPacket` 本身字段顺序（`type u8` + `records_count` varint + 每条 uuid/unique id/name/xuid/platformChatId/buildPlatform/Skin/teacher/host/subclient/color + verified bool 数组）与上游 v800 定义一致，未改。

> 0.9.33 重新生成 `patches/bedrock-rs-afk.patch` 时包含了这处改动。

## 四、为什么打这些补丁

- 真机崩溃栈指向 `LevelEventGenericPacket` / `JigsawStructureDataPacket` / `StartGamePacket` 等反序列化：`facet_reflect::Partial::set::<nbtx::Value>` → `nbtx::de::read_value_leaf` → 宽指针断言 `as_mut_byte_ptr called on wide pointer`；第一次 panic 后析构二次 panic 成 double panic → SIGABRT。
- 根因是依赖链 `nbtx(git)` + `facet-core 0.50.0-rc.7`（预发布版）对 `nbtx::Value` 递归枚举反射反序列化的宽指针 bug。凡是结构体字段里带 NBT 反射的包都会触发，因此分两步规避：
  1. `generated.rs` 中裸 `nbtx::Value` 且整帧不用的 4 个包直接吞成 `Unknown`（A 类）；
  2. 其他包（含 `HashMap<String, nbtx::Value>`、`BlockProperty`、`DataItemType::NBT` 等）把字段换成只消费字节、不反射 `Value` 的 `SkipNbt`（B 类）。
- 挂机保活用不到这些 NBT 载荷（属性、方块定义、结构模板、装备/交易 tag 等），跳过不影响登录、进服、心跳、聊天、坐标、玩家列表等现有功能。

> 状态：编译通过，真机已不再因上述 NBT 包 SIGABRT（后续若新协议版本或新包再次出现同一 panic，按 B 类方式把对应 NBT 字段替换成 `SkipNbt` 即可）。
>
> 2026-12-27 复核：`patches/bedrock-rs-afk.patch` 共 39 个文件，对当前 `refs/bedrock-rs` 反向 `git apply -R --check` 通过（补丁与 refs 当前源码完全一致）；A 类 `AFK patch` 在 9 个 `generated.rs` 共 36 处；B 类 `SkipNbt` 出现在 27 个 `.rs` 文件（含新增的 `skip_nbt.rs`）；当前 refs 自 2026-12-25 起未再修改，无需新增补丁。

## 五、没有改动的部分

- bedrock-rs 的握手、登录、RakNet 传输、压缩/加密、其余协议包代码均保持原版。
- 旧协议 924 / 944 / 975 / 1001 已在 0.9.29 重新适配：改动在自研工程（`rust/Cargo.toml` 增加 feature、`bedrock.rs` 新增 `version_mod_old!` 与 spawn 分支、`bedrock_core.rs` 抽出资源包响应/玩家位置构造 helper）；refs 内补充了旧版 `generated.rs` 的 A 类补丁、`start_game.rs` 的 `SkipNbt`（见上表）以及 0.9.33 的 `v662/serialized_skin.rs` 线格式修正（见 3.3），没有残留已回退的旧临时改动。
- 自研工程里的 `be-afk/rust/patch_skip_packets.py` 同步更新为 4 个包（LevelEventGeneric / EditorNetwork / ItemComponent / JigsawStructureData），只负责 A 类 `generated.rs` 的补丁；B 类 `SkipNbt` 是直接改在源码里的，不由脚本生成。

## 六、复跑与回退

### 复跑 A 类补丁（generated.rs）
```bash
cd be-afk/rust
python3 patch_skip_packets.py            # 干跑统计命中处数（9 版本 × 4 包）
python3 patch_skip_packets.py --apply    # 写入 5 份 generated.rs
```
> 注意：脚本只处理 A 类 4 个包；如果 `generated.rs` 已经被打过补丁，干跑命中数会是 0（原形态正则不再匹配）。

### 恢复第三方原版
```bash
cd refs/bedrock-rs
# 若目录保留了 .git：
git checkout -- crates/network/versions/{v2168,v2169,v2193,v2225,v2259}/src/generated.rs
```
B 类需要手工回退：删除 `core/src/skip_nbt.rs` 及其在 `core/src/lib.rs` 的两行导出，再把上表所有 `SkipNbt` 字段还原为原 `nbtx::Value` / `HashMap<String, nbtx::Value>` 类型（`structure_data_response.rs` 还原 `Option<nbtx::Value>` 与对应解码）。
> 注意：恢复原版后，真机收到这些 NBT 包会重新触发 facet/nbtx 宽指针崩溃，不建议在真机上回退。

## 七、协议版本与补丁对应

| 协议号 | MC 版本 | A 类 generated.rs | B 类 SkipNbt |
|---|---|---|---|
| 924 | 1.26.0 | ✅ | ✅ start_game / 复用 v662 |
| 944 | 1.26.10 | ✅ | ✅ start_game / 复用 v662 |
| 975 | 1.26.20 | ✅ | ✅（StartGame 复用 v944，已含 SkipNbt） |
| 1001 | 1.26.30 | ✅ | ✅ start_game / 复用 v662 |
| 2168 | 1.26.40 | ✅ | ✅ start_game / DataItemType |
| 2169 | 1.26.45 | ✅ | 复用 v2168 |
| 2193 | 1.26.50 | ✅ | 复用 v2168 |
| 2225 | 1.26.60 | ✅ | 复用 v2168 / v2259 |
| 2259 | 1.26.70 | ✅ | ✅ start_game（BlockProperty 复用 v2168） |
| 662~898 | 更早版本（未启用） | — | ✅ 对应 packet / enum 字段 |

全部 1.21.0~1.21.130 与 1.26.0~1.26.70 正式版（685/686/712/729/748/766/776/786/800/818/819/827/844/859/898 + 924/944/975/1001/2168/2169/2193/2225/2259）均已启用；旧 4 个版本的 `generated.rs` 已补 A 类补丁，StartGame 的 NBT 字段由 v924/v944/v1001 自身 `start_game.rs` 的 `SkipNbt` 覆盖（975 复用 v944 类型）。**1.21 全系（0.9.76 新增）不需要额外 refs 补丁**：这些版本目录里的包类型几乎全部复用已打过 `SkipNbt` 的 v662/v712/v776/v827/v898 定义，目录内无裸 `nbtx::Value`；其中 1.21.0~1.21.50 `ItemComponentPacket` 无 runtime_id 字段、名称+NBT 复用 v662 `SkipNbt` 结构，1.21.20+ 背包响应/槽位引用复用 v712 `FullContainerName` 定义。

## 八、0.9.73~0.9.78 与 refs 的边界（自研 Rust 内核改动另见说明）

- **结论：0.9.73 ~ 0.9.78 期间 `refs/bedrock-rs` 没有任何新增改动，`be-afk/patches/bedrock-rs-afk.patch` 也保持不变。** 这些版本涉及的协议能力（`CommandRequestPacket`、`MobEquipmentPacket`、`InteractPacket`、`ServerBoundLoadingScreenPacket`、`RespawnPacket`、`PlayerAuthInputPacket` 三种布局、`MovePlayerPacket`、`PlayerHotbarPacket`、`PlayerLocationPacket`、`PlayerListPacket`、`ClientData` 皮肤字段、`NetworkItemStackDescriptor` 各版本 V2、v685~v898 全部包类型）均直接使用 refs 现有定义；精简包仍按本文零章「克隆上游 + `git apply patches/bedrock-rs-afk.patch`」准备 refs 即可，无需额外补丁或手工步骤。
- 0.9.78 修复发送指令被踢也没有改 refs：1.21.130 起 `CommandRequestPacket.version` 是字符串，1.26.x BDS 只接受 `"latest"`，因此在自研内核 `bedrock.rs` 三处构造中把 `version` 改为 `"latest".to_string()`（`refs` 中 `CommandRequestPacket` 字段本身正确，无需修改）。
- 0.9.77 修复 1.21.90 `NotAuthenticated` 也没有改 refs：由于 `bedrock-rs` 的 `ClientData` 按 1.26 建模，1.21 系需要不同的 JSON 字段集合，因此改为在自研内核 `bedrock_core.rs` 里做版本化序列化（`prepare_client_data_121` + `client_data_json`：`<924` 补 `IsEditorMode`、移除 1.26 字段、合法 `SelfSignedId`/`PlayFabId`，`<818` 补 `ThirdPartyNameOnly`，`>=844` 去 `PlayFabId`）。**切勿为此回改 refs 的 `ClientData` 结构**，否则会破坏已真机验证的 1.26 系；保持 refs 补丁不变即可。
- 0.9.76 的 1.21 全系适配改动全部在自研工程：`rust/Cargo.toml` 增加 15 个 `protocol-v*` feature；`rust/src/bedrock.rs` 新增 `version_mod_121!` 与 helper 宏、三代槽位编码与两个单测；`rust/src/bedrock_core.rs` 增加登录信封三段分界与 `jwt_header_x5u`/`login_request_bytes`/`online_certificate_chain`；Kotlin 列表/映射/文案同步。
- 这三个版本的自研 Rust cdylib 内核（`be-afk/rust`）改动如下（不属于 refs 补丁；完整细节见 `HANDOFF.md` 附录 A 与 `BE挂机Bot_开发与修复全记录.md` 6.44）：
  1. **0.9.73 `/` 指令**：`bedrock.rs` 两套版本宏新增 `make_command_packet(command, player_unique_id)`，构造 `v898::CommandRequestPacket`（`CommandOriginType::Player`、随机 UUID、空 request_id/version、`internal=false`、`player_id=runtime_id`）；`bedrock_core.rs` 的 `Cmd::Chat` 按 `/` 前缀分流，`Cmd::Command` 自动补 `/`。
  2. **0.9.74 史蒂夫皮肤/ClientData**：新增 `rust/assets/steve_skin.rgba`、`skin_geometry.json`、`skin_resource_patch.json`；`steve_skin_fields()` 缓存 Base64；`apply_steve_skin` 写入 64×64 RGBA、完整 geometry、`skin_geometry_version=Base64("0.0.0")`、resource patch、UUID `SkinId`、`arm_size="wide"`，清空披风/Persona；`apply_android_client_data` 在线/离线统一按 Android ClientData 填充（`DeviceOS=1`、`SAMSUNG SM-S918B`、Touch 输入、`ui_profile=1`、`platform_type=1`、`graphics_mode=1`、`max_view_distance=22`、`memory_tier=4`、`en_GB`、`compatible_with_client_side_chunk_gen=true`）。
  3. **0.9.74 手持物品同步**：四个背包宏新增 `make_mob_equipment`/`make_mouse_over_nothing`（`InteractPacket` 的 `InteractUpdate`=4 即 `MouseOverEntity`，目标 0）；`sync_held_item` 在槽位/内容变化或强制时先发 Interact（槽位或 item.id 变化）再发 MobEquipment；服务端自身 MobEquipment 置基线防回声；`PlayerHotbarPacket` 更新选中格并强制同步。
  4. **0.9.75 手持选择格**：`Cmd::SelectHotbar { slot: u32 }`，Rust clamp 0~8、更新 `selected_hotbar` 并立即 `sync_held_item(force=true)`；Kotlin 背包页经验卡片下方 COUI `TextField` 限制单个 1~9 并发送该指令。
  5. **0.9.74 无法被攻击开关**：`BotConfig.fix_attackable`（默认 false，Kotlin 开关默认开启=不修复，持久化 `bot_options/unattackable`）；开启修复时 StartGame 走 `ServerBoundLoadingScreenPacket(Start/End)` + `SetLocalPlayerAsInitialized`，`PlayerAuthInput` 按旧/新协议补 `BlockBreakingDelayEnabled`/`VerticalCollision`/`HandleTeleport`（旧版位 48/50/37）、站立速度 `(0,-0.0784,0)`、Screen 模式、Touch 交互、视线向量，`MovePlayer` 自身传送置 `teleport_pending`，`Respawn` 状态机按 `ClientReadyToSpawn`→`PlayerAction(Respawn)` 处理（手写 packet id 36 负载兼容 v2259）。
