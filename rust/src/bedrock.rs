//! Per-protocol-version dispatch.
//!
//! Each version lives in its own `mod` that pins `type P` to a concrete version
//! type and includes the shared `bedrock_core.rs` implementation. `spawn` routes the
//! bot to the mod matching the chosen protocol number; versions whose packet
//! layout differs and is not supported yet are reported as an error instead of
//! panicking.

use crate::state::{self, AuthCreds, Cmd, Status};
use tokio::runtime::Handle;
use tokio::sync::mpsc::UnboundedReceiver;

/// 旧版 v662 物品堆 -> 统一 InvItem（含 NBT 耐久与网络 ID）。
fn item_from_v662(s: &bedrock::protocol::v662::types::NetworkItemStackDescriptor) -> crate::state::InvItem {
    let (net_id, net_variant) = match s.net_id_variant {
        Some(Some(v)) => (v, 0),
        _ => (0, 0),
    };
    crate::item_data::make_item(
        s.id,
        s.stack_size.unwrap_or(0),
        s.aux_value.unwrap_or(0),
        s.user_data_buffer.as_deref().unwrap_or(&[]),
        net_id,
        net_variant,
    )
}

/// v975/v1001 的 V2 物品堆（net_id 是 ItemStackNetIdVariant）。
fn item_from_v2_old(
    s: &bedrock::protocol::v975::types::NetworkItemStackDescriptorV2,
) -> crate::state::InvItem {
    use bedrock::protocol::v975::types::ItemStackNetIdVariant as V;
    let (net_id, net_variant) = match s.net_id {
        Some(V::ItemStackNetId(v)) => (v, 0),
        Some(V::ItemStackRequestId(v)) => (v, 1),
        Some(V::ItemStackLegacyRequestId(v)) => (v, 2),
        None => (0, 0),
    };
    crate::item_data::make_item(
        s.id as i32,
        s.stack_size,
        s.aux_value,
        &s.user_data_buffer,
        net_id,
        net_variant,
    )
}

/// v2168+ 的 V2 物品堆（net_id 直接是 Option<i32>）。
fn item_from_v2_new(
    s: &bedrock::protocol::v2168::types::NetworkItemStackDescriptorV2,
) -> crate::state::InvItem {
    let net_id = s.net_id.unwrap_or(0);
    crate::item_data::make_item(
        s.id as i32,
        s.stack_size,
        s.aux_value,
        &s.user_data_buffer,
        net_id,
        0,
    )
}

/// 旧版（v924/v944）背包包解析：物品堆是 v662 NetworkItemStackDescriptor。
macro_rules! inv_impl_v662 {
    () => {
        fn inventory_event(pk: &P) -> Option<crate::state::InvEvent> {
            use crate::state::InvEvent;
            let item = super::item_from_v662;
            match pk {
                P::InventoryContentPacket(p) => Some(InvEvent::Content {
                    container_id: p.inventory_id as i32,
                    slots: p.slots.iter().map(item).collect(),
                }),
                P::InventorySlotPacket(p) => Some(InvEvent::Slot {
                    container_id: p.container_id as i32,
                    slot: p.slot,
                    item: item(&p.item),
                }),
                P::MobEquipmentPacket(p) => Some(InvEvent::Equip {
                    target_runtime_id: p.target_runtime_id.0,
                    container_id: p.container_id.0 as i32,
                    slot: p.slot as i32,
                    selected_slot: p.selected_slot as i32,
                    item: item(&p.item),
                }),
                _ => None,
            }
        }

        /// 构造客户端→服务端的 MobEquipmentPacket（旧版 v662 物品堆）。
        fn make_mob_equipment(runtime_id: u64, slot: i8, item: &crate::state::InvItem) -> P {
            use bedrock::protocol::v662::enums::ContainerID;
            use bedrock::protocol::v662::packets::MobEquipmentPacket;
            use bedrock::protocol::v662::types::{ActorRuntimeID, NetworkItemStackDescriptor};
            let desc = if item.id == 0 || item.count == 0 {
                NetworkItemStackDescriptor {
                    id: 0,
                    stack_size: None,
                    aux_value: None,
                    net_id_variant: None,
                    block_runtime_id: None,
                    user_data_buffer: None,
                }
            } else {
                NetworkItemStackDescriptor {
                    id: item.id,
                    stack_size: Some(item.count),
                    aux_value: Some(item.aux),
                    net_id_variant: Some(if item.net_id != 0 { Some(item.net_id) } else { None }),
                    block_runtime_id: Some(0),
                    user_data_buffer: Some(Vec::new()),
                }
            };
            P::MobEquipmentPacket(Box::new(MobEquipmentPacket::<P> {
                target_runtime_id: ActorRuntimeID(runtime_id),
                item: desc,
                slot,
                selected_slot: slot,
                container_id: ContainerID::INVENTORY,
            }))
        }
    };
}

/// 1.21.0~1.21.2（v685/v686）：背包包全部是 v662 布局，
/// InventorySlotPacket.container_id 是 ContainerID 包装类型（需要 .0）。
macro_rules! inv_impl_121_wrap {
    () => {
        fn inventory_event(pk: &P) -> Option<crate::state::InvEvent> {
            use crate::state::InvEvent;
            let item = super::item_from_v662;
            match pk {
                P::InventoryContentPacket(p) => Some(InvEvent::Content {
                    container_id: p.inventory_id as i32,
                    slots: p.slots.iter().map(item).collect(),
                }),
                P::InventorySlotPacket(p) => Some(InvEvent::Slot {
                    container_id: p.container_id.0 as i32,
                    slot: p.slot,
                    item: item(&p.item),
                }),
                P::MobEquipmentPacket(p) => Some(InvEvent::Equip {
                    target_runtime_id: p.target_runtime_id.0,
                    container_id: p.container_id.0 as i32,
                    slot: p.slot as i32,
                    selected_slot: p.selected_slot as i32,
                    item: item(&p.item),
                }),
                _ => None,
            }
        }

        /// 构造客户端→服务端的 MobEquipmentPacket（1.21 全系都是 v662 物品堆）。
        fn make_mob_equipment(runtime_id: u64, slot: i8, item: &crate::state::InvItem) -> P {
            use bedrock::protocol::v662::enums::ContainerID;
            use bedrock::protocol::v662::packets::MobEquipmentPacket;
            use bedrock::protocol::v662::types::{ActorRuntimeID, NetworkItemStackDescriptor};
            let desc = if item.id == 0 || item.count == 0 {
                NetworkItemStackDescriptor {
                    id: 0,
                    stack_size: None,
                    aux_value: None,
                    net_id_variant: None,
                    block_runtime_id: None,
                    user_data_buffer: None,
                }
            } else {
                NetworkItemStackDescriptor {
                    id: item.id,
                    stack_size: Some(item.count),
                    aux_value: Some(item.aux),
                    net_id_variant: Some(if item.net_id != 0 { Some(item.net_id) } else { None }),
                    block_runtime_id: Some(0),
                    user_data_buffer: Some(Vec::new()),
                }
            };
            P::MobEquipmentPacket(Box::new(MobEquipmentPacket::<P> {
                target_runtime_id: ActorRuntimeID(runtime_id),
                item: desc,
                slot,
                selected_slot: slot,
                container_id: ContainerID::INVENTORY,
            }))
        }
    };
}

/// 1.21.20（v712）：InventoryContent 加了 container_name_dynamic_id，
/// InventorySlot.container_id 变成 i32（不再包装），物品堆仍是 v662。
macro_rules! inv_impl_121_v712 {
    () => {
        fn inventory_event(pk: &P) -> Option<crate::state::InvEvent> {
            use crate::state::InvEvent;
            let item = super::item_from_v662;
            match pk {
                P::InventoryContentPacket(p) => Some(InvEvent::Content {
                    container_id: p.inventory_id as i32,
                    slots: p.slots.iter().map(item).collect(),
                }),
                P::InventorySlotPacket(p) => Some(InvEvent::Slot {
                    container_id: p.container_id as i32,
                    slot: p.slot,
                    item: item(&p.item),
                }),
                P::MobEquipmentPacket(p) => Some(InvEvent::Equip {
                    target_runtime_id: p.target_runtime_id.0,
                    container_id: p.container_id.0 as i32,
                    slot: p.slot as i32,
                    selected_slot: p.selected_slot as i32,
                    item: item(&p.item),
                }),
                _ => None,
            }
        }

        /// 构造客户端→服务端的 MobEquipmentPacket（1.21 全系都是 v662 物品堆）。
        fn make_mob_equipment(runtime_id: u64, slot: i8, item: &crate::state::InvItem) -> P {
            use bedrock::protocol::v662::enums::ContainerID;
            use bedrock::protocol::v662::packets::MobEquipmentPacket;
            use bedrock::protocol::v662::types::{ActorRuntimeID, NetworkItemStackDescriptor};
            let desc = if item.id == 0 || item.count == 0 {
                NetworkItemStackDescriptor {
                    id: 0,
                    stack_size: None,
                    aux_value: None,
                    net_id_variant: None,
                    block_runtime_id: None,
                    user_data_buffer: None,
                }
            } else {
                NetworkItemStackDescriptor {
                    id: item.id,
                    stack_size: Some(item.count),
                    aux_value: Some(item.aux),
                    net_id_variant: Some(if item.net_id != 0 { Some(item.net_id) } else { None }),
                    block_runtime_id: Some(0),
                    user_data_buffer: Some(Vec::new()),
                }
            };
            P::MobEquipmentPacket(Box::new(MobEquipmentPacket::<P> {
                target_runtime_id: ActorRuntimeID(runtime_id),
                item: desc,
                slot,
                selected_slot: slot,
                container_id: ContainerID::INVENTORY,
            }))
        }
    };
}

/// v975：InventoryContent 还是 v748 老布局（v662 物品堆），槽位/手持换成了 V2。
macro_rules! inv_impl_v975 {
    () => {
        fn inventory_event(pk: &P) -> Option<crate::state::InvEvent> {
            use crate::state::InvEvent;
            match pk {
                P::InventoryContentPacket(p) => Some(InvEvent::Content {
                    container_id: p.inventory_id as i32,
                    slots: p.slots.iter().map(super::item_from_v662).collect(),
                }),
                P::InventorySlotPacket(p) => Some(InvEvent::Slot {
                    container_id: p.container_id as i32,
                    slot: p.slot,
                    item: super::item_from_v2_old(&p.item),
                }),
                P::MobEquipmentPacket(p) => Some(InvEvent::Equip {
                    target_runtime_id: p.target_runtime_id.0,
                    container_id: p.container_id.0 as i32,
                    slot: p.slot as i32,
                    selected_slot: p.selected_slot as i32,
                    item: super::item_from_v2_old(&p.item),
                }),
                _ => None,
            }
        }

        /// 构造客户端→服务端的 MobEquipmentPacket（v975/v1001 的 V2 老物品堆）。
        fn make_mob_equipment(runtime_id: u64, slot: i8, item: &crate::state::InvItem) -> P {
            use bedrock::protocol::v662::enums::ContainerID;
            use bedrock::protocol::v662::types::ActorRuntimeID;
            use bedrock::protocol::v975::packets::MobEquipmentPacket;
            use bedrock::protocol::v975::types::{ItemStackNetIdVariant, NetworkItemStackDescriptorV2};
            let empty = item.id == 0 || item.count == 0;
            let desc = NetworkItemStackDescriptorV2 {
                id: if empty { 0 } else { item.id as i16 },
                stack_size: if empty { 0 } else { item.count },
                aux_value: if empty { 0 } else { item.aux },
                net_id: if empty || item.net_id == 0 {
                    None
                } else {
                    Some(ItemStackNetIdVariant::ItemStackNetId(item.net_id))
                },
                block_runtime_id: 0,
                user_data_buffer: Vec::new(),
            };
            P::MobEquipmentPacket(Box::new(MobEquipmentPacket::<P> {
                target_runtime_id: ActorRuntimeID(runtime_id),
                item: desc,
                slot,
                selected_slot: slot,
                container_id: ContainerID::INVENTORY,
            }))
        }
    };
}

/// v1001：背包/槽位/手持都用 v975 的 V2 物品堆（id 是 i16）。
macro_rules! inv_impl_v2_old {
    () => {
        fn inventory_event(pk: &P) -> Option<crate::state::InvEvent> {
            use crate::state::InvEvent;
            match pk {
                P::InventoryContentPacket(p) => Some(InvEvent::Content {
                    container_id: p.inventory_id as i32,
                    slots: p.slots.iter().map(super::item_from_v2_old).collect(),
                }),
                P::InventorySlotPacket(p) => Some(InvEvent::Slot {
                    container_id: p.container_id as i32,
                    slot: p.slot,
                    item: super::item_from_v2_old(&p.item),
                }),
                P::MobEquipmentPacket(p) => Some(InvEvent::Equip {
                    target_runtime_id: p.target_runtime_id.0,
                    container_id: p.container_id.0 as i32,
                    slot: p.slot as i32,
                    selected_slot: p.selected_slot as i32,
                    item: super::item_from_v2_old(&p.item),
                }),
                _ => None,
            }
        }

        /// 构造客户端→服务端的 MobEquipmentPacket（v975/v1001 的 V2 老物品堆）。
        fn make_mob_equipment(runtime_id: u64, slot: i8, item: &crate::state::InvItem) -> P {
            use bedrock::protocol::v662::enums::ContainerID;
            use bedrock::protocol::v662::types::ActorRuntimeID;
            use bedrock::protocol::v975::packets::MobEquipmentPacket;
            use bedrock::protocol::v975::types::{ItemStackNetIdVariant, NetworkItemStackDescriptorV2};
            let empty = item.id == 0 || item.count == 0;
            let desc = NetworkItemStackDescriptorV2 {
                id: if empty { 0 } else { item.id as i16 },
                stack_size: if empty { 0 } else { item.count },
                aux_value: if empty { 0 } else { item.aux },
                net_id: if empty || item.net_id == 0 {
                    None
                } else {
                    Some(ItemStackNetIdVariant::ItemStackNetId(item.net_id))
                },
                block_runtime_id: 0,
                user_data_buffer: Vec::new(),
            };
            P::MobEquipmentPacket(Box::new(MobEquipmentPacket::<P> {
                target_runtime_id: ActorRuntimeID(runtime_id),
                item: desc,
                slot,
                selected_slot: slot,
                container_id: ContainerID::INVENTORY,
            }))
        }
    };
}

