//! Runtime manager: owns the single shared tokio runtime and drives bots.
//!
//! The Android shell talks to this through the C ABI in `lib.rs`. The actual
//! Bedrock connection lives in `bedrock`; this file owns bot lifecycle,
//! command dispatch and snapshot serialization.

use crate::accounts;
use crate::auth;
use crate::state::{BotConfig, BotInfo, Cmd, Edition, Status};
use serde::Serialize;
use std::sync::{Mutex, OnceLock};
use tokio::runtime::Runtime;
use tokio::sync::mpsc::UnboundedSender;

/// Reported to the Minecraft services during login. Placeholder pinned to the
/// RakNet segment; the multi-version layer will pick this per target later.
const GAME_VERSION: &str = "1.26.51";
const PROTOCOL: i32 = 2193;

static RUNTIME: OnceLock<Runtime> = OnceLock::new();

pub fn runtime() -> &'static Runtime {
    RUNTIME.get_or_init(|| {
        crate::panic_hook::install();
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .thread_name("be-afk")
            .enable_all()
            .build()
            .expect("failed to build tokio runtime")
    })
}

/// 背包里一个非空格子的展示数据。
#[derive(Serialize)]
pub struct InvSlotView {
    pub container: i32,
    pub slot: u32,
    pub id: i32,
    pub count: u16,
    pub aux: u32,
    /// 物品名（如 diamond_sword），由服务端物品注册表 / 内置表解析。
    pub name: String,
    /// 最大堆叠数。
    pub max_stack: u16,
    /// 最大耐久（0 = 无耐久条）。
    pub max_durability: u16,
    /// 当前耐久损耗。
    pub damage: i32,
    /// 剩余耐久（max_durability - damage，无耐久为 0）。
    pub durability: i32,
}

fn item_name(b: &BotInfo, id: i32) -> String {
    b.item_names
        .get(&id)
        .cloned()
        .or_else(|| crate::item_names::lookup(id).map(|s| s.to_string()))
        .unwrap_or_default()
}

fn slot_view(b: &BotInfo, container: i32, slot: u32, item: &crate::state::InvItem) -> InvSlotView {
    let name = item_name(b, item.id);
    // 以服务端物品注册表解析出的名字为准查数值表：没有耐久的物品即使运行 ID 撞到工具 ID，也不会显示耐久条。
    let (max_stack, max_durability) = crate::item_data::resolve_stats(&name, item.id);
    let max_stack = max_stack.max(1);
    let (damage, durability) = if max_durability > 0 {
        let mut d = item.damage.max(0);
        if d == 0 && item.aux > 0 && item.aux <= max_durability as u32 {
            d = item.aux as i32;
        }
        let d = d.clamp(0, max_durability as i32);
        (d, (max_durability as i32 - d).clamp(0, max_durability as i32))
    } else {
        (0, 0)
    };
    InvSlotView {
        container,
        slot,
        id: item.id,
        count: item.count,
        aux: item.aux,
        name,
        max_stack,
        max_durability,
        damage,
        durability,
    }
}

fn build_inv_views(b: &BotInfo) -> (Vec<InvSlotView>, Option<InvSlotView>) {
    let mut inventory = Vec::new();
    let mut containers: Vec<(&i32, &Vec<crate::state::InvItem>)> = b.containers.iter().collect();
    containers.sort_by_key(|(cid, _)| **cid);
    for (cid, slots) in containers {
        for (idx, item) in slots.iter().enumerate() {
            if item.id == 0 || item.count == 0 {
                continue;
            }
            inventory.push(slot_view(b, *cid, idx as u32, item));
        }
    }
    inventory.sort_by_key(|s| (s.container, s.slot));
    let cursor = if b.cursor.id != 0 && b.cursor.count > 0 {
        Some(slot_view(b, -1, 0, &b.cursor))
    } else {
        None
    };
    (inventory, cursor)
}

/// One bot's public-facing snapshot (no channel internals).
#[derive(Serialize)]
pub struct BotView {
    pub name: String,
    pub edition: &'static str,
    pub host: String,
    pub port: u16,
    pub status: &'static str,
    pub position: Option<(f64, f64, f64)>,
    pub online_since_ms: u64,
    pub chat: Vec<crate::state::ChatLine>,
    /// 全部玩家位置：bot 自己（进服时的坐标）+ 其他玩家（带真实名字）。
    pub players: Vec<crate::state::PlayerPos>,
    /// 背包/盔甲/副手里的非空物品格。
    pub inventory: Vec<InvSlotView>,
    /// 光标上拿着的物品（无则为 null）。
    pub cursor: Option<InvSlotView>,
    pub selected_hotbar: i32,
    pub log: Vec<String>,
    pub detail: Vec<String>,
    pub use_account: bool,
}

