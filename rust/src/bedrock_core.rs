// Shared Bedrock connect / login / keep-alive implementation.
//
// Included by `bedrock.rs` once per protocol version. The enclosing `mod`
// defines `type P = <concrete version type>` and supplies any per-version
// `use` imports it needs. When online identity credentials are present it logs
// in with an authenticated (Microsoft) identity; otherwise it falls back to a
// self-signed offline identity.
//
// Keep-alive scope for this stage: finish login, answer the mandatory
// resource-pack / chunk-radius / spawn handshake, then just read packets and
// hold the connection. No walking, no world state.

use crate::state::{self, AuthCreds, Cmd, Status};
use crate::android_log;
use super::make_https_client;
use base64::Engine as _;
use base64::engine::general_purpose::{STANDARD as B64, URL_SAFE_NO_PAD as B64URL};
use bedrock::auth::{ClientData, Header, encode_es384, encode_public_key};
use bedrock::network::login::{ClientIdentity, NetworkSettings};
use bedrock::network::tokio::{Client, Connection};
use bedrock::network::tokio::transport::{NetherNetConnection, TransportLayerConnection};
use bedrock::protocol::v662::enums::{PlayStatus, PlayerRespawnState};
use bedrock::protocol::v662::packets::{
    ClientToServerHandshakePacket, LoginPacket, RequestChunkRadiusPacket,
    RequestNetworkSettingsPacket, RespawnPacket, SetLocalPlayerAsInitializedPacket,
};
use bedrock::protocol::v662::types::ActorRuntimeID;
use bedrock::protocol::ProtoVersion;
use nethernet_tokio::{ConnectionConfig, HttpSignaling, NetherClient, ServerIdentity, Timeouts};
use p384::SecretKey;
use std::net::ToSocketAddrs;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, OnceLock};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tokio::sync::mpsc::UnboundedReceiver;

type BoxErr = Box<dyn std::error::Error + Send + Sync>;

const PROTOCOL: i32 = P::PROTOCOL_VERSION.cast_signed();

/// 史蒂夫皮肤上传字段（64×64 RGBA 原始像素 + 完整 humanoid 几何 JSON + resource patch）。
/// 所有协议版本的 Login ClientData 共用这一套；用 OnceLock 缓存 Base64，避免重复编码。
fn steve_skin_fields() -> &'static (String, String, String) {
    static FIELDS: OnceLock<(String, String, String)> = OnceLock::new();
    FIELDS.get_or_init(|| {
        let pixels = include_bytes!("../assets/steve_skin.rgba");
        let geometry = include_str!("../assets/skin_geometry.json");
        let patch = include_str!("../assets/skin_resource_patch.json");
        (
            B64.encode(pixels),
            B64.encode(geometry),
            B64.encode(patch),
        )
    })
}

/// 写入史蒂夫皮肤数据；各协议版本使用同一套标准 classic 皮肤格式。
fn apply_steve_skin(cd: &mut ClientData) {
    let (skin_data, geometry, patch) = steve_skin_fields();
    cd.skin_data = skin_data.clone();
    cd.skin_image_width = 64;
    cd.skin_image_height = 64;
    cd.skin_geometry = geometry.clone();
    cd.skin_geometry_version = B64.encode("0.0.0");
    cd.skin_resource_patch = patch.clone();
    cd.skin_id = uuid::Uuid::new_v4().to_string();
    cd.skin_colour = String::new();
    cd.arm_size = "wide".to_string();
    cd.persona_skin = false;
    cd.trusted_skin = false;
    cd.premium_skin = false;
    cd.override_skin = false;
    cd.cape_data = String::new();
    cd.cape_id = String::new();
    cd.cape_image_width = 0;
    cd.cape_image_height = 0;
    cd.cape_on_classic_skin = false;
    cd.skin_animation_data = String::new();
    cd.animated_image_data.clear();
    cd.persona_pieces.clear();
    cd.piece_tint_colours.clear();
}

/// 在线/离线统一按 Android 客户端参数填充 ClientData（库默认的 UWP/Windows 值会被 BDS 1.26.50+ 拒绝）。
fn apply_android_client_data(cd: &mut ClientData) {
    cd.device_os = 1;
    cd.device_model = "SAMSUNG SM-S918B".to_string();
    cd.current_input_mode = 2;
    cd.default_input_mode = 2;
    cd.ui_profile = 1;
    cd.platform_type = 1;
    cd.graphics_mode = 1;
    cd.max_view_distance = 22;
    cd.memory_tier = 4;
    cd.language_code = "en_GB".to_string();
    cd.compatible_with_client_side_chunk_gen = true;
    cd.platform_offline_id = String::new();
    cd.platform_online_id = String::new();
    cd.play_fab_id = String::new();
    cd.party_id = String::new();
    cd.party_leader = false;
}

/// 1.21 全系（协议 < 924）ClientData 兼容处理。
/// 1.21.90 起服务端登录校验变严：`SelfSignedId` 必须是合法 UUID、`PlayFabId` 需为 16 位 hex，
/// `ClientRandomId` 保持正数；否则会直接回 `disconnectionScreen.notAuthenticated`。
fn prepare_client_data_121(cd: &mut ClientData) {
    if cd.self_signed_id.is_empty() {
        cd.self_signed_id = uuid::Uuid::new_v4().to_string();
    }
    if cd.play_fab_id.is_empty() {
        let hex = uuid::Uuid::new_v4().simple().to_string();
        cd.play_fab_id = hex[..16].to_string();
    }
    if cd.client_random_id <= 0 {
        cd.client_random_id = (cd.client_random_id & i64::MAX).max(1);
    }
}

/// 按协议版本生成实际签名的 ClientData JSON：
/// - 1.21 系（< 924）与 1.26 系字段不同：库结构（bedrock-rs）按 1.26 建模，
///   1.21 系需去掉 `FilterProfanity/ClientEditor*/ProfileHash/PartyId/IsPartyLeader/Nonce`
///   这些 1.26 字段，并补上 1.21 官方客户端必带的 `IsEditorMode=false`；
/// - 1.21.0~1.21.80（< 818）官方仍带 `ThirdPartyNameOnly=false`，1.21.90 起该字段已移除；
/// - 1.21.111+（>= 844）官方客户端已移除 `PlayFabId`；
/// - 1.26 系（>= 924）保持原样（已真机验证）。
fn client_data_json(cd: &ClientData, protocol: i32) -> Result<serde_json::Value, BoxErr> {
    let mut value = serde_json::to_value(cd).map_err(|e| e.to_string())?;
    if protocol < 924 {
        if let Some(obj) = value.as_object_mut() {
            for key in [
                "FilterProfanity",
                "ClientEditorConnectionIntent",
                "ClientIsEditorCapable",
                "ProfileHash",
                "PartyId",
                "IsPartyLeader",
                "Nonce",
            ] {
                obj.remove(key);
            }
            obj.insert("IsEditorMode".to_string(), serde_json::json!(false));
            if protocol < 818 {
                obj.insert("ThirdPartyNameOnly".to_string(), serde_json::json!(false));
            }
            if protocol >= 844 {
                obj.remove("PlayFabId");
            }
        }
    }
    Ok(value)
}

