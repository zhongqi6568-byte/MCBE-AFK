//! Shared state between the Android shell and the bot runtime (no GUI here).
//!
//! Each bot owns an unbounded command channel; the shell pushes commands in,
//! the runtime task consumes them and writes back status / position / log.

use serde::{Deserialize, Serialize};
use std::collections::{HashMap, VecDeque};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use tokio::sync::mpsc::UnboundedSender;

/// 详细日志开关：默认关闭。关闭时不往 detail 桶记收发数据包，也不写 be_afk.log，
/// 避免长时间挂机把内存/存储撑爆；由界面上的「详细日志」开关控制。
static DETAIL_ENABLED: AtomicBool = AtomicBool::new(false);

pub fn set_detail_enabled(on: bool) {
    DETAIL_ENABLED.store(on, Ordering::Relaxed);
}

pub fn detail_enabled() -> bool {
    DETAIL_ENABLED.load(Ordering::Relaxed)
}

/// Bot edition. This project targets Bedrock only, but the enum keeps the
/// serialized wire shape compatible with any future Java side.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum Edition {
    Java,
    Bedrock,
}

impl Edition {
    pub fn default_port(self) -> u16 {
        match self {
            Edition::Java => 25565,
            Edition::Bedrock => 19132,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum Status {
    Offline,
    Connecting,
    Online,
    Error,
}

impl Status {
    pub fn as_str(self) -> &'static str {
        match self {
            Status::Offline => "offline",
            Status::Connecting => "connecting",
            Status::Online => "online",
            Status::Error => "error",
        }
    }
}

/// Commands the shell can push to a running bot.
///
/// Wire shape uses an internal `type` tag; every variant is an explicit
/// struct so the JSON is stable across the Rust core and the Java shell.
#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum Cmd {
    Chat { value: String },
    Command { value: String },
    Goto { x: f64, y: f64, z: f64 },
    Follow { value: String },
    Stop,
    Disconnect,
    ClickSlot { slot: usize },
    FormButton { button: Option<usize> },
    CloseWindow,
    /// 背包：从容器格拿起物品到光标（amount=0 表示整组，否则拆分取走指定数量）。
    InvTake { container: i32, slot: u32, amount: u16 },
    /// 背包：把光标物品放到目标格（同物品合并 / 空格放入 / 不同物品交换）。
    InvPlace { container: i32, slot: u32 },
    /// 背包：把光标物品放回拿起时的原格。
    InvReturn,
    /// 背包：选中源格后点击目标格——目标有物品则互换两格，目标为空则移动到目标格。
    InvTransfer {
        from_container: i32,
        from_slot: u32,
        to_container: i32,
        to_slot: u32,
    },
    /// 切换手持物品快捷栏格（0~8，对应界面输入的 1~9）。
    SelectHotbar { slot: u32 },
}

/// Online identity handed over from the Kotlin MinecraftAuth session.
///
/// `priv_scalar` is the base64 of the 48-byte big-endian P-384 session private
/// scalar (the sessionKeyPair from BedrockAuthManager); `mp_token` is the
/// multiplayer signedToken bound to that session public key. Both are required
/// for an online identity; otherwise the connection falls back to offline.
#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct AuthCreds {
    #[serde(default)]
    pub priv_scalar: Option<String>,
    #[serde(default)]
    pub mp_token: Option<String>,
    /// Certificate chain from MinecraftAuth (`mojangJwt`), required by 1.26.50+ BDS online auth.
    #[serde(default)]
    pub mojang_jwt: Option<String>,
    /// Certificate chain from MinecraftAuth (`identityJwt`), required by 1.26.50+ BDS online auth.
    #[serde(default)]
    pub identity_jwt: Option<String>,
    #[serde(default)]
    pub xuid: Option<String>,
    #[serde(default)]
    pub name: Option<String>,
}

impl AuthCreds {
    /// Enough to build an online (authenticated) connection identity.
    pub fn is_online(&self) -> bool {
        self.priv_scalar.is_some() && self.mp_token.is_some()
    }
}

/// Saved bot settings.
#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct BotConfig {
    pub name: String,
    pub edition: Edition,
    pub host: String,
    pub port: u16,
    #[serde(default)]
    pub use_account: bool,
    #[serde(default)]
    pub account: Option<String>,
    /// Bedrock protocol version number (e.g. 2259 for 1.26.70). 0/unknown falls
    /// back to the latest supported version in the runtime.
    #[serde(default)]
    pub protocol: u32,
    /// 掉线重连等待区间（秒），区间内随机取值；由壳推送，UI 可配。
    #[serde(default = "default_reconnect_min")]
    pub reconnect_min: u32,
    #[serde(default = "default_reconnect_max")]
    pub reconnect_max: u32,
    /// Online identity from the signed-in MinecraftAuth session. None/offline
    /// fields => offline identity.
    #[serde(default)]
    pub auth: Option<AuthCreds>,
    /// Shell-side diagnostic note (credential extraction result) written into
    /// the core log so it shows on the detail page.
    #[serde(default)]
    pub diag: Option<String>,
    /// 是否启用「无法被攻击」修复流程（设置页开关关闭时为 true；默认关闭修复 = false）。
    #[serde(default)]
    pub fix_attackable: bool,
}

impl BotConfig {
    pub fn resolve_port(&self) -> u16 {
        if self.port == 0 {
            self.edition.default_port()
        } else {
            self.port
        }
    }

    /// Effective protocol number; falls back to 2259 (1.26.70) when unset.
    pub fn resolve_protocol(&self) -> u32 {
        if self.protocol == 0 {
            2259
        } else {
            self.protocol
        }
    }

    /// Random delay inside the configured [min, max] reconnect window.
    pub fn reconnect_delay_secs(&self) -> u64 {
        let lo = self.reconnect_min.max(1) as u64;
        let hi = self.reconnect_max.max(self.reconnect_min).max(1) as u64;
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.subsec_nanos())
            .unwrap_or(0) as u64;
        lo + nanos % (hi - lo + 1)
    }
}

pub fn default_reconnect_min() -> u32 {
    10
}

pub fn default_reconnect_max() -> u32 {
    30
}

/// 服务器聊天行（TextPacket 解析出的文本），带单调递增 id 供壳层增量镜像。
#[derive(Clone, Debug, Serialize)]
pub struct ChatLine {
    pub id: u64,
    pub time: String,
    pub text: String,
}