impl From<&BotInfo> for BotView {
    fn from(b: &BotInfo) -> Self {
        let mut players = Vec::new();
        // bot 自己：进服 StartGamePacket 读到的初始坐标
        if let Some(pos) = b.position {
            players.push(crate::state::PlayerPos {
                name: b.config.name.clone(),
                x: pos.0,
                y: pos.1,
                z: pos.2,
            });
        }
        // 其他玩家：PlayerList 给出真实名字，PlayerLocation 给出坐标
        for (id, pos) in &b.player_pos {
            let name = b
                .player_names
                .get(id)
                .cloned()
                .unwrap_or_else(|| format!("未知玩家({id})"));
            players.push(crate::state::PlayerPos {
                name,
                x: pos.0,
                y: pos.1,
                z: pos.2,
            });
        }
        let (inventory, cursor) = build_inv_views(b);
        BotView {
            name: b.config.name.clone(),
            edition: match b.config.edition {
                Edition::Java => "java",
                Edition::Bedrock => "bedrock",
            },
            host: b.config.host.clone(),
            port: b.config.resolve_port(),
            status: b.status.as_str(),
            position: b.position,
            online_since_ms: b.online_since_ms,
            chat: b.chat.iter().cloned().collect(),
            players,
            inventory,
            cursor,
            selected_hotbar: b.selected_hotbar,
            log: b.log.iter().cloned().collect(),
            detail: b.detail.iter().cloned().collect(),
            use_account: b.config.use_account,
        }
    }
}

/// Register a bot from a config (replaces an existing same-named entry).
pub fn add_bot(config: BotConfig) {
    let name = config.name.clone();
    let diag = config.diag.clone();
    {
        let mut g = crate::state::global().lock().unwrap_or_else(|e| e.into_inner());
        if let Some(slot) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(&name)) {
            // Keep the live session intact: replacing BotInfo wholesale drops the
            // command channel, which silently kills a running/connecting bot.
            let keep_tx = slot.tx.clone();
            let keep_status = slot.status;
            let keep_pos = slot.position;
            let keep_log = std::mem::take(&mut slot.log);
            let keep_chat = std::mem::take(&mut slot.chat);
            let keep_since = slot.online_since_ms;
            let keep_names = std::mem::take(&mut slot.player_names);
            let keep_uuid = std::mem::take(&mut slot.player_uuid);
            let keep_player_pos = std::mem::take(&mut slot.player_pos);
            let keep_runtime_names = std::mem::take(&mut slot.runtime_names);
            let keep_uuid_runtime = std::mem::take(&mut slot.uuid_runtime);
            let keep_runtime_pos = std::mem::take(&mut slot.runtime_pos);
            let keep_unique_runtime = std::mem::take(&mut slot.unique_runtime);
            let keep_item_names = std::mem::take(&mut slot.item_names);
            let keep_containers = std::mem::take(&mut slot.containers);
            let keep_player_exp = slot.player_exp;
            let keep_selected_hotbar = slot.selected_hotbar;
            let keep_cursor = std::mem::take(&mut slot.cursor);
            let keep_cursor_origin = slot.cursor_origin;
            let keep_cursor_net_id = slot.cursor_net_id;
            let keep_inv_req_seq = slot.inv_req_seq;
            let keep_inv_pending = slot.inv_pending.take();
            let prev_proto = slot.config.protocol;
            let keep_proto_override = slot.proto_override;
            *slot = BotInfo::new(config);
            if slot.config.protocol == prev_proto {
                slot.proto_override = keep_proto_override;
            }
            slot.tx = keep_tx;
            slot.position = keep_pos;
            slot.log = keep_log;
            slot.chat = keep_chat;
            slot.online_since_ms = keep_since;
            slot.player_names = keep_names;
            slot.player_uuid = keep_uuid;
            slot.player_pos = keep_player_pos;
            slot.runtime_names = keep_runtime_names;
            slot.uuid_runtime = keep_uuid_runtime;
            slot.runtime_pos = keep_runtime_pos;
            slot.unique_runtime = keep_unique_runtime;
            slot.item_names = keep_item_names;
            slot.containers = keep_containers;
            slot.player_exp = keep_player_exp;
            slot.selected_hotbar = keep_selected_hotbar;
            slot.cursor = keep_cursor;
            slot.cursor_origin = keep_cursor_origin;
            slot.cursor_net_id = keep_cursor_net_id;
            slot.inv_req_seq = keep_inv_req_seq;
            slot.inv_pending = keep_inv_pending;
            if slot.tx.is_some() {
                slot.status = keep_status;
            }
        } else {
            g.bots.push(BotInfo::new(config));
        }
    }
    // state::log takes the same global Mutex; it must run AFTER the lock is
    // released (std Mutex is non-recursive — re-locking on the same thread
    // deadlocks and then blocks snapshot/start on the main thread).
    if let Some(d) = diag {
        crate::state::log(&name, d);
    }
}

