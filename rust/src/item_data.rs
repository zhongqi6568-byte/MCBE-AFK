//! 物品堆派生数据：耐久损耗（NBT Damage）解析、物品数值表查询、NBT 指纹。
//!
//! 客户端收到的物品牌 user_data_buffer 是 `ItemExtraData`：
//!   lu16 has_nbt(0 / 0xFFFF)；若有 NBT：u8 版本号（通常为 1）+ lnbt（小端 NBT）。
//! 服务端只在背包包到达时下发该字段，这里只做有界的原地扫描，不构建 NBT 树。

use crate::item_stats;
use crate::state::InvItem;

/// 物品最大堆叠（查不到时按 64）。
pub fn max_stack(id: i32) -> u16 {
    item_stats::stats(id).map(|s| s.0).unwrap_or(64).max(1)
}

/// 物品最大耐久（0 表示无耐久）。
pub fn max_durability(id: i32) -> u16 {
    item_stats::stats(id).map(|s| s.1).unwrap_or(0)
}

/// 优先按服务端注册表里的物品名查 (最大堆叠, 最大耐久)，避免不同服务端运行 ID 偏移导致误判耐久。
/// 名字已知但表里没有（自定义物品）返回 (64, 0)，不再用数字 ID 乱猜；名字为空时才退回 ID 表。
pub fn resolve_stats(name: &str, id: i32) -> (u16, u16) {
    if !name.is_empty() {
        return item_stats::stats_by_name(name).unwrap_or((64, 0));
    }
    item_stats::stats(id).unwrap_or((64, 0))
}

/// 剩余耐久（无耐久物品返回 0）。
pub fn remaining_durability(item: &InvItem) -> i32 {
    let max = if item.max_durability > 0 {
        item.max_durability as i32
    } else {
        max_durability(item.id) as i32
    };
    if max <= 0 {
        return 0;
    }
    (max - item.damage.max(0)).clamp(0, max)
}

/// 从物品牌 `user_data_buffer` 里取耐久损耗（NBT 根 compound 的 `Damage` 整数）。
pub fn parse_extra_damage(buf: &[u8]) -> Option<i32> {
    if buf.is_empty() {
        return None;
    }
    // 正常格式：lu16 has_nbt == 0xFFFF，随后 1 字节版本号，再跟 lnbt。
    let start = if buf.len() >= 4 && buf[0] == 0xff && buf[1] == 0xff {
        3usize
    } else if buf[0] == 10 {
        0usize
    } else {
        return None;
    };
    let mut r = Reader { b: buf, p: start };
    let root_tag = r.u8()?;
    if root_tag != 10 {
        return None;
    }
    let _root_name = r.read_str()?;
    let mut damage = None;
    let mut depth = 0u8;
    loop {
        let t = r.u8()?;
        if t == 0 {
            break;
        }
        let name = r.read_str()?;
        if t == 3 && (name == "Damage" || name == "damage") {
            damage = Some(r.i32_le()?);
        } else {
            r.skip_payload(t, depth + 1)?;
        }
        depth = depth.saturating_add(1);
        if depth > 64 {
            return None;
        }
    }
    damage
}

struct Reader<'a> {
    b: &'a [u8],
    p: usize,
}

impl<'a> Reader<'a> {
    fn u8(&mut self) -> Option<u8> {
        let v = *self.b.get(self.p)?;
        self.p += 1;
        Some(v)
    }

    fn u16_le(&mut self) -> Option<u16> {
        let s = self.b.get(self.p..self.p + 2)?;
        self.p += 2;
        Some(u16::from_le_bytes([s[0], s[1]]))
    }

    fn i32_le(&mut self) -> Option<i32> {
        let s = self.b.get(self.p..self.p + 4)?;
        self.p += 4;
        Some(i32::from_le_bytes([s[0], s[1], s[2], s[3]]))
    }

    fn skip(&mut self, n: usize) -> Option<()> {
        let end = self.p.checked_add(n)?;
        if end > self.b.len() {
            return None;
        }
        self.p = end;
        Some(())
    }

