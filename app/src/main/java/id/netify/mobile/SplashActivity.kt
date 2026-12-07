package id.netify.mobile

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.AnimationDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class SplashActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var launched = false

    private val startupPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        scheduleLaunchTwa(450L)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        NotificationHelper.ensureChannel(this)

        // Jalankan animasi gradasi latar belakang yang halus
        val splashRoot = findViewById<FrameLayout>(R.id.splashRoot)
        (splashRoot.background as? AnimationDrawable)?.apply {
            setEnterFadeDuration(1100)
            setExitFadeDuration(1100)
            start()
        }

        // Jalankan animasi masuk logo & judul di tengah
        val logoContainer = findViewById<View>(R.id.splashLogoContainer)
        val titleView = findViewById<View>(R.id.splashTitle)

        logoContainer.alpha = 0f
        logoContainer.scaleX = 0.78f
        logoContainer.scaleY = 0.78f
        titleView.alpha = 0f
        titleView.translationY = 18f

        val logoAnim = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(logoContainer, View.ALPHA, 0f, 1f),
                ObjectAnimator.ofFloat(logoContainer, View.SCALE_X, 0.78f, 1f),
                ObjectAnimator.ofFloat(logoContainer, View.SCALE_Y, 0.78f, 1f),
                ObjectAnimator.ofFloat(titleView, View.ALPHA, 0f, 1f),
                ObjectAnimator.ofFloat(titleView, View.TRANSLATION_Y, 18f, 0f)
            )
            duration = 650L
            interpolator = DecelerateInterpolator()
        }
        logoAnim.start()

        // Minta izin Notifikasi (Android 13+) & GPS sebelum membuka TWA
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }

        if (needed.isNotEmpty()) {
            handler.postDelayed({
                startupPermissionLauncher.launch(needed.toTypedArray())
            }, 600L)
        } else {
            scheduleLaunchTwa(1050L)
        }
    }

    private fun scheduleLaunchTwa(delayMs: Long) {
        handler.postDelayed({
            if (launched || isFinishing) return@postDelayed
            launched = true
            try {
                val twaIntent = Intent(this, TwaLauncherActivity::class.java).apply {
                    data = intent?.data
                }
                startActivity(twaIntent)
            } catch (_: Exception) {
                // Fallback ke WebView jika perangkat tidak memiliki browser pendukung TWA
                startActivity(Intent(this, MainActivity::class.java))
            }
            finish()
        }, delayMs)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