/// v2168+：背包/槽位/手持都用 v2168 的 V2 物品堆（id 是 i16）。
macro_rules! inv_impl_v2_new {
    () => {
        fn inventory_event(pk: &P) -> Option<crate::state::InvEvent> {
            use crate::state::InvEvent;
            match pk {
                P::InventoryContentPacket(p) => Some(InvEvent::Content {
                    container_id: p.inventory_id as i32,
                    slots: p.slots.iter().map(super::item_from_v2_new).collect(),
                }),
                P::InventorySlotPacket(p) => Some(InvEvent::Slot {
                    container_id: p.container_id as i32,
                    slot: p.slot,
                    item: super::item_from_v2_new(&p.item),
                }),
                P::MobEquipmentPacket(p) => Some(InvEvent::Equip {
                    target_runtime_id: p.target_runtime_id.0,
                    container_id: p.container_id.0 as i32,
                    slot: p.slot as i32,
                    selected_slot: p.selected_slot as i32,
                    item: super::item_from_v2_new(&p.item),
                }),
                _ => None,
            }
        }

        /// 构造客户端→服务端的 MobEquipmentPacket（v2168+ 的 V2 新物品堆）。
        fn make_mob_equipment(runtime_id: u64, slot: i8, item: &crate::state::InvItem) -> P {
            use bedrock::protocol::v2168::types::NetworkItemStackDescriptorV2;
            use bedrock::protocol::v662::enums::ContainerID;
            use bedrock::protocol::v662::types::ActorRuntimeID;
            use bedrock::protocol::v975::packets::MobEquipmentPacket;
            let empty = item.id == 0 || item.count == 0;
            let desc = NetworkItemStackDescriptorV2 {
                id: if empty { 0 } else { item.id as i16 },
                stack_size: if empty { 0 } else { item.count },
                aux_value: if empty { 0 } else { item.aux },
                net_id: if empty || item.net_id == 0 {
                    None
                } else {
                    Some(item.net_id)
                },
                block_runtime_id: 0,
                user_data_buffer: Vec::new(),
            };
            P::MobEquipmentPacket(Box::new(MobEquipmentPacket::<P> {
                target_runtime_id: ActorRuntimeID(runtime_id),
                item: desc,
                slot,
                selected_slot: slot,
                container_id: ContainerID::INVENTORY,
            }))
        }
    };
}

fn put_var_u32(out: &mut Vec<u8>, mut v: u32) {
    loop {
        let mut b = (v & 0x7f) as u8;
        v >>= 7;
        if v != 0 {
            b |= 0x80;
        }
        out.push(b);
        if v == 0 {
            break;
        }
    }
}

fn put_var_i32(out: &mut Vec<u8>, v: i32) {
    put_var_u32(out, ((v << 1) ^ (v >> 31)) as u32);
}

fn put_var_u64(out: &mut Vec<u8>, mut v: u64) {
    loop {
        let mut b = (v & 0x7f) as u8;
        v >>= 7;
        if v != 0 {
            b |= 0x80;
        }
        out.push(b);
        if v == 0 {
            break;
        }
    }
}

/// 由 (pitch, yaw) 计算 PlayerAuthInput 的视线方向向量（原版 handshake 公式）。
fn camera_orientation(rot: (f32, f32)) -> (f32, f32, f32) {
    let pc = rot.0.to_radians().cos();
    let ps = rot.0.to_radians().sin();
    let yc = rot.1.to_radians().cos();
    let ys = rot.1.to_radians().sin();
    (-ys * pc, -ps, yc * pc)
}

/// 把内部统一容器号（12=玩家背包）换算成线上 ContainerEnumName。
///
/// 现代 Bedrock 客户端把玩家背包拆成两个容器：HotbarContainer(28) 对应槽 0~8、
/// InventoryContainer(29) 对应槽 9~35，槽位编号与合并容器完全一致；
/// CombinedHotbarAndInventoryContainer(12) 只在打开箱子/工作台等界面时使用。
/// Geyser / Dragonfly / Nukkit-MOT 的 1.26.x 协议实现都按 28/29 处理玩家背包。
fn wire_container_id(container: i8, slot: i8, _new_fmt: bool) -> i8 {
    if container == 12 {
        if (0..9).contains(&slot) {
            28
        } else {
            29
        }
    } else {
        container
    }
}

/// 日志展示用：把动作里的槽位容器号换成实际发送到线上的值。
fn wire_action(action: crate::state::InvAction, new_fmt: bool) -> crate::state::InvAction {
    use crate::state::{InvAction, SlotRef};
    let map = |s: SlotRef| SlotRef {
        container: wire_container_id(s.container, s.slot, new_fmt),
        ..s
    };
    match action {
        InvAction::Take { amount, src, dst } => InvAction::Take {
            amount,
            src: map(src),
            dst: map(dst),
        },
        InvAction::Place { amount, src, dst } => InvAction::Place {
            amount,
            src: map(src),
            dst: map(dst),
        },
        InvAction::Swap { src, dst } => InvAction::Swap {
            src: map(src),
            dst: map(dst),
        },
    }
}

/// ItemStackRequest 槽位引用（SlotRef）的线格式分三代：
/// - `NoDynamic`：v662/v685/v686，没有 FullContainerName，只有 container + slot + raw_id；
/// - `DynamicI32`：v712，FullContainerName.dynamic_id 是固定小端 i32（4 字节）；
/// - `DynamicOpt`：v729+，FullContainerName.dynamic_id 是 Option<i32>（1 字节 0）。
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum SlotRefFmt {
    NoDynamic,
    DynamicI32,
    DynamicOpt,
}

fn put_slot_ref(
    out: &mut Vec<u8>,
    s: crate::state::SlotRef,
    new_fmt: bool,
    slot_fmt: SlotRefFmt,
) {
    out.push(wire_container_id(s.container, s.slot, new_fmt) as u8);
    if new_fmt {
        // v2168+：FullContainerName.dynamic_id = None（1 字节），raw_id 固定小端 i32。
        out.push(0);
        out.push(s.slot as u8);
        out.extend_from_slice(&s.raw_id.to_le_bytes());
        return;
    }
    match slot_fmt {
        SlotRefFmt::NoDynamic => {}
        SlotRefFmt::DynamicI32 => {
            // v712：dynamic_id 是固定 i32，没有 Option 标记位，必须写 4 字节 0。
            out.extend_from_slice(&0i32.to_le_bytes());
        }
        SlotRefFmt::DynamicOpt => {
            out.push(0); // FullContainerName.dynamic_id = None
        }
    }
    out.push(s.slot as u8);
    // 旧版：槽位 raw_id 为 zigzag varint
    put_var_i32(out, s.raw_id);
}

/// 手写 ItemStackRequestPacket 负载，避免依赖各版本库里的动作枚举编码细节。
///
/// 旧协议（≤1001）：动作类型 1 字节，槽位 raw_id 为 zigzag varint；
/// 新协议（≥2168）：动作类型 = variant varint + 额外的 legacy 类型字节（两份相同的
/// 0/1/2），槽位 raw_id 改为小端 i32。之前新版漏写了那个 legacy 字节，服务端会把
/// amount 当成 legacy 类型、后续字段全部错位。
/// 直接用 `Unknown(id=147)` 原样发送字节，同时保留连接层批处理与压缩加密。
fn encode_item_stack_request(
    request_id: i32,
    action: crate::state::InvAction,
    new_fmt: bool,
    slot_fmt: SlotRefFmt,
) -> Vec<u8> {
    use crate::state::InvAction;
    let mut out = Vec::with_capacity(56);
    put_var_u32(&mut out, 1); // requests 数量
    put_var_i32(&mut out, request_id);
    put_var_u32(&mut out, 1); // actions 数量
    // 新协议动作类型：variant varint + legacy 类型字节；Take/Place/Swap 的
    // variant 与 legacy 值都为 0/1/2。
    let push_action_type = |out: &mut Vec<u8>, ty: u8| {
        out.push(ty);
        if new_fmt {
            out.push(ty);
        }
    };
    match action {
        InvAction::Take { amount, src, dst } => {
            push_action_type(&mut out, 0); // Take
            out.push(amount);
            put_slot_ref(&mut out, src, new_fmt, slot_fmt);
            put_slot_ref(&mut out, dst, new_fmt, slot_fmt);
        }
        InvAction::Place { amount, src, dst } => {
            push_action_type(&mut out, 1); // Place
            out.push(amount);
            put_slot_ref(&mut out, src, new_fmt, slot_fmt);
            put_slot_ref(&mut out, dst, new_fmt, slot_fmt);
        }
        InvAction::Swap { src, dst } => {
            push_action_type(&mut out, 2); // Swap
            put_slot_ref(&mut out, src, new_fmt, slot_fmt);
            put_slot_ref(&mut out, dst, new_fmt, slot_fmt);
        }
    }
    put_var_u32(&mut out, 0); // strings_to_filter 为空
    out.extend_from_slice(&0i32.to_le_bytes()); // ServerChatPublic
    out
}

/// 生成发送 ItemStackRequestPacket 的函数。
/// `$new_fmt`：v2168+ 动作要带 legacy 类型字节、槽位 raw_id 为小端 i32；
/// 旧版只有单个动作类型字节、raw_id 为 zigzag varint，槽位格式由 `$slot_fmt` 决定。
macro_rules! inv_send_impl {
    ($new_fmt:expr, $slot_fmt:path) => {
        fn make_item_stack_request(request_id: i32, action: crate::state::InvAction) -> P {
            let payload =
                super::encode_item_stack_request(request_id, action, $new_fmt, $slot_fmt);
            P::Unknown(Box::new(bedrock::protocol::codec::UnknownPacket {
                id: 147,
                buf: payload.into_boxed_slice(),
            }))
        }

        /// 日志展示用：换算成实际发送到线上的容器号。
        fn wire_action_for_log(action: crate::state::InvAction) -> crate::state::InvAction {
            super::wire_action(action, $new_fmt)
        }
    };
}

/// 旧版（v924~v1001）ItemStackResponsePacket 解析。
macro_rules! inv_reply_old {
    ($cname:path) => {
        fn inv_response_ops(pk: &P) -> Option<Vec<crate::state::InvResponse>> {
            use crate::state::{InvResponse, InvResponseContainer, InvResponseSlot};
            use $cname as CName;
            let P::ItemStackResponsePacket(rp) = pk else {
                return None;
            };
            let num = |c: &CName| -> i8 {
                match c {
                    CName::ArmorContainer => 6,
                    CName::CombinedHotbarAndInventoryContainer => 12,
                    // 现代服务端用拆分容器回包：28=快捷栏(槽0~8)、29=主背包(槽9~35)
                    CName::HotbarContainer => 12,
                    CName::InventoryContainer => 12,
                    CName::OffhandContainer => 34,
                    CName::CursorContainer => 59,
                    CName::Unknown(v) => *v,
                    _ => -1,
                }
            };
            let mut out = Vec::new();
            for info in &rp.responses {
                let (ok, containers) =
                    match &info.result {
                        bedrock::protocol::v662::enums::ItemStackNetResult::Success(cs) => {
                            (true, cs.as_slice())
                        }
                        _ => (false, &[][..]),
                    };
                let result = if ok {
                    "Success".to_string()
                } else {
                    format!("{:?}", info.result)
                };
                let mut cs = Vec::new();
                for c in containers {
                    let mut slots = Vec::new();
                    for s in &c.slots {
                        slots.push(InvResponseSlot {
                            slot: s.requested_slot,
                            count: s.amount,
                            net_id: s.item_stack_net_id,
                            durability_correction: s.durability_correction,
                        });
                    }
                    cs.push(InvResponseContainer {
                        container: num(&c.container_name.container),
                        slots,
                    });
                }
                out.push(InvResponse {
                    ok,
                    result,
                    request_id: info.client_request_id,
                    containers: cs,
                });
            }
            Some(out)
        }
    };
}