/// 一个玩家的位置（名字 + 坐标）。
#[derive(Clone, Debug, Serialize)]
pub struct PlayerPos {
    pub name: String,
    pub x: f64,
    pub y: f64,
    pub z: f64,
}

/// 单个物品格里的物品堆。
#[derive(Clone, Copy, Debug, Default, Serialize, Deserialize)]
pub struct InvItem {
    pub id: i32,
    pub count: u16,
    pub aux: u32,
    /// 当前耐久损耗（NBT Damage 或旧版 aux），0 表示满耐久/无耐久。
    #[serde(default)]
    pub damage: i32,
    /// 服务端下发的物品堆网络 ID（ItemStackRequest 的 raw_id）。
    #[serde(default)]
    pub net_id: i32,
    /// net id 变体（0=ServerItemStackId / 1=RequestId / 2=LegacyRequestId）。
    #[serde(default)]
    pub net_variant: u8,
    /// 最大耐久（0 表示无耐久条）。
    #[serde(default)]
    pub max_durability: u16,
    /// 最大堆叠数。
    #[serde(default)]
    pub max_stack: u16,
    /// user_data_buffer 的 FNV 指纹，用于判断两个堆能否合并。
    #[serde(default)]
    pub data_hash: u64,
}

/// ItemStackRequest 里的槽位引用（container 用协议 ContainerEnumName 数值）。
#[derive(Clone, Copy, Debug)]
pub struct SlotRef {
    pub container: i8,
    pub slot: i8,
    pub raw_id: i32,
}

/// 一次要发送给服务端的物品请求动作（先只做拿起/放下/交换）。
#[derive(Clone, Copy, Debug)]
pub enum InvAction {
    Take {
        amount: u8,
        src: SlotRef,
        dst: SlotRef,
    },
    Place {
        amount: u8,
        src: SlotRef,
        dst: SlotRef,
    },
    Swap {
        src: SlotRef,
        dst: SlotRef,
    },
}

/// 待服务端确认的背包请求快照；失败/超时时回滚本地状态。
#[derive(Clone, Debug)]
pub struct InvPending {
    pub request_id: i32,
    pub sent_ms: u64,
    pub containers: HashMap<i32, Vec<InvItem>>,
    pub cursor: InvItem,
    pub cursor_origin: Option<(i32, u32)>,
    pub cursor_net_id: i32,
}

/// 服务端 ItemStackResponsePacket 解析出来的统一结构。
#[derive(Clone, Debug)]
pub struct InvResponse {
    pub ok: bool,
    /// 服务端结果枚举的可读名（Success / FailedToValidateSrcSlot …），仅用于日志。
    pub result: String,
    pub request_id: i32,
    pub containers: Vec<InvResponseContainer>,
}

#[derive(Clone, Debug)]
pub struct InvResponseContainer {
    /// 统一后的协议容器数值（12=玩家背包 / 6=盔甲 / 34=副手 / 59=光标）。
    /// 服务端回包里的 28(Hotbar)/29(Inventory) 已合并映射成 12。
    pub container: i8,
    pub slots: Vec<InvResponseSlot>,
}

#[derive(Clone, Debug)]
pub struct InvResponseSlot {
    pub slot: i8,
    pub count: i8,
    pub net_id: i32,
    pub durability_correction: i32,
}

/// 解析后的事件：把各协议版本的物品堆结构统一成同一份数据交给 state。
#[derive(Clone, Debug)]
pub enum InvEvent {
    /// InventoryContentPacket：整箱物品内容（container 0 是玩家背包）。
    Content { container_id: i32, slots: Vec<InvItem> },
    /// InventorySlotPacket：单个格子更新。
    Slot { container_id: i32, slot: u32, item: InvItem },
    /// MobEquipmentPacket：当前选中快捷栏格子 / 手持物品。
    Equip {
        target_runtime_id: u64,
        container_id: i32,
        slot: i32,
        selected_slot: i32,
        item: InvItem,
    },
}

/// 玩家经验属性（来自服务端 UpdateAttributesPacket）：
/// `minecraft:player.level` 为当前等级，`minecraft:player.experience` 为当前等级内的
/// 经验进度（0.0~1.0）。未收到对应属性时保持 None，界面显示 —。
#[derive(Clone, Copy, Debug, Default)]
pub struct PlayerExp {
    pub level: Option<f32>,
    pub progress: Option<f32>,
}

pub struct BotInfo {
    pub config: BotConfig,
    pub status: Status,
    pub position: Option<(f64, f64, f64)>,
    /// 玩家经验（等级 / 当前等级内进度）。
    pub player_exp: PlayerExp,
    /// 最近一次进入 Online 的本地时间戳（ms），0 = 当前不在线；用于前端算在线时长。
    pub online_since_ms: u64,
    /// 最近收到的服务器聊天（最多 200 条）。
    pub chat: VecDeque<ChatLine>,
    /// 玩家真实名字：actor unique id -> player_name（来自 PlayerListPacket / 关联解析）。
    pub player_names: HashMap<i64, String>,
    /// uuid(字符串) -> actor unique id，用于处理 PlayerList 的 Remove。
    pub player_uuid: HashMap<String, i64>,
    /// 其他玩家最新坐标（按出现顺序保存）。
    pub player_pos: Vec<(i64, (f64, f64, f64))>,
    /// AddPlayerPacket 带来的运行时 id -> 玩家名（进服前已在线的玩家只有它）。
    pub runtime_names: HashMap<i64, String>,
    /// uuid(字符串) -> 运行时 id（来自 AddPlayerPacket）。
    pub uuid_runtime: HashMap<String, i64>,
    /// 运行时 id -> AddPlayerPacket 里的坐标，用来和 PlayerLocation 的 id 对上。
    pub runtime_pos: HashMap<i64, (f64, f64, f64)>,
    /// actor unique id -> 运行时 id（同一个 uuid 在两边都出现过后建立）。
    pub unique_runtime: HashMap<i64, i64>,
    /// 物品运行时数字 ID -> 物品名（来自 ItemComponentPacket，各版本服务端不同）。
    pub item_names: HashMap<i32, String>,
    /// 容器 ID -> 格子列表（0 玩家背包 / 119 副手 / 120 盔甲）。
    pub containers: HashMap<i32, Vec<InvItem>>,
    /// 当前选中快捷栏格子（0~8）。
    pub selected_hotbar: i32,
    /// 光标上拿着的物品（未空时界面显示悬浮物品）。
    pub cursor: InvItem,
    /// 光标物品拿起时的原格（用于「放回」）。
    pub cursor_origin: Option<(i32, u32)>,
    /// 光标物品在服务端的 stack net id。
    pub cursor_net_id: i32,
    /// ItemStackRequest 的自增请求 ID。
    pub inv_req_seq: i32,
    /// 正在等待 ItemStackResponse 的请求。
    pub inv_pending: Option<InvPending>,
    /// 自动适配后实际使用的协议号（旧协议在多版本服务端上被踢时探测得出）。
    pub proto_override: Option<u32>,
    /// 本次连接尝试是否已登录成功（外层重连循环用于判断候选协议是否可用）。
    pub attempt_logged_in: bool,
    /// 收到 ItemStackRequest 违规/被踢标记，外层循环据此触发协议自动切换。
    pub inv_proto_violation: bool,
    /// 最近一次发送背包请求的时间戳（ms），用于兜底识别 BadPacket 踢线。
    pub inv_sent_ms: u64,
    pub log: VecDeque<String>,
    /// Detailed log: high-level events + every sent/received packet, newest-last.
    pub detail: VecDeque<String>,
    pub tx: Option<UnboundedSender<Cmd>>,
}