/// Game version + protocol number this mod speaks.
pub fn version() -> (String, i32) {
    (P::GAME_VERSION.to_string(), PROTOCOL)
}

/// Short readable dump of a packet for the detailed log: variant name plus inner
/// fields (newlines stripped, no packet type is excluded and no fields are cut).
/// 详细日志关闭时直接返回 None，避免格式化开销；开启时完整记录收发数据包。
fn pkt_desc(pk: &P) -> Option<String> {
    if !state::detail_enabled() {
        return None;
    }
    // 聊天包用翻译后的可读文本记录，不把原始 Translate 代码写进日志
    if let P::TextPacket(tp) = pk {
        if let Some(line) = chat_raw(tp.as_ref()) {
            return Some(format!("TextPacket(聊天: {line})"));
        }
    }
    // 物品注册表被 AFK 补丁降级为 Unknown，日志里只记长度不打印二进制
    if let P::Unknown(u) = pk {
        if u.id == 162 {
            return Some(format!("ItemComponentPacket(物品注册表, {} 字节)", u.buf.len()));
        }
        if u.id == 147 {
            return Some(format!("ItemStackRequestPacket(背包请求, {} 字节)", u.buf.len()));
        }
    }
    let full = format!("{pk:?}");
    let compact: String = full.chars().filter(|&c| c != '\n' && c != '\r').collect();
    Some(compact)
}

/// 解析被 AFK 补丁降级成 `Unknown(id=162)` 的 ItemComponentPacket 原始负载。
///
/// 线格式：varuint32 条目数；每项 = 字符串物品名 + i16 LE 运行时 id +
/// u8 是否组件化 + varint 版本号 + 网络 NBT（直接跳过，不解析值）。
fn parse_item_registry(buf: &[u8]) -> Vec<(i32, String)> {
    fn var_u32(buf: &[u8], pos: &mut usize) -> Option<u32> {
        let mut out = 0u32;
        for i in 0..5 {
            let b = *buf.get(*pos)?;
            *pos += 1;
            out |= u32::from(b & 0x7f) << (7 * i);
            if b & 0x80 == 0 {
                return Some(out);
            }
        }
        None
    }
    fn var_i32(buf: &[u8], pos: &mut usize) -> Option<i32> {
        let u = var_u32(buf, pos)?;
        Some(((u >> 1) as i32) ^ -((u & 1) as i32))
    }
    fn skip_var_u64(buf: &[u8], pos: &mut usize) -> Option<()> {
        for _ in 0..10 {
            let b = *buf.get(*pos)?;
            *pos += 1;
            if b & 0x80 == 0 {
                return Some(());
            }
        }
        None
    }
    fn skip_str(buf: &[u8], pos: &mut usize) -> Option<()> {
        let len = var_u32(buf, pos)? as usize;
        let end = pos.checked_add(len)?;
        if end > buf.len() {
            return None;
        }
        *pos = end;
        Some(())
    }
    // 跳过 Bedrock 网络 NBT（VarintEndian：短整/浮点小端，整数/长度用 varint）
    fn skip_nbt(buf: &[u8], pos: &mut usize, depth: u8) -> Option<()> {
        if depth > 64 {
            return None;
        }
        let tag = *buf.get(*pos)?;
        *pos += 1;
        if tag == 0 {
            return Some(());
        }
        skip_str(buf, pos)?; // 根 compound 名字
        skip_nbt_payload(buf, pos, tag, depth)
    }
    fn skip_nbt_payload(buf: &[u8], pos: &mut usize, tag: u8, depth: u8) -> Option<()> {
        match tag {
            1 => *pos = pos.checked_add(1)?,
            2 => *pos = pos.checked_add(2)?,
            3 => {
                var_u32(buf, pos)?;
            }
            4 => {
                skip_var_u64(buf, pos)?;
            }
            5 => *pos = pos.checked_add(4)?,
            6 => *pos = pos.checked_add(8)?,
            7 => {
                let len = var_i32(buf, pos)?;
                if len < 0 {
                    return None;
                }
                let end = pos.checked_add(len as usize)?;
                if end > buf.len() {
                    return None;
                }
                *pos = end;
            }
            8 => skip_str(buf, pos)?,
            9 => {
                let elem = *buf.get(*pos)?;
                *pos += 1;
                let len = var_i32(buf, pos)?;
                if len < 0 {
                    return None;
                }
                for _ in 0..len {
                    if elem == 0 {
                        return None;
                    }
                    skip_nbt_payload(buf, pos, elem, depth + 1)?;
                }
            }
            10 => loop {
                let t = *buf.get(*pos)?;
                *pos += 1;
                if t == 0 {
                    break;
                }
                skip_str(buf, pos)?;
                skip_nbt_payload(buf, pos, t, depth + 1)?;
            },
            11 => {
                let len = var_i32(buf, pos)?;
                if len < 0 {
                    return None;
                }
                for _ in 0..len {
                    var_u32(buf, pos)?;
                }
            }
            12 => {
                let len = var_i32(buf, pos)?;
                if len < 0 {
                    return None;
                }
                for _ in 0..len {
                    skip_var_u64(buf, pos)?;
                }
            }
            _ => return None,
        }
        if *pos > buf.len() {
            return None;
        }
        Some(())
    }
    let mut out = Vec::new();
    let mut pos = 0usize;
    let Some(count) = var_u32(buf, &mut pos) else {
        return out;
    };
    if count > 20_000 {
        return out;
    }
    for _ in 0..count {
        let Some(len) = var_u32(buf, &mut pos) else {
            break;
        };
        let len = len as usize;
        let Some(name_bytes) = buf.get(pos..pos.saturating_add(len)) else {
            break;
        };
        pos += len;
        let Some(id_bytes) = buf.get(pos..pos + 2) else {
            break;
        };
        let runtime_id = i16::from_le_bytes([id_bytes[0], id_bytes[1]]);
        pos += 2;
        if buf.get(pos).is_none() {
            break;
        }
        pos += 1; // is_component_based
        if var_u32(buf, &mut pos).is_none() {
            break;
        }
        if skip_nbt(buf, &mut pos, 0).is_none() {
            break;
        }
        let raw = String::from_utf8_lossy(name_bytes);
        let name = raw.strip_prefix("minecraft:").unwrap_or(&raw).to_string();
        if !name.is_empty() {
            out.push((runtime_id as i32, name));
        }
    }
    out
}

/// 聊天里要屏蔽的领地刷屏（"正在领地"），日志也不记。
fn blocked_text(pk: &P) -> bool {
    match pk {
        P::TextPacket(tp) => {
            chat_line(tp.as_ref()).is_none() && chat_raw(tp.as_ref()).is_some()
        }
        _ => false,
    }
}