/// 1.21 全系（v685~v898）的 ItemStackResponsePacket 解析：
/// 用 v662 的响应结构（container_net_id 是裸 i8，没有 FullContainerName 包装）。
macro_rules! inv_reply_v662 {
    () => {
        fn inv_response_ops(pk: &P) -> Option<Vec<crate::state::InvResponse>> {
            use crate::state::{InvResponse, InvResponseContainer, InvResponseSlot};
            let P::ItemStackResponsePacket(rp) = pk else {
                return None;
            };
            let mut out = Vec::new();
            for info in &rp.responses {
                let (ok, containers) = match &info.result {
                    bedrock::protocol::v662::enums::ItemStackNetResult::Success(cs) => {
                        (true, cs.as_slice())
                    }
                    _ => (false, &[][..]),
                };
                let result = if ok {
                    "Success".to_string()
                } else {
                    format!("{:?}", info.result)
                };
                let mut cs = Vec::new();
                for c in containers {
                    let container = match c.container_net_id {
                        6 => 6,
                        // 现代服务端用拆分容器回包：28=快捷栏、29=主背包，统一归并到本地 12。
                        12 | 28 | 29 => 12,
                        34 => 34,
                        59 => 59,
                        other => other,
                    };
                    let mut slots = Vec::new();
                    for s in &c.slots {
                        slots.push(InvResponseSlot {
                            slot: s.requested_slot,
                            count: s.amount,
                            net_id: s.item_stack_net_id,
                            durability_correction: s.durability_correction,
                        });
                    }
                    cs.push(InvResponseContainer { container, slots });
                }
                out.push(InvResponse {
                    ok,
                    result,
                    request_id: info.client_request_id,
                    containers: cs,
                });
            }
            Some(out)
        }
    };
}

/// 1.21.20~1.21.130（v712~v898）：响应容器改成 FullContainerName，
/// 但 ContainerEnumName 从 v712 起一直是同一套（后续版本无改动）。
macro_rules! inv_reply_v712 {
    () => {
        inv_reply_old!(bedrock::protocol::v712::enums::ContainerEnumName);
    };
}

/// v2168/v2169 的 ItemStackResponsePacket（containers 是双层 Option）。
macro_rules! inv_reply_2168 {
    ($cname:path) => {
        fn inv_response_ops(pk: &P) -> Option<Vec<crate::state::InvResponse>> {
            use crate::state::{InvResponse, InvResponseContainer, InvResponseSlot};
            use $cname as CName;
            let P::ItemStackResponsePacket(rp) = pk else {
                return None;
            };
            let num = |c: &CName| -> i8 {
                match c {
                    CName::ArmorContainer => 6,
                    CName::CombinedHotbarAndInventoryContainer => 12,
                    // 现代服务端用拆分容器回包：28=快捷栏(槽0~8)、29=主背包(槽9~35)
                    CName::HotbarContainer => 12,
                    CName::InventoryContainer => 12,
                    CName::OffhandContainer => 34,
                    CName::CursorContainer => 59,
                    CName::Unknown(v) => *v,
                    _ => -1,
                }
            };
            let mut out = Vec::new();
            for info in &rp.responses {
                let ok = matches!(
                    info.result,
                    bedrock::protocol::v2168::enums::ItemStackNetResult::Success
                );
                let containers = info.containers.as_ref().and_then(|v| v.as_ref());
                let result = if ok {
                    "Success".to_string()
                } else {
                    format!("{:?}", info.result)
                };
                let mut cs = Vec::new();
                if let Some(containers) = containers {
                    for c in containers {
                        let mut slots = Vec::new();
                        for s in &c.slots {
                            let net_id = match s.item_stack_net_id {
                                Some(Some(v)) => v,
                                _ => 0,
                            };
                            slots.push(InvResponseSlot {
                                slot: s.requested_slot,
                                count: s.amount,
                                net_id,
                                durability_correction: s.durability_correction,
                            });
                        }
                        cs.push(InvResponseContainer {
                            container: num(&c.container_name.container),
                            slots,
                        });
                    }
                }
                out.push(InvResponse {
                    ok,
                    result,
                    request_id: info.client_request_id,
                    containers: cs,
                });
            }
            Some(out)
        }
    };
}

/// v2193+ 的 ItemStackResponsePacket（containers 是单层 Option，net id 是 Option<i32>）。
macro_rules! inv_reply_2193 {
    ($cname:path) => {
        fn inv_response_ops(pk: &P) -> Option<Vec<crate::state::InvResponse>> {
            use crate::state::{InvResponse, InvResponseContainer, InvResponseSlot};
            use $cname as CName;
            let P::ItemStackResponsePacket(rp) = pk else {
                return None;
            };
            let num = |c: &CName| -> i8 {
                match c {
                    CName::ArmorContainer => 6,
                    CName::CombinedHotbarAndInventoryContainer => 12,
                    // 现代服务端用拆分容器回包：28=快捷栏(槽0~8)、29=主背包(槽9~35)
                    CName::HotbarContainer => 12,
                    CName::InventoryContainer => 12,
                    CName::OffhandContainer => 34,
                    CName::CursorContainer => 59,
                    CName::Unknown(v) => *v,
                    _ => -1,
                }
            };
            let mut out = Vec::new();
            for info in &rp.responses {
                let ok = matches!(
                    info.result,
                    bedrock::protocol::v2168::enums::ItemStackNetResult::Success
                );
                let result = if ok {
                    "Success".to_string()
                } else {
                    format!("{:?}", info.result)
                };
                let mut cs = Vec::new();
                if let Some(containers) = &info.containers {
                    for c in containers {
                        let mut slots = Vec::new();
                        for s in &c.slots {
                            slots.push(InvResponseSlot {
                                slot: s.requested_slot,
                                count: s.amount,
                                net_id: s.item_stack_net_id.unwrap_or(0),
                                durability_correction: s.durability_correction,
                            });
                        }
                        cs.push(InvResponseContainer {
                            container: num(&c.container_name.container),
                            slots,
                        });
                    }
                }
                out.push(InvResponse {
                    ok,
                    result,
                    request_id: info.client_request_id,
                    containers: cs,
                });
            }
            Some(out)
        }
    };
}

macro_rules! version_mod {
    ($mod:ident, $proto:ident, |$tick:ident, $pos:ident, $rot:ident, $teleported:ident, $loaded:ident, $fix:ident| $body:block, $chat_ty:path, $pl_ver:ident, $cname:path, $action_ty:path, $reply:ident) => {
        mod $mod {
            type P = bedrock::protocol::$proto;
            /// Idle PlayerAuthInputPacket the bot sends every tick while in the
            /// world (keeps the session alive; servers kick silent clients).
            fn make_auth_input(
                $tick: u64,
                $pos: (f32, f32, f32),
                $rot: (f32, f32),
                $teleported: bool,
                $loaded: bool,
                $fix: bool,
            ) -> P {
                $body
            }
            /// 从 TextPacket 的 message_type 提取一行可读聊天文本（不屏蔽）。
            fn chat_raw(
                tp: &bedrock::protocol::v898::packets::TextPacket<P>,
            ) -> Option<String> {
                use $chat_ty as T;
                let line = match &tp.message_type {
                    T::Raw(s) => s.clone(),
                    T::Chat { player_name, message } => format!("{player_name}: {message}"),
                    T::Translate { message, parameter_list, .. } => {
                        super::translate_line(message, parameter_list)
                    }
                    T::Popup { message, parameter_list, .. } => {
                        super::translate_line(message, parameter_list)
                    }
                    T::JukeboxPopup { message, parameter_list, .. } => {
                        super::translate_line(message, parameter_list)
                    }
                    T::Tip(s) => s.clone(),
                    T::SystemMessage(s) => s.clone(),
                    T::Whisper { player_name, message } => format!("{player_name}: {message}"),
                    T::Announcement { player_name, message } => {
                        format!("{player_name}: {message}")
                    }
                    T::TextObjectWhisper(s) | T::TextObject(s) | T::TextObjectAnnouncement(s) => {
                        s.clone()
                    }
                };
                let line = super::strip_color(&line).trim().to_string();
                if line.is_empty() { None } else { Some(line) }
            }
            /// 聊天行：屏蔽领地刷屏（"正在领地"），聊天记录和详细日志都不显示。
            fn chat_line(
                tp: &bedrock::protocol::v898::packets::TextPacket<P>,
            ) -> Option<String> {
                let line = chat_raw(tp)?;
                if line.contains("正在领地") { None } else { Some(line) }
            }
            /// 构造客户端发送聊天用的 TextPacket。
            fn make_chat_packet(text: &str) -> P {
                use $chat_ty as T;
                P::TextPacket(Box::new(bedrock::protocol::v898::packets::TextPacket::<P> {
                    localize: false,
                    message_type: T::Chat {
                        player_name: String::new(),
                        message: text.to_string(),
                    },
                    sender_xuid: String::new(),
                    platform_id: String::new(),
                    filtered_message: None,
                }))
            }
            /// 构造客户端执行 / 指令用的 CommandRequestPacket（服务端才能识别为指令）。
            fn make_command_packet(command: &str, player_unique_id: i64) -> P {
                use bedrock::protocol::v898::enums::CommandOriginType;
                use bedrock::protocol::v898::packets::CommandRequestPacket;
                use bedrock::protocol::v898::types::CommandOriginData;
                P::CommandRequestPacket(Box::new(CommandRequestPacket::<P> {
                    command: command.to_string(),
                    command_origin: CommandOriginData::<P> {
                        command_type: CommandOriginType::Player,
                        command_uuid: uuid::Uuid::new_v4(),
                        request_id: String::new(),
                        player_id: player_unique_id,
                    },
                    internal: false,
                    // 1.21.130+/1.26.x：version 从 varint 改成字符串，且 1.26.x BDS 只接受 "latest"，
                    // 传空串或数字字符串会触发终止性 PacketViolationWarning（报 Command 超长）。
                    version: "latest".to_string(),
                }))
            }
            /// 解析 PlayerListPacket：返回 (actor unique id, 真实名字, uuid) 与待移除 uuid。
            fn player_list_ops(pk: &P) -> (Vec<(i64, String, String)>, Vec<String>) {
                type E = bedrock::protocol::$pl_ver::packets::PlayerListEntry<P>;
                let mut adds = Vec::new();
                let mut removes = Vec::new();
                if let P::PlayerListPacket(pl) = pk {
                    for entry in &pl.entries {
                        match entry {
                            E::Add(e) => adds.push((
                                e.target_actor_id.0,
                                e.player_name.clone(),
                                format!("{:?}", e.uuid),
                            )),
                            E::Remove { uuid } => removes.push(format!("{uuid:?}")),
                        }
                    }
                }
                (adds, removes)
            }
            /// 构造“资源包下载完成”响应（v2168+ 为无泛型枚举）。
            fn make_rp_downloading_finished() -> P {
                P::ResourcePackClientResponsePacket(Box::new(
                    bedrock::protocol::v2168::packets::ResourcePackClientResponsePacket::DownloadingFinished,
                ))
            }
            /// 构造“资源包堆栈完成”响应。
            fn make_rp_stack_finished() -> P {
                P::ResourcePackClientResponsePacket(Box::new(
                    bedrock::protocol::v2168::packets::ResourcePackClientResponsePacket::ResourcePackStackFinished,
                ))
            }
            /// 从 PlayerLocationPacket 取出目标实体 id 与坐标（v2168+ 布局）。
            fn player_location_op(
                pl: &bedrock::protocol::v2168::packets::PlayerLocationPacket,
            ) -> Option<(i64, (f64, f64, f64))> {
                if let bedrock::protocol::v2168::packets::PlayerLocationType::Coordinates {
                    position,
                    ..
                } = &pl.update
                {
                    Some((
                        pl.target_entity_id,
                        (position.0 as f64, position.1 as f64, position.2 as f64),
                    ))
                } else {
                    None
                }
            }
            /// 切换手持物品前发送的 Interact(MouseOverEntity, 0)：v898 里枚举值 4 实际就是
            /// MouseOverEntity（库中命名为 InteractUpdate）；原版在选中格或物品类型变化时会先发它。
            fn make_mouse_over_nothing() -> P {
                use bedrock::protocol::v662::types::ActorRuntimeID;
                use bedrock::protocol::v898::packets::{InteractPacket, InteractPacketAction};
                P::InteractPacket(Box::new(InteractPacket::<P> {
                    action: InteractPacketAction::InteractUpdate,
                    target_runtime_id: ActorRuntimeID(0),
                    mouse_position: None,
                }))
            }
            /// 请求打开玩家背包界面（v898 布局，带 mouse_position 字段）。
            fn make_open_inventory(runtime_id: u64) -> P {
                use bedrock::protocol::v662::types::ActorRuntimeID;
                use bedrock::protocol::v898::packets::{InteractPacket, InteractPacketAction};
                P::InteractPacket(Box::new(InteractPacket::<P> {
                    action: InteractPacketAction::OpenInventory,
                    target_runtime_id: ActorRuntimeID(runtime_id),
                    mouse_position: None,
                }))
            }
            /// 构造 ServerBoundLoadingScreenPacket（1=开始加载 / 2=结束加载）。
            fn make_loading_screen(start: bool) -> Option<P> {
                use bedrock::protocol::v712::packets::{
                    ServerBoundLoadingScreenPacket, ServerBoundLoadingScreenPacketType,
                };
                Some(P::ServerBoundLoadingScreenPacket(Box::new(
                    ServerBoundLoadingScreenPacket {
                        packet_type: if start {
                            ServerBoundLoadingScreenPacketType::StartLoadingScreen
                        } else {
                            ServerBoundLoadingScreenPacketType::EndLoadingScreen
                        },
                        loading_screen_id: None,
                    },
                )))
            }
            /// v2168+ PlayerLocationPacket：外层有 target_entity_id，坐标在 update 里。
            fn player_location_of(pk: &P) -> Option<(i64, (f64, f64, f64))> {
                let P::PlayerLocationPacket(pl) = pk else {
                    return None;
                };
                player_location_op(pl.as_ref())
            }
            /// 从 ItemComponentPacket 提取 (runtime_id, 物品名)；旧协议被 A 类补丁吞成
            /// Unknown(id=162) 时不会走到这里。
            fn item_component_names(pk: &P) -> Option<Vec<(i32, String)>> {
                let P::ItemComponentPacket(ic) = pk else {
                    return None;
                };
                Some(
                    ic.items
                        .iter()
                        .map(|e| {
                            let n = e
                                .component_item_name
                                .strip_prefix("minecraft:")
                                .unwrap_or(&e.component_item_name)
                                .to_string();
                            (e.runtime_id as i32, n)
                        })
                        .collect(),
                )
            }
            inv_impl_v2_new!();
            inv_send_impl!(true, super::SlotRefFmt::DynamicOpt);
            $reply!($cname);
            include!("bedrock_core.rs");
        }
    };
}