/// Start the named bot on the shared runtime.
pub fn start_bot(name: &str) -> Result<(), String> {
    let name = crate::state::find_bot(name).ok_or_else(|| "no such bot".to_string())?;
    let (tx, rx) = tokio::sync::mpsc::unbounded_channel::<Cmd>();

    {
        let mut g = crate::state::global().lock().unwrap_or_else(|e| e.into_inner());
        let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(&name)) else {
            return Err("no such bot".to_string());
        };
        b.tx = Some(tx.clone());
        b.status = Status::Connecting;
    }

    let cfg = {
        let g = crate::state::global().lock().unwrap_or_else(|e| e.into_inner());
        let Some(b) = g.bots.iter().find(|b| b.config.name.eq_ignore_ascii_case(&name)) else {
            return Err("no such bot".to_string());
        };
        b.config.clone()
    };

    let handle = runtime().handle().clone();
    crate::bedrock::spawn(
        &handle,
        name.clone(),
        cfg.host.clone(),
        cfg.resolve_port(),
        cfg.resolve_protocol(),
        cfg.auth.clone().unwrap_or_default(),
        rx,
    );

    Ok(())
}

/// Push a command to a running bot.
pub fn send_cmd(name: &str, cmd: Cmd) -> Result<(), String> {
    let tx: UnboundedSender<Cmd> = {
        let g = crate::state::global().lock().unwrap_or_else(|e| e.into_inner());
        let b = g
            .bots
            .iter()
            .find(|b| b.config.name.eq_ignore_ascii_case(name))
            .ok_or_else(|| "no such bot".to_string())?;
        b.tx.clone().ok_or_else(|| "bot not running".to_string())?
    };
    tx.send(cmd).map_err(|e| e.to_string())
}

/// Disconnect and clear the command channel of a bot.
pub fn stop_bot(name: &str) -> Result<(), String> {
    let tx = {
        let g = crate::state::global().lock().unwrap_or_else(|e| e.into_inner());
        let b = g
            .bots
            .iter()
            .find(|b| b.config.name.eq_ignore_ascii_case(name))
            .ok_or_else(|| "no such bot".to_string())?;
        b.tx.clone()
    };
    if let Some(tx) = tx {
        let _ = tx.send(Cmd::Disconnect);
    }
    let mut g = crate::state::global().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(b) = g.bots.iter_mut().find(|b| b.config.name.eq_ignore_ascii_case(name)) {
        b.tx = None;
        b.status = Status::Offline;
    }
    Ok(())
}

/// Serialize all bot snapshots as a JSON array for the shell.
pub fn snapshot_json() -> String {
    let g = crate::state::global().lock().unwrap_or_else(|e| e.into_inner());
    let views: Vec<BotView> = g.bots.iter().map(BotView::from).collect();
    serde_json::to_string(&views).unwrap_or_else(|_| "[]".to_string())
}

/// 背包页专用的轻量快照（只含一个账号的背包/光标/选中快捷栏），供交互时高频轮询。
#[derive(Serialize)]
pub struct InventorySnapshotView {
    pub status: &'static str,
    pub online: bool,
    pub selected_hotbar: i32,
    pub cursor: Option<InvSlotView>,
    pub inventory: Vec<InvSlotView>,
    /// 玩家当前等级（服务端未下发时为 null）。
    pub exp_level: Option<i32>,
    /// 当前等级内经验进度 0.0~1.0（服务端未下发时为 null）。
    pub exp_progress: Option<f32>,
}

