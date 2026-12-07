package id.netify.mobile

import android.content.Context
import android.webkit.JavascriptInterface

/**
 * Bridge JavaScript <-> Android Native (diakses via window.NetifyAndroid di WebView).
 * Menghubungkan sesi login SPA, token FCM, notifikasi foreground, dan deteksi APP_VERSION.
 */
class NetifyJsBridge(
    private val context: Context,
    private val onVersionDetected: (String) -> Unit,
    private val onRequestPermissions: () -> Unit
) {

    private val prefs by lazy {
        context.getSharedPreferences(AppConfig.PREFS_NAME, Context.MODE_PRIVATE)
    }

    @JavascriptInterface
    fun syncAuthToken(token: String?) {
        val clean = token?.trim().orEmpty()
        val prev = prefs.getString(AppConfig.KEY_AUTH_TOKEN, "").orEmpty()
        if (clean.isEmpty()) {
            prefs.edit()
                .remove(AppConfig.KEY_AUTH_TOKEN)
                .remove(AppConfig.KEY_LAST_NOTIFIED_ID)
                .apply()
            NotificationSyncWorker.cancel(context)
        } else {
            if (clean != prev) {
                prefs.edit().putString(AppConfig.KEY_AUTH_TOKEN, clean).apply()
            }
            NotificationSyncWorker.schedule(context)
        }
    }

    @JavascriptInterface
    fun getFcmToken(): String {
        return prefs.getString(AppConfig.KEY_FCM_TOKEN, "").orEmpty()
    }

    @JavascriptInterface
    fun showNativeNotification(id: Int, title: String?, body: String?, url: String?) {
        val lastId = prefs.getInt(AppConfig.KEY_LAST_NOTIFIED_ID, 0)
        if (id > 0 && id <= lastId) {
            return
        }
        val effectiveId = if (id > 0) id else (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
        if (id > lastId) {
            prefs.edit().putInt(AppConfig.KEY_LAST_NOTIFIED_ID, id).apply()
        }
        NotificationHelper.showNotification(
            context = context,
            notifId = effectiveId,
            title = title.orEmpty().ifBlank { "Notifikasi Netify" },
            body = body.orEmpty(),
            targetUrl = url.orEmpty().ifBlank { "#notifikasi" }
        )
    }

    @JavascriptInterface
    fun onSpaVersionDetected(version: String?) {
        val clean = version?.trim().orEmpty()
        if (clean.isNotEmpty()) {
            onVersionDetected(clean)
        }
    }

    @JavascriptInterface
    fun getNotificationPermissionStatus(): String {
        return if (NotificationHelper.hasNotificationPermission(context)) "granted" else "denied"
    }

    @JavascriptInterface
    fun requestNativePermissions() {
        onRequestPermissions()
    }
}