/// 2026.0~2026.30（协议 924/944/975/1001）版本模块：
/// 心跳包用 v766 布局、资源包响应是带泛型参数的 struct、玩家列表是 v800 枚举、
/// 玩家位置是 v800 无外层 target_entity_id 的布局，其余与新版共用 bedrock_core。
macro_rules! version_mod_old {
    ($mod:ident, $proto:ident, $inv:ident, $cname:path, $action_ty:path) => {
        mod $mod {
            type P = bedrock::protocol::$proto;
            fn make_auth_input(
                tick: u64,
                pos: (f32, f32, f32),
                rot: (f32, f32),
                teleported: bool,
                loaded: bool,
                fix: bool,
            ) -> P {
                use bedrock::protocol::v662::enums::{InputMode, NewInteractionModel};
                use bedrock::protocol::v766::packets::{ClientPlayMode, PlayerAuthInputPacket};
                // 修复「无法被攻击」时按原版补齐碰撞/传送确认标志、站立速度与 Screen 模式；
                // 关闭修复时保持旧行为（空标志、零速度、Normal、Crosshair）。
                let flags: u128 = if fix {
                    (1u128 << 48)
                        | (1u128 << 50)
                        | if teleported { 1u128 << 37 } else { 0 }
                } else {
                    0
                };
                let velocity = if teleported {
                    (0.0, 0.0, 0.0)
                } else if fix {
                    (0.0, -0.0784, 0.0)
                } else {
                    (0.0, 0.0, 0.0)
                };
                P::PlayerAuthInputPacket(Box::new(PlayerAuthInputPacket::<P> {
                    player_rotation: rot,
                    player_position: pos,
                    move_vector: (0.0, 0.0),
                    player_head_rotation: rot.1,
                    input_data: flags,
                    input_mode: InputMode::Touch,
                    play_mode: if fix && loaded {
                        ClientPlayMode::Screen
                    } else {
                        ClientPlayMode::Normal
                    },
                    new_interaction_model: if fix {
                        NewInteractionModel::Touch
                    } else {
                        NewInteractionModel::Crosshair
                    },
                    interact_rotation: rot,
                    client_tick: tick,
                    velocity,
                    item_use_transaction: None,
                    item_stack_request: None,
                    player_block_actions: None,
                    client_predicted_vehicle: None,
                    analog_move_vector: (0.0, 0.0),
                    camera_orientation: if fix {
                        super::camera_orientation(rot)
                    } else {
                        (0.0, 0.0, 0.0)
                    },
                    raw_move_vector: (0.0, 0.0),
                }))
            }
            fn chat_raw(
                tp: &bedrock::protocol::v898::packets::TextPacket<P>,
            ) -> Option<String> {
                use bedrock::protocol::v924::enums::TextPacketType as T;
                let line = match &tp.message_type {
                    T::Raw(s) => s.clone(),
                    T::Chat { player_name, message } => format!("{player_name}: {message}"),
                    T::Translate { message, parameter_list } => {
                        super::translate_line(message, parameter_list)
                    }
                    T::Popup { message, parameter_list } => {
                        super::translate_line(message, parameter_list)
                    }
                    T::JukeboxPopup { message, parameter_list } => {
                        super::translate_line(message, parameter_list)
                    }
                    T::Tip(s) => s.clone(),
                    T::SystemMessage(s) => s.clone(),
                    T::Whisper { player_name, message } => format!("{player_name}: {message}"),
                    T::Announcement { player_name, message } => {
                        format!("{player_name}: {message}")
                    }
                    T::TextObjectWhisper(s) | T::TextObject(s) | T::TextObjectAnnouncement(s) => {
                        s.clone()
                    }
                };
                let line = super::strip_color(&line).trim().to_string();
                if line.is_empty() { None } else { Some(line) }
            }
            fn chat_line(
                tp: &bedrock::protocol::v898::packets::TextPacket<P>,
            ) -> Option<String> {
                let line = chat_raw(tp)?;
                if line.contains("正在领地") { None } else { Some(line) }
            }
            fn make_chat_packet(text: &str) -> P {
                use bedrock::protocol::v924::enums::TextPacketType as T;
                P::TextPacket(Box::new(bedrock::protocol::v898::packets::TextPacket::<P> {
                    localize: false,
                    message_type: T::Chat {
                        player_name: String::new(),
                        message: text.to_string(),
                    },
                    sender_xuid: String::new(),
                    platform_id: String::new(),
                    filtered_message: None,
                }))
            }
            /// 构造客户端执行 / 指令用的 CommandRequestPacket（服务端才能识别为指令）。
            fn make_command_packet(command: &str, player_unique_id: i64) -> P {
                use bedrock::protocol::v898::enums::CommandOriginType;
                use bedrock::protocol::v898::packets::CommandRequestPacket;
                use bedrock::protocol::v898::types::CommandOriginData;
                P::CommandRequestPacket(Box::new(CommandRequestPacket::<P> {
                    command: command.to_string(),
                    command_origin: CommandOriginData::<P> {
                        command_type: CommandOriginType::Player,
                        command_uuid: uuid::Uuid::new_v4(),
                        request_id: String::new(),
                        player_id: player_unique_id,
                    },
                    internal: false,
                    // 1.21.130+/1.26.x：version 从 varint 改成字符串，且 1.26.x BDS 只接受 "latest"，
                    // 传空串或数字字符串会触发终止性 PacketViolationWarning（报 Command 超长）。
                    version: "latest".to_string(),
                }))
            }
            /// v800 PlayerListPacket 本身是 Add/Remove 枚举。
            fn player_list_ops(pk: &P) -> (Vec<(i64, String, String)>, Vec<String>) {
                use bedrock::protocol::v800::packets::PlayerListPacket;
                let mut adds = Vec::new();
                let mut removes = Vec::new();
                if let P::PlayerListPacket(pl) = pk {
                    match pl.as_ref() {
                        PlayerListPacket::Add { add_player_list, .. } => {
                            for e in add_player_list {
                                adds.push((
                                    e.target_actor_id.0,
                                    e.player_name.clone(),
                                    format!("{:?}", e.uuid),
                                ));
                            }
                        }
                        PlayerListPacket::Remove { remove_player_list } => {
                            for uuid in remove_player_list {
                                removes.push(format!("{uuid:?}"));
                            }
                        }
                    }
                }
                (adds, removes)
            }
            /// 旧版资源包响应是带泛型参数的 struct。
            fn make_rp_downloading_finished() -> P {
                use bedrock::protocol::v662::enums::ResourcePackResponse;
                use bedrock::protocol::v662::packets::ResourcePackClientResponsePacket;
                P::ResourcePackClientResponsePacket(Box::new(
                    ResourcePackClientResponsePacket::<P> {
                        response: ResourcePackResponse::DownloadingFinished,
                        downloading_packs: Vec::new(),
                    },
                ))
            }
            fn make_rp_stack_finished() -> P {
                use bedrock::protocol::v662::enums::ResourcePackResponse;
                use bedrock::protocol::v662::packets::ResourcePackClientResponsePacket;
                P::ResourcePackClientResponsePacket(Box::new(
                    ResourcePackClientResponsePacket::<P> {
                        response: ResourcePackResponse::ResourcePackStackFinished,
                        downloading_packs: Vec::new(),
                    },
                ))
            }
            /// v800 的坐标直接在 Coordinates 分支里，没有外层 target_entity_id。
            fn player_location_op(
                pl: &bedrock::protocol::v800::packets::PlayerLocationPacket,
            ) -> Option<(i64, (f64, f64, f64))> {
                use bedrock::protocol::v800::packets::PlayerLocationType;
                if let PlayerLocationType::Coordinates {
                    target_entity_id,
                    position,
                } = &pl.update
                {
                    Some((
                        *target_entity_id,
                        (position.0 as f64, position.1 as f64, position.2 as f64),
                    ))
                } else {
                    None
                }
            }
            /// 同新版：Interact 动作值 4（MouseOverEntity），目标实体 0、无位置。
            fn make_mouse_over_nothing() -> P {
                use bedrock::protocol::v662::types::ActorRuntimeID;
                use bedrock::protocol::v898::packets::{InteractPacket, InteractPacketAction};
                P::InteractPacket(Box::new(InteractPacket::<P> {
                    action: InteractPacketAction::InteractUpdate,
                    target_runtime_id: ActorRuntimeID(0),
                    mouse_position: None,
                }))
            }
            /// 请求打开玩家背包界面（v898 布局）。
            fn make_open_inventory(runtime_id: u64) -> P {
                use bedrock::protocol::v662::types::ActorRuntimeID;
                use bedrock::protocol::v898::packets::{InteractPacket, InteractPacketAction};
                P::InteractPacket(Box::new(InteractPacket::<P> {
                    action: InteractPacketAction::OpenInventory,
                    target_runtime_id: ActorRuntimeID(runtime_id),
                    mouse_position: None,
                }))
            }
            /// 构造 ServerBoundLoadingScreenPacket（1=开始加载 / 2=结束加载）。
            fn make_loading_screen(start: bool) -> Option<P> {
                use bedrock::protocol::v712::packets::{
                    ServerBoundLoadingScreenPacket, ServerBoundLoadingScreenPacketType,
                };
                Some(P::ServerBoundLoadingScreenPacket(Box::new(
                    ServerBoundLoadingScreenPacket {
                        packet_type: if start {
                            ServerBoundLoadingScreenPacketType::StartLoadingScreen
                        } else {
                            ServerBoundLoadingScreenPacketType::EndLoadingScreen
                        },
                        loading_screen_id: None,
                    },
                )))
            }
            /// v800 布局的 PlayerLocationPacket（外层无 target_entity_id）。
            fn player_location_of(pk: &P) -> Option<(i64, (f64, f64, f64))> {
                let P::PlayerLocationPacket(pl) = pk else {
                    return None;
                };
                player_location_op(pl.as_ref())
            }
            /// 从 ItemComponentPacket 提取 (runtime_id, 物品名)。
            fn item_component_names(pk: &P) -> Option<Vec<(i32, String)>> {
                let P::ItemComponentPacket(ic) = pk else {
                    return None;
                };
                Some(
                    ic.items
                        .iter()
                        .map(|e| {
                            let n = e
                                .component_item_name
                                .strip_prefix("minecraft:")
                                .unwrap_or(&e.component_item_name)
                                .to_string();
                            (e.runtime_id as i32, n)
                        })
                        .collect(),
                )
            }
            $inv!();
            inv_send_impl!(false, super::SlotRefFmt::DynamicOpt);
            inv_reply_old!($cname);
            include!("bedrock_core.rs");
        }
    };
}