    fn read_str(&mut self) -> Option<&'a str> {
        let n = self.u16_le()? as usize;
        if n > 32_767 {
            return None;
        }
        let s = self.b.get(self.p..self.p.checked_add(n)?)?;
        self.p += n;
        std::str::from_utf8(s).ok()
    }

    fn skip_payload(&mut self, tag: u8, depth: u8) -> Option<()> {
        if depth > 48 {
            return None;
        }
        match tag {
            1 => self.skip(1),
            2 => self.skip(2),
            3 => self.skip(4),
            4 => self.skip(8),
            5 => self.skip(4),
            6 => self.skip(8),
            7 => {
                let n = self.i32_le()?;
                if n < 0 {
                    return None;
                }
                self.skip(n as usize)
            }
            8 => {
                let n = self.u16_le()? as usize;
                if n > 32_767 {
                    return None;
                }
                self.skip(n)
            }
            9 => {
                let et = self.u8()?;
                let n = self.i32_le()?;
                if n < 0 || n > 65_535 {
                    return None;
                }
                if et == 0 && n > 0 {
                    return None;
                }
                match et {
                    10 => {
                        for _ in 0..n {
                            self.skip_compound(depth + 1)?;
                        }
                        Some(())
                    }
                    _ => {
                        for _ in 0..n {
                            self.skip_payload(et, depth + 1)?;
                        }
                        Some(())
                    }
                }
            }
            10 => self.skip_compound(depth + 1),
            11 => {
                let n = self.i32_le()?;
                if n < 0 || n > 65_535 {
                    return None;
                }
                self.skip((n as usize).checked_mul(4)?)
            }
            12 => {
                let n = self.i32_le()?;
                if n < 0 || n > 65_535 {
                    return None;
                }
                self.skip((n as usize).checked_mul(8)?)
            }
            _ => None,
        }
    }

    fn skip_compound(&mut self, depth: u8) -> Option<()> {
        if depth > 48 {
            return None;
        }
        loop {
            let t = self.u8()?;
            if t == 0 {
                return Some(());
            }
            self.read_str()?;
            self.skip_payload(t, depth + 1)?;
        }
    }
}

/// 给物品附加数据算一个稳定的 FNV-1a 指纹，用于判断两个堆是否能合并。
pub fn data_hash(buf: &[u8]) -> u64 {
    if buf.is_empty() {
        return 0;
    }
    let mut h: u64 = 0xcbf29ce484222325;
    for &b in buf {
        h ^= b as u64;
        h = h.wrapping_mul(0x100000001b3);
    }
    h
}

/// 根据协议物品堆字段构造统一的 `InvItem`（含数值表、耐久损耗、网络 ID）。
pub fn make_item(
    id: i32,
    count: u16,
    aux: u32,
    user_data: &[u8],
    net_id: i32,
    net_variant: u8,
) -> InvItem {
    if id == 0 || count == 0 {
        return InvItem::default();
    }
    let (max_stack, max_dur) = item_stats::stats(id).unwrap_or((64, 0));
    let nbt_damage = parse_extra_damage(user_data);
    let damage = match nbt_damage {
        Some(d) => d,
        // 旧版/部分服务端直接把耐久损耗放在 aux（metadata）里；最终展示时会按物品名再校验
        None if max_dur > 0 && aux > 0 && aux <= max_dur as u32 => aux as i32,
        None => 0,
    };
    InvItem {
        id,
        count,
        aux,
        damage,
        net_id,
        net_variant,
        max_durability: max_dur,
        max_stack,
        data_hash: data_hash(user_data),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn lnbt_with_damage(damage: i32) -> Vec<u8> {
        // ItemExtraData: has_nbt=0xFFFF, version=1, root compound "" { "Damage": int }
        let mut b = vec![0xff, 0xff, 1, 10, 0, 0];
        b.push(3); // TAG_Int
        b.extend_from_slice(&(b"Damage".len() as u16).to_le_bytes());
        b.extend_from_slice(b"Damage");
        b.extend_from_slice(&damage.to_le_bytes());
        b.push(0); // end compound
        b
    }

    #[test]
    fn parses_lnbt_damage() {
        assert_eq!(parse_extra_damage(&lnbt_with_damage(123)), Some(123));
        assert_eq!(parse_extra_damage(&[0, 0]), None);
        assert_eq!(parse_extra_damage(&[]), None);
    }

    #[test]
    fn clamps_damage_and_fills_stats() {
        let it = make_item(318, 1, 0, &lnbt_with_damage(5), 42, 0);
        assert_eq!(it.max_stack, 1);
        assert_eq!(it.max_durability, 1561);
        assert_eq!(it.damage, 5);
        assert_eq!(remaining_durability(&it), 1556);
        assert_eq!(it.net_id, 42);
    }

    #[test]
    fn resolves_stats_by_item_name_first() {
        assert_eq!(resolve_stats("diamond_sword", 9999), (1, 1561));
        // 名字优先：即使运行 ID 撞到工具 ID，非耐久物品也不会被误判为有耐久
        assert_eq!(resolve_stats("cobblestone", 318), (64, 0));
        assert_eq!(resolve_stats("", 318), (1, 1561));
    }
}
