# be-afk Android 工程

应用外壳（Kotlin + Jetpack Compose + COUI 组件库）：
- 五页横滑：信息 / 首页 / 设置 / 日志 / 关于，信息页内含子页切换；
- 顶栏大标题折叠 + 凝光，三档底栏（`UiPrefs.bar`），自定义背景；
- 主逻辑在 `app/src/main/java/com/example/couitpl/MainActivity.kt`，业务壳层在 `com/be/afk/`；
- 原生库 `libbe_afk.so` 由 `../rust` 构建后放到 `app/src/main/jniLibs/arm64-v8a/`。

构建与调试见项目根目录的 `HANDOFF.md`。