/// 1.21 系列 PlayerAuthInputPacket 构造（按协议时代分三种布局）：
/// - early：v662 布局（u64 flags、vr_gaze_direction，无 interact_rotation/camera）；
/// - v748：v748 布局（u64 flags、interact_rotation、camera_orientation）；
/// - v766：v766 布局（u128 flags、raw_move_vector，与 1.26.0~1.26.30 相同）。
macro_rules! make_auth_input_121 {
    (early, $tick:ident, $pos:ident, $rot:ident, $teleported:ident, $loaded:ident, $fix:ident) => {{
        use bedrock::protocol::v662::enums::{InputMode, NewInteractionModel};
        use bedrock::protocol::v662::packets::{ClientPlayMode, PlayerAuthInputPacket};
        let flags: u64 = if $fix && $teleported { 1u64 << 37 } else { 0 };
        let velocity = if $teleported {
            (0.0, 0.0, 0.0)
        } else if $fix {
            (0.0, -0.0784, 0.0)
        } else {
            (0.0, 0.0, 0.0)
        };
        P::PlayerAuthInputPacket(Box::new(PlayerAuthInputPacket::<P> {
            player_rotation: $rot,
            player_position: $pos,
            move_vector: (0.0, 0.0),
            player_head_rotation: $rot.1,
            input_data: flags,
            input_mode: InputMode::Touch,
            play_mode: if $fix && $loaded {
                ClientPlayMode::Screen
            } else {
                ClientPlayMode::Normal
            },
            new_interaction_model: if $fix {
                NewInteractionModel::Touch
            } else {
                NewInteractionModel::Crosshair
            },
            vr_gaze_direction: None,
            client_tick: $tick,
            velocity,
            item_use_transaction: None,
            item_stack_request: None,
            player_block_actions: None,
            client_predicted_vehicle: None,
            analog_move_vector: (0.0, 0.0),
        }))
    }};
    (v748, $tick:ident, $pos:ident, $rot:ident, $teleported:ident, $loaded:ident, $fix:ident) => {{
        use bedrock::protocol::v662::enums::{InputMode, NewInteractionModel};
        use bedrock::protocol::v748::packets::{ClientPlayMode, PlayerAuthInputPacket};
        let flags: u64 = if $fix && $teleported { 1u64 << 37 } else { 0 };
        let velocity = if $teleported {
            (0.0, 0.0, 0.0)
        } else if $fix {
            (0.0, -0.0784, 0.0)
        } else {
            (0.0, 0.0, 0.0)
        };
        P::PlayerAuthInputPacket(Box::new(PlayerAuthInputPacket::<P> {
            player_rotation: $rot,
            player_position: $pos,
            move_vector: (0.0, 0.0),
            player_head_rotation: $rot.1,
            input_data: flags,
            input_mode: InputMode::Touch,
            play_mode: if $fix && $loaded {
                ClientPlayMode::Screen
            } else {
                ClientPlayMode::Normal
            },
            new_interaction_model: if $fix {
                NewInteractionModel::Touch
            } else {
                NewInteractionModel::Crosshair
            },
            interact_rotation: $rot,
            client_tick: $tick,
            velocity,
            item_use_transaction: None,
            item_stack_request: None,
            player_block_actions: None,
            client_predicted_vehicle: None,
            analog_move_vector: (0.0, 0.0),
            camera_orientation: if $fix {
                super::camera_orientation($rot)
            } else {
                (0.0, 0.0, 0.0)
            },
        }))
    }};
    (v766, $tick:ident, $pos:ident, $rot:ident, $teleported:ident, $loaded:ident, $fix:ident) => {{
        use bedrock::protocol::v662::enums::{InputMode, NewInteractionModel};
        use bedrock::protocol::v766::packets::{ClientPlayMode, PlayerAuthInputPacket};
        let flags: u128 = if $fix {
            (1u128 << 48)
                | (1u128 << 50)
                | if $teleported { 1u128 << 37 } else { 0 }
        } else {
            0
        };
        let velocity = if $teleported {
            (0.0, 0.0, 0.0)
        } else if $fix {
            (0.0, -0.0784, 0.0)
        } else {
            (0.0, 0.0, 0.0)
        };
        P::PlayerAuthInputPacket(Box::new(PlayerAuthInputPacket::<P> {
            player_rotation: $rot,
            player_position: $pos,
            move_vector: (0.0, 0.0),
            player_head_rotation: $rot.1,
            input_data: flags,
            input_mode: InputMode::Touch,
            play_mode: if $fix && $loaded {
                ClientPlayMode::Screen
            } else {
                ClientPlayMode::Normal
            },
            new_interaction_model: if $fix {
                NewInteractionModel::Touch
            } else {
                NewInteractionModel::Crosshair
            },
            interact_rotation: $rot,
            client_tick: $tick,
            velocity,
            item_use_transaction: None,
            item_stack_request: None,
            player_block_actions: None,
            client_predicted_vehicle: None,
            analog_move_vector: (0.0, 0.0),
            camera_orientation: if $fix {
                super::camera_orientation($rot)
            } else {
                (0.0, 0.0, 0.0)
            },
            raw_move_vector: (0.0, 0.0),
        }))
    }};
}

/// 1.21 聊天包 typeof：v685 与 v898 的 TextPacket 只差 filtered_message 类型
/// （String vs Option<String>），枚举变体一致。
macro_rules! make_chat_121 {
    ($pkt_ver:ident, $enum_ver:ident, $filtered:expr, $text:expr) => {{
        use bedrock::protocol::$enum_ver::enums::TextPacketType as T;
        P::TextPacket(Box::new(
            bedrock::protocol::$pkt_ver::packets::TextPacket::<P> {
                localize: false,
                message_type: T::Chat {
                    player_name: String::new(),
                    message: $text.to_string(),
                },
                sender_xuid: String::new(),
                platform_id: String::new(),
                filtered_message: $filtered,
            },
        ))
    }};
}

/// 1.21 指令请求：v662~v859 是旧 OriginData（无 player_id、version 为 i32）；
/// v898（1.21.130）改成字符串 origin 与 version，与 1.26 相同。
macro_rules! make_command_121 {
    (v662, $command:expr, $player_id:expr) => {{
        let _ = $player_id;
        use bedrock::protocol::v662::enums::CommandOriginType;
        use bedrock::protocol::v662::packets::CommandRequestPacket;
        use bedrock::protocol::v662::types::CommandOriginData;
        P::CommandRequestPacket(Box::new(CommandRequestPacket::<P> {
            command: $command.to_string(),
            command_origin: CommandOriginData::<P> {
                command_type: CommandOriginType::Player,
                command_uuid: uuid::Uuid::new_v4(),
                request_id: String::new(),
            },
            internal: false,
            version: 0,
        }))
    }};
    (v898, $command:expr, $player_id:expr) => {{
        use bedrock::protocol::v898::enums::CommandOriginType;
        use bedrock::protocol::v898::packets::CommandRequestPacket;
        use bedrock::protocol::v898::types::CommandOriginData;
        P::CommandRequestPacket(Box::new(CommandRequestPacket::<P> {
            command: $command.to_string(),
            command_origin: CommandOriginData::<P> {
                command_type: CommandOriginType::Player,
                command_uuid: uuid::Uuid::new_v4(),
                request_id: String::new(),
                player_id: $player_id,
            },
            internal: false,
            // 1.21.130 起 version 为字符串；1.26.x BDS 仅接受 "latest"。
            version: "latest".to_string(),
        }))
    }};
}

/// 1.21 Interact 动作值 4（MouseOverEntity / InteractUpdate）：v662~v859 是带 3 个
/// 坐标的旧布局；v898（1.21.130）改成无坐标 + mouse_position Option。
macro_rules! make_mouse_over_121 {
    (v662) => {{
        use bedrock::protocol::v662::packets::{InteractAction, InteractPacket};
        use bedrock::protocol::v662::types::ActorRuntimeID;
        P::InteractPacket(Box::new(InteractPacket::<P> {
            action: InteractAction::InteractUpdate {
                position_x: 0.0,
                position_y: 0.0,
                position_z: 0.0,
            },
            target_runtime_id: ActorRuntimeID(0),
        }))
    }};
    (v898) => {{
        use bedrock::protocol::v662::types::ActorRuntimeID;
        use bedrock::protocol::v898::packets::{InteractPacket, InteractPacketAction};
        P::InteractPacket(Box::new(InteractPacket::<P> {
            action: InteractPacketAction::InteractUpdate,
            target_runtime_id: ActorRuntimeID(0),
            mouse_position: None,
        }))
    }};
}

macro_rules! make_open_inventory_121 {
    (v662, $runtime_id:expr) => {{
        use bedrock::protocol::v662::packets::{InteractAction, InteractPacket};
        use bedrock::protocol::v662::types::ActorRuntimeID;
        P::InteractPacket(Box::new(InteractPacket::<P> {
            action: InteractAction::OpenInventory,
            target_runtime_id: ActorRuntimeID($runtime_id),
        }))
    }};
    (v898, $runtime_id:expr) => {{
        use bedrock::protocol::v662::types::ActorRuntimeID;
        use bedrock::protocol::v898::packets::{InteractPacket, InteractPacketAction};
        P::InteractPacket(Box::new(InteractPacket::<P> {
            action: InteractPacketAction::OpenInventory,
            target_runtime_id: ActorRuntimeID($runtime_id),
            mouse_position: None,
        }))
    }};
}

/// 1.21.0~1.21.2 还没有 ServerBoundLoadingScreenPacket，修复模式跳过该包。
macro_rules! make_loading_screen_121 {
    (no, $start:expr) => {{
        let _ = $start;
        None
    }};
    (yes, $start:expr) => {{
        use bedrock::protocol::v712::packets::{
            ServerBoundLoadingScreenPacket, ServerBoundLoadingScreenPacketType,
        };
        Some(P::ServerBoundLoadingScreenPacket(Box::new(
            ServerBoundLoadingScreenPacket {
                packet_type: if $start {
                    ServerBoundLoadingScreenPacketType::StartLoadingScreen
                } else {
                    ServerBoundLoadingScreenPacketType::EndLoadingScreen
                },
                loading_screen_id: None,
            },
        )))
    }};
}

/// 1.21.0~1.21.70 还没有 PlayerLocationPacket，直接忽略。
macro_rules! player_location_121 {
    (none) => {
        fn player_location_of(_pk: &P) -> Option<(i64, (f64, f64, f64))> {
            None
        }
    };
    (v800) => {
        fn player_location_of(pk: &P) -> Option<(i64, (f64, f64, f64))> {
            let P::PlayerLocationPacket(pl) = pk else {
                return None;
            };
            use bedrock::protocol::v800::packets::PlayerLocationType;
            if let PlayerLocationType::Coordinates {
                target_entity_id,
                position,
            } = &pl.update
            {
                Some((
                    *target_entity_id,
                    (position.0 as f64, position.1 as f64, position.2 as f64),
                ))
            } else {
                None
            }
        }
    };
}

/// 1.21.0~1.21.50 的 ItemComponentPacket 只有名称+NBT（没有 runtime_id），
/// 无法建立 runtime_id→名称映射，直接忽略；1.21.60+ 带 runtime_id，可正常映射。
macro_rules! item_component_names_121 {
    (ignore) => {
        fn item_component_names(_pk: &P) -> Option<Vec<(i32, String)>> {
            None
        }
    };
    (with_id) => {
        fn item_component_names(pk: &P) -> Option<Vec<(i32, String)>> {
            let P::ItemComponentPacket(ic) = pk else {
                return None;
            };
            Some(
                ic.items
                    .iter()
                    .map(|e| {
                        let n = e
                            .component_item_name
                            .strip_prefix("minecraft:")
                            .unwrap_or(&e.component_item_name)
                            .to_string();
                        (e.runtime_id as i32, n)
                    })
                    .collect(),
            )
        }
    };
}