impl BotInfo {
    pub fn new(config: BotConfig) -> Self {
        Self {
            config,
            status: Status::Offline,
            position: None,
            player_exp: PlayerExp::default(),
            online_since_ms: 0,
            chat: VecDeque::new(),
            player_names: HashMap::new(),
            player_uuid: HashMap::new(),
            player_pos: Vec::new(),
            runtime_names: HashMap::new(),
            uuid_runtime: HashMap::new(),
            runtime_pos: HashMap::new(),
            unique_runtime: HashMap::new(),
            item_names: HashMap::new(),
            containers: HashMap::new(),
            selected_hotbar: 0,
            cursor: InvItem::default(),
            cursor_origin: None,
            cursor_net_id: 0,
            inv_req_seq: 0,
            inv_pending: None,
            proto_override: None,
            attempt_logged_in: false,
            inv_proto_violation: false,
            inv_sent_ms: 0,
            log: VecDeque::new(),
            detail: VecDeque::new(),
            tx: None,
        }
    }
}

#[derive(Default)]
pub struct Shared {
    pub bots: Vec<BotInfo>,
}

pub type SharedState = Arc<Mutex<Shared>>;

static GLOBAL: OnceLock<SharedState> = OnceLock::new();

pub fn global() -> &'static SharedState {
    GLOBAL.get_or_init(|| Arc::new(Mutex::new(Shared::default())))
}

fn now() -> String {
    crate::file_log::now_hms()
}

fn sanitize(msg: impl Into<String>) -> String {
    msg.into().chars().filter(|c| !c.is_control()).collect()
}

pub fn log(name: &str, msg: impl Into<String>) {
    let msg = sanitize(msg);
    let detail = detail_enabled();
    if detail {
        crate::file_log::append(name, &msg);
    }
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        let stamped = format!("[{}] {}", now(), msg);
        b.log.push_back(stamped.clone());
        while b.log.len() > 500 {
            b.log.pop_front();
        }
        if detail {
            b.detail.push_back(stamped);
            while b.detail.len() > 2000 {
                b.detail.pop_front();
            }
        }
    }
}

/// 坏包日志去重表：(bot 名小写, 包 ID)，每个会话每种包只提示一次，避免周期坏包刷屏。
static BAD_PACKETS: OnceLock<Mutex<HashMap<(String, u16), ()>>> = OnceLock::new();

fn bad_packets() -> &'static Mutex<HashMap<(String, u16), ()>> {
    BAD_PACKETS.get_or_init(|| Mutex::new(HashMap::new()))
}

/// 记录一个无法解析的数据包；同一个 bot 的同一种包 ID 只记第一条，后续静默跳过。
pub fn log_bad_packet(name: &str, packet_id: u16, err: &str) {
    let first = {
        let mut seen = bad_packets().lock().unwrap_or_else(|e| e.into_inner());
        seen.insert((name.to_ascii_lowercase(), packet_id), ()).is_none()
    };
    if first {
        log(
            name,
            format!("忽略无法解析的数据包 id={packet_id}: {err}（同类错误后续不再重复）"),
        );
    }
}

/// Packet-level detail (sent/received). Only lands in the "详细日志" bucket and
/// the on-disk file; the normal "脚本日志" tab stays high-level. Gated by the
/// 「详细日志」 switch, which is off by default.
pub fn packet_log(name: &str, msg: impl Into<String>) {
    if !detail_enabled() {
        return;
    }
    let msg = sanitize(msg);
    crate::file_log::append(name, &msg);
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        b.detail.push_back(format!("[{}] {}", now(), msg));
        while b.detail.len() > 2000 {
            b.detail.pop_front();
        }
    }
}

pub fn set_status(name: &str, status: Status) {
    if status != Status::Online {
        // 新会话重新统计坏包日志去重表，避免把上次会话的包 ID 一直压着。
        let lower = name.to_ascii_lowercase();
        bad_packets()
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .retain(|(n, _), _| *n != lower);
    }
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        if status == Status::Online {
            if b.status != Status::Online || b.online_since_ms == 0 {
                b.online_since_ms = now_ms();
            }
        } else {
            b.online_since_ms = 0;
        }
        b.status = status;
        if status != Status::Online {
            b.position = None;
            b.player_exp = PlayerExp::default();
            b.player_names.clear();
            b.player_uuid.clear();
            b.player_pos.clear();
            b.runtime_names.clear();
            b.uuid_runtime.clear();
            b.runtime_pos.clear();
            b.unique_runtime.clear();
            b.item_names.clear();
            b.containers.clear();
            b.selected_hotbar = 0;
            b.cursor = InvItem::default();
            b.cursor_origin = None;
            b.cursor_net_id = 0;
            b.inv_req_seq = 0;
            b.inv_pending = None;
        }
    }
}

fn pos_close(a: (f64, f64, f64), b: (f64, f64, f64)) -> bool {
    (a.0 - b.0).abs() <= 0.05 && (a.1 - b.1).abs() <= 0.05 && (a.2 - b.2).abs() <= 0.05
}

