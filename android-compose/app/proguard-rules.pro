# 保留入口，其余交给默认规则
-keep class com.example.couitpl.MainActivity { *; }

# JNI 桥：类名/方法名必须与 Rust cdylib 导出符号 Java_com_be_afk_NativeBridge_* 对齐，
# 混淆一旦重命名类或方法，native 方法解析会失败（UnsatisfiedLinkError）。
-keep class com.be.afk.NativeBridge { *; }
-keep class com.be.afk.BotView { *; }
-keep class com.be.afk.AccountView { *; }
-keep class com.be.afk.LoginView { *; }

# MinecraftAuth / lenni commons / gson: Gson reflects over fields to serialize
# the BedrockAuthManager, so keep classes and their members intact under R8.
-keep class com.be.afk.auth.AuthAccount { *; }
-keep class net.raphimc.minecraftauth.** { *; }
-keep class net.lenni0451.commons.** { *; }
-keep class com.google.gson.** { *; }
-keepattributes Signature
-keepattributes *Annotation*

# lenni httpclient ships an optional ReactorNetty executor that needs reactor-netty/
# Netty, which we do not bundle (the default URLConnection executor is used instead).
# These references are never loaded at runtime, so silence the R8 missing-class errors.
-dontwarn reactor.netty.**
-dontwarn io.netty.**
-dontwarn net.lenni0451.commons.httpclient.executor.extra.ReactorNettyExecutor
