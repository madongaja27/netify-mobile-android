package id.netify.mobile

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class VersionCacheManager(private val context: Context) {

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val versionRegex = Regex("""APP_VERSION\s*=\s*['"]([^'"]+)['"]""")

    @Volatile
    private var lastCheckEpochMs: Long = 0L

    fun getSavedVersion(): String {
        val prefs = context.getSharedPreferences(AppConfig.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(AppConfig.KEY_SAVED_SPA_VERSION, "") ?: ""
    }

    fun saveVersion(version: String) {
        val clean = version.trim()
        if (clean.isEmpty()) return
        val prefs = context.getSharedPreferences(AppConfig.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(AppConfig.KEY_SAVED_SPA_VERSION, clean).apply()
    }

    fun checkAndUpdateCacheIfNeeded(
        webView: WebView,
        force: Boolean = false,
        onCacheCleared: (newVersion: String) -> Unit = {}
    ) {
        val now = System.currentTimeMillis()
        if (!force && (now - lastCheckEpochMs) < 60_000L) return
        lastCheckEpochMs = now

        executor.execute {
            val remoteVersion = fetchRemoteVersion() ?: return@execute
            val savedVersion = getSavedVersion()

            if (savedVersion.isEmpty()) {
                saveVersion(remoteVersion)
                return@execute
            }

            if (remoteVersion != savedVersion) {
                saveVersion(remoteVersion)
                mainHandler.post {
                    clearCachePreservingLogin(webView) {
                        onCacheCleared(remoteVersion)
                    }
                }
            }
        }
    }

    private fun fetchRemoteVersion(): String? {
        var conn: HttpURLConnection? = null
        return try {
            val urlStr = "${AppConfig.SPA_BASE_URL}${AppConfig.VERSION_CHECK_PATH}?t=${System.currentTimeMillis()}"
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate")
                setRequestProperty("Pragma", "no-cache")
                setRequestProperty("Expires", "0")
            }
            if (conn.responseCode !in 200..299) return null
            val content = conn.inputStream.bufferedReader().use { it.readText() }
            versionRegex.find(content)?.groupValues?.getOrNull(1)?.trim()
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun clearCachePreservingLogin(webView: WebView, onDone: () -> Unit) {
        webView.clearCache(true)
        val purgeSwJs = """
            (function() {
              try {
                if ('caches' in window) {
                  caches.keys().then(function(keys) {
                    return Promise.all(keys.map(function(k) { return caches.delete(k); }));
                  }).catch(function(){});
                }
                if ('serviceWorker' in navigator) {
                  navigator.serviceWorker.getRegistrations().then(function(regs) {
                    regs.forEach(function(r) { r.update().catch(function(){}); });
                  }).catch(function(){});
                }
              } catch (e) {}
              return 'ok';
            })();
        """.trimIndent()

        webView.evaluateJavascript(purgeSwJs) {
            val headers = mapOf(
                "Cache-Control" to "no-cache, no-store, must-revalidate",
                "Pragma" to "no-cache"
            )
            val currentUrl = webView.url
            if (currentUrl.isNullOrBlank() || !currentUrl.contains(AppConfig.SPA_HOST)) {
                webView.loadUrl(AppConfig.SPA_BASE_URL, headers)
            } else {
                webView.loadUrl(currentUrl, headers)
            }
            onDone()
        }
    }

    fun shutdown() {
        executor.shutdownNow()
    }
}