/// 1.21 全系（v685~v898）版本模块。与 1.26 的差异集中在：
/// - PlayerAuthInput 三种布局（early/v748/v766）；
/// - 聊天/指令/Interact 在 1.21.130(v898) 与更早版本之间的布局分界；
/// - 1.21.20(v712) ItemStackRequest 槽位引用 dynamic_id 为固定 i32；
/// - 1.21.0~1.21.2 没有 PlayerLocation/LoadingScreen 包；
/// - 1.21.0~1.21.50 物品注册表不带 runtime_id。
macro_rules! version_mod_121 {
    (
        $mod:ident, $proto:ident,
        auth: $auth:ident,
        text_pkt: $text_pkt:ident,
        text_enum: $text_enum:ident,
        filtered: $filtered:expr,
        cmd: $cmd:ident,
        interact: $interact:ident,
        player_list: $pl:ident,
        container: $cname:path,
        location: $loc:ident,
        loading: $loading:ident,
        inventory: $inv:ident,
        slot_fmt: $slot_fmt:path,
        reply: $reply:ident,
        item_reg: $item_reg:ident
    ) => {
        mod $mod {
            type P = bedrock::protocol::$proto;

            fn make_auth_input(
                tick: u64,
                pos: (f32, f32, f32),
                rot: (f32, f32),
                teleported: bool,
                loaded: bool,
                fix: bool,
            ) -> P {
                make_auth_input_121!($auth, tick, pos, rot, teleported, loaded, fix)
            }

            /// 从 TextPacket 的 message_type 提取一行可读聊天文本（不屏蔽）。
            fn chat_raw(
                tp: &bedrock::protocol::$text_pkt::packets::TextPacket<P>,
            ) -> Option<String> {
                use bedrock::protocol::$text_enum::enums::TextPacketType as T;
                let line = match &tp.message_type {
                    T::Raw(s) => s.clone(),
                    T::Chat { player_name, message } => format!("{player_name}: {message}"),
                    T::Translate { message, parameter_list } => {
                        super::translate_line(message, parameter_list)
                    }
                    T::Popup { message, parameter_list } => {
                        super::translate_line(message, parameter_list)
                    }
                    T::JukeboxPopup { message, parameter_list } => {
                        super::translate_line(message, parameter_list)
                    }
                    T::Tip(s) => s.clone(),
                    T::SystemMessage(s) => s.clone(),
                    T::Whisper { player_name, message } => format!("{player_name}: {message}"),
                    T::Announcement { player_name, message } => {
                        format!("{player_name}: {message}")
                    }
                    T::TextObjectWhisper(s) | T::TextObject(s) | T::TextObjectAnnouncement(s) => {
                        s.clone()
                    }
                };
                let line = super::strip_color(&line).trim().to_string();
                if line.is_empty() { None } else { Some(line) }
            }

            fn chat_line(
                tp: &bedrock::protocol::$text_pkt::packets::TextPacket<P>,
            ) -> Option<String> {
                let line = chat_raw(tp)?;
                if line.contains("正在领地") { None } else { Some(line) }
            }

            fn make_chat_packet(text: &str) -> P {
                make_chat_121!($text_pkt, $text_enum, $filtered, text)
            }

            fn make_command_packet(command: &str, player_unique_id: i64) -> P {
                make_command_121!($cmd, command, player_unique_id)
            }

            /// 1.21 的 PlayerListPacket 在 v685~v786 是 v662 布局、v800~v898 是 v800 布局，
            /// 两者都是 Add/Remove 枚举且字段一致。
            fn player_list_ops(pk: &P) -> (Vec<(i64, String, String)>, Vec<String>) {
                use bedrock::protocol::$pl::packets::PlayerListPacket;
                let mut adds = Vec::new();
                let mut removes = Vec::new();
                if let P::PlayerListPacket(pl) = pk {
                    match pl.as_ref() {
                        PlayerListPacket::Add { add_player_list, .. } => {
                            for e in add_player_list {
                                adds.push((
                                    e.target_actor_id.0,
                                    e.player_name.clone(),
                                    format!("{:?}", e.uuid),
                                ));
                            }
                        }
                        PlayerListPacket::Remove { remove_player_list } => {
                            for uuid in remove_player_list {
                                removes.push(format!("{uuid:?}"));
                            }
                        }
                    }
                }
                (adds, removes)
            }

            fn make_rp_downloading_finished() -> P {
                use bedrock::protocol::v662::enums::ResourcePackResponse;
                use bedrock::protocol::v662::packets::ResourcePackClientResponsePacket;
                P::ResourcePackClientResponsePacket(Box::new(
                    ResourcePackClientResponsePacket::<P> {
                        response: ResourcePackResponse::DownloadingFinished,
                        downloading_packs: Vec::new(),
                    },
                ))
            }

            fn make_rp_stack_finished() -> P {
                use bedrock::protocol::v662::enums::ResourcePackResponse;
                use bedrock::protocol::v662::packets::ResourcePackClientResponsePacket;
                P::ResourcePackClientResponsePacket(Box::new(
                    ResourcePackClientResponsePacket::<P> {
                        response: ResourcePackResponse::ResourcePackStackFinished,
                        downloading_packs: Vec::new(),
                    },
                ))
            }

            player_location_121!($loc);

            fn make_mouse_over_nothing() -> P {
                make_mouse_over_121!($interact)
            }

            fn make_open_inventory(runtime_id: u64) -> P {
                make_open_inventory_121!($interact, runtime_id)
            }

            fn make_loading_screen(start: bool) -> Option<P> {
                make_loading_screen_121!($loading, start)
            }

            item_component_names_121!($item_reg);

            $inv!();
            inv_send_impl!(false, $slot_fmt);
            $reply!();
            include!("bedrock_core.rs");
        }
    };
}

/// 去掉 Minecraft 文本里的 § 颜色/格式控制符（§e、§l、§r…）。
fn strip_color(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut chars = s.chars();
    while let Some(c) = chars.next() {
        if c == '§' {
            let _ = chars.next();
        } else {
            out.push(c);
        }
    }
    out
}

/// 翻译 TextPacket 的 Translate 类型消息；没收录的 key 退回原文 + 参数。
fn translate_line(message: &str, params: &[String]) -> String {
    let first = params.first().map(|s| strip_color(s)).unwrap_or_default();
    let clean_key = strip_color(message);
    let key = clean_key.trim();
    let key = key.strip_prefix('%').unwrap_or(key);
    match key {
        // 服务器进服/退服消息
        "multiplayer.player.left" => format!("{first} 离开了游戏"),
        "multiplayer.player.joined" => format!("{first} 加入了游戏"),
        _ => {
            if params.is_empty() {
                clean_key
            } else {
                format!(
                    "{clean_key} [{}]",
                    params
                        .iter()
                        .map(|p| strip_color(p))
                        .collect::<Vec<_>>()
                        .join(", ")
                )
            }
        }
    }
}

version_mod_old!(
    v924,
    V924,
    inv_impl_v662,
    bedrock::protocol::v712::enums::ContainerEnumName,
    bedrock::protocol::v712::enums::ItemStackRequestActionType
);
version_mod_old!(
    v944,
    V944,
    inv_impl_v662,
    bedrock::protocol::v944::enums::ContainerEnumName,
    bedrock::protocol::v712::enums::ItemStackRequestActionType
);
version_mod_old!(
    v975,
    V975,
    inv_impl_v975,
    bedrock::protocol::v944::enums::ContainerEnumName,
    bedrock::protocol::v712::enums::ItemStackRequestActionType
);
version_mod_old!(
    v1001,
    V1001,
    inv_impl_v2_old,
    bedrock::protocol::v944::enums::ContainerEnumName,
    bedrock::protocol::v712::enums::ItemStackRequestActionType
);

// ===== 1.21 全系（1.21.0 ~ 1.21.130，协议 685 ~ 898）=====
// 版本分界摘要（详见维护者完全指南）：
// - PlayerAuthInput：685~729 用 v662 布局，748 用 v748，766+ 用 v766；
// - 聊天/指令/Interact：685~859 用旧布局，898（1.21.130）与 1.26 相同；
// - ItemStackRequest 槽位引用：685/686 无 dynamic_id，712 固定 i32，729+ Option<i32>；
// - 资源包响应/背包/物品堆全系沿用 v662 布局；PlayerList 800+ 切 v800；
// - PlayerLocation 800+ 才有；LoadingScreen 712+ 才有；物品注册表 776+ 才有 runtime_id。
version_mod_121!(
    v685, V685,
    auth: early,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v662,
    container: bedrock::protocol::v662::enums::ContainerEnumName,
    location: none, loading: no,
    inventory: inv_impl_121_wrap,
    slot_fmt: super::SlotRefFmt::NoDynamic,
    reply: inv_reply_v662, item_reg: ignore
);
version_mod_121!(
    v686, V686,
    auth: early,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v662,
    container: bedrock::protocol::v662::enums::ContainerEnumName,
    location: none, loading: no,
    inventory: inv_impl_121_wrap,
    slot_fmt: super::SlotRefFmt::NoDynamic,
    reply: inv_reply_v662, item_reg: ignore
);
version_mod_121!(
    v712, V712,
    auth: early,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v662,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: none, loading: yes,
    inventory: inv_impl_121_v712,
    slot_fmt: super::SlotRefFmt::DynamicI32,
    reply: inv_reply_v712, item_reg: ignore
);
version_mod_121!(
    v729, V729,
    auth: early,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v662,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: none, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: ignore
);
version_mod_121!(
    v748, V748,
    auth: v748,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v662,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: none, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: ignore
);
version_mod_121!(
    v766, V766,
    auth: v766,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v662,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: none, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: ignore
);
version_mod_121!(
    v776, V776,
    auth: v766,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v662,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: none, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: with_id
);
version_mod_121!(
    v786, V786,
    auth: v766,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v662,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: none, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: with_id
);
version_mod_121!(
    v800, V800,
    auth: v766,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v800,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: v800, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: with_id
);
version_mod_121!(
    v818, V818,
    auth: v766,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v800,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: v800, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: with_id
);
version_mod_121!(
    v819, V819,
    auth: v766,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v800,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: v800, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: with_id
);
version_mod_121!(
    v827, V827,
    auth: v766,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v800,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: v800, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: with_id
);
version_mod_121!(
    v844, V844,
    auth: v766,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v800,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: v800, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: with_id
);
version_mod_121!(
    v859, V859,
    auth: v766,
    text_pkt: v685, text_enum: v662, filtered: String::new(),
    cmd: v662, interact: v662, player_list: v800,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: v800, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: with_id
);
version_mod_121!(
    v898, V898,
    auth: v766,
    text_pkt: v898, text_enum: v898, filtered: None,
    cmd: v898, interact: v898, player_list: v800,
    container: bedrock::protocol::v712::enums::ContainerEnumName,
    location: v800, loading: yes,
    inventory: inv_impl_v662,
    slot_fmt: super::SlotRefFmt::DynamicOpt,
    reply: inv_reply_v712, item_reg: with_id
);

version_mod!(v2168, V2168, |tick, pos, rot, teleported, loaded, fix| {
    use bedrock::protocol::v2168::enums::{NewInteractionModel, PlayerAuthInputData};
    use bedrock::protocol::v2168::packets::{ClientPlayMode, PlayerAuthInputPacket};
    let mut input_data = Vec::new();
    if fix {
        input_data.push(PlayerAuthInputData::BlockBreakingDelayEnabled);
        input_data.push(PlayerAuthInputData::VerticalCollision);
        if teleported {
            input_data.push(PlayerAuthInputData::HandleTeleport);
        }
    }
    let pos_delta = if teleported {
        (0.0, 0.0, 0.0)
    } else if fix {
        (0.0, -0.0784, 0.0)
    } else {
        (0.0, 0.0, 0.0)
    };
    P::PlayerAuthInputPacket(Box::new(PlayerAuthInputPacket::<P> {
        player_rotation: rot,
        player_position: pos,
        move_vector: (0.0, 0.0),
        player_head_rotation: rot.1,
        input_data,
        input_mode: bedrock::protocol::v662::enums::InputMode::Touch,
        play_mode: if fix && loaded {
            ClientPlayMode::Screen
        } else {
            ClientPlayMode::Normal
        },
        new_interaction_model: if fix {
            NewInteractionModel::Touch
        } else {
            NewInteractionModel::Crosshair
        },
        interact_rotation: rot,
        client_tick: tick,
        pos_delta,
        item_use_transaction: None,
        item_stack_request: None,
        player_block_actions: None,
        vehicle_rotation: None,
        client_predicted_vehicle: None,
        analog_move_vector: (0.0, 0.0),
        camera_orientation: if fix { super::camera_orientation(rot) } else { (0.0, 0.0, 0.0) },
        raw_move_vector: (0.0, 0.0),
    }))
}, bedrock::protocol::v924::enums::TextPacketType, v2168, bedrock::protocol::v944::enums::ContainerEnumName, bedrock::protocol::v2168::enums::ItemStackRequestActionType, inv_reply_2168);

version_mod!(v2169, V2169, |tick, pos, rot, teleported, loaded, fix| {
    use bedrock::protocol::v2168::enums::{NewInteractionModel, PlayerAuthInputData};
    use bedrock::protocol::v2168::packets::{ClientPlayMode, PlayerAuthInputPacket};
    let mut input_data = Vec::new();
    if fix {
        input_data.push(PlayerAuthInputData::BlockBreakingDelayEnabled);
        input_data.push(PlayerAuthInputData::VerticalCollision);
        if teleported {
            input_data.push(PlayerAuthInputData::HandleTeleport);
        }
    }
    let pos_delta = if teleported {
        (0.0, 0.0, 0.0)
    } else if fix {
        (0.0, -0.0784, 0.0)
    } else {
        (0.0, 0.0, 0.0)
    };
    P::PlayerAuthInputPacket(Box::new(PlayerAuthInputPacket::<P> {
        player_rotation: rot,
        player_position: pos,
        move_vector: (0.0, 0.0),
        player_head_rotation: rot.1,
        input_data,
        input_mode: bedrock::protocol::v662::enums::InputMode::Touch,
        play_mode: if fix && loaded {
            ClientPlayMode::Screen
        } else {
            ClientPlayMode::Normal
        },
        new_interaction_model: if fix {
            NewInteractionModel::Touch
        } else {
            NewInteractionModel::Crosshair
        },
        interact_rotation: rot,
        client_tick: tick,
        pos_delta,
        item_use_transaction: None,
        item_stack_request: None,
        player_block_actions: None,
        vehicle_rotation: None,
        client_predicted_vehicle: None,
        analog_move_vector: (0.0, 0.0),
        camera_orientation: if fix { super::camera_orientation(rot) } else { (0.0, 0.0, 0.0) },
        raw_move_vector: (0.0, 0.0),
    }))
}, bedrock::protocol::v924::enums::TextPacketType, v2168, bedrock::protocol::v944::enums::ContainerEnumName, bedrock::protocol::v2168::enums::ItemStackRequestActionType, inv_reply_2168);

