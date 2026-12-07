# Pertahankan JavaScriptInterface agar tidak di-obfuscate saat build release
-keepattributes *Annotation*
-keepclassmembers class id.netify.mobile.NetifyJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep public class id.netify.mobile.NetifyJsBridge { *; }

# Pertahankan Worker untuk WorkManager
-keep public class id.netify.mobile.NotificationSyncWorker { *; }
