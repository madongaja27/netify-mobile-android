package id.netify.mobile

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Menerima push notification langsung dari Firebase Cloud Messaging (FCM)
 * secara real-time bahkan ketika aplikasi ditutup total (independen dari browser).
 */
class NetifyFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        saveToken(applicationContext, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)

        val data = message.data
        val title = message.notification?.title
            ?: data["title"]
            ?: getString(R.string.app_name)
        val body = message.notification?.body
            ?: data["body"]
            ?: data["message"]
            ?: ""
        val url = data["url"]
            ?: data["target_url"]
            ?: "#notifikasi"
        val notifId = data["id"]?.toIntOrNull()
            ?: (System.currentTimeMillis() % Int.MAX_VALUE).toInt()

        val prefs = applicationContext.getSharedPreferences(AppConfig.PREFS_NAME, Context.MODE_PRIVATE)
        val lastId = prefs.getInt(AppConfig.KEY_LAST_NOTIFIED_ID, 0)
        if (notifId > lastId && data["id"] != null) {
            prefs.edit().putInt(AppConfig.KEY_LAST_NOTIFIED_ID, notifId).apply()
        }

        NotificationHelper.showNotification(
            context = applicationContext,
            notifId = notifId,
            title = title,
            body = body,
            targetUrl = url
        )
    }

    companion object {
        fun saveToken(context: Context, token: String?) {
            val clean = token?.trim().orEmpty()
            if (clean.isEmpty()) return
            val prefs = context.getSharedPreferences(AppConfig.PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(AppConfig.KEY_FCM_TOKEN, clean).apply()
        }

        /**
         * Mengambil token FCM secara aman (tidak crash jika google-services.json belum terpasang).
         */
        fun refreshTokenSafely(context: Context, onTokenReady: (String) -> Unit = {}) {
            try {
                FirebaseMessaging.getInstance().token
                    .addOnSuccessListener { token ->
                        if (!token.isNullOrBlank()) {
                            saveToken(context.applicationContext, token)
                            onTokenReady(token)
                        }
                    }
            } catch (_: Throwable) {
                // Firebase belum diinisialisasi (google-services.json belum dipasang)
            }
        }
    }
}
