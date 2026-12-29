# Third-Party Open Source Licenses

This application ("be-afk") includes or links against the following third-party
open source software. The licenses listed below apply to the respective
components. Full license texts are available at the URLs provided.

## 1. AndroidX / Jetpack Compose

- Components: `androidx.compose.*`, `androidx.activity:activity-compose`
- License: Apache License 2.0
- Copyright: The Android Open Source Project
- URL: https://developer.android.com/jetpack/androidx

## 2. Kotlin Standard Library and kotlinx.coroutines

- Components: `org.jetbrains.kotlin:kotlin-stdlib`, `org.jetbrains.kotlinx:kotlinx-coroutines-*`
- License: Apache License 2.0
- Copyright: JetBrains s.r.o. and Kotlin Programming Language contributors
- URL: https://kotlinlang.org/

## 3. Compose COUI UI

- Components: `io.github.suqi8.coui.kmp:coui-ui-android`, `coui-preference-android`, `coui-blur-android`
- License: Apache License 2.0
- Copyright: 2025 compose-coui-ui contributors
- URL: https://github.com/suqi8/coui

## 4. Backdrop and Shapes

- Components: `io.github.kyant0:backdrop`, `io.github.kyant0:shapes`
- License: Apache License 2.0
- Copyright: Kyant0
- URL: https://github.com/Kyant0/AndroidLiquidGlass

## 5. MinecraftAuth

- Component: `com.github.RaphiMC:MinecraftAuth`
- License: GNU Lesser General Public License v3.0 (LGPL-3.0)
- Copyright: RaphiMC
- URL: https://github.com/RaphiMC/MinecraftAuth

## 6. lenni0451 commons

- Components: `net.lenni0451.commons:httpclient`, `net.lenni0451.commons:gson`
- License: MIT License
- Copyright: 2023 Lenni0451
- URL: https://github.com/lenni0451/commons

## 7. Gson

- Component: `com.google.code.gson:gson`
- License: Apache License 2.0
- Copyright: Google Inc.
- URL: https://github.com/google/gson

## 8. bedrock-rs

- Components: `bedrock-rs` (`bedrock`, `raknet-tokio` and related crates)
- License: Apache License 2.0
- Copyright: bedrock-rs contributors
- URL: https://github.com/bedrock-crustaceans/bedrock-rs

## 9. NetherNet / WebRTC Transport

- Components: `nethernet`, `nethernet-tokio`, `rtc` and related `rtc-*` crates
- License: Apache License 2.0 (nethernet, nethernet-tokio); MIT / Apache-2.0 (`rtc`)
- Copyright: bedrock-crustaceans / nethernet contributors; WebRTC.rs contributors
- URL: https://github.com/bedrock-crustaceans/nethernet , https://github.com/webrtc-rs/webrtc

## 10. Rust Dependencies

- Components: `tokio`, `serde`, `serde_json`, `jni`, `uuid`, `reqwest`, `rustls`,
  `p256`, `p384`, `sha2`, `base64`, `aws-lc-rs` and their transitive crates
- Licenses: Apache License 2.0 and/or MIT License
- URL: https://crates.io/

## 11. Mozilla CA Certificate Bundle

- Component: `Mozilla CA Certificate Bundle` (`rust/src/cacert.pem`, embedded for
  HTTPS certificate verification on Android)
- License: Mozilla Public License 2.0 (MPL-2.0)
- Copyright: Mozilla Foundation and CA certificate owners
- URL: https://curl.se/docs/caextract.html

## 12. LeviLauncher (Reference)

- Usage: Microsoft OAuth authorization-code flow approach and account storage
  layout reference only
- License: Apache License 2.0
- Copyright: LeviLauncher contributors

## 13. Android Platform JSON (org.json)

- Components: `org.json` (Android SDK built-in JSON API; used by the server status
  card for parsing RakNet unconnected ping responses)
- License: Apache License 2.0
- Copyright: The Android Open Source Project
- URL: https://developer.android.com/reference/org/json/package-summary

## 14. Mojang bedrock-samples（物品贴图与语言文件）

- Components: Minecraft Bedrock Edition sample resource pack (`bedrock-samples v1.26.70.3`):
  item/block textures (`textures/items/*.png`, `textures/blocks/*.png`, `empty_armor_slot_*.png`),
  all 29 `texts/*.lang` language files, `blocks.json`, `textures/item_texture.json`,
  `textures/terrain_texture.json`; plus the updated 1.26.70 user Bedrock language pack
  (based on `bedrock-samples` commit `8f675ac`; per language 698 item names + 1380 block
  names, plus `messages` / `deaths` data) and the earlier 1.26.70 language pack;
  converted to 16x16 PNG icons and
  `assets/inv/items.json`, `assets/lang/items/*.json`, `assets/lang/messages.json`,
  `assets/lang/ui/*.json, assets/lang/logs/*.json`.
- License: Minecraft End User License Agreement (Mojang AB / Microsoft)
- Copyright: (c) Mojang AB. All rights reserved.
- URL: https://github.com/Mojang/bedrock-samples

## 15. PrismarineJS minecraft-data（物品名称与数值表）

- Components: `minecraft-data 1.26.70` bedrock `items.json` (`name` / `displayName` / stack size / durability),
  used to generate `assets/inv/items.json` and Rust `item_names.rs` / `item_stats.rs`.
- License: MIT License
- Copyright: PrismarineJS contributors
- URL: https://github.com/PrismarineJS/minecraft-data

## 16. acacia-auth 皮肤几何文件（史蒂夫皮肤）

- Components: `rust/assets/skin_geometry.json` / `rust/assets/skin_resource_patch.json`
  (classic humanoid geometry & resource patch, Base64-encoded into login `ClientData`),
  and the user-provided 64×64 Steve skin texture `rust/assets/steve_skin.rgba`.
- License: MIT License (geometry JSON); skin texture provided by the user
  (Minecraft default skin look, copyright Mojang AB)
- Copyright: acacia-rs contributors (geometry JSON); Mojang AB (skin look)
- URL: https://github.com/acacia-rs/acacia

## License Texts

- Apache License 2.0: http://www.apache.org/licenses/LICENSE-2.0
- GNU Lesser General Public License v3.0: https://www.gnu.org/licenses/lgpl-3.0.html
- MIT License: https://opensource.org/licenses/MIT