impl BotInfo {
    /// 把 PlayerList 的 unique id 与 AddPlayer 的运行时 id 通过同一玩家关联起来，
    /// 让先于 bot 进服的玩家也能从 AddPlayer 拿到名字。
    fn link_player_ids(&mut self, unique_id: i64, runtime_id: i64, player_name: &str) {
        self.unique_runtime.insert(unique_id, runtime_id);
        self.runtime_names.insert(runtime_id, player_name.to_string());
        self.player_names.insert(unique_id, player_name.to_string());
        if !self.player_pos.iter().any(|(pid, _)| *pid == unique_id) {
            if let Some(pos) = self.runtime_pos.get(&runtime_id).copied() {
                self.player_pos.push((unique_id, pos));
                while self.player_pos.len() > 200 {
                    self.player_pos.remove(0);
                }
            }
        }
    }
}

/// 应用 PlayerListPacket：记录真实名字 / 处理移除。
pub fn apply_player_list(
    name: &str,
    adds: &[(i64, String, String)],
    removes: &[String],
) {
    let mut newly = Vec::new();
    {
        let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
        if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
            for (id, player_name, uuid) in adds {
                if !b.player_names.contains_key(id) {
                    newly.push((*id, player_name.clone()));
                }
                b.player_names.insert(*id, player_name.clone());
                b.player_uuid.insert(uuid.clone(), *id);
                if let Some(rt) = b.uuid_runtime.get(uuid).copied() {
                    b.link_player_ids(*id, rt, player_name);
                }
            }
            for uuid in removes {
                if let Some(id) = b.player_uuid.remove(uuid) {
                    b.player_names.remove(&id);
                    b.player_pos.retain(|(pid, _)| *pid != id);
                    if let Some(rt) = b.unique_runtime.remove(&id) {
                        b.runtime_names.remove(&rt);
                        b.runtime_pos.remove(&rt);
                    }
                }
                if let Some(rt) = b.uuid_runtime.remove(uuid) {
                    b.runtime_names.remove(&rt);
                    b.runtime_pos.remove(&rt);
                }
            }
        }
    }
    // 释放全局锁后再写日志（log 内部要再拿同一把锁）。
    for (id, player_name) in newly {
        log(name, format!("玩家列表: {player_name} (id={id})"));
    }
}

/// 应用 AddPlayerPacket：记录运行时 id 对应的名字 / uuid / 坐标，
/// 并尝试与 PlayerList（uuid -> unique id）或已到达的 PlayerLocation 坐标关联。
pub fn apply_add_player(
    name: &str,
    runtime_id: i64,
    player_name: &str,
    uuid: &str,
    pos: (f64, f64, f64),
) {
    let mut resolved_id: Option<i64> = None;
    {
        let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
        if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
            b.runtime_names.insert(runtime_id, player_name.to_string());
            b.uuid_runtime.insert(uuid.to_string(), runtime_id);
            b.runtime_pos.insert(runtime_id, pos);
            let known_uid = b.player_uuid.get(uuid).copied();
            let matched = known_uid.or_else(|| {
                // 没有 PlayerList 条目时，用坐标把进服前已在线的玩家（只有 PlayerLocation 的 id）
                // 关联到刚收到的 AddPlayerPacket。
                b.player_pos
                    .iter()
                    .find(|(pid, p)| !b.player_names.contains_key(pid) && pos_close(*p, pos))
                    .map(|(pid, _)| *pid)
            });
            if let Some(uid) = matched {
                if !b.player_names.contains_key(&uid) {
                    resolved_id = Some(uid);
                }
                b.link_player_ids(uid, runtime_id, player_name);
            }
        }
    }
    if let Some(uid) = resolved_id {
        log(name, format!("从玩家实体关联名字: {player_name} (id={uid})"));
    }
}

/// 记录其他玩家的坐标（PlayerLocationPacket），并尽量解析出玩家名。
pub fn set_player_location(name: &str, id: i64, pos: (f64, f64, f64)) {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        if let Some(slot) = b.player_pos.iter_mut().find(|(pid, _)| *pid == id) {
            slot.1 = pos;
        } else {
            b.player_pos.push((id, pos));
        }
        while b.player_pos.len() > 200 {
            b.player_pos.remove(0);
        }
        if !b.player_names.contains_key(&id) {
            let resolved = b
                .unique_runtime
                .get(&id)
                .and_then(|rt| b.runtime_names.get(rt))
                .cloned()
                // 个别服务端这里直接给运行时 id
                .or_else(|| b.runtime_names.get(&id).cloned())
                // 用坐标和 AddPlayerPacket 的坐标对上
                .or_else(|| {
                    b.runtime_pos
                        .iter()
                        .find(|(_, p)| pos_close(**p, pos))
                        .and_then(|(rt, _)| b.runtime_names.get(rt).cloned())
                });
            if let Some(player_name) = resolved {
                b.player_names.insert(id, player_name);
            }
        }
    }
}

fn now_ms() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

static CHAT_SEQ: AtomicU64 = AtomicU64::new(1);

/// 记录一条服务器聊天（TextPacket），壳层会镜像到聊天信息页并按会话落盘。
pub fn chat(name: &str, text: impl Into<String>) {
    let text = sanitize(text);
    if text.is_empty() {
        return;
    }
    let id = CHAT_SEQ.fetch_add(1, Ordering::Relaxed);
    let line = ChatLine { id, time: now(), text };
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        b.chat.push_back(line);
        while b.chat.len() > 200 {
            b.chat.pop_front();
        }
    }
}

/// 记录 ItemComponentPacket 下发的物品运行时 ID 表（服务端决定数字 ID 对应哪个物品）。
pub fn apply_item_names(name: &str, names: &[(i32, String)]) {
    if names.is_empty() {
        return;
    }
    let mut first = false;
    {
        let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
        if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
            first = b.item_names.is_empty();
            b.item_names.extend(names.iter().cloned());
        }
    }
    if first {
        log(name, format!("物品注册表已同步: {} 项", names.len()));
    }
}

/// 紧凑列出非空格子（下标:物品id x数量 #net_id），供详细日志核对 net id。
fn compact_inv(slots: &[InvItem]) -> String {
    let mut parts: Vec<String> = Vec::new();
    for (i, s) in slots.iter().enumerate() {
        if s.id != 0 && s.count > 0 {
            parts.push(format!("{i}:{}x{}#{}", s.id, s.count, s.net_id));
        }
    }
    if parts.is_empty() {
        "空".to_string()
    } else {
        parts.join(",")
    }
}

/// 当前选中的快捷栏格与物品（容器 0 尚未同步时返回 None）。
pub fn equip_snapshot(name: &str) -> Option<(i8, InvItem)> {
    let g = global().lock().unwrap_or_else(|e| e.into_inner());
    let b = g
        .bots
        .iter()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))?;
    let slots = b.containers.get(&0)?;
    let slot = b.selected_hotbar.clamp(0, 8) as usize;
    let item = slots.get(slot).copied().unwrap_or_default();
    Some((slot as i8, item))
}