/// 接收一批数据包；无法解析的包只记一条日志并跳过，不中断连接。
/// 旧协议里个别复杂包（如 CraftingDataPacket）格式与库定义不一致时会走到这里。
async fn recv_some(conn: &mut Connection<P>, name: &str) -> Result<Vec<P>, BoxErr> {
    let decoded = conn.recv_each().await.map_err(|e| e.to_string())?;
    let mut out = Vec::with_capacity(decoded.len());
    for (header, result) in decoded {
        match result {
            Ok(pk) => out.push(pk),
            Err(e) => {
                // 同一种坏包（例如周期下发的 MapItemData）只记一次，避免刷屏。
                state::log_bad_packet(name, header.packet_id, &e.to_string());
            }
        }
    }
    Ok(out)
}

async fn recv_one(conn: &mut Connection<P>, name: &str) -> Result<P, BoxErr> {
    loop {
        let batch = recv_some(conn, name).await?;
        if let Some(pk) = batch.into_iter().next() {
            if !blocked_text(&pk) {
                if let Some(desc) = pkt_desc(&pk) {
                    state::packet_log(name, format!("接收 {desc}"));
                }
            }
            return Ok(pk);
        }
    }
}

async fn send(conn: &mut Connection<P>, name: &str, pk: P) -> Result<(), BoxErr> {
    if let Some(desc) = pkt_desc(&pk) {
        state::packet_log(name, format!("发送 {desc}"));
    }
    conn.send(&[pk]).await.map_err(|e| e.to_string().into())
}

/// 客户端点击死亡界面「重生」：Respawn(ClientReadyToSpawn)。
fn make_respawn_ready(runtime_id: u64) -> P {
    P::RespawnPacket(Box::new(RespawnPacket::<P> {
        position: (0.0, 0.0, 0.0),
        state: PlayerRespawnState::ClientReadyToSpawn,
        player_runtime_id: ActorRuntimeID(runtime_id),
    }))
}

/// 重生完成后发送 PlayerAction(Respawn)。各版本包 id/布局一致，直接手写负载；
/// v2259 的 PlayerActionPacket 是独立类型，避免按版本分别构造。
fn make_player_action_respawn(runtime_id: u64) -> P {
    let mut out = Vec::with_capacity(12);
    super::put_var_u64(&mut out, runtime_id);
    super::put_var_i32(&mut out, 7); // PlayerActionType::Respawn
    super::put_var_i32(&mut out, 0); // block_position.x
    super::put_var_u32(&mut out, 0); // block_position.y
    super::put_var_i32(&mut out, 0); // block_position.z
    super::put_var_i32(&mut out, 0); // result_pos.x
    super::put_var_u32(&mut out, 0); // result_pos.y
    super::put_var_i32(&mut out, 0); // result_pos.z
    super::put_var_i32(&mut out, -1); // face
    P::Unknown(Box::new(bedrock::protocol::codec::UnknownPacket {
        id: 36,
        buf: out.into_boxed_slice(),
    }))
}

fn same_equip_content(a: &state::InvItem, b: &state::InvItem) -> bool {
    a.id == b.id
        && a.count == b.count
        && a.aux == b.aux
        && a.damage == b.damage
        && a.data_hash == b.data_hash
}

/// 把本地选中的快捷栏物品同步给服务端（MobEquipment）。
/// 原版规则：选中格或物品类型变化时先发一次 Interact(MouseOverEntity, 0)，再发 MobEquipment；
/// 仅数量/NBT 变化时只发 MobEquipment。
async fn sync_held_item(
    conn: &mut Connection<P>,
    name: &str,
    runtime_id: u64,
    last: &mut Option<(i8, state::InvItem)>,
    force: bool,
) -> Result<(), BoxErr> {
    if runtime_id == 0 {
        return Ok(());
    }
    let Some((slot, item)) = state::equip_snapshot(name) else {
        return Ok(());
    };
    let (content_changed, mouse_needed) = match last.as_ref() {
        None => (true, true),
        Some((prev_slot, prev_item)) => (
            *prev_slot != slot || !same_equip_content(prev_item, &item),
            *prev_slot != slot || prev_item.id != item.id,
        ),
    };
    if !content_changed && !force {
        return Ok(());
    }
    if mouse_needed {
        send(conn, name, make_mouse_over_nothing()).await?;
    }
    send(conn, name, make_mob_equipment(runtime_id, slot, &item)).await?;
    let item_changed = last
        .as_ref()
        .map(|(_, prev)| !same_equip_content(prev, &item))
        .unwrap_or(true);
    *last = Some((slot, item));
    if item_changed {
        if item.id == 0 || item.count == 0 {
            state::log(name, format!("手持物品已更新: 槽{slot} 空"));
        } else {
            state::log(
                name,
                format!("手持物品已更新: 槽{slot} {}x{}#{}", item.id, item.count, item.net_id),
            );
        }
    }
    Ok(())
}

/// 串行发送背包交互请求：上一个 ItemStackRequest 没收到响应前先排队，
/// 避免服务端校验 stack net id 时因为请求乱序而拒绝。
async fn drain_inv_queue(
    conn: &mut Connection<P>,
    name: &str,
    queue: &mut std::collections::VecDeque<Cmd>,
    allow_send: bool,
) -> Result<(), BoxErr> {
    if !allow_send {
        return Ok(());
    }
    loop {
        if queue.is_empty() || state::inv_busy(name) {
            break;
        }
        let Some(cmd) = queue.pop_front() else {
            break;
        };
        let plan = match cmd {
            Cmd::InvTake {
                container,
                slot,
                amount,
            } => state::inv_plan_take(name, container, slot, amount),
            Cmd::InvPlace { container, slot } => state::inv_plan_place(name, container, slot),
            Cmd::InvReturn => state::inv_plan_return(name),
            Cmd::InvTransfer {
                from_container,
                from_slot,
                to_container,
                to_slot,
            } => state::inv_plan_transfer(name, from_container, from_slot, to_container, to_slot),
            _ => continue,
        };
        match plan {
            Ok(Some((req_id, action))) => {
                let action = wire_action_for_log(action);
                state::log(name, format!("背包请求 #{req_id} {action:?}"));
                let pk = make_item_stack_request(req_id, action);
                state::note_inv_request_sent(name);
                send(conn, name, pk).await?;
            }
            Ok(None) => {}
            Err(e) => state::log(name, format!("背包操作失败: {e}")),
        }
    }
    Ok(())
}