pub fn inventory_json(name: &str) -> String {
    let g = crate::state::global().lock().unwrap_or_else(|e| e.into_inner());
    let Some(b) = g
        .bots
        .iter()
        .find(|b| b.config.name.eq_ignore_ascii_case(name))
    else {
        return "null".to_string();
    };
    let (inventory, cursor) = build_inv_views(b);
    let view = InventorySnapshotView {
        status: b.status.as_str(),
        online: b.status == Status::Online,
        selected_hotbar: b.selected_hotbar,
        cursor,
        inventory,
        exp_level: b.player_exp.level.map(|v| v.round() as i32),
        exp_progress: b.player_exp.progress,
    };
    serde_json::to_string(&view).unwrap_or_else(|_| "null".to_string())
}

// ---------- Microsoft sign-in orchestration ----------

/// Sign-in progress the shell polls for. Serialized to JSON with a `state` tag.
#[derive(Clone, Debug, Serialize)]
#[serde(tag = "state")]
pub enum LoginState {
    Idle,
    Requesting,
    Waiting { uri: String, code: String },
    Finishing,
    Done { gamertag: String },
    Error { message: String },
}

static LOGIN: OnceLock<Mutex<LoginState>> = OnceLock::new();

fn login_state() -> &'static Mutex<LoginState> {
    LOGIN.get_or_init(|| Mutex::new(LoginState::Idle))
}

fn set_login(st: LoginState) {
    *login_state().lock().unwrap_or_else(|e| e.into_inner()) = st;
}

/// Current sign-in state as JSON for the shell.
pub fn login_state_json() -> String {
    let st = login_state().lock().unwrap_or_else(|e| e.into_inner()).clone();
    serde_json::to_string(&st)
        .unwrap_or_else(|_| "{\"state\":\"Error\",\"message\":\"bad state\"}".to_string())
}

/// Start a device-code sign-in on the shared runtime. The shell polls
/// `login_state_json`; when Waiting it shows the link/code, when Done the
/// account appears in the account list.
pub fn start_login() {
    let busy = matches!(
        *login_state().lock().unwrap_or_else(|e| e.into_inner()),
        LoginState::Requesting | LoginState::Waiting { .. } | LoginState::Finishing
    );
    if busy {
        crate::android_log::warn("login already in progress, ignore repeat start");
        return;
    }
    crate::android_log::info("spawning device-code sign-in task");
    runtime().spawn(async {
        crate::android_log::info("login task running");
        set_login(LoginState::Requesting);
        let result: Result<String, String> = async {
            crate::android_log::info("step 1: requesting Microsoft device code");
            let link = auth::request_code(auth::CLIENT_ID).await?;
            crate::android_log::info(&format!("device code received: {}", link.code()));
            set_login(LoginState::Waiting {
                uri: link.uri().to_string(),
                code: link.code().to_string(),
            });
            crate::android_log::info("waiting for device authorization…");
            let refresh = auth::wait_for_login(link).await?;
            crate::android_log::info("device authorized, exchanging refresh token");
            set_login(LoginState::Finishing);
            let (access, new_refresh) =
                auth::refresh_access(auth::CLIENT_ID, &refresh).await?;
            let sess = auth::with_access(&access, GAME_VERSION, PROTOCOL).await?;
            let gamertag = sess.gamertag().to_string();
            accounts::remember(&gamertag, &new_refresh, auth::CLIENT_ID, sess);
            Ok(gamertag)
        }
        .await;
        match result {
            Ok(name) => {
                crate::android_log::info(&format!("login done: {name}"));
                set_login(LoginState::Done { gamertag: name })
            }
            Err(e) => {
                crate::android_log::error(&format!("login failed: {e}"));
                set_login(LoginState::Error { message: e })
            }
        }
    });
}

/// Restore saved accounts at startup. Account persistence and re-login are owned
/// by the Kotlin MinecraftAuth store now; the old Rust reqwest login chain is
/// dead code, so this is intentionally a no-op (it used to block/hang on device).
pub fn restore_accounts() {
    let _ = accounts::saved();
}

/// Account list as JSON for the shell.
pub fn accounts_json() -> String {
    serde_json::to_string(&accounts::list()).unwrap_or_else(|_| "[]".to_string())
}

/// Remove an account (session + persisted entry).
pub fn remove_account(gamertag: &str) {
    accounts::remove(gamertag);
}