/// 更新本地选中的快捷栏格（0~8）。
pub fn set_selected_hotbar(name: &str, slot: i32) {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        b.selected_hotbar = slot.clamp(0, 8);
    }
}

/// 应用背包/容器数据包（只读展示，先不改动服务端状态）。
pub fn apply_inv_event(name: &str, ev: &InvEvent) {
    let mut log_line: Option<String> = None;
    let mut diag_line: Option<String> = None;
    {
        let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
        if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
            match ev {
                InvEvent::Content { container_id, slots } => {
                    let first = *container_id == 0 && !b.containers.contains_key(container_id);
                    b.containers.insert(*container_id, slots.clone());
                    if first {
                        let occupied = slots.iter().filter(|s| s.id != 0 && s.count > 0).count();
                        log_line = Some(format!(
                            "背包内容已同步: {occupied} 格有物品 (共 {} 格)",
                            slots.len()
                        ));
                    }
                    if matches!(*container_id, 0 | 119 | 120) {
                        diag_line = Some(format!(
                            "容器 {container_id} 内容({} 格): {}",
                            slots.len(),
                            compact_inv(slots)
                        ));
                    }
                }
                InvEvent::Slot { container_id, slot, item } => {
                    let vec = b.containers.entry(*container_id).or_insert_with(|| {
                        if *container_id == 0 {
                            vec![InvItem::default(); 36]
                        } else {
                            Vec::new()
                        }
                    });
                    let idx = *slot as usize;
                    if idx >= vec.len() {
                        vec.resize(idx + 1, InvItem::default());
                    }
                    vec[idx] = *item;
                    if matches!(*container_id, 0 | 119 | 120) {
                        diag_line = Some(format!(
                            "容器 {container_id} 槽{slot} 更新: {}x{}#{}",
                            item.id, item.count, item.net_id
                        ));
                    }
                }
                InvEvent::Equip {
                    container_id,
                    slot,
                    selected_slot,
                    item,
                    ..
                } => {
                    b.selected_hotbar = (*selected_slot).clamp(0, 8);
                    if *container_id == 0 && *slot >= 0 && *slot < 36 {
                        let vec = b
                            .containers
                            .entry(0)
                            .or_insert_with(|| vec![InvItem::default(); 36]);
                        if vec.len() < 36 {
                            vec.resize(36, InvItem::default());
                        }
                        let idx = *slot as usize;
                        let mut next = *item;
                        // MobEquipment 的物品堆可能不带网络 ID，同一物品时保留背包里已同步的 net id
                        if next.id != 0 && next.net_id == 0 && vec[idx].id == next.id {
                            next.net_id = vec[idx].net_id;
                            next.net_variant = vec[idx].net_variant;
                        }
                        vec[idx] = next;
                        diag_line = Some(format!(
                            "手持更新: 选中{} 槽{} {}x{}#{}",
                            b.selected_hotbar, slot, next.id, next.count, next.net_id
                        ));
                    }
                }
            }
        }
    }
    if let Some(line) = log_line {
        log(name, line);
    }
    if let Some(line) = diag_line {
        packet_log(name, line);
    }
}

// ---------- 背包交互（ItemStackRequest） ----------

/// 界面容器号 -> 协议 ContainerEnumName 数值。
fn wire_container(container: i32) -> Option<i8> {
    match container {
        0 => Some(12),   // CombinedHotbarAndInventoryContainer
        119 => Some(34), // OffhandContainer
        120 => Some(6),  // ArmorContainer
        _ => None,
    }
}

/// 界面容器格 -> ItemStackRequest 槽位下标。
fn wire_slot(container: i32, slot: u32) -> Option<i8> {
    let limit = match container {
        0 => 36,
        119 => 1,
        120 => 4,
        _ => return None,
    };
    if (slot as usize) < limit {
        Some(slot as i8)
    } else {
        None
    }
}

fn inv_slot_ref(item: &InvItem, container: i32, slot: u32) -> Option<SlotRef> {
    Some(SlotRef {
        container: wire_container(container)?,
        slot: wire_slot(container, slot)?,
        raw_id: if item.id == 0 { 0 } else { item.net_id },
    })
}

fn cursor_slot_ref(b: &BotInfo) -> Option<SlotRef> {
    Some(SlotRef {
        container: 59, // CursorContainer
        slot: 0,
        raw_id: if b.cursor.id == 0 { 0 } else { b.cursor_net_id },
    })
}

fn get_inv_slot(b: &BotInfo, container: i32, slot: u32) -> InvItem {
    b.containers
        .get(&container)
        .and_then(|v| v.get(slot as usize))
        .copied()
        .unwrap_or_default()
}

fn set_inv_slot(b: &mut BotInfo, container: i32, slot: u32, item: InvItem) {
    let vec = b.containers.entry(container).or_insert_with(|| {
        if container == 0 {
            vec![InvItem::default(); 36]
        } else {
            Vec::new()
        }
    });
    let idx = slot as usize;
    if idx >= vec.len() {
        vec.resize(idx + 1, InvItem::default());
    }
    vec[idx] = if item.id == 0 || item.count == 0 {
        InvItem::default()
    } else {
        item
    };
}

fn same_stack_item(a: &InvItem, b: &InvItem) -> bool {
    a.id == b.id
        && a.aux == b.aux
        && a.damage == b.damage
        && a.data_hash == b.data_hash
}

/// 按服务端物品注册表解析出的名字查最大堆叠；名字未知时才退回 ID 表。
fn item_max_stack(b: &BotInfo, item: &InvItem) -> u32 {
    let name = b
        .item_names
        .get(&item.id)
        .cloned()
        .or_else(|| crate::item_names::lookup(item.id).map(|s| s.to_string()))
        .unwrap_or_default();
    if name.is_empty() {
        if item.max_stack > 0 {
            return item.max_stack as u32;
        }
        return crate::item_data::max_stack(item.id) as u32;
    }
    crate::item_stats::stats_by_name(&name)
        .map(|s| s.0 as u32)
        .unwrap_or(64)
        .max(1)
}

fn snapshot_pending(b: &BotInfo, request_id: i32) -> InvPending {
    InvPending {
        request_id,
        sent_ms: now_ms(),
        containers: b.containers.clone(),
        cursor: b.cursor,
        cursor_origin: b.cursor_origin,
        cursor_net_id: b.cursor_net_id,
    }
}

