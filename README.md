<div align="center">

# MCBE-AFK

**Android Minecraft Bedrock Edition AFK Bot · 安卓我的世界基岩版挂机机器人**

[![Version](https://img.shields.io/badge/version-0.9.80-blue?style=for-the-badge)](https://github.com/zhongqi6568-byte/MCBE-AFK/releases)
[![Platform](https://img.shields.io/badge/platform-Android%2010%2B-green?style=for-the-badge&logo=android)](https://developer.android.com)
[![Platform](https://img.shields.io/badge/platform-Linux%20amd64%20%7C%20arm64-green?style=for-the-badge&logo=linux)](https://github.com/zhongqi6568-byte/MCBE-AFK)
[![Platform](https://img.shields.io/badge/platform-Windows%2010%2B%20x64-green?style=for-the-badge&logo=windows)](https://www.microsoft.com/windows/windows-10)
[![Protocol](https://img.shields.io/badge/protocol-1.21.0~1.26.70-orange?style=for-the-badge)](https://minecraft.wiki)
[![License](https://img.shields.io/badge/license-Apache--2.0-red?style=for-the-badge)](LICENSE)

**Language / 语言 / 語言**

<a href="#-简体中文"><img src="https://img.shields.io/badge/简体中文-点击查看-E6162B?style=for-the-badge" alt="简体中文"></a>
<a href="#-繁體中文"><img src="https://img.shields.io/badge/繁體中文-點擊查看-2E7D32?style=for-the-badge" alt="繁體中文"></a>
<a href="#-english"><img src="https://img.shields.io/badge/English-Read%20More-1565C0?style=for-the-badge" alt="English"></a>

</div>

> 维护者/接手 AI 综合手册：`维护者完全指南_改动清单与协议Bug修复.md`（全部改动、协议 Bug 修复细节、构建与排错）。

---

## 🇨🇳 简体中文

### 项目简介

**MCBE-AFK** 是一个运行在 Android 10 及以上系统 / Linux 桌面系统 / Windows 10 及以上系统的《我的世界》基岩版（Bedrock Edition）挂机 Bot 工具。  
Android 应用采用 **Kotlin + Jetpack Compose 界面外壳** 与 **Rust 协议内核（`libbe_afk.so`）** 的单进程架构，不做 3D 世界渲染，专注于低内存、高稳定性的多账号后台挂机。

**支持平台（0.9.80）**
- **Android 10+**：`be_afk_0.9.80_fixed.apk`（arm64-v8a，Kotlin + Jetpack Compose）
- **Linux 桌面版（amd64 / arm64）**：`MCBE-AFK_0.9.80_amd64.deb` / `MCBE-AFK_0.9.80_arm64.deb`（Tauri 2 + Vue 3，侧边栏桌面布局，依赖 `libwebkit2gtk-4.1-0`、`libgtk-3-0`）；Linux 桌面版源码为 `mcbe-afk-linux/`，与 Android 版共用同一套 Rust 协议内核
- **Windows 10 / 11（x64）**：采用同一套 `mcbe-afk-linux/` Tauri 2 + Vue 3 桌面工程构建（`x86_64-pc-windows-msvc`），使用系统 WebView2 运行时，侧边栏桌面布局、内置网页微软登录、按架构下载安装包并在资源管理器中定位等与 Linux 版一致

- 作者：**zhongqi**
- 仓库：<https://github.com/zhongqi6568-byte/MCBE-AFK>
- 当前版本：**0.9.80**
- 支持协议：**1.21.0 ~ 1.21.130 与 1.26.0 ~ 1.26.70**（1.21.0 / 1.21.1 / 1.21.2 / 1.21.3 / 1.21.20 / 1.21.30 / 1.21.40 / 1.21.50 / 1.21.60 / 1.21.70 / 1.21.80 / 1.21.90 / 1.21.93 / 1.21.100 / 1.21.111 / 1.21.120 / 1.21.130 / 1.26.0 / 1.26.10 / 1.26.20 / 1.26.30 / 1.26.40 / 1.26.44 / 1.26.45 / 1.26.50 / 1.26.60 / 1.26.70）

### 主要功能

- **微软正版账号登录**：App 内完成 Microsoft OAuth 授权，支持多账号保存与切换。
- **信息页服务器状态**：信息页主页面玩家信息卡片下方新增服务器状态卡片；首行「增加服务器信息」点击弹出 COUI `OverlayInputDialog`（标题「服务器」，输入框提示「格式为192.168.0.1:19132」）；下方显示已添加服务器的完整信息：MOTD、版本、协议、玩家数、模式、类型、世界、服务器 ID、延迟，以及在线/离线状态；点击服务器行弹出确认框（标题「删除此服务器信息？」，左取消右删除）可删除该服务器（仅使用 RakNet Unconnected Ping 查询，不登录、不入服，无其它功能）；每秒刷新一次，退后台或离开信息页立即停止刷新。
- **首次启动使用须知**：首次启动弹出 COUI 原生 `OverlayDialog` 对话框，说明需获取「所有文件访问」权限、请勿使用刚注册的 Microsoft 账号登录（容易被风控锁定，建议注册 2~3 个月后再用）以及免责声明（无视后果与作者无关）；点「不同意并退出」、按返回键或关闭窗口均视为不同意并直接退出应用，同意后才跳转权限页；同意后不再重复弹出。
- **多账号挂机**：每个账号独立配置服务器地址、端口、协议版本、重连区间和全部上线间隔。
- **首页快捷操作**：账号/登录卡片与挂机列表之间提供 **全部上线** 与 **全部下线（强制下线）** 两个按钮；深色模式透明材质，浅色模式自动切换为可见按钮配色，支持背景模糊与按压缩放。
- **信息页**：
  - 显示版本、日志目录、锁定的信息聊天目录 `/sdcard/BotsFile/ChatMessages/账号名字`、支持协议 `1.21.0~1.26.70`；
  - 实时统计 `BotsFile` 下的文件与大小（日志大小），以及 `ChatMessages` 下各账号目录与大小（记录大小）；
  - 显示前台挂机服务运行状态；检测到任意账号正在挂机时自动启动前台服务；
  - 第二张卡片列出全部已保存账号（含离线）及其挂机状态；
  - 支持切换聊天信息、坐标信息与背包信息子页。
- **背包/物品**：协议层同步背包，支持选中移动、互换位置、长按拆分与滑动移动，显示物品耐久度与物品信息。
- **皮肤/手持物品/挂机修复**：内置用户提供的 64×64 史蒂夫皮肤（完整 humanoid geometry，在线/离线及全部支持协议版本统一上传）；修复切换/移动物品后的手持物品同步（MobEquipment + PlayerHotbar）；背包页经验卡片下方提供 COUI `TextField`「手持物品选择格」（输入 1~9，1=快捷栏第 1 格）；设置页「挂机服务」卡片提供 COUI Switch「无法被攻击」（默认开启=不修复，关闭=启用加载界面/输入状态/传送确认/死亡重生修复，数值持久化）。
- **经验值卡片**：背包信息页在「切换玩家」与「背包 UI」卡片之间新增「经验总数值」卡片，随账号切换与 150ms 实时轮询刷新，显示等级、百分比与按原版经验曲线换算的总经验值；切到其他信息卡片、其他页面或退后台时自动取消刷新并清空加载，回到页面后重新加载。
- **登录凭证静默刷新**：进入账号页或启动挂机前会自动检查并静默刷新该账号的 Microsoft 登录凭证（过期时用保存的 refreshToken 换新链并回写本地会话），无需重新在微软页面选择账号；账号页同时提供「刷新登录凭证」手动入口，刷新失败会提示重新登录该账号。
- **聊天记录**：按进服会话落盘到 `/sdcard/BotsFile/ChatMessages/<账号名>/`，在线满 1 分钟后生成记录文件，并支持界面内发送聊天；输入以 `/` 开头的文本会按原版客户端指令（CommandRequestPacket）发送，不再被当作普通聊天文本。
- **日志系统**：脚本日志 / 错误日志 / 详细日志（记录收发数据包）三档，可清空日志与查看路径说明。
- **多语言**：支持基岩版语言包 29 种语言（简体中文、繁體中文台灣/香港、English US/UK、Deutsch、Español、Français、Italiano、日本語、한국어、Português、Русский、Nederlands、Български、Čeština、Dansk、Ελληνικά、Suomi、Magyar、Indonesia、Norsk bokmål、Polski、Slovenčina、Svenska、Türkçe、Українська）；首次启动跟随系统语言，设置中可通过 COUI `OverlayListPopup` 切换；物品名称、服务器聊天/进服/退服/死亡/成就消息、日志（含详细日志与旧日志重译）随语言同步切换，25 种新增语言提供核心界面标签（未翻译长文本回退英文）。
- **外观设置**：底栏样式（液态玻璃 / COUI / 固定）、背景（浅色 / 深色 / 自定义相册图片裁剪）、卡片模糊度与黑白值。
- **关于页面**：作者 `zhongqi`（点击打开 GitHub 主页）、Apache-2.0 开源许可、随语言切换的第三方开源许可长消息弹窗、检查更新。
- **应用内更新**：每次进入应用自动请求 GitHub 最新 Release（`https://api.github.com/repos/zhongqi6568-byte/MCBE-AFK/releases/latest`）；检测到比当前版本更高的版本时弹出 COUI `OverlayDialog`，左侧「浏览器」打开 Release 页面，右侧「更新」在应用内下载 `MCBE-AFK-X.X.XX.apk` 并调起系统安装器。

### 使用说明

1. 下载并安装最新 `MCBE-AFK-X.X.XX.apk`。
2. 首次启动会弹出 COUI 原生「使用须知」对话框：请阅读权限说明、账号风险提示（不要使用刚注册的 Microsoft 账号登录，建议注册 2~3 个月后再用）与免责声明；点击「不同意并退出」、按返回键或关闭窗口都会直接退出应用，点击「同意并前往授权」后跳转授予所有文件访问等所需权限。
3. 首页登录微软账号，点击账号进入挂机设置，填写服务器地址、端口与协议版本并保存。
4. 点击「启动挂机」或首页「全部上线」开始挂机；「全部下线」会强制停止全部账号。
5. 日志保存在 `/storage/emulated/0/BotsFile/BotsLog/`，聊天记录保存在 `/storage/emulated/0/BotsFile/ChatMessages/<账号名>/`。

### 从源码构建

**环境要求**

- Android SDK（compileSdk / targetSdk 37，minSdk 29），JDK 17+
- Gradle 9.6.1（或兼容版本）
- Rust stable 1.100.1+，target `aarch64-linux-android`
- Android NDK r26d

**构建 Rust 内核**

```bash
cd rust
cargo check
cargo build --release --target aarch64-linux-android
# 产物：rust/target/aarch64-linux-android/release/libbe_afk.so
```

**构建 APK**

```bash
cd android-compose
gradle assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

### 目录结构

```text
be-afk/
├─ android-compose/          # Kotlin + Jetpack Compose 界面外壳
│  └─ app/src/main/java/com/example/couitpl/
│     ├─ MainActivity.kt     # 五个主页面与弹窗
│     ├─ BotPanel.kt         # 首页账号、全部上线/下线、账号设置
│     ├─ InventoryPage.kt    # 背包页面
│     ├─ Lang.kt             # 多语言文案与语言偏好
│     └─ UpdateManager.kt    # GitHub 更新检查、下载与安装
├─ rust/                     # Rust JNI 协议内核
├─ refs/                     # bedrock-rs 等参考/依赖源码（完整包内含）
├─ LICENSE                   # Apache License 2.0 全文
├─ THIRD_PARTY_LICENSES.md   # 第三方开源许可清单
└─ README.md                 # 本文件
```

### 开源许可

- 本项目以 **Apache License 2.0** 开源，详见 [LICENSE](LICENSE)。
- 第三方组件及其许可证详见 [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)（应用内「关于 → 第三方开源许可」可查看，随语言切换）。主要第三方包括 AndroidX / Jetpack Compose、Kotlin / kotlinx.coroutines、Compose COUI UI、Backdrop / Shapes、MinecraftAuth（LGPL-3.0）、lenni0451 commons（MIT）、Gson、bedrock-rs 及 Rust 依赖。

### 免责声明

挂机 Bot 可能违反部分服务器规则与 Mojang 使用条款，存在封号风险，请使用小号并自行承担风险。本项目仅供学习与交流使用。

---

## 🇹🇼 繁體中文

### 專案簡介

**MCBE-AFK** 是一個執行於 Android 10 以上系統 / Linux 桌面系統 / Windows 10 以上系統的《Minecraft》基岩版（Bedrock Edition）掛機 Bot 工具。  
Android 應用採用 **Kotlin + Jetpack Compose 介面外殼** 與 **Rust 協定核心（`libbe_afk.so`）** 的單行程架構，不進行 3D 世界渲染，專注於低記憶體、高穩定性的多帳號背景掛機。

**支援平台（0.9.80）**
- **Android 10+**：`be_afk_0.9.80_fixed.apk`（arm64-v8a，Kotlin + Jetpack Compose）
- **Linux 桌面版（amd64 / arm64）**：`MCBE-AFK_0.9.80_amd64.deb` / `MCBE-AFK_0.9.80_arm64.deb`（Tauri 2 + Vue 3，側邊欄桌面版面，相依 `libwebkit2gtk-4.1-0`、`libgtk-3-0`）；Linux 桌面版原始碼為 `mcbe-afk-linux/`，與 Android 版共用同一套 Rust 協定核心
- **Windows 10 / 11（x64）**：採用同一套 `mcbe-afk-linux/` Tauri 2 + Vue 3 桌面工程建置（`x86_64-pc-windows-msvc`），使用系統 WebView2 執行階段，側邊欄桌面版面、內建網頁微軟登入、依架構下載安裝包並在檔案總管中定位等與 Linux 版一致

- 作者：**zhongqi**
- 倉庫：<https://github.com/zhongqi6568-byte/MCBE-AFK>
- 目前版本：**0.9.80**
- 支援協定：**1.21.0 ~ 1.21.130 與 1.26.0 ~ 1.26.70**（1.21.0 / 1.21.1 / 1.21.2 / 1.21.3 / 1.21.20 / 1.21.30 / 1.21.40 / 1.21.50 / 1.21.60 / 1.21.70 / 1.21.80 / 1.21.90 / 1.21.93 / 1.21.100 / 1.21.111 / 1.21.120 / 1.21.130 / 1.26.0 / 1.26.10 / 1.26.20 / 1.26.30 / 1.26.40 / 1.26.44 / 1.26.45 / 1.26.50 / 1.26.60 / 1.26.70）

### 主要功能

- **微軟正版帳號登入**：App 內完成 Microsoft OAuth 授權，支援多帳號儲存與切換。
- **資訊頁伺服器狀態**：資訊頁主頁面玩家資訊卡片下方新增伺服器狀態卡片；首行「增加伺服器資訊」點擊彈出 COUI `OverlayInputDialog`（標題「伺服器」，輸入框提示「格式為192.168.0.1:19132」）；下方顯示已新增伺服器的完整資訊：MOTD、版本、協定、玩家數、模式、類型、世界、伺服器 ID、延遲，以及線上/離線狀態；點擊伺服器列彈出確認框（標題「刪除此伺服器資訊？」，左取消右刪除）可刪除該伺服器（僅使用 RakNet Unconnected Ping 查詢，不登入、不入服，無其它功能）；每秒重新整理一次，退後台或離開資訊頁立即停止重新整理。
- **首次啟動使用須知**：首次啟動彈出 COUI 原生 `OverlayDialog` 對話框，說明需取得「所有檔案存取」權限、請勿使用剛註冊的 Microsoft 帳號登入（容易被風控鎖定，建議註冊 2~3 個月後再用）以及免責聲明（無視後果與作者無關）；點「不同意並退出」、按返回鍵或關閉視窗均視為不同意並直接退出應用，同意後才跳轉權限頁；同意後不再重複彈出。
- **多帳號掛機**：每個帳號獨立設定伺服器位址、連接埠、協定版本、重連區間與全部上線間隔。
- **首頁快捷操作**：帳號/登入卡片與掛機列表之間提供 **全部上線** 與 **全部下線（強制下線）** 兩個按鈕；深色模式透明材質，淺色模式自動切換為可見按鈕配色，支援背景模糊與按壓縮放。
- **資訊頁**：
  - 顯示版本、日誌目錄、鎖定的聊天資訊目錄 `/sdcard/BotsFile/ChatMessages/帳號名字`、支援協定 `1.21.0~1.26.70`；
  - 即時統計 `BotsFile` 下的檔案與大小（日誌大小），以及 `ChatMessages` 下各帳號目錄與大小（紀錄大小）；
  - 顯示前景掛機服務狀態；偵測到任意帳號正在掛機時自動啟動前景服務；
  - 第二張卡片列出全部已儲存帳號（含離線）及其掛機狀態；
  - 支援切換聊天資訊、座標資訊與背包資訊子頁。
- **背包/物品**：協定層同步背包，支援選中移動、互換位置、長按拆分與滑動移動，顯示物品耐久度與物品資訊。
- **皮膚/手持物品/掛機修復**：內建使用者提供的 64×64 史蒂夫皮膚（完整 humanoid geometry，線上/離線及全部支援協定版本統一路上傳）；修復切換/移動物品後的手持物品同步（MobEquipment + PlayerHotbar）；背包頁經驗卡片下方提供 COUI `TextField`「手持物品選擇格」（輸入 1~9，1=快捷欄第 1 格）；設定頁「掛機服務」卡片提供 COUI Switch「無法被攻擊」（預設開啟=不修復，關閉=啟用載入介面/輸入狀態/傳送確認/死亡重生修復，數值持久化）。
- **經驗值卡片**：背包資訊頁在「切換玩家」與「背包 UI」卡片之間新增「經驗總數值」卡片，隨帳號切換與 150ms 即時輪詢重新整理，顯示等級、百分比與依原版經驗曲線換算的總經驗值；切到其他資訊卡片、其他頁面或退到背景時自動取消重新整理並清空載入，回到頁面後重新載入。
- **登入憑證靜默重新整理**：進入帳號頁或啟動掛機前會自動檢查並靜默重新整理該帳號的 Microsoft 登入憑證（過期時用儲存的 refreshToken 換新鏈並寫回本機會話），無需重新在微軟頁面選擇帳號；帳號頁同時提供「重新整理登入憑證」手動入口，重新整理失敗會提示重新登入該帳號。
- **聊天紀錄**：依進服會話寫入 `/sdcard/BotsFile/ChatMessages/<帳號名>/`，線上滿 1 分鐘後產生紀錄檔案，並支援介面內傳送聊天；輸入以 `/` 開頭的內容會按原版用戶端指令（CommandRequestPacket）發送，不再被當作一般聊天文字。
- **日誌系統**：腳本日誌 / 錯誤日誌 / 詳細日誌（記錄收發封包）三檔，可清空日誌與查看路徑說明。
- **多語言**：支援基岩版語言包 29 種語言（簡體中文、繁體中文台灣/香港、English US/UK、Deutsch、Español、Français、Italiano、日本語、한국어、Português、Русский、Nederlands、Български、Čeština、Dansk、Ελληνικά、Suomi、Magyar、Indonesia、Norsk bokmål、Polski、Slovenčina、Svenska、Türkçe、Українська）；首次啟動跟隨系統語言，設定中可透過 COUI `OverlayListPopup` 切換；物品名稱、伺服器聊天/進服/退服/死亡/成就訊息、日誌（含詳細日誌與舊日誌重新翻譯）隨語言同步切換，25 種新增語言提供核心介面標籤（未翻譯長文字回退英文）。
- **外觀設定**：底欄樣式（液態玻璃 / COUI / 固定）、背景（淺色 / 深色 / 自訂相簿圖片裁剪）、卡片模糊度與黑白值。
- **關於頁面**：作者 `zhongqi`（點擊開啟 GitHub 主頁）、Apache-2.0 開源授權、隨語言切換的第三方開源授權長訊息彈窗、檢查更新。
- **應用內更新**：每次進入應用自動請求 GitHub 最新 Release（`https://api.github.com/repos/zhongqi6568-byte/MCBE-AFK/releases/latest`）；偵測到比目前版本更高的版本時彈出 COUI `OverlayDialog`，左側「瀏覽器」開啟 Release 頁面，右側「更新」在應用內下載 `MCBE-AFK-X.X.XX.apk` 並呼叫系統安裝程式。

### 使用說明

1. 下載並安裝最新 `MCBE-AFK-X.X.XX.apk`。
2. 首次啟動會彈出 COUI 原生「使用須知」對話框：請閱讀權限說明、帳號風險提示（不要使用剛註冊的 Microsoft 帳號登入，建議註冊 2~3 個月後再用）與免責聲明；點擊「不同意並退出」、按返回鍵或關閉視窗都會直接退出應用，點擊「同意並前往授權」後跳轉授予所有檔案存取等所需權限。
3. 首頁登入微軟帳號，點擊帳號進入掛機設定，填寫伺服器位址、連接埠與協定版本並儲存。
4. 點擊「啟動掛機」或首頁「全部上線」開始掛機；「全部下線」會強制停止全部帳號。
5. 日誌儲存在 `/storage/emulated/0/BotsFile/BotsLog/`，聊天紀錄儲存在 `/storage/emulated/0/BotsFile/ChatMessages/<帳號名>/`。

### 從原始碼建置

**環境需求**

- Android SDK（compileSdk / targetSdk 37，minSdk 29），JDK 17+
- Gradle 9.6.1（或相容版本）
- Rust stable 1.100.1+，target `aarch64-linux-android`
- Android NDK r26d

**建置 Rust 核心**

```bash
cd rust
cargo check
cargo build --release --target aarch64-linux-android
# 產物：rust/target/aarch64-linux-android/release/libbe_afk.so
```

**建置 APK**

```bash
cd android-compose
gradle assembleRelease
# 產物：app/build/outputs/apk/release/app-release.apk
```

### 目錄結構

```text
be-afk/
├─ android-compose/          # Kotlin + Jetpack Compose 介面外殼
│  └─ app/src/main/java/com/example/couitpl/
│     ├─ MainActivity.kt     # 五個主頁面與彈窗
│     ├─ BotPanel.kt         # 首頁帳號、全部上線/下線、帳號設定
│     ├─ InventoryPage.kt    # 背包頁面
│     ├─ Lang.kt             # 多語言文案與語言偏好
│     └─ UpdateManager.kt    # GitHub 更新檢查、下載與安裝
├─ rust/                     # Rust JNI 協定核心
├─ refs/                     # bedrock-rs 等參考/相依原始碼（完整包內含）
├─ LICENSE                   # Apache License 2.0 全文
├─ THIRD_PARTY_LICENSES.md   # 第三方開源授權清單
└─ README.md                 # 本檔案
```

### 開源授權

- 本專案以 **Apache License 2.0** 開源，詳見 [LICENSE](LICENSE)。
- 第三方元件及其授權詳見 [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)（應用內「關於 → 第三方開源授權」可查看，隨語言切換）。主要第三方包括 AndroidX / Jetpack Compose、Kotlin / kotlinx.coroutines、Compose COUI UI、Backdrop / Shapes、MinecraftAuth（LGPL-3.0）、lenni0451 commons（MIT）、Gson、bedrock-rs 及 Rust 相依套件。

### 免責聲明

掛機 Bot 可能違反部分伺服器規則與 Mojang 使用條款，存在封號風險，請使用小號並自行承擔風險。本專案僅供學習與交流使用。

---

## 🇺🇸 English

### Introduction

**MCBE-AFK** is an AFK bot tool for Minecraft Bedrock Edition running on Android 10+, Linux desktop, and Windows 10+.  
The Android app uses a single-process architecture with a **Kotlin + Jetpack Compose UI shell** and a **Rust protocol core (`libbe_afk.so`)**, with no 3D world rendering, focusing on low memory usage and stable multi-account background AFK.

**Supported platforms (0.9.80)**
- **Android 10+**: `be_afk_0.9.80_fixed.apk` (arm64-v8a, Kotlin + Jetpack Compose)
- **Linux desktop (amd64 / arm64)**: `MCBE-AFK_0.9.80_amd64.deb` / `MCBE-AFK_0.9.80_arm64.deb` (Tauri 2 + Vue 3, sidebar desktop layout, requires `libwebkit2gtk-4.1-0` and `libgtk-3-0`); Linux desktop source lives in `mcbe-afk-linux/` and shares the same Rust protocol core with Android
- **Windows 10 / 11 (x64)**: built from the same `mcbe-afk-linux/` Tauri 2 + Vue 3 desktop project (`x86_64-pc-windows-msvc`), using the system WebView2 runtime, with the same sidebar layout, built-in Microsoft web sign-in, and architecture-aware installer download / Explorer reveal behavior as the Linux edition

- Author: **zhongqi**
- Repository: <https://github.com/zhongqi6568-byte/MCBE-AFK>
- Current version: **0.9.80**
- Supported protocols: **1.21.0 ~ 1.21.130 and 1.26.0 ~ 1.26.70** (1.21.0 / 1.21.1 / 1.21.2 / 1.21.3 / 1.21.20 / 1.21.30 / 1.21.40 / 1.21.50 / 1.21.60 / 1.21.70 / 1.21.80 / 1.21.90 / 1.21.93 / 1.21.100 / 1.21.111 / 1.21.120 / 1.21.130 / 1.26.0 / 1.26.10 / 1.26.20 / 1.26.30 / 1.26.40 / 1.26.44 / 1.26.45 / 1.26.50 / 1.26.60 / 1.26.70)

### Features

- **Microsoft account sign-in**: Complete Microsoft OAuth authorization inside the app; supports saving and switching multiple accounts.
- **Info-page server status**: Below the player-info card on the info main page there is a server status card. The first row "Add Server" opens a COUI `OverlayInputDialog` (title "Server", input placeholder "Format: 192.168.0.1:19132"); rows below show full info for added servers (MOTD, version, protocol, players, gamemode, edition, world, server ID, latency, online/offline) using only RakNet Unconnected Ping (no login, no joining, no other features); tapping a server row opens a confirm dialog ("Delete this server?", Cancel left / Delete right) to remove it. Refreshes once per second and stops immediately when the app is in background or the page is left.
- **First-launch notice**: A native COUI `OverlayDialog` explains the required All Files Access permission, warns not to sign in with a newly registered Microsoft account (easily flagged and locked; wait 2-3 months after registration), and shows a disclaimer. Tapping Disagree, pressing Back, or closing the dialog all count as disagree and exit the app; Agree proceeds to the permission page. It is not shown again after agreeing.
- **Multi-account AFK**: Independent server address, port, protocol version, reconnect range, and join delay per account.
- **Home shortcuts**: Two buttons between the account/login card and the AFK list — **Start all** and **Stop all (force stop)**. Transparent material in dark mode, visible button colors in light mode, with background blur and press scale enabled.
- **Info page**:
  - Shows version, log directory, locked chat directory `/sdcard/BotsFile/ChatMessages/账号名字`, and supported protocols `1.21.0~1.26.70`;
  - Real-time sizes of files under `BotsFile` (Log size) and account folders under `ChatMessages` (Record size);
  - Foreground AFK service status; automatically starts the foreground service whenever any account is running;
  - A second card lists all saved accounts (including offline) with their AFK status;
  - Sub-pages for chat, coordinates, and inventory.
- **Inventory**: Synced through the protocol layer; supports select-to-move, swap, long-press split, and drag-to-move, showing durability and item details.
- **Skin / held item / AFK fixes**: Ships the user-provided 64×64 Steve skin (full humanoid geometry, uploaded uniformly for online/offline logins across all supported protocol versions); fixes held-item sync after moving/switching items (MobEquipment + PlayerHotbar); adds a COUI `TextField` card "Held item slot" below the experience card on the inventory page (1-9, 1 = first hotbar slot); adds a COUI Switch "Cannot be attacked" in Settings → AFK Service card (default ON = unfixed; OFF = enable loading-screen / input-state / teleport-ack / death-respawn fixes, persisted).
- **Experience card**: On the Inventory info page, a "Total experience" card sits between the account switcher and the inventory UI, refreshing in real time (150 ms) per account and showing level, progress percentage, and total XP converted with the vanilla XP curve. Polling and loading stop when switching to another info card/page or going to the background, and resume on return.
- **Silent sign-in refresh**: Opening an account page or starting AFK automatically checks and silently refreshes that account's Microsoft credentials (refreshing expired tokens via the saved refreshToken and writing the updated session back locally) without picking the account on the Microsoft page again. A manual "Refresh sign-in" entry is also available on the account page, with a re-login hint on failure.
- **Chat logs**: Written per online session to `/sdcard/BotsFile/ChatMessages/<account name>/` after being online for 1 minute; supports sending chat from the UI. Messages starting with `/` are sent as vanilla-style client commands (CommandRequestPacket) instead of plain chat text.
- **Logs**: Script logs / error logs / detailed logs (packet send/receive data), with clear-logs and path help.
- **Localization**: Supports all 29 Bedrock language-pack languages (Simplified Chinese, Traditional Chinese TW/HK, English US/UK, Deutsch, Español, Français, Italiano, 日本語, 한국어, Português, Русский, Nederlands, Български, Čeština, Dansk, Ελληνικά, Suomi, Magyar, Indonesia, Norsk bokmål, Polski, Slovenčina, Svenska, Türkçe, Українська). First launch follows the system language; switchable in Settings via COUI `OverlayListPopup`. Item names, server chat/join/leave/death/achievement messages, and logs (including detailed logs and re-translation of existing entries) follow the selected language; the 25 newly added languages ship core UI labels and fall back to English for untranslated long text.
- **Appearance**: Bottom bar style (liquid glass / COUI / fixed), background (light / dark / custom gallery image crop), card blur and tint.
- **About page**: Author `zhongqi` (opens GitHub profile), Apache-2.0 open-source license, localized third-party open-source licenses in a long-message dialog, and check for updates.
- **In-app updates**: On every launch, checks the latest GitHub Release (`https://api.github.com/repos/zhongqi6568-byte/MCBE-AFK/releases/latest`). If a newer version is found, shows a COUI `OverlayDialog`: **Browser** opens the Release page; **Update** downloads `MCBE-AFK-X.X.XX.apk` inside the app and launches the system installer.

### Usage

1. Download and install the latest `MCBE-AFK-X.X.XX.apk`.
2. On first launch a native COUI dialog explains permissions, the account risk warning (do not sign in with a newly registered Microsoft account; wait 2-3 months after registration) and the disclaimer. Tapping "Disagree and exit", pressing Back, or closing the dialog quits the app; tap "Agree and grant permissions" to open the all-files-access and other required permissions.
3. Sign in with Microsoft on the Home page, tap the account to open AFK settings, set server address, port, and protocol version, then save.
4. Tap **Start AFK** or **Start all**; **Stop all** force-stops every account.
5. Logs are stored in `/storage/emulated/0/BotsFile/BotsLog/`; chat logs are stored in `/storage/emulated/0/BotsFile/ChatMessages/<account name>/`.

### Build from Source

**Requirements**

- Android SDK (compileSdk / targetSdk 37, minSdk 29), JDK 17+
- Gradle 9.6.1 (or compatible)
- Rust stable 1.100.1+, target `aarch64-linux-android`
- Android NDK r26d

**Build the Rust core**

```bash
cd rust
cargo check
cargo build --release --target aarch64-linux-android
# Output: rust/target/aarch64-linux-android/release/libbe_afk.so
```

**Build the APK**

```bash
cd android-compose
gradle assembleRelease
# Output: app/build/outputs/apk/release/app-release.apk
```

### Project Structure

```text
be-afk/
├─ android-compose/          # Kotlin + Jetpack Compose UI shell
│  └─ app/src/main/java/com/example/couitpl/
│     ├─ MainActivity.kt     # Five main pages and dialogs
│     ├─ BotPanel.kt         # Home accounts, Start/Stop all, account settings
│     ├─ InventoryPage.kt    # Inventory page
│     ├─ Lang.kt             # Localization strings and language prefs
│     └─ UpdateManager.kt    # GitHub update check, download, and install
├─ rust/                     # Rust JNI protocol core
├─ refs/                     # bedrock-rs and other references (included in full archive)
├─ LICENSE                   # Apache License 2.0 full text
├─ THIRD_PARTY_LICENSES.md   # Third-party open-source license list
└─ README.md                 # This file
```

### License

- This project is licensed under the **Apache License 2.0**; see [LICENSE](LICENSE).
- See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for third-party components and their licenses (also available in-app under About → Third-Party Open Source Licenses, localized). Major third parties include AndroidX / Jetpack Compose, Kotlin / kotlinx.coroutines, Compose COUI UI, Backdrop / Shapes, MinecraftAuth (LGPL-3.0), lenni0451 commons (MIT), Gson, bedrock-rs, and Rust dependencies.

### Disclaimer

AFK bots may violate server rules and Mojang's Terms of Service, and accounts may be banned. Use a secondary account and proceed at your own risk. This project is for learning and exchange only.
