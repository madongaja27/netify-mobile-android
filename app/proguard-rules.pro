# Pertahankan JavaScriptInterface agar tidak di-obfuscate saat build release
-keepattributes *Annotation*
-keepclassmembers class id.netify.mobile.NetifyJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep public class id.netify.mobile.NetifyJsBridge { *; }

# Pertahankan Worker & FCM Messaging Service
-keep public class id.netify.mobile.NotificationSyncWorker { *; }
-keep public class id.netify.mobile.NetifyFirebaseMessagingService { *; }