/// Runs the RakNet login handshake. Returns the packets that arrived in the
/// same batch right after `LoginSuccess`.
async fn login(
    conn: &mut Connection<P>,
    identity: &ClientIdentity,
    name: &str,
    use_encryption: bool,
) -> Result<Vec<P>, BoxErr> {
    send(
        conn,
        name,
        P::RequestNetworkSettingsPacket(Box::new(RequestNetworkSettingsPacket {
            client_network_version: PROTOCOL,
        })),
    )
    .await?;

    let first = recv_one(conn, name).await?;
    let P::NetworkSettingsPacket(settings) = first else {
        if let P::PlayStatusPacket(ps) = &first {
            match ps.status {
                PlayStatus::LoginFailedServerOld => {
                    return Err(format!("ProtocolMismatch:LoginFailedServerOld({PROTOCOL})").into())
                }
                PlayStatus::LoginFailedClientOld => {
                    return Err(format!("ProtocolMismatch:LoginFailedClientOld({PROTOCOL})").into())
                }
                _ => {}
            }
        }
        return Err("Server sent no network settings".into());
    };
    let settings = NetworkSettings::from_wire(
        settings.compression_algorithm as u16,
        settings.compression_threshold,
    )
    .map_err(|e| e.to_string())?;
    conn.enable_compression(settings.compression);

    send(
        conn,
        name,
        P::LoginPacket(Box::new(LoginPacket {
            client_network_version: PROTOCOL,
            connection_request: identity.request().to_vec(),
        })),
    )
    .await?;

    loop {
        let batch = recv_some(conn, name).await?;
        let mut it = batch.into_iter();
        while let Some(pk) = it.next() {
            if !blocked_text(&pk) {
                if let Some(desc) = pkt_desc(&pk) {
                    state::packet_log(name, format!("接收 {desc}"));
                }
            }
            match pk {
                P::ServerToClientHandshakePacket(h) => {
                    if use_encryption {
                        let enc = identity
                            .finish_encryption(&h.handshake_web_token)
                            .map_err(|e| e.to_string())?;
                        conn.enable_encryption(enc);
                    }
                    // NetherNet：底层 DTLS 已经加密，BDS 仍会发 ServerToClientHandshake，
                    // 但客户端不能再启用 Bedrock 层加密（否则后续包全部解不开），只回握手包。
                    send(
                        conn,
                        name,
                        P::ClientToServerHandshakePacket(Box::new(ClientToServerHandshakePacket {})),
                    )
                    .await?;
                }
                P::PlayStatusPacket(p) => match p.status {
                    PlayStatus::LoginSuccess => return Ok(it.collect()),
                    s => return Err(format!("Login rejected: {s:?}").into()),
                },
                P::DisconnectPacket(p) => {
                    return Err(format!(
                        "Server disconnected ({:?}): {:?}",
                        p.reason, p.message
                    )
                    .into())
                }
                _ => {}
            }
        }
    }
}

static NETHERNET_ID: AtomicU64 = AtomicU64::new(1);

fn nethernet_network_id() -> String {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos() as u64)
        .unwrap_or(0);
    let seq = NETHERNET_ID.fetch_add(1, Ordering::Relaxed);
    format!("{}", nanos.wrapping_add(seq))
}

/// 单次连接尝试：登录 + 在线循环；断线后返回错误，由 bedrock.rs 的外层循环
/// 统一决定等待重连还是切换协议。连接期间的登录状态记在 state 里供外层判断。
/// `net_https` 为 None 时走 RakNet，Some(true/false) 走 NetherNet HTTPS/HTTP 信令。
pub async fn run_once(
    name: &str,
    host: &str,
    port: u16,
    auth: AuthCreds,
    rx: &mut UnboundedReceiver<Cmd>,
    net_https: Option<bool>,
) -> Result<(), BoxErr> {
    state::note_attempt_start(name);
    run(name, host, port, auth, rx, net_https).await
}

/// 解析 JWT 的 `iss`（issuer），失败返回 None。
fn token_issuer(jwt: &str) -> Option<String> {
    let payload = jwt.split('.').nth(1)?;
    let bytes = B64URL.decode(payload.trim_end_matches('=')).ok()?;
    let v: serde_json::Value = serde_json::from_slice(&bytes).ok()?;
    v.get("iss").and_then(|s| s.as_str()).map(str::to_string)
}

/// 读取 JWT 头里的 x5u（公钥 Base64），失败返回 None。
fn jwt_header_x5u(jwt: &str) -> Option<String> {
    let header = jwt.split('.').next()?;
    let bytes = B64URL.decode(header.trim_end_matches('=')).ok()?;
    let v: serde_json::Value = serde_json::from_slice(&bytes).ok()?;
    v.get("x5u").and_then(|s| s.as_str()).map(str::to_string)
}

/// 拼 LoginPacket 的 connection_request：长度前缀 auth JSON + 长度前缀 ClientData JWT。
fn login_request_bytes(auth_bytes: &[u8], client_data_jwt: &str) -> Vec<u8> {
    let mut request = Vec::with_capacity(8 + auth_bytes.len() + client_data_jwt.len());
    request.extend_from_slice(&(auth_bytes.len() as u32).to_le_bytes());
    request.extend_from_slice(auth_bytes);
    request.extend_from_slice(&(client_data_jwt.len() as u32).to_le_bytes());
    request.extend_from_slice(client_data_jwt.as_bytes());
    request
}

/// 按 gophertunnel `login.Encode` 构造在线证书链：
/// `[自签 CA(ES384，x5u=客户端登录公钥，identityPublicKey=Mojang 证书头 x5u，
/// certificateAuthority=true), mojangJwt, identityJwt]`。
fn online_certificate_chain(
    key: &SecretKey,
    header: &Header,
    auth: &AuthCreds,
) -> Result<Vec<String>, BoxErr> {
    let mojang = auth.mojang_jwt.as_deref().unwrap_or("");
    let identity = auth.identity_jwt.as_deref().unwrap_or("");
    if mojang.is_empty() || identity.is_empty() {
        return Err("在线登录缺少证书链（mojang_jwt/identity_jwt 为空）".into());
    }
    let next_key = jwt_header_x5u(mojang)
        .unwrap_or_else(|| bedrock::auth::MOJANG_PUBLIC_KEY.to_string());
    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    let claims = serde_json::json!({
        "nbf": now.saturating_sub(6 * 3600),
        "exp": now.saturating_add(6 * 3600),
        "identityPublicKey": next_key,
        "certificateAuthority": true,
    });
    let first_jwt = encode_es384(header, &claims, key).map_err(|e| e.to_string())?;
    Ok(vec![first_jwt, mojang.to_string(), identity.to_string()])
}

