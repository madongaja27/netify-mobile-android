package id.netify.mobile

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Worker latar belakang (WorkManager) untuk memeriksa notifikasi baru dari api2.netify.id
 * saat aplikasi tidak sedang terbuka di layar.
 */
class NotificationSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {

    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(AppConfig.PREFS_NAME, Context.MODE_PRIVATE)
        val token = prefs.getString(AppConfig.KEY_AUTH_TOKEN, null)?.trim()
        if (token.isNullOrEmpty()) return Result.success()
        if (!NotificationHelper.hasNotificationPermission(applicationContext)) return Result.success()

        var conn: HttpURLConnection? = null
        return try {
            val url = URL("${AppConfig.API_BASE_URL}/notifications")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                useCaches = false
                if (BuildConfig.NETIFY_API_KEY.isNotBlank()) {
                    setRequestProperty("X-API-KEY", BuildConfig.NETIFY_API_KEY)
                }
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/json")
            }

            val code = conn.responseCode
            if (code == 401) {
                prefs.edit().remove(AppConfig.KEY_AUTH_TOKEN).apply()
                return Result.success()
            }
            if (code !in 200..299) {
                return Result.retry()
            }

            val bodyText = conn.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(bodyText)
            val items = extractItemsArray(root) ?: return Result.success()

            if (items.length() == 0) return Result.success()

            val lastNotifiedId = prefs.getInt(AppConfig.KEY_LAST_NOTIFIED_ID, 0)
            var highestId = lastNotifiedId
            val unreadNew = mutableListOf<JSONObject>()

            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val id = item.optInt("id", 0)
                if (id > highestId) highestId = id
                val isRead = item.optInt("is_read", 0) != 0
                if (!isRead && lastNotifiedId > 0 && id > lastNotifiedId) {
                    unreadNew.add(item)
                }
            }

            // Pada sinkronisasi pertama, simpan baseline ID agar tidak membanjiri notifikasi lama
            if (lastNotifiedId == 0 && highestId > 0) {
                prefs.edit().putInt(AppConfig.KEY_LAST_NOTIFIED_ID, highestId).apply()
                return Result.success()
            }

            if (unreadNew.isNotEmpty()) {
                // Tampilkan maksimal 3 notifikasi terbaru agar rapi
                unreadNew.take(3).reversed().forEach { item ->
                    val id = item.optInt("id", (System.currentTimeMillis() % Int.MAX_VALUE).toInt())
                    val title = item.optString("title", "Notifikasi Netify")
                    val body = item.optString("body", "")
                    val targetUrl = extractTargetUrl(item)
                    NotificationHelper.showNotification(
                        context = applicationContext,
                        notifId = id,
                        title = title,
                        body = body,
                        targetUrl = targetUrl
                    )
                }
                prefs.edit().putInt(AppConfig.KEY_LAST_NOTIFIED_ID, highestId).apply()
            } else if (highestId > lastNotifiedId) {
                prefs.edit().putInt(AppConfig.KEY_LAST_NOTIFIED_ID, highestId).apply()
            }

            Result.success()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractItemsArray(root: JSONObject): JSONArray? {
        root.optJSONArray("data")?.let { return it }
        root.optJSONArray("notifications")?.let { return it }
        root.optJSONObject("data")?.optJSONArray("notifications")?.let { return it }
        return null
    }

    private fun extractTargetUrl(item: JSONObject): String {
        val dataObj = item.optJSONObject("data")
        if (dataObj != null) {
            val url = dataObj.optString("url", "").trim()
            if (url.isNotEmpty()) return url
        }
        val dataStr = item.optString("data", "").trim()
        if (dataStr.startsWith("{")) {
            try {
                val parsed = JSONObject(dataStr)
                val url = parsed.optString("url", "").trim()
                if (url.isNotEmpty()) return url
            } catch (_: Exception) {
            }
        }
        return "#notifikasi"
    }

    companion object {
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<NotificationSyncWorker>(
                15, TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                AppConfig.NOTIF_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(AppConfig.NOTIF_WORK_NAME)
        }
    }
}
