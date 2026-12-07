package id.netify.mobile

import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import com.google.androidbrowserhelper.trusted.LauncherActivity

/**
 * Trusted Web Activity (TWA) Launcher untuk https://mobile.netify.id/
 * Menjalankan SPA memakai engine Chrome penuh sehingga Web Push VAPID (sw.js),
 * GPS, kamera selfie absensi, dan update cache Service Worker berjalan real-time.
 */
class TwaLauncherActivity : LauncherActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        super.onCreate(savedInstanceState)
    }

    override fun getLaunchingUrl(): Uri {
        val incoming = intent?.data
        if (incoming != null && incoming.host.equals(AppConfig.SPA_HOST, ignoreCase = true)) {
            return incoming
        }
        return Uri.parse(AppConfig.SPA_BASE_URL)
    }
}