version_mod!(v2193, V2193, |tick, pos, rot, teleported, loaded, fix| {
    use bedrock::protocol::v2168::enums::{NewInteractionModel, PlayerAuthInputData};
    use bedrock::protocol::v2193::packets::{ClientPlayMode, PlayerAuthInputPacket};
    let mut input_data = Vec::new();
    if fix {
        input_data.push(PlayerAuthInputData::BlockBreakingDelayEnabled);
        input_data.push(PlayerAuthInputData::VerticalCollision);
        if teleported {
            input_data.push(PlayerAuthInputData::HandleTeleport);
        }
    }
    let pos_delta = if teleported {
        (0.0, 0.0, 0.0)
    } else if fix {
        (0.0, -0.0784, 0.0)
    } else {
        (0.0, 0.0, 0.0)
    };
    P::PlayerAuthInputPacket(Box::new(PlayerAuthInputPacket::<P> {
        player_rotation: rot,
        player_position: pos,
        move_vector: (0.0, 0.0),
        player_head_rotation: rot.1,
        input_data,
        input_mode: bedrock::protocol::v662::enums::InputMode::Touch,
        play_mode: if fix && loaded {
            ClientPlayMode::Screen
        } else {
            ClientPlayMode::Normal
        },
        new_interaction_model: if fix {
            NewInteractionModel::Touch
        } else {
            NewInteractionModel::Crosshair
        },
        interact_rotation: rot,
        client_tick: tick,
        pos_delta,
        item_use_transaction: None,
        item_stack_request: None,
        player_block_actions: None,
        vehicle_rotation: None,
        client_predicted_vehicle: None,
        analog_move_vector: (0.0, 0.0),
        camera_orientation: if fix { super::camera_orientation(rot) } else { (0.0, 0.0, 0.0) },
        raw_move_vector: (0.0, 0.0),
    }))
}, bedrock::protocol::v924::enums::TextPacketType, v2168, bedrock::protocol::v944::enums::ContainerEnumName, bedrock::protocol::v2168::enums::ItemStackRequestActionType, inv_reply_2193);

version_mod!(v2225, V2225, |tick, pos, rot, teleported, loaded, fix| {
    use bedrock::protocol::v2168::enums::{NewInteractionModel, PlayerAuthInputData};
    use bedrock::protocol::v2193::packets::{ClientPlayMode, PlayerAuthInputPacket};
    let mut input_data = Vec::new();
    if fix {
        input_data.push(PlayerAuthInputData::BlockBreakingDelayEnabled);
        input_data.push(PlayerAuthInputData::VerticalCollision);
        if teleported {
            input_data.push(PlayerAuthInputData::HandleTeleport);
        }
    }
    let pos_delta = if teleported {
        (0.0, 0.0, 0.0)
    } else if fix {
        (0.0, -0.0784, 0.0)
    } else {
        (0.0, 0.0, 0.0)
    };
    P::PlayerAuthInputPacket(Box::new(PlayerAuthInputPacket::<P> {
        player_rotation: rot,
        player_position: pos,
        move_vector: (0.0, 0.0),
        player_head_rotation: rot.1,
        input_data,
        input_mode: bedrock::protocol::v662::enums::InputMode::Touch,
        play_mode: if fix && loaded {
            ClientPlayMode::Screen
        } else {
            ClientPlayMode::Normal
        },
        new_interaction_model: if fix {
            NewInteractionModel::Touch
        } else {
            NewInteractionModel::Crosshair
        },
        interact_rotation: rot,
        client_tick: tick,
        pos_delta,
        item_use_transaction: None,
        item_stack_request: None,
        player_block_actions: None,
        vehicle_rotation: None,
        client_predicted_vehicle: None,
        analog_move_vector: (0.0, 0.0),
        camera_orientation: if fix { super::camera_orientation(rot) } else { (0.0, 0.0, 0.0) },
        raw_move_vector: (0.0, 0.0),
    }))
}, bedrock::protocol::v924::enums::TextPacketType, v2225, bedrock::protocol::v2225::enums::ContainerEnumName, bedrock::protocol::v2225::enums::ItemStackRequestActionType, inv_reply_2193);

version_mod!(v2259, V2259, |tick, pos, rot, teleported, loaded, fix| {
    use bedrock::protocol::v2168::enums::NewInteractionModel;
    use bedrock::protocol::v2259::enums::PlayerAuthInputData;
    use bedrock::protocol::v2193::packets::{ClientPlayMode, PlayerAuthInputPacket};
    let mut input_data = Vec::new();
    if fix {
        input_data.push(PlayerAuthInputData::BlockBreakingDelayEnabled);
        input_data.push(PlayerAuthInputData::VerticalCollision);
        if teleported {
            input_data.push(PlayerAuthInputData::HandleTeleport);
        }
    }
    let pos_delta = if teleported {
        (0.0, 0.0, 0.0)
    } else if fix {
        (0.0, -0.0784, 0.0)
    } else {
        (0.0, 0.0, 0.0)
    };
    P::PlayerAuthInputPacket(Box::new(PlayerAuthInputPacket::<P> {
        player_rotation: rot,
        player_position: pos,
        move_vector: (0.0, 0.0),
        player_head_rotation: rot.1,
        input_data,
        input_mode: bedrock::protocol::v2259::enums::InputMode::Touch,
        play_mode: if fix && loaded {
            ClientPlayMode::Screen
        } else {
            ClientPlayMode::Normal
        },
        new_interaction_model: if fix {
            NewInteractionModel::Touch
        } else {
            NewInteractionModel::Crosshair
        },
        interact_rotation: rot,
        client_tick: tick,
        pos_delta,
        item_use_transaction: None,
        item_stack_request: None,
        player_block_actions: None,
        vehicle_rotation: None,
        client_predicted_vehicle: None,
        analog_move_vector: (0.0, 0.0),
        camera_orientation: if fix { super::camera_orientation(rot) } else { (0.0, 0.0, 0.0) },
        raw_move_vector: (0.0, 0.0),
    }))
}, bedrock::protocol::v2259::enums::TextPacketType, v2225, bedrock::protocol::v2259::enums::ContainerEnumName, bedrock::protocol::v2259::enums::ItemStackRequestActionType, inv_reply_2193);

/// 单次连接尝试（内部已做好协议匹配与模块分发）。
async fn dispatch_once(
    protocol: u32,
    name: &str,
    host: &str,
    port: u16,
    auth: AuthCreds,
    rx: &mut UnboundedReceiver<Cmd>,
    net_https: Option<bool>,
) -> Result<(), String> {
    match protocol {
        685 => v685::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        686 => v686::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        712 => v712::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        729 => v729::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        748 => v748::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        766 => v766::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        776 => v776::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        786 => v786::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        800 => v800::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        818 => v818::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        819 => v819::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        827 => v827::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        844 => v844::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        859 => v859::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        898 => v898::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        924 => v924::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        944 => v944::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        975 => v975::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        1001 => v1001::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        2168 => v2168::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        2169 => v2169::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        2193 => v2193::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        2225 => v2225::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        2259 => v2259::run_once(name, host, port, auth, rx, net_https).await.map_err(|e| e.to_string()),
        other => Err(format!("Protocol {other} kernel not enabled yet")),
    }
}

/// 构建带内置 Mozilla 根证书的 HTTPS 客户端：Android 上没有初始化
/// rustls-platform-verifier 时直接用它回退到内置根证书，避免 JNI 依赖。
pub(crate) fn make_https_client(
    timeout: std::time::Duration,
) -> Result<reqwest::Client, String> {
    let _ = rustls::crypto::aws_lc_rs::default_provider().install_default();
    let certs = reqwest::Certificate::from_pem_bundle(include_bytes!("cacert.pem"))
        .map_err(|e| format!("CA 证书解析失败: {e}"))?;
    reqwest::Client::builder()
        .timeout(timeout)
        .tls_certs_only(certs)
        .build()
        .map_err(|e| format!("HTTPS 客户端初始化失败: {e}"))
}

/// NetherNet 服务端探测结果：信令是否走 HTTPS，以及 MOTD 里的服务端协议/版本。
#[derive(Clone)]
struct NetherProbe {
    https: bool,
    protocol: Option<u32>,
    version: Option<String>,
    name: Option<String>,
}

/// 探测失败说明：detail 写进日志便于用户反馈；reached 表示端口有 HTTP 响应（只是非 2xx）。
struct NetherProbeMiss {
    detail: String,
    reached: bool,
}

fn brief_probe_err(e: &reqwest::Error) -> String {
    if e.is_timeout() {
        "超时".to_string()
    } else if e.is_connect() {
        "无法连接".to_string()
    } else {
        let s = e.to_string();
        if s.chars().count() > 60 {
            let mut out: String = s.chars().take(60).collect();
            out.push('…');
            out
        } else {
            s
        }
    }
}

async fn probe_nether(host: &str, port: u16) -> Result<NetherProbe, NetherProbeMiss> {
    let client = make_https_client(std::time::Duration::from_secs(8)).map_err(|e| NetherProbeMiss {
        detail: format!("初始化失败: {e}"),
        reached: false,
    })?;
    let https_url = format!("https://{host}:{port}/v1/join");
    let http_url = format!("http://{host}:{port}/v1/join");
    let (https_res, http_res) = tokio::join!(
        client.get(&https_url).send(),
        client.get(&http_url).send()
    );
    let mut parts: Vec<String> = Vec::new();
    let mut reached = false;
    for (label, https, res) in [("HTTPS", true, https_res), ("HTTP", false, http_res)] {
        match res {
            Ok(resp) => {
                let status = resp.status();
                if !status.is_success() {
                    reached = true;
                    parts.push(format!("{label} 返回 {status}"));
                    continue;
                }
                // 真 BDS 的 GET /v1/join 返回 200 空 body（Content-Length: 0，见本地 BDS 1.26.60 与
                // acacia 文档），只有部分代理会附带 JSON 的 name/version/protocol。只要 2xx 就说明
                // 这是 NetherNet 信令端口；JSON 字段有则解析、没有就当作未知协议。
                let text = resp.text().await.unwrap_or_default();
                let v = serde_json::from_str::<serde_json::Value>(&text).ok();
                let protocol = v.as_ref().and_then(|v| v.get("protocol")).and_then(|x| x.as_u64()).map(|x| x as u32);
                let version = v.as_ref().and_then(|v| v.get("version")).and_then(|x| x.as_str()).map(str::to_string);
                let name = v.as_ref().and_then(|v| v.get("name")).and_then(|x| x.as_str()).map(str::to_string);
                return Ok(NetherProbe {
                    https,
                    protocol,
                    version,
                    name,
                });
            }
            Err(e) => parts.push(format!("{label} {}", brief_probe_err(&e))),
        }
    }
    Err(NetherProbeMiss {
        detail: parts.join("，"),
        reached,
    })
}

/// 旧协议被服务端拒绝背包请求时，按优先级尝试的新协议候选：
/// 先看同一服务器上已经跑通的其它账号协议，再按从新到旧尝试。
fn upgrade_candidates(name: &str, host: &str, port: u16) -> Vec<u32> {
    let mut out = Vec::new();
    if let Some(p) = state::peer_protocol_for(name, host, port) {
        out.push(p);
    }
    for p in [
        2259u32, 2225, 2193, 2169, 2168, 1001, 975, 944, 924, 898, 859, 844, 827, 819, 818,
        800, 786, 776, 766, 748, 729, 712, 686, 685,
    ] {
        if !out.contains(&p) {
            out.push(p);
        }
    }
    out
}