fn next_inv_req(b: &mut BotInfo) -> i32 {
    // 真实客户端的 ItemStackRequest ID 约定为负奇数（-1, -3, -5 ...），
    // 这里保持一致，避免个别服务端按符号判断请求合法性。
    b.inv_req_seq = if b.inv_req_seq == 0 || b.inv_req_seq <= -1_000_000_000 {
        -1
    } else {
        b.inv_req_seq - 2
    };
    b.inv_req_seq
}

/// 是否还有背包请求在等待服务端确认（连接循环据此串行发送）。
pub fn inv_busy(name: &str) -> bool {
    let g = global().lock().unwrap_or_else(|e| e.into_inner());
    g.bots
        .iter()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
        .map(|b| b.inv_pending.is_some())
        .unwrap_or(false)
}

/// 记录一次连接尝试开始（尚未登录成功）。
pub fn note_attempt_start(name: &str) {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        b.attempt_logged_in = false;
    }
}

/// 登录成功（收到 PlayStatus::LoginSuccess）。
pub fn note_login_ok(name: &str) {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        b.attempt_logged_in = true;
    }
}

/// 取走并清零本次尝试的“是否登录成功”标记。
pub fn take_attempt_login_ok(name: &str) -> bool {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    g.bots
        .iter_mut()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
        .map(|b| std::mem::replace(&mut b.attempt_logged_in, false))
        .unwrap_or(false)
}

/// 记录刚发送了一次背包请求。
pub fn note_inv_request_sent(name: &str) {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        b.inv_sent_ms = now_ms();
    }
}

/// 最近 `within_ms` 毫秒内是否发过背包请求。
pub fn inv_request_recently(name: &str, within_ms: u64) -> bool {
    let g = global().lock().unwrap_or_else(|e| e.into_inner());
    g.bots
        .iter()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
        .map(|b| b.inv_sent_ms != 0 && now_ms().saturating_sub(b.inv_sent_ms) <= within_ms)
        .unwrap_or(false)
}

/// 收到服务端的 ItemStackRequest 数据包违规提示。
pub fn note_inv_proto_violation(name: &str) {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        b.inv_proto_violation = true;
    }
}

/// 取走并清零 ItemStackRequest 违规标记。
pub fn take_inv_proto_violation(name: &str) -> bool {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    g.bots
        .iter_mut()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
        .map(|b| std::mem::replace(&mut b.inv_proto_violation, false))
        .unwrap_or(false)
}

/// 读取自动适配后的协议号。
pub fn proto_override_for(name: &str) -> Option<u32> {
    let g = global().lock().unwrap_or_else(|e| e.into_inner());
    g.bots
        .iter()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
        .and_then(|b| b.proto_override)
}

/// 保存/清除自动适配后的协议号。
pub fn set_proto_override(name: &str, proto: Option<u32>) {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        b.proto_override = proto;
    }
}

/// 同一服务器上其它运行中账号使用的新协议，作为自动切换的首选候选。
pub fn peer_protocol_for(name: &str, host: &str, port: u16) -> Option<u32> {
    let g = global().lock().unwrap_or_else(|e| e.into_inner());
    let host = host.trim().to_ascii_lowercase();
    let mut best: Option<u32> = None;
    for b in &g.bots {
        if b.config.name.eq_ignore_ascii_case(name) {
            continue;
        }
        if b.config.host.trim().to_ascii_lowercase() == host
            && b.config.resolve_port() == port
            && b.tx.is_some()
        {
            let p = b.proto_override.unwrap_or_else(|| b.config.resolve_protocol());
            if p >= 2168 && best.map(|cur| p > cur).unwrap_or(true) {
                best = Some(p);
            }
        }
    }
    best
}

/// 规划「拿起」：从容器格取整组或拆出指定数量到光标。
pub fn inv_plan_take(
    name: &str,
    container: i32,
    slot: u32,
    amount: u16,
) -> Result<Option<(i32, InvAction)>, String> {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    let b = g
        .bots
        .iter_mut()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
        .ok_or_else(|| "账号不存在".to_string())?;
    if b.status != Status::Online {
        return Err("账号未在线".to_string());
    }
    if b.inv_pending.is_some() {
        return Err("上一个背包操作还在确认中".to_string());
    }
    let item = get_inv_slot(b, container, slot);
    if item.id == 0 || item.count == 0 {
        return Ok(None);
    }
    if b.cursor.id != 0 && b.cursor.count > 0 {
        return Err("光标本已有物品，请先放下".to_string());
    }
    let src_ref = inv_slot_ref(&item, container, slot).ok_or_else(|| "不支持的容器格子".to_string())?;
    let dst_ref = SlotRef {
        container: 59,
        slot: 0,
        raw_id: 0,
    };
    let take = if amount == 0 || amount >= item.count {
        item.count
    } else {
        amount.max(1).min(item.count)
    };
    if take == 0 {
        return Ok(None);
    }
    let req_id = next_inv_req(b);
    let pending = snapshot_pending(b, req_id);

    let full = take == item.count;
    let mut left = item;
    left.count -= take;
    set_inv_slot(b, container, slot, left);

    let mut cur = item;
    cur.count = take;
    b.cursor = cur;
    b.cursor_origin = Some((container, slot));
    // 整组拿到光标时服务端一般沿用原 stack net id；拆分出的新堆由响应回填新 id
    b.cursor_net_id = if full { item.net_id } else { 0 };
    b.inv_pending = Some(pending);

    Ok(Some((
        req_id,
        InvAction::Take {
            amount: take as u8,
            src: src_ref,
            dst: dst_ref,
        },
    )))
}

