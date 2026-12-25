# 只用到 Java 反射读的就是 org.json 与 OkHttp 的 Kotlin 扩展，release 也先不混淆
-keep class com.luckyme258.zflyhub.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