/// Start a bot speaking the given protocol number.
///
/// 外层统一负责断线重连：旧协议（≤1001）遇到「多版本代理/新协议后端」时，服务端会
/// 原样转发旧格式 ItemStackRequest 并以 BinaryStream read incomplete 踢线
/// （PacketViolationWarning: ItemStackRequest）。检测到这种情况会自动尝试服务端支持
/// 的新协议（≥2168）并在成功后记住，避免用户每次点物品都被踢。
pub fn spawn(
    rt: &Handle,
    name: String,
    host: String,
    port: u16,
    protocol: u32,
    auth: AuthCreds,
    mut rx: UnboundedReceiver<Cmd>,
) {
    rt.spawn(async move {
        let mut proto = state::proto_override_for(&name).unwrap_or(protocol);
        if !matches!(
            proto,
            685 | 686
                | 712
                | 729
                | 748
                | 766
                | 776
                | 786
                | 800
                | 818
                | 819
                | 827
                | 844
                | 859
                | 898
                | 924
                | 944
                | 975
                | 1001
                | 2168
                | 2169
                | 2193
                | 2225
                | 2259
        ) {
            state::set_status(&name, Status::Error);
            state::log(&name, format!("Protocol {proto} kernel not enabled yet"));
            drop(rx);
            return;
        }
        if proto != protocol {
            state::log(
                &name,
                format!("沿用以自动适配的协议 {proto}（配置协议 {protocol}）"),
            );
        }
        state::log(
            &name,
            format!(
                "BE挂机Bot v{} 开始连接 {host}:{port}（协议 {proto}）",
                env!("CARGO_PKG_VERSION")
            ),
        );
        let mut net_https: Option<bool> = None;
        // 探测失败但端口有 HTTP 响应（非 2xx）时，RakNet 也失败则兜底再试 NetherNet 信令。
        let mut force_nether: Option<bool> = None;
        let mut probe_reached_http = false;
        let mut last_probe_detail = String::new();
        // NetherNet 探测到的服务端协议：重连时应始终按它重试，不能因为一次瞬断就退回
        // 不兼容的配置协议（否则会陷入 LoginFailedServerOld / no network settings 死循环）。
        let mut server_proto: Option<u32> = None;
        let mut probing = false;
        let mut proto_probed = false;
        let mut candidates: std::collections::VecDeque<u32> = std::collections::VecDeque::new();
        loop {
            // 探测放到重连循环内：首次探测可能因 App 刚启动 / 网络未就绪 / 超时失败，
            // 不能因为一次失败就整局固定在 RakNet 上（NetherNet 服务端不监听 RakNet）。
            if net_https.is_none() && matches!(proto, 2168 | 2169 | 2193 | 2225 | 2259) {
                match probe_nether(&host, port).await {
                    Ok(probe) => {
                        net_https = Some(probe.https);
                        force_nether = None;
                        let ver = probe.version.as_deref().unwrap_or("");
                        let srv = probe.name.as_deref().unwrap_or("");
                        if ver.is_empty() && srv.is_empty() {
                            state::log(&name, "检测到 NetherNet 服务端，使用 NetherNet 连接");
                        } else {
                            state::log(
                                &name,
                                format!("检测到 NetherNet 服务端 {srv}（{ver}），使用 NetherNet 连接"),
                            );
                        }
                        if let Some(p) = probe.protocol {
                            let supported = matches!(
                                p,
                                685 | 686
                                    | 712
                                    | 729
                                    | 748
                                    | 766
                                    | 776
                                    | 786
                                    | 800
                                    | 818
                                    | 819
                                    | 827
                                    | 844
                                    | 859
                                    | 898
                                    | 924
                                    | 944
                                    | 975
                                    | 1001
                                    | 2168
                                    | 2169
                                    | 2193
                                    | 2225
                                    | 2259
                            );
                            if supported {
                                server_proto = Some(p);
                                if p != proto {
                                    state::log(
                                        &name,
                                        format!("按服务端协议 {p} 自动切换（原配置协议 {proto}）"),
                                    );
                                    proto = p;
                                }
                            } else {
                                state::log(
                                    &name,
                                    format!("服务端协议 {p} 暂未启用，仍尝试用协议 {proto} 连接"),
                                );
                            }
                        }
                    }
                    Err(miss) => {
                        probe_reached_http = miss.reached;
                        if miss.detail != last_probe_detail {
                            last_probe_detail = miss.detail.clone();
                            state::log(
                                &name,
                                format!(
                                    "未探测到 NetherNet 信令（{}），先用 RakNet 尝试（重连时会继续探测）",
                                    miss.detail
                                ),
                            );
                        }
                    }
                }
            }
            if let Some(p) = server_proto {
                if proto != p {
                    state::log(&name, format!("服务端协议为 {p}，切回协议 {p} 重试"));
                    proto = p;
                }
            }
            let transport = net_https.or(force_nether);
            state::set_status(&name, Status::Connecting);
            let res = dispatch_once(proto, &name, &host, port, auth.clone(), &mut rx, transport).await;
            match res {
                Ok(()) => {
                    state::set_status(&name, Status::Offline);
                    state::log(&name, "Disconnected");
                    crate::android_log::info("bot disconnected cleanly");
                    break;
                }
                Err(e) => {
                    state::log(&name, format!("Error: {e}"));
                    crate::android_log::error(&format!("bot error: {e}"));
                    if rx.is_closed() {
                        state::set_status(&name, Status::Offline);
                        break;
                    }
                    let login_ok = state::take_attempt_login_ok(&name);
                    let incompat = state::take_inv_proto_violation(&name);

                    // 协议不匹配（NetworkSettings 阶段收到 LoginFailedServerOld / LoginFailedClientOld）：
                    // 自动按方向尝试其它协议（NetherNet 真 BDS 的 /v1/join 是空 body，拿不到版本号时
                    // 客户端配置的协议可能与服务器不一致，需要靠 PlayStatus 反推）。
                    let err_text = e.to_string();
                    // NetherNet 兜底：端口对 HTTP 有响应但不是 2xx（探测未确认）时，RakNet 失败后
                    // 再用 NetherNet 信令试一次；HTTP 不行再试 HTTPS，避免非标准信令实现被误判为纯 RakNet。
                    if net_https.is_none() {
                        if transport.is_none() && probe_reached_http && force_nether.is_none() {
                            force_nether = Some(false);
                            state::log(
                                &name,
                                "RakNet 连接失败，但该端口有 HTTP 响应，改用 NetherNet（HTTP 信令）尝试",
                            );
                            continue;
                        }
                        if transport == Some(false) && force_nether == Some(false) {
                            force_nether = Some(true);
                            state::log(&name, "NetherNet HTTP 信令连接失败，改用 HTTPS 信令尝试");
                            continue;
                        }
                        if transport == Some(true) && force_nether == Some(true) {
                            force_nether = None;
                        }
                    }
                    let proto_mismatch = err_text.contains("ProtocolMismatch") || err_text.contains("no network settings");

                    if (incompat && !probing && proto < 2168)
                        || (proto_mismatch && !probing && !proto_probed)
                    {
                        if proto_mismatch {
                            proto_probed = true;
                            state::log(
                                &name,
                                format!("服务端拒绝了协议 {proto}，自动尝试其它协议"),
                            );
                        } else {
                            state::log(
                                &name,
                                format!(
                                    "检测到服务端不兼容旧协议 {proto} 的背包请求，尝试自动切换新协议重连"
                                ),
                            );
                        }
                        probing = true;
                        let mut cands = upgrade_candidates(&name, &host, port);
                        cands.retain(|p| *p != proto);
                        if err_text.contains("LoginFailedServerOld") {
                            // 服务端比我们旧：优先向下试
                            let mut lower: Vec<u32> = cands.iter().copied().filter(|p| *p < proto).collect();
                            lower.sort_unstable_by(|a, b| b.cmp(a));
                            let mut higher: Vec<u32> = cands.iter().copied().filter(|p| *p > proto).collect();
                            higher.sort_unstable();
                            cands = lower.into_iter().chain(higher).collect();
                        } else if err_text.contains("LoginFailedClientOld") {
                            // 服务端比我们新：优先向上试
                            let mut higher: Vec<u32> = cands.iter().copied().filter(|p| *p > proto).collect();
                            higher.sort_unstable();
                            let mut lower: Vec<u32> = cands.iter().copied().filter(|p| *p < proto).collect();
                            lower.sort_unstable_by(|a, b| b.cmp(a));
                            cands = higher.into_iter().chain(lower).collect();
                        }
                        candidates = cands.into_iter().collect();
                    }

                    if probing {
                        if login_ok && !incompat {
                            // 新协议登录并跑通，记住它，以后直接用。
                            state::set_proto_override(&name, Some(proto));
                            if net_https.is_some() {
                                server_proto = Some(proto);
                            }
                            state::log(
                                &name,
                                format!("已自动切换到协议 {proto} 并保持连接（刚才的背包操作已失效，请重新点击）"),
                            );
                            probing = false;
                            candidates.clear();
                        } else if let Some(next) = candidates.pop_front() {
                            // 候选协议登录失败，或登录后仍报背包请求不兼容：试下一个。
                            if next != proto {
                                state::log(&name, format!("尝试协议 {next} 连接"));
                                proto = next;
                                state::set_proto_override(&name, Some(next));
                                tokio::time::sleep(std::time::Duration::from_millis(250)).await;
                                continue;
                            }
                        } else {
                            state::log(
                                &name,
                                format!("自动切换新协议均失败，回退到原协议 {protocol}"),
                            );
                            proto = protocol;
                            probing = false;
                            state::set_proto_override(&name, None);
                        }
                    } else if incompat && proto >= 2168 {
                        state::log(
                            &name,
                            format!("服务端拒绝了协议 {proto} 的背包请求（{e}）"),
                        );
                    } else if !login_ok && proto != protocol && server_proto != Some(proto) {
                        // 之前记录的自动适配协议这次登录失败，回退到配置协议。
                        // （NetherNet 探测到的服务端协议不在此列：应继续用服务端协议重试）
                        state::log(
                            &name,
                            format!("协议 {proto} 登录失败，回退到配置协议 {protocol}"),
                        );
                        proto = protocol;
                        state::set_proto_override(&name, None);
                        continue;
                    }

                    let conflict = err_text.contains("ServerIdConflict");
                    if conflict {
                        state::log(
                            &name,
                            "该账号已在服务器在线（或上次会话未释放）：请先退出其它设备上的游戏/挂机，旧会话超时后会自动重连",
                        );
                    }
                    let wait = if conflict { 30 } else { state::reconnect_delay_for(&name) };
                    state::log(&name, format!("{wait}s 后重连"));
                    let quit = tokio::select! {
                        _ = tokio::time::sleep(std::time::Duration::from_secs(wait)) => false,
                        cmd = rx.recv() => match cmd {
                            None | Some(Cmd::Disconnect) => true,
                            _ => false,
                        },
                    };
                    if quit {
                        state::set_status(&name, Status::Offline);
                        state::log(&name, "Disconnected");
                        break;
                    }
                }
            }
        }
    });
}

#[cfg(test)]
mod enc_tests {
    use super::{encode_item_stack_request, SlotRefFmt};
    use crate::state::{InvAction, SlotRef};

    fn take_action() -> InvAction {
        InvAction::Take {
            amount: 5,
            src: SlotRef { container: 12, slot: 24, raw_id: 694 },
            dst: SlotRef { container: 59, slot: 0, raw_id: 0 },
        }
    }

    #[test]
    fn old_protocol_take_bytes() {
        // v924/v944/v975/v1001：动作类型 1 字节、槽位 raw_id 为 zigzag varint。
        let p = encode_item_stack_request(-1, take_action(), false, SlotRefFmt::DynamicOpt);
        assert_eq!(
            p,
            vec![
                0x01, // requests count
                0x01, // request_id -1 (zigzag)
                0x01, // actions count
                0x00, // Take
                0x05, // amount
                0x1d, 0x00, 0x18, 0xec, 0x0a, // src: InventoryContainer(29), slot 24, raw_id 694 varint
                0x3b, 0x00, 0x00, 0x00, // dst: container 59, slot 0, raw_id 0 varint
                0x00, // filter strings count
                0x00, 0x00, 0x00, 0x00, // cause
            ]
        );
    }

    #[test]
    fn new_protocol_take_bytes() {
        // v2168+：动作类型 = variant varint + legacy 字节，槽位 raw_id 为 LE i32；
        // 玩家背包按槽位拆成 HotbarContainer(28) / InventoryContainer(29)（槽24→29）。
        let p = encode_item_stack_request(-1, take_action(), true, SlotRefFmt::DynamicOpt);
        assert_eq!(
            p,
            vec![
                0x01, // requests count
                0x01, // request_id -1 (zigzag)
                0x01, // actions count
                0x00, 0x00, // Take: variant 0 + legacy type 0
                0x05, // amount
                0x1d, 0x00, 0x18, 0xb6, 0x02, 0x00, 0x00, // src: container 29, slot 24, raw_id 694 LE
                0x3b, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, // dst: container 59, slot 0, raw_id 0 LE
                0x00, // custom names count
                0x00, 0x00, 0x00, 0x00, // cause
            ]
        );
    }

    #[test]
    fn v685_v686_no_dynamic_bytes() {
        // 1.21.0~1.21.2（v685/v686）：槽位引用没有 FullContainerName.dynamic_id。
        let p = encode_item_stack_request(-1, take_action(), false, SlotRefFmt::NoDynamic);
        assert_eq!(
            p,
            vec![
                0x01, 0x01, 0x01, 0x00, 0x05, // 头部与 Take
                0x1d, 0x18, 0xec, 0x0a, // src: container 29, slot 24, raw_id varint
                0x3b, 0x00, 0x00, // dst: container 59, slot 0, raw_id 0
                0x00, 0x00, 0x00, 0x00, 0x00, // filter 数量 + cause
            ]
        );
    }

    #[test]
    fn v712_dynamic_i32_bytes() {
        // 1.21.20（v712）：dynamic_id 是固定小端 i32（4 字节 0）。
        let p = encode_item_stack_request(-1, take_action(), false, SlotRefFmt::DynamicI32);
        assert_eq!(
            p,
            vec![
                0x01, 0x01, 0x01, 0x00, 0x05,
                0x1d, 0x00, 0x00, 0x00, 0x00, 0x18, 0xec, 0x0a, // src
                0x3b, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, // dst
                0x00, 0x00, 0x00, 0x00, 0x00,
            ]
        );
    }

    #[test]
    fn swap_and_place_bytes() {
        let swap = InvAction::Swap {
            src: SlotRef { container: 12, slot: 1, raw_id: 5 },
            dst: SlotRef { container: 12, slot: 2, raw_id: 9 },
        };
        let p = encode_item_stack_request(-3, swap, true, SlotRefFmt::DynamicOpt);
        assert_eq!(
            p,
            vec![
                0x01, 0x05, 0x01, 0x02, 0x02,
                0x1c, 0x00, 0x01, 0x05, 0x00, 0x00, 0x00, // 槽1 → HotbarContainer(28)
                0x1c, 0x00, 0x02, 0x09, 0x00, 0x00, 0x00, // 槽2 → HotbarContainer(28)
                0x00, 0x00, 0x00, 0x00, 0x00,
            ]
        );
        let place = InvAction::Place {
            amount: 3,
            src: SlotRef { container: 59, slot: 0, raw_id: 11 },
            dst: SlotRef { container: 12, slot: 4, raw_id: 13 },
        };
        let p = encode_item_stack_request(-5, place, false, SlotRefFmt::DynamicOpt);
        assert_eq!(
            p,
            vec![
                0x01, 0x09, 0x01, 0x01, 0x03,
                0x3b, 0x00, 0x00, 0x16,
                0x1c, 0x00, 0x04, 0x1a, // 槽4 → HotbarContainer(28)
                0x00, 0x00, 0x00, 0x00, 0x00,
            ]
        );
    }
}