fn plan_place_locked(b: &mut BotInfo, container: i32, slot: u32) -> Result<Option<(i32, InvAction)>, String> {
    if b.status != Status::Online {
        return Err("账号未在线".to_string());
    }
    if b.inv_pending.is_some() {
        return Err("上一个背包操作还在确认中".to_string());
    }
    if b.cursor.id == 0 || b.cursor.count == 0 {
        return Ok(None);
    }
    let cursor_ref =
        cursor_slot_ref(b).ok_or_else(|| "光标槽位无效".to_string())?;
    let target = get_inv_slot(b, container, slot);
    let target_ref =
        inv_slot_ref(&target, container, slot).ok_or_else(|| "不支持的容器格子".to_string())?;
    let cur = b.cursor;
    let req_id = next_inv_req(b);

    if target.id != 0 && same_stack_item(&cur, &target) {
        // 同物品：叠加合并，最多补到最大堆叠
        let max_stack = item_max_stack(b, &target).max(1);
        let space = max_stack.saturating_sub(target.count as u32);
        if space == 0 {
            return Ok(None);
        }
        let amount = (cur.count as u32).min(space).max(1) as u16;
        let pending = snapshot_pending(b, req_id);
        let mut new_target = target;
        new_target.count += amount;
        set_inv_slot(b, container, slot, new_target);
        if amount >= b.cursor.count {
            b.cursor = InvItem::default();
            b.cursor_origin = None;
            b.cursor_net_id = 0;
        } else {
            b.cursor.count -= amount;
        }
        b.inv_pending = Some(pending);
        return Ok(Some((
            req_id,
            InvAction::Place {
                amount: amount as u8,
                src: cursor_ref,
                dst: target_ref,
            },
        )));
    }

    if target.id == 0 || target.count == 0 {
        // 空位：整组放入（保留原 stack net id，服务端分配新 id 时由响应回填）
        let pending = snapshot_pending(b, req_id);
        set_inv_slot(b, container, slot, cur);
        b.cursor = InvItem::default();
        b.cursor_origin = None;
        b.cursor_net_id = 0;
        b.inv_pending = Some(pending);
        return Ok(Some((
            req_id,
            InvAction::Place {
                amount: cur.count as u8,
                src: cursor_ref,
                dst: target_ref,
            },
        )));
    }

    // 不同物品：交换光标与目标格（两个物品堆各自保留原 stack net id）
    let pending = snapshot_pending(b, req_id);
    b.cursor = target;
    b.cursor_origin = Some((container, slot));
    b.cursor_net_id = target.net_id;
    set_inv_slot(b, container, slot, cur);
    b.inv_pending = Some(pending);
    Ok(Some((req_id, InvAction::Swap { src: cursor_ref, dst: target_ref })))
}

/// 规划「放下」：光标物品放到目标格（合并 / 放入 / 交换）。
pub fn inv_plan_place(
    name: &str,
    container: i32,
    slot: u32,
) -> Result<Option<(i32, InvAction)>, String> {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    let b = g
        .bots
        .iter_mut()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
        .ok_or_else(|| "账号不存在".to_string())?;
    plan_place_locked(b, container, slot)
}

/// 规划「放回」：把光标物品放回拿起时的原格。
pub fn inv_plan_return(name: &str) -> Result<Option<(i32, InvAction)>, String> {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    let b = g
        .bots
        .iter_mut()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
        .ok_or_else(|| "账号不存在".to_string())?;
    if b.cursor.id == 0 || b.cursor.count == 0 {
        return Ok(None);
    }
    let (container, slot) = b
        .cursor_origin
        .ok_or_else(|| "没有可放回的原格".to_string())?;
    plan_place_locked(b, container, slot as u32)
}

/// 规划「选中后点目标格」：目标有物品则整格互换（Swap），目标为空则移动（Place）。
pub fn inv_plan_transfer(
    name: &str,
    from_container: i32,
    from_slot: u32,
    to_container: i32,
    to_slot: u32,
) -> Result<Option<(i32, InvAction)>, String> {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    let b = g
        .bots
        .iter_mut()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
        .ok_or_else(|| "账号不存在".to_string())?;
    if b.status != Status::Online {
        return Err("账号未在线".to_string());
    }
    if b.inv_pending.is_some() {
        return Err("上一个背包操作还在确认中".to_string());
    }
    if from_container == to_container && from_slot == to_slot {
        return Ok(None);
    }
    let src = get_inv_slot(b, from_container, from_slot);
    if src.id == 0 || src.count == 0 {
        return Ok(None);
    }
    let target = get_inv_slot(b, to_container, to_slot);
    let src_ref = inv_slot_ref(&src, from_container, from_slot)
        .ok_or_else(|| "源格子不支持移动".to_string())?;
    let dst_ref = inv_slot_ref(&target, to_container, to_slot)
        .ok_or_else(|| "目标格子不支持移动".to_string())?;
    let req_id = next_inv_req(b);
    let pending = snapshot_pending(b, req_id);

    if target.id != 0 && target.count > 0 {
        // 目标有物品：整格互换（两个物品堆各自保留原 stack net id）
        set_inv_slot(b, from_container, from_slot, target);
        set_inv_slot(b, to_container, to_slot, src);
        b.inv_pending = Some(pending);
        return Ok(Some((
            req_id,
            InvAction::Swap {
                src: src_ref,
                dst: dst_ref,
            },
        )));
    }

    // 目标为空：整组移动到目标格（保留原 stack net id，新 id 由响应回填）
    set_inv_slot(b, from_container, from_slot, InvItem::default());
    set_inv_slot(b, to_container, to_slot, src);
    b.inv_pending = Some(pending);
    Ok(Some((
        req_id,
        InvAction::Place {
            amount: src.count as u8,
            src: src_ref,
            dst: dst_ref,
        },
    )))
}

