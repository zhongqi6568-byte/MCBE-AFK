#!/usr/bin/env python3
"""AFK patch: replace bare-nbtx-Value packet deserialize branches with Unknown frame swallow.

Target packets (server_to_client, bare nbtx::Value field -> facet rc.7 wide-pointer panic):
  - LevelEventGenericPacket  (id 124)
  - EditorNetworkPacket      (id 190)
  - ItemComponentPacket      (id 162)
  - JigsawStructureDataPacket(id 313)

Keeps the packet id in an UnknownPacket{id,buf} so the shell still sees an Unknown variant
and never decodes the NBT tree.
"""
import re
import sys
from pathlib import Path

BASE = Path(__file__).resolve().parents[2] / "refs/bedrock-rs/crates/network/versions"
VERSIONS = [
    ("v924", "V924"),
    ("v944", "V944"),
    ("v975", "V975"),
    ("v1001", "V1001"),
    ("v2168", "V2168"),
    ("v2169", "V2169"),
    ("v2193", "V2193"),
    ("v2225", "V2225"),
    ("v2259", "V2259"),
]
PACKETS = [
    "LevelEventGenericPacket",
    "EditorNetworkPacket",
    "ItemComponentPacket",
    "JigsawStructureDataPacket",
]

PAT_TEMPLATE = r"""<<__V__ as ProtoVersionPackets>::__PKG__ as bedrock_network_core::Packet>::ID => \{
                match <<__V__ as ProtoVersionPackets>::__PKG__ as bedrock_network_core::ProtoCodec>::deserialize\(
                    stream,
                \) \{
                    Ok\(pk\) => __V__::__PKG__\(Box::new\(pk\)\),
                    Err\(err\) => \{
                        return Err\(bedrock_network_core::error::PacketCodecError::InvalidPacket \{
                            packet_name: stringify!\(__PKG__\),
                            packet_id: <<__V__ as ProtoVersionPackets>::__PKG__ as bedrock_network_core::Packet>::ID,
                            error: err,
                        \}\);
                    \}
                \}
            \}"""

REPL_TEMPLATE = """<<__V__ as ProtoVersionPackets>::__PKG__ as bedrock_network_core::Packet>::ID => {
                // AFK patch: this packet carries a bare nbtx::Value; the nbtx/facet
                // 0.50.0-rc.7 reflect decoder panics on its wide pointer. The AFK shell
                // never uses this payload, so swallow the whole frame as Unknown instead
                // of decoding the NBT tree.
                let mut buf = Vec::new();
                stream
                    .read_to_end(&mut buf)
                    .map_err(|e| bedrock_network_core::error::PacketCodecError::InvalidPacket {
                        packet_name: stringify!(__PKG__),
                        packet_id: <<__V__ as ProtoVersionPackets>::__PKG__ as bedrock_network_core::Packet>::ID,
                        error: e.into(),
                    })?;
                __V__::Unknown(
                    Box::new(bedrock_network_core::UnknownPacket {
                        id: <<__V__ as ProtoVersionPackets>::__PKG__ as bedrock_network_core::Packet>::ID,
                        buf: buf.into_boxed_slice(),
                    }),
                )
            }"""

def build_pat(V: str, PKG: str) -> re.Pattern:
    s = PAT_TEMPLATE.replace("__V__", V).replace("__PKG__", PKG)
    return re.compile(s)

def build_repl(V: str, PKG: str) -> str:
    return REPL_TEMPLATE.replace("__V__", V).replace("__PKG__", PKG)

def main():
    dry = "--apply" not in sys.argv
    total_hits = 0
    for vdir, V in VERSIONS:
        f = BASE / vdir / "src" / "generated.rs"
        text = f.read_text(encoding="utf-8")
        for PKG in PACKETS:
            n = len(build_pat(V, PKG).findall(text))
            print(f"{vdir} {PKG}: {n} deserialize branch(es)")
            total_hits += n
            if not dry:
                text = build_pat(V, PKG).sub(build_repl(V, PKG), text)
        if not dry:
            f.write_text(text, encoding="utf-8")
    print(f"TOTAL hits={total_hits} (expected {len(VERSIONS) * len(PACKETS)})")
    if dry:
        print("DRY RUN only; pass --apply to write.")

if __name__ == "__main__":
    main()
