-keep class dev.cm4ker.meshnet.core.** { *; }
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**

# Preserve @JavascriptInterface methods (Capacitor WebView migrator & MiniAppHost bridge) under R8.
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