/// 应用 ItemStackResponsePacket：成功时合并服务端下发的数量/网络 ID，失败时回滚。
pub fn apply_inv_response(name: &str, responses: &[InvResponse]) {
    let mut logs: Vec<String> = Vec::new();
    let mut diags: Vec<String> = Vec::new();
    {
        let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
        let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) else {
            return;
        };
        for resp in responses {
            let Some(pending) = b.inv_pending.take() else {
                diags.push(format!(
                    "收到背包响应 #{}（{}），但当前没有等待中的请求，已忽略",
                    resp.request_id, resp.result
                ));
                continue;
            };
            let pending_id = pending.request_id;
            if pending_id != resp.request_id {
                // 不是当前等待的请求（旧包/乱序），忽略并保留当前等待状态
                b.inv_pending = Some(pending);
                diags.push(format!(
                    "收到背包响应 #{}（{}），与等待中的 #{pending_id} 不匹配，已忽略",
                    resp.request_id, resp.result
                ));
                continue;
            }
            if !resp.ok {
                b.containers = pending.containers;
                b.cursor = pending.cursor;
                b.cursor_origin = pending.cursor_origin;
                b.cursor_net_id = pending.cursor_net_id;
                logs.push(format!(
                    "服务端拒绝背包操作（request {}，{}），已回滚",
                    resp.request_id, resp.result
                ));
                continue;
            }
            let mut applied: Vec<String> = Vec::new();
            for c in &resp.containers {
                let is_cursor = c.container == 59;
                let state_cid = match c.container {
                    // 12=合并背包；28/29=现代服务端的快捷栏/主背包拆分容器
                    12 | 28 | 29 => Some(0),
                    34 => Some(119),
                    6 => Some(120),
                    _ => None,
                };
                for s in &c.slots {
                    let count = if s.count <= 0 { 0u16 } else { s.count as u16 };
                    if is_cursor {
                        if count == 0 {
                            b.cursor = InvItem::default();
                            b.cursor_origin = None;
                            b.cursor_net_id = 0;
                            applied.push("光标=空".to_string());
                        } else if b.cursor.id != 0 {
                            b.cursor.count = count;
                            if s.net_id != 0 {
                                b.cursor.net_id = s.net_id;
                                b.cursor_net_id = s.net_id;
                            }
                            applied.push(format!(
                                "光标={}x{}#{}",
                                b.cursor.id, b.cursor.count, b.cursor_net_id
                            ));
                        }
                        continue;
                    }
                    let Some(cid) = state_cid else { continue };
                    if s.slot < 0 {
                        continue;
                    }
                    let slot = s.slot as u32;
                    let label = if cid == 0 {
                        format!("槽{slot}")
                    } else {
                        format!("容器{cid}槽{slot}")
                    };
                    if count == 0 {
                        if let Some(v) = b.containers.get_mut(&cid) {
                            if (slot as usize) < v.len() {
                                v[slot as usize] = InvItem::default();
                            }
                        }
                        applied.push(format!("{label}=空"));
                    } else {
                        let vec = b.containers.entry(cid).or_insert_with(|| {
                            if cid == 0 {
                                vec![InvItem::default(); 36]
                            } else {
                                Vec::new()
                            }
                        });
                        if (slot as usize) >= vec.len() {
                            vec.resize(slot as usize + 1, InvItem::default());
                        }
                        let it = &mut vec[slot as usize];
                        if it.id != 0 {
                            it.count = count;
                            if s.net_id != 0 {
                                it.net_id = s.net_id;
                                it.net_variant = 0;
                            }
                            applied.push(format!("{label}={}x{}#{}", it.id, it.count, it.net_id));
                        } else {
                            applied.push(format!(
                                "{label}未预测(服务端 {count}#{})",
                                s.net_id
                            ));
                        }
                    }
                }
            }
            if applied.is_empty() {
                diags.push(format!("背包响应 #{} 成功（未携带槽位数据）", resp.request_id));
            } else {
                logs.push(format!(
                    "背包响应 #{} 成功: {}",
                    resp.request_id,
                    applied.join(", ")
                ));
            }
        }
    }
    for line in logs {
        log(name, line);
    }
    for line in diags {
        packet_log(name, line);
    }
}

/// 背包请求超时兜底：2.5 秒没收到 ItemStackResponse 就回滚，避免界面卡在失败状态。
pub fn inv_timeout(name: &str) -> bool {
    let mut rolled = false;
    {
        let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
        if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
            let expired = b
                .inv_pending
                .as_ref()
                .map(|p| now_ms().saturating_sub(p.sent_ms) >= 2500)
                .unwrap_or(false);
            if expired {
                if let Some(p) = b.inv_pending.take() {
                    b.containers = p.containers;
                    b.cursor = p.cursor;
                    b.cursor_origin = p.cursor_origin;
                    b.cursor_net_id = p.cursor_net_id;
                    rolled = true;
                }
            }
        }
    }
    if rolled {
        log(name, "背包操作超时未收到服务端确认，已回滚");
    }
    rolled
}

/// Write back the bot's current position. Called by the connection loop once
/// real protocol movement lands; kept for the shell snapshot.
#[allow(dead_code)]
pub fn set_position(name: &str, pos: (f64, f64, f64)) {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        b.position = Some(pos);
    }
}

/// 应用玩家自身属性里的等级 / 经验进度（只覆盖本次包中出现的字段）。
pub fn apply_player_exp(name: &str, level: Option<f32>, progress: Option<f32>) {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        if let Some(v) = level {
            b.player_exp.level = Some(v.max(0.0));
        }
        if let Some(v) = progress {
            b.player_exp.progress = Some(v.clamp(0.0, 1.0));
        }
    }
}

/// 新会话开始（StartGame）时清空旧会话的经验，等 UpdateAttributes 重新下发。
pub fn clear_player_exp(name: &str) {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        b.player_exp = PlayerExp::default();
    }
}

/// 设置页「无法被攻击」开关全局切换时，同步到所有已注册账号。
pub fn set_fix_attackable_all(enabled: bool) {
    let mut g = global().lock().unwrap_or_else(|e| e.into_inner());
    for b in &mut g.bots {
        b.config.fix_attackable = enabled;
    }
}

/// 当前账号是否开启「无法被攻击」修复（设置页开关关闭时 true）。
pub fn fix_attackable(name: &str) -> bool {
    let g = global().lock().unwrap_or_else(|e| e.into_inner());
    g.bots
        .iter()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
        .map(|b| b.config.fix_attackable)
        .unwrap_or(false)
}

/// Reconnect delay for a bot, read from its pushed config (UI 的 10~30s 区间).
pub fn reconnect_delay_for(name: &str) -> u64 {
    let g = global().lock().unwrap_or_else(|e| e.into_inner());
    match g.bots.iter().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        Some(b) => b.config.reconnect_delay_secs(),
        None => default_reconnect_min() as u64,
    }
}

pub fn find_bot(name: &str) -> Option<String> {
    let g = global().lock().unwrap_or_else(|e| e.into_inner());
    g.bots
        .iter()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
        .map(|b| b.config.name.clone())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cmd_chat_round_trip() {
        let j = r#"{"type":"Chat","value":"hello"}"#;
        match serde_json::from_str::<Cmd>(j).unwrap() {
            Cmd::Chat { value } => assert_eq!(value, "hello"),
            other => panic!("unexpected {other:?}"),
        }
    }

    #[test]
    fn cmd_follow_round_trip() {
        let j = r#"{"type":"Follow","value":"steve"}"#;
        match serde_json::from_str::<Cmd>(j).unwrap() {
            Cmd::Follow { value } => assert_eq!(value, "steve"),
            other => panic!("unexpected {other:?}"),
        }
    }

    #[test]
    fn cmd_command_round_trip() {
        let j = r#"{"type":"Command","value":"/help"}"#;
        match serde_json::from_str::<Cmd>(j).unwrap() {
            Cmd::Command { value } => assert_eq!(value, "/help"),
            other => panic!("unexpected {other:?}"),
        }
    }
}