async fn run(
    name: &str,
    host: &str,
    port: u16,
    auth: AuthCreds,
    rx: &mut UnboundedReceiver<Cmd>,
    net_https: Option<bool>,
) -> Result<(), BoxErr> {
    android_log::info(&format!("run start {host}:{port} proto={PROTOCOL}"));
    let addr = (host, port)
        .to_socket_addrs()?
        .find(|a| a.is_ipv4())
        .ok_or_else(|| "Address not found".to_string())?;
    let server_address = match net_https {
        Some(true) => format!("https://{host}:{port}:{port}"),
        Some(false) => format!("http://{host}:{port}:{port}"),
        None => addr.to_string(),
    };

    // 在线登录时，NetherNet 信令报价里的 a=identity 必须携带真实 multiplayer token，
    // 并用与 LoginPacket 相同的客户端 P-384 私钥签名（BDS 1.26.5x+ 的要求：自签 token 会被拒，
    // 表现为服务器对正确的 LoginPacket 也回 Disconnect NotAuthenticated）。
    // 元组: (SigningKey, idp domain = token iss, token)
    let mut net_client_identity: Option<(p384::ecdsa::SigningKey, String, String)> = None;

    let identity = if auth.is_online() {
        let priv_bytes = B64
            .decode(auth.priv_scalar.as_deref().unwrap_or_default())
            .map_err(|e| format!("bad private key encoding: {e}"))?;
        let key = SecretKey::from_slice(&priv_bytes)
            .map_err(|e| format!("bad P-384 private key: {e}"))?;
        let token = auth.mp_token.clone().unwrap_or_default();
        let display = auth.name.clone().unwrap_or_else(|| name.to_string());
        let mut client_data = ClientData::offline(P::GAME_VERSION, &server_address, &display);
        // 官方 1.26.50+ 客户端（Android title）的 ClientData：DeviceOS=1 等字段按 acacia 的
        // Android 默认值对齐。库默认 DeviceOS=7（UWP）会被 BDS 1.26.50+ 白名单直接拒绝
        // （Connection Request invalid）。
        apply_android_client_data(&mut client_data);
        apply_steve_skin(&mut client_data);
        let pub_b64 = encode_public_key(&key.public_key()).map_err(|e| e.to_string())?;
        let header = Header {
            alg: "ES384".to_string(),
            kid: None,
            x5u: Some(pub_b64),
        };
        let client_data_jwt = if PROTOCOL < 924 {
            // 1.21 全系按官方客户端字段与校验要求生成 ClientData（含有效 SelfSignedId/PlayFabId）。
            prepare_client_data_121(&mut client_data);
            let value = client_data_json(&client_data, PROTOCOL)?;
            encode_es384(&header, &value, &key).map_err(|e| e.to_string())?
        } else {
            // 1.26 系保持 0.9.55 起已真机验证的字段与签名方式。
            client_data.self_signed_id = String::new();
            client_data.profile_hash = String::new();
            encode_es384(&header, &client_data, &key).map_err(|e| e.to_string())?
        };

        // 登录信封随协议版本变化：
        // - 1.21.0~1.21.80（< 818）：旧版证书链信封 {"chain":[自签CA, mojangJwt, identityJwt]}；
        // - 1.21.90~1.21.130（818~898）：新认证信封
        //   {"AuthenticationType":0,"Certificate":"{\"chain\":[...]}","Token":""}；
        // - 1.26.0+（>= 924）：沿用 0.9.55 起已验证的仅 Token 信封
        //   {"AuthenticationType":0,"Token":"<multiplayer token>"}。
        let legacy_auth = PROTOCOL < 818;
        let modern_chain_auth = (818..=898).contains(&PROTOCOL);
        let auth_json = if legacy_auth || modern_chain_auth {
            let chain = online_certificate_chain(&key, &header, &auth)?;
            if legacy_auth {
                serde_json::json!({ "chain": chain })
            } else {
                let cert = serde_json::to_string(&serde_json::json!({ "chain": chain }))
                    .map_err(|e| e.to_string())?;
                serde_json::json!({
                    "AuthenticationType": 0,
                    "Certificate": cert,
                    "Token": "",
                })
            }
        } else {
            serde_json::json!({
                "AuthenticationType": 0,
                "Token": token,
            })
        };
        let auth_bytes = serde_json::to_vec(&auth_json).map_err(|e| e.to_string())?;
        let request = login_request_bytes(&auth_bytes, &client_data_jwt);
        state::log(
            name,
            format!("Connecting to {host}:{port} (Bedrock, online)"),
        );
        android_log::info("identity: online");

        // NetherNet 客户端身份：同一把私钥 + 同一个 multiplayer token + token 的 iss 域。
        if !token.is_empty() {
            let issuer = token_issuer(&token)
                .unwrap_or_else(|| "https://authorization.franchise.minecraft-services.net/".to_string());
            let signing: p384::ecdsa::SigningKey = key.clone().into();
            android_log::info(&format!(
                "NetherNet client identity: multiplayer token, issuer={issuer}"
            ));
            net_client_identity = Some((signing, issuer, token));
        } else {
            android_log::info("NetherNet client identity: no multiplayer token, self-signed");
        }
        ClientIdentity::new(key, request)
    } else {
        state::log(name, format!("Connecting to {host}:{port} (Bedrock, offline)"));
        android_log::info("identity: offline");
        let key = ClientIdentity::generate_key();
        let mut client_data = ClientData::offline(P::GAME_VERSION, &server_address, name);
        apply_android_client_data(&mut client_data);
        apply_steve_skin(&mut client_data);
        if PROTOCOL < 924 {
            // 1.21 全系离线登录同样要按官方字段签名 ClientData。
            prepare_client_data_121(&mut client_data);
            let pub_b64 = encode_public_key(&key.public_key()).map_err(|e| e.to_string())?;
            let header = Header {
                alg: "ES384".to_string(),
                kid: None,
                x5u: Some(pub_b64),
            };
            let value = client_data_json(&client_data, PROTOCOL)?;
            let client_data_jwt =
                encode_es384(&header, &value, &key).map_err(|e| e.to_string())?;
            use bedrock::auth::{AuthPayload, ConnectionRequest};
            let cr = ConnectionRequest::self_signed(&key, name, &client_data)
                .map_err(|e| e.to_string())?;
            let chain = match &cr.auth.auth_payload {
                AuthPayload::Chain(c) => c.clone(),
                _ => Vec::new(),
            };
            let auth_bytes = if PROTOCOL < 818 {
                // 1.21.0~1.21.80 离线登录用旧信封 {"chain":[自签JWT]}，不能带
                // AuthenticationType/Certificate/Token 包装，否则旧 BDS 解析失败。
                serde_json::to_vec(&serde_json::json!({ "chain": chain }))
            } else {
                // 1.21.90~1.21.130 离线登录：AuthenticationType=2（自签），Certificate 包裹证书链。
                let cert = serde_json::to_string(&serde_json::json!({ "chain": chain }))
                    .map_err(|e| e.to_string())?;
                serde_json::to_vec(&serde_json::json!({
                    "AuthenticationType": 2,
                    "Certificate": cert,
                    "Token": "",
                }))
            }
            .map_err(|e| e.to_string())?;
            let request = login_request_bytes(&auth_bytes, &client_data_jwt);
            ClientIdentity::new(key, request)
        } else {
            ClientIdentity::offline(key, name, &client_data).map_err(|e| e.to_string())?
        }
    };

    let mut conn = match net_https {
        Some(https) => {
            let scheme = if https { "https" } else { "http" };
            state::log(name, format!("使用 NetherNet（{scheme} 信令）建立连接"));
            android_log::info(&format!("opening NetherNet {scheme} connection"));
            let url = format!("{scheme}://{host}:{port}");
            // NetherNet 走 WebRTC/UDP，可能是内网穿透/高延迟链路：ICE/DTLS 建连时间
            // 不能按直连的默认值（5s+5s）卡死，这里放宽到 15s+15s，并在内部重试 2 次，
            // 避免一次建连抖动就让本次登录直接失败。
            let mut last_err = String::new();
            let mut connected = None;
            for attempt in 1..=2u8 {
                let http = make_https_client(Duration::from_secs(20))?;
                let signaling = HttpSignaling::with_client(nethernet_network_id(), http);
                let server_identity = match &net_client_identity {
                    Some((signing, issuer, token)) => ServerIdentity::from_token(
                        signing.clone(),
                        issuer.clone(),
                        token.clone(),
                    ),
                    None => ServerIdentity::generate("self", SystemTime::now())
                        .map_err(|e| format!("NetherNet 身份生成失败: {e}"))?,
                };
                let config = ConnectionConfig {
                    identity: Some(Arc::new(server_identity)),
                    attempts: 1,
                    timeouts: Timeouts {
                        negotiation: Duration::from_secs(20),
                        start: Duration::from_secs(15),
                        channel: Duration::from_secs(15),
                    },
                    ..Default::default()
                };
                match tokio::time::timeout(
                    Duration::from_secs(55),
                    NetherClient::connect_with(signaling, url.clone(), config),
                )
                .await
                {
                    Ok(Ok(client)) => {
                        connected = Some(client);
                        break;
                    }
                    Ok(Err(e)) => last_err = format!("NetherNet 连接失败: {e}"),
                    Err(_) => last_err = "NetherNet 连接超时".to_string(),
                }
                if attempt < 2 {
                    state::log(name, format!("{last_err}（第 {attempt} 次），1s 后重试"));
                    tokio::time::sleep(Duration::from_secs(1)).await;
                }
            }
            let client = connected.ok_or_else(|| last_err)?;
            let net = NetherNetConnection::accepted(client.into_accepted()).await;
            Connection::<P>::from_transport_conn(TransportLayerConnection::NetherNet(net))
        }
        None => {
            android_log::info("opening RakNet connection");
            Client::new()
                .timeout(Duration::from_secs(30))
                .connect::<P>(addr)
                .await
                .map_err(|e| e.to_string())?
        }
    };

    android_log::info("connection open, running login handshake");
    let mut pending = login(&mut conn, &identity, name, net_https.is_none()).await?;
    state::note_login_ok(name);
    state::log(name, "Login successful");
    android_log::info("login successful");

    let mut runtime_id: u64 = 0;
    let mut player_pos: (f32, f32, f32) = (0.0, 0.0, 0.0);
    let mut player_rot: (f32, f32) = (0.0, 0.0);
    let mut client_tick: u64 = 0;
    let tick_interval = Duration::from_millis(50);
    let mut inv_queue: std::collections::VecDeque<Cmd> = std::collections::VecDeque::new();
    // 手持物品同步：记录上一次发给服务端的选中格与物品。
    let mut last_sent_equip: Option<(i8, state::InvItem)> = None;
    let mut equip_force = false;
    // 「无法被攻击」修复状态：加载界面结束计时、是否已加载、传送确认、重生流程。
    let mut loading_end_at: Option<Instant> = None;
    let mut loading_with_fix = false;
    let mut loaded = true;
    let mut teleport_pending = false;
    let mut respawn_ready_seen = false;
    let mut respawn_requested = false;
    // 玩家背包界面是否已由服务端 ContainerOpen 确认打开，以及 OpenInventory 请求的发送时间。
    let mut inv_screen_open = false;
    let mut inv_screen_asked: Option<Instant> = None;
    let mut inv_screen_retried = false;
    let mut inv_screen_warned = false;

    loop {
        enum Next {
            Batch(Result<Vec<P>, String>),
            Tick,
            Cmd(Option<Cmd>),
        }
        let next = tokio::select! {
            cmd = rx.recv() => Next::Cmd(cmd),
            r = tokio::time::timeout(tick_interval, async {
                if pending.is_empty() {
                    recv_some(&mut conn, name).await.map_err(|e| e.to_string())
                } else {
                    Ok(std::mem::take(&mut pending))
                }
            }) => match r {
                Ok(batch) => Next::Batch(batch),
                Err(_) => Next::Tick,
            },
        };

        match next {
            Next::Tick => {
                // 修复模式：延迟结束加载界面并告知服务端已初始化。
                if let Some(t) = loading_end_at {
                    if Instant::now() >= t {
                        loading_end_at = None;
                        loading_with_fix = false;
                        loaded = true;
                        if runtime_id != 0 {
                            if let Some(pk) = make_loading_screen(false) {
                                send(&mut conn, name, pk).await?;
                            }
                            send(
                                &mut conn,
                                name,
                                P::SetLocalPlayerAsInitializedPacket(Box::new(
                                    SetLocalPlayerAsInitializedPacket {
                                        player_id: ActorRuntimeID(runtime_id),
                                    },
                                )),
                            )
                            .await?;
                            state::log(name, "Spawned in the world");
                        }
                    }
                }
                // Idle keep-alive: real clients send PlayerAuthInput every tick;
                // servers drop sessions that go silent after spawn.
                if runtime_id != 0 {
                    client_tick += 1;
                    let fix = state::fix_attackable(name);
                    let teleported = teleport_pending;
                    let pk = make_auth_input(
                        client_tick,
                        player_pos,
                        player_rot,
                        teleported,
                        loaded,
                        fix,
                    );
                    teleport_pending = false;
                    if client_tick % 20 == 0 {
                        if let Some(desc) = pkt_desc(&pk) {
                            state::packet_log(name, format!("发送(心跳) {desc}"));
                        }
                    }
                    conn.send(&[pk]).await.map_err(|e| e.to_string())?;
                }
                // 等待 ContainerOpen 超时兜底：先重发一次 OpenInventory，仍无响应则直接尝试请求，
                // 避免个别代理/服务端不回 ContainerOpen 时背包操作永久卡在队列里。
                if runtime_id != 0 && !inv_screen_open && !inv_queue.is_empty() {
                    if inv_screen_asked.is_none() {
                        state::log(name, "请求打开背包界面（Interact: OpenInventory）");
                        send(&mut conn, name, make_open_inventory(runtime_id)).await?;
                        inv_screen_asked = Some(Instant::now());
                        inv_screen_retried = false;
                        inv_screen_warned = false;
                    } else if let Some(t) = inv_screen_asked {
                        let elapsed = t.elapsed();
                        if elapsed >= Duration::from_millis(1200) && !inv_screen_retried {
                            state::log(name, "未收到 ContainerOpen，重发 Interact(OpenInventory)");
                            send(&mut conn, name, make_open_inventory(runtime_id)).await?;
                            inv_screen_asked = Some(Instant::now());
                            inv_screen_retried = true;
                        } else if elapsed >= Duration::from_millis(2500) && !inv_screen_warned {
                            state::log(name, "仍未收到 ContainerOpen，直接尝试发送背包请求");
                            inv_screen_warned = true;
                        }
                    }
                }
                let _ = state::inv_timeout(name);
                let screen_ready = inv_screen_open || inv_screen_warned;
                if screen_ready && !inv_queue.is_empty() && !state::inv_busy(name) {
                    drain_inv_queue(&mut conn, name, &mut inv_queue, true).await?;
                }
            }
            Next::Batch(batch) => {
                let batch = batch?;
                for pk in batch {
                    if !blocked_text(&pk) {
                        if let Some(desc) = pkt_desc(&pk) {
                            state::packet_log(name, format!("接收 {desc}"));
                        }
                    }
                    if let Some(resps) = inv_response_ops(&pk) {
                        state::apply_inv_response(name, &resps);
                    }
                    if let P::PlayerListPacket(_) = &pk {
                        let (adds, removes) = player_list_ops(&pk);
                        state::apply_player_list(name, &adds, &removes);
                    }
                    if let Some(ev) = inventory_event(&pk) {
                        // MobEquipment 也会给其他实体下发，只认 bot 自己的运行时 id
                        let is_equip = matches!(&ev, state::InvEvent::Equip { .. });
                        let is_other_equip = match &ev {
                            state::InvEvent::Equip {
                                target_runtime_id, ..
                            } => *target_runtime_id != runtime_id,
                            _ => false,
                        };
                        if !is_other_equip {
                            state::apply_inv_event(name, &ev);
                            // 服务端下发的 Equip 是权威状态：同步本地基线，避免立刻回声
                            if is_equip {
                                last_sent_equip = state::equip_snapshot(name);
                            }
                        }
                    }
                    if let Some(names) = item_component_names(&pk) {
                        if !names.is_empty() {
                            state::apply_item_names(name, &names);
                        }
                    }
                    if let Some((target_id, pos)) = player_location_of(&pk) {
                        state::set_player_location(name, target_id, pos);
                    }
                    match pk {
                        P::ResourcePacksInfoPacket(_) => {
                            send(&mut conn, name, make_rp_downloading_finished()).await?;
                        }
                        P::ResourcePackStackPacket(_) => {
                            send(&mut conn, name, make_rp_stack_finished()).await?;
                        }
                        P::StartGamePacket(sg) => {
                            runtime_id = sg.target_runtime_id.0;
                            player_pos = sg.position;
                            player_rot = sg.rotation;
                            last_sent_equip = None;
                            equip_force = false;
                            teleport_pending = false;
                            respawn_ready_seen = false;
                            respawn_requested = false;
                            state::clear_player_exp(name);
                            state::set_position(
                                name,
                                (sg.position.0 as f64, sg.position.1 as f64, sg.position.2 as f64),
                            );
                            let fix = state::fix_attackable(name);
                            if fix {
                                // 原版流程：StartGame → LoadingScreen(1) → 区块加载 →
                                // LoadingScreen(2) → SetLocalPlayerAsInitialized。
                                // 1.21.0~1.21.2 没有 LoadingScreen 包，直接走 800ms 延迟初始化。
                                if let Some(pk) = make_loading_screen(true) {
                                    send(&mut conn, name, pk).await?;
                                }
                                loaded = false;
                                loading_with_fix = true;
                                loading_end_at =
                                    Some(Instant::now() + Duration::from_millis(800));
                            } else {
                                loaded = true;
                                loading_with_fix = false;
                                loading_end_at = None;
                            }
                            send(
                                &mut conn,
                                name,
                                P::RequestChunkRadiusPacket(Box::new(RequestChunkRadiusPacket {
                                    chunk_radius: 4,
                                    max_chunk_radius: 4,
                                })),
                            )
                            .await?;
                            // Real servers only finish the join once the client
                            // announces it is initialized; do not wait for
                            // PlayStatus::PlayerSpawn (many servers never send it,
                            // which left the bot stuck in "connecting" forever).
                            if !fix {
                                send(
                                    &mut conn,
                                    name,
                                    P::SetLocalPlayerAsInitializedPacket(Box::new(
                                        SetLocalPlayerAsInitializedPacket {
                                            player_id: ActorRuntimeID(runtime_id),
                                        },
                                    )),
                                )
                                .await?;
                                state::set_status(name, Status::Online);
                                state::log(name, "Spawned in the world");
                            } else {
                                // 修复模式也立刻标记在线，等加载界面结束再补初始化确认。
                                state::set_status(name, Status::Online);
                            }
                        }
                        P::PlayStatusPacket(p) => match p.status {
                            PlayStatus::PlayerSpawn => {
                                // Some servers ask for the init ack only after
                                // PlayerSpawn; resend it (idempotent) instead of
                                // waiting for it as the sole trigger.
                                // 修复模式下等 LoadingScreen(2) 发出后再一起确认。
                                if !(loading_with_fix && !loaded) {
                                    send(
                                        &mut conn,
                                        name,
                                        P::SetLocalPlayerAsInitializedPacket(Box::new(
                                            SetLocalPlayerAsInitializedPacket {
                                                player_id: ActorRuntimeID(runtime_id),
                                            },
                                        )),
                                    )
                                    .await?;
                                }
                            }
                            PlayStatus::LoginSuccess => {}
                            s => return Err(format!("Rejected after spawn: {s:?}").into()),
                        },
                        P::MovePlayerPacket(mp) => {
                            // MovePlayer 也会给其他实体下发，只处理 bot 自己的传送/位置更新。
                            if runtime_id == 0 || mp.player_runtime_id.0 == runtime_id {
                                player_pos = mp.position;
                                player_rot = mp.rotation;
                                state::set_position(
                                    name,
                                    (
                                        mp.position.0 as f64,
                                        mp.position.1 as f64,
                                        mp.position.2 as f64,
                                    ),
                                );
                                if state::fix_attackable(name) {
                                    teleport_pending = true;
                                }
                            }
                        }
                        P::RespawnPacket(rp) => {
                            match rp.state {
                                PlayerRespawnState::ReadyToSpawn => {
                                    respawn_ready_seen = true;
                                    if respawn_requested {
                                        respawn_requested = false;
                                        player_pos = rp.position;
                                        state::set_position(
                                            name,
                                            (
                                                rp.position.0 as f64,
                                                rp.position.1 as f64,
                                                rp.position.2 as f64,
                                            ),
                                        );
                                        teleport_pending = true;
                                        if state::fix_attackable(name) && runtime_id != 0 {
                                            send(
                                                &mut conn,
                                                name,
                                                make_player_action_respawn(runtime_id),
                                            )
                                            .await?;
                                            state::log(name, "已重生并返回世界");
                                        }
                                    }
                                }
                                PlayerRespawnState::SearchingForSpawn => {
                                    // 进服时 BDS 也会发 searching；只有见过一次 ready 后才响应死亡界面。
                                    if respawn_ready_seen
                                        && state::fix_attackable(name)
                                        && runtime_id != 0
                                    {
                                        respawn_requested = true;
                                        send(&mut conn, name, make_respawn_ready(runtime_id)).await?;
                                        state::log(name, "检测到死亡界面，已发送重生请求");
                                    }
                                }
                                _ => {}
                            }
                        }
                        P::PlayerHotbarPacket(ph) => {
                            if ph.should_select_slot && ph.container_id.0 == 0 {
                                let slot = (ph.selected_slot as i32).clamp(0, 8);
                                state::set_selected_hotbar(name, slot);
                                equip_force = true;
                            }
                        }
                        P::UpdateAttributesPacket(ua) => {
                            // 只认 bot 自己的属性，避免把其他实体的等级/经验写进来。
                            if runtime_id != 0 && ua.target_runtime_id.0 == runtime_id {
                                let mut level: Option<f32> = None;
                                let mut progress: Option<f32> = None;
                                for attr in &ua.attribute_list {
                                    match attr.attribute_name.as_str() {
                                        "minecraft:player.level" | "player.level" => {
                                            level = Some(attr.current_value);
                                        }
                                        "minecraft:player.experience" | "player.experience" => {
                                            progress = Some(attr.current_value);
                                        }
                                        _ => {}
                                    }
                                }
                                if level.is_some() || progress.is_some() {
                                    state::apply_player_exp(name, level, progress);
                                }
                            }
                        }
                        P::TextPacket(tp) => {
                            if let Some(line) = chat_line(&*tp) {
                                state::chat(name, line);
                            }
                        }
                        P::AddPlayerPacket(ap) => {
                            let ap = ap.as_ref();
                            state::apply_add_player(
                                name,
                                ap.target_runtime_id.0 as i64,
                                &ap.player_name,
                                &format!("{:?}", ap.uuid),
                                (
                                    ap.position.0 as f64,
                                    ap.position.1 as f64,
                                    ap.position.2 as f64,
                                ),
                            );
                        }
                        P::Unknown(u) if u.id == 162 => {
                            let names = parse_item_registry(&u.buf);
                            if !names.is_empty() {
                                state::apply_item_names(name, &names);
                            }
                        }
                        P::PacketViolationWarningPacket(p) => {
                            // 旧协议在多版本/新协议后端上发 ItemStackRequest 时，服务端
                            // 会报 BinaryStream read incomplete 并以 BadPacket 踢线；
                            // 打标记让外层循环自动换新协议重连。
                            if matches!(
                                p.violating_packet_id,
                                bedrock::protocol::v662::enums::MinecraftPacketIds::ItemStackRequest
                            ) {
                                state::note_inv_proto_violation(name);
                            }
                        }
                        P::ContainerOpenPacket(co) => {
                            if co.container_id.0 == 0 {
                                inv_screen_open = true;
                                inv_screen_asked = None;
                                inv_screen_retried = false;
                                inv_screen_warned = false;
                                state::log(name, "背包界面已打开（ContainerOpen）");
                            }
                        }
                        P::ContainerClosePacket(cc) => {
                            if cc.container_id.0 == 0 {
                                inv_screen_open = false;
                                inv_screen_asked = None;
                                inv_screen_retried = false;
                                inv_screen_warned = false;
                                state::log(name, "背包界面已关闭（ContainerClose）");
                            }
                        }
                        P::DisconnectPacket(p) => {
                            if format!("{:?}", p.reason).contains("BadPacket")
                                && state::inv_request_recently(name, 3000)
                            {
                                state::note_inv_proto_violation(name);
                            }
                            return Err(format!(
                                "Server disconnected ({:?}): {:?}",
                                p.reason, p.message
                            )
                            .into())
                        }
                        _ => {}
                    }
                }
                let screen_ready = inv_screen_open || inv_screen_warned;
                drain_inv_queue(&mut conn, name, &mut inv_queue, screen_ready).await?;
                let force = equip_force;
                equip_force = false;
                sync_held_item(
                    &mut conn,
                    name,
                    runtime_id,
                    &mut last_sent_equip,
                    force,
                )
                .await?;
            }
            Next::Cmd(cmd) => {
                let Some(cmd) = cmd else { break };
                match cmd {
                    Cmd::Disconnect => break,
                    Cmd::Stop => {}
                    Cmd::Chat { value } => {
                        let line = value.replace(['\r', '\n'], " ").trim().to_string();
                        if !line.is_empty() {
                            // 以 / 开头按客户端指令处理：发 CommandRequestPacket，
                            // 否则服务端只当成普通聊天文本显示。
                            if line.starts_with('/') {
                                send(&mut conn, name, make_command_packet(&line, runtime_id as i64)).await?;
                            } else {
                                send(&mut conn, name, make_chat_packet(&line)).await?;
                            }
                        }
                    }
                    Cmd::Command { value } => {
                        let line = value.replace(['\r', '\n'], " ").trim().to_string();
                        if !line.is_empty() {
                            let command = if line.starts_with('/') {
                                line
                            } else {
                                format!("/{line}")
                            };
                            send(&mut conn, name, make_command_packet(&command, runtime_id as i64)).await?;
                        }
                    }
                    Cmd::SelectHotbar { slot } => {
                        let slot = slot.min(8);
                        state::set_selected_hotbar(name, slot as i32);
                        sync_held_item(
                            &mut conn,
                            name,
                            runtime_id,
                            &mut last_sent_equip,
                            true,
                        )
                        .await?;
                        state::log(name, format!("切换手持物品槽: {}", slot + 1));
                    }
                    cmd @ (Cmd::InvTake { .. }
                    | Cmd::InvPlace { .. }
                    | Cmd::InvReturn
                    | Cmd::InvTransfer { .. }) => {
                        inv_queue.push_back(cmd);
                        if runtime_id != 0 && !inv_screen_open && inv_screen_asked.is_none() {
                            state::log(name, "请求打开背包界面（Interact: OpenInventory）");
                            send(&mut conn, name, make_open_inventory(runtime_id)).await?;
                            inv_screen_asked = Some(Instant::now());
                            inv_screen_retried = false;
                            inv_screen_warned = false;
                        }
                        let screen_ready = inv_screen_open || inv_screen_warned;
                        drain_inv_queue(&mut conn, name, &mut inv_queue, screen_ready).await?;
                    }
                    other => state::log(name, format!("Command ignored in AFK mode: {other:?}")),
                }
            }
        }
    }
    Ok(())
}
