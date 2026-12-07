package id.netify.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.provider.MediaStore
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var splashOverlay: LinearLayout
    private lateinit var offlineOverlay: LinearLayout
    private lateinit var btnRetry: MaterialButton

    private lateinit var versionCacheManager: VersionCacheManager
    private lateinit var jsBridge: NetifyJsBridge

    // State untuk permission GPS yang sedang diminta dari WebView
    private var pendingGeoOrigin: String? = null
    private var pendingGeoCallback: GeolocationPermissions.Callback? = null

    // State untuk file chooser (<input type="file" capture="user"> / galeri)
    private var pendingFilePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingFileChooserParams: WebChromeClient.FileChooserParams? = null
    private var pendingCameraPhotoUri: Uri? = null

    // State untuk navigasi deep-link dari klik notifikasi
    private var pendingNotificationUrl: String? = null

    private var lastBackPressedMs: Long = 0L
    private var hasLoadedOnce: Boolean = false

    // Launcher izin awal (Notifikasi + GPS)
    private val initialPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Izin sudah ditangani sistem; WebView tetap berjalan normal
    }

    // Launcher izin GPS saat dipicu langsung oleh navigator.geolocation
    private val geoPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        pendingGeoCallback?.invoke(pendingGeoOrigin, granted, false)
        pendingGeoCallback = null
        pendingGeoOrigin = null
        if (!granted) {
            Toast.makeText(
                this,
                "Izin GPS diperlukan untuk absensi & lokasi kunjungan",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // Launcher izin Kamera & Galeri saat membuka upload foto
    private val mediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        launchFileOrCameraChooser()
    }

    // Launcher hasil pemilihan file / jepretan kamera
    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingFilePathCallback ?: return@registerForActivityResult
        pendingFilePathCallback = null
        pendingFileChooserParams = null

        var uris: Array<Uri>? = null
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            if (data == null || (data.data == null && data.clipData == null)) {
                // Hasil dari kamera (EXTRA_OUTPUT)
                pendingCameraPhotoUri?.let { uris = arrayOf(it) }
            } else if (data.clipData != null) {
                val clip = data.clipData!!
                uris = Array(clip.itemCount) { idx -> clip.getItemAt(idx).uri }
            } else if (data.data != null) {
                uris = arrayOf(data.data!!)
            }
        }
        pendingCameraPhotoUri = null
        callback.onReceiveValue(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        splashOverlay = findViewById(R.id.splashOverlay)
        offlineOverlay = findViewById(R.id.offlineOverlay)
        btnRetry = findViewById(R.id.btnRetry)

        NotificationHelper.ensureChannel(this)
        versionCacheManager = VersionCacheManager(this)
        NetifyFirebaseMessagingService.refreshTokenSafely(applicationContext) {
            runOnUiThread {
                if (hasLoadedOnce) {
                    webView.evaluateJavascript(
                        "window.dispatchEvent(new Event('auth:switched'));",
                        null
                    )
                }
            }
        }

        extractNotificationTarget(intent)
        setupWebView()
        setupBackNavigation()
        requestStartupPermissions()

        btnRetry.setOnClickListener {
            if (isNetworkAvailable()) {
                offlineOverlay.visibility = View.GONE
                splashOverlay.visibility = View.VISIBLE
                loadSpaHome()
            } else {
                Toast.makeText(this, "Koneksi internet masih terputus", Toast.LENGTH_SHORT).show()
            }
        }

        if (isNetworkAvailable()) {
            loadSpaHome()
            // Cek apakah version.js di server sudah naik dibanding versi cache lokal
            versionCacheManager.checkAndUpdateCacheIfNeeded(webView, force = true) { newVer ->
                Toast.makeText(this, "Netify diperbarui ke v$newVer", Toast.LENGTH_SHORT).show()
            }
        } else {
            splashOverlay.visibility = View.GONE
            offlineOverlay.visibility = View.VISIBLE
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractNotificationTarget(intent)
        if (hasLoadedOnce) {
            dispatchPendingNotificationRoute()
        }
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        if (hasLoadedOnce && isNetworkAvailable()) {
            // Cek versi otomatis saat kembali ke aplikasi (dibatasi maks 1x per 60 detik)
            versionCacheManager.checkAndUpdateCacheIfNeeded(webView, force = false) { newVer ->
                Toast.makeText(this, "Netify diperbarui ke v$newVer", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        versionCacheManager.shutdown()
        webView.removeJavascriptInterface("NetifyAndroid")
        webView.destroy()
        super.onDestroy()
    }

    private fun extractNotificationTarget(intent: Intent?) {
        val target = intent?.getStringExtra(AppConfig.EXTRA_NOTIF_TARGET_URL)?.trim()
            ?.ifEmpty { null }
            ?: intent?.getStringExtra("url")?.trim()?.ifEmpty { null }
            ?: intent?.getStringExtra("target_url")?.trim()?.ifEmpty { null }
        if (!target.isNullOrEmpty()) {
            pendingNotificationUrl = target
        }
    }

    private fun requestStartupPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (!hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (needed.isNotEmpty()) {
            initialPermissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.setGeolocationEnabled(true)
        settings.allowFileAccess = false
        settings.allowContentAccess = true
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.setSupportMultipleWindows(true)
        settings.mediaPlaybackRequiresUserGesture = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

        // Tambahkan penanda ringan di User-Agent tanpa merusak deteksi Chromium
        settings.userAgentString = "${settings.userAgentString} NetifyMobileAPK/${BuildConfig.VERSION_NAME}"

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        jsBridge = NetifyJsBridge(
            context = applicationContext,
            onVersionDetected = { ver ->
                val saved = versionCacheManager.getSavedVersion()
                if (saved.isEmpty()) {
                    versionCacheManager.saveVersion(ver)
                }
            },
            onRequestPermissions = {
                runOnUiThread { requestStartupPermissions() }
            }
        )
        webView.addJavascriptInterface(jsBridge, "NetifyAndroid")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                return handleUrlNavigation(uri)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                offlineOverlay.visibility = View.GONE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                hasLoadedOnce = true
                splashOverlay.visibility = View.GONE
                injectSpaBridgeScript()
                dispatchPendingNotificationRoute()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    splashOverlay.visibility = View.GONE
                    offlineOverlay.visibility = View.VISIBLE
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                ) {
                    callback?.invoke(origin, true, false)
                } else {
                    pendingGeoOrigin = origin
                    pendingGeoCallback = callback
                    geoPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                pendingFilePathCallback?.onReceiveValue(null)
                pendingFilePathCallback = filePathCallback
                pendingFileChooserParams = fileChooserParams

                val needed = mutableListOf<String>()
                if (!hasPermission(Manifest.permission.CAMERA)) {
                    needed.add(Manifest.permission.CAMERA)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    if (!hasPermission(Manifest.permission.READ_MEDIA_IMAGES)) {
                        needed.add(Manifest.permission.READ_MEDIA_IMAGES)
                    }
                } else if (!hasPermission(Manifest.permission.READ_EXTERNAL_STORAGE)) {
                    needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
                }

                if (needed.isNotEmpty()) {
                    mediaPermissionLauncher.launch(needed.toTypedArray())
                } else {
                    launchFileOrCameraChooser()
                }
                return true
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                // Tangani window.open(..., '_blank') untuk WhatsApp (wa.me), Google Maps, dll.
                val tempWebView = WebView(this@MainActivity)
                tempWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        v: WebView?,
                        req: WebResourceRequest?
                    ): Boolean {
                        val uri = req?.url ?: return true
                        if (!handleUrlNavigation(uri)) {
                            this@MainActivity.webView.loadUrl(uri.toString())
                        }
                        v?.destroy()
                        return true
                    }
                }
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                transport.webView = tempWebView
                resultMsg.sendToTarget()
                return true
            }
        }
    }

    private fun handleUrlNavigation(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()

        // Tetap di dalam WebView untuk domain SPA utama
        if ((scheme == "https" || scheme == "http") && host == AppConfig.SPA_HOST) {
            return false
        }

        // Buka tautan eksternal (WhatsApp wa.me, Google Maps, tel:, mailto:, dll.) di aplikasi native
        return try {
            val intent = Intent(Intent.ACTION_VIEW, uri)
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Tidak ada aplikasi untuk membuka tautan ini", Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun launchFileOrCameraChooser() {
        val params = pendingFileChooserParams
        val captureOnly = params?.isCaptureEnabled == true

        var cameraIntent: Intent? = null
        if (hasPermission(Manifest.permission.CAMERA)) {
            val photoFile = createTempImageFile()
            if (photoFile != null) {
                val photoUri = FileProvider.getUriForFile(
                    this,
                    "${BuildConfig.APPLICATION_ID}.fileprovider",
                    photoFile
                )
                pendingCameraPhotoUri = photoUri
                cameraIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
                    addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    // Jika input punya capture="user" (absensi selfie), sarankan kamera depan
                    if (captureOnly) {
                        putExtra("android.intent.extras.CAMERA_FACING", 1)
                        putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                        putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
                    }
                }
            }
        }

        if (captureOnly && cameraIntent != null) {
            try {
                fileChooserLauncher.launch(cameraIntent)
                return
            } catch (_: Exception) {
                // Fallback ke chooser gabungan jika kamera langsung gagal
            }
        }

        val galleryIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }

        val chooser = Intent(Intent.ACTION_CHOOSER).apply {
            putExtra(Intent.EXTRA_INTENT, galleryIntent)
            putExtra(Intent.EXTRA_TITLE, "Pilih Foto atau Ambil dari Kamera")
            if (cameraIntent != null) {
                putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cameraIntent))
            }
        }

        try {
            fileChooserLauncher.launch(chooser)
        } catch (_: Exception) {
            pendingFilePathCallback?.onReceiveValue(null)
            pendingFilePathCallback = null
            pendingCameraPhotoUri = null
        }
    }

    private fun createTempImageFile(): File? {
        return try {
            val cameraDir = File(cacheDir, "camera").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            File.createTempFile("NETIFY_${stamp}_", ".jpg", cameraDir)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Menyuntikkan jembatan ringan ke SPA tanpa mengubah file SPA:
     * 1. Sinkronisasi JWT token (netify_mobile_auth_v2) untuk notifikasi latar belakang
     * 2. Meneruskan event notifications:push-received ke notifikasi native Android
     * 3. Melaporkan window.APP_VERSION
     */
    private fun injectSpaBridgeScript() {
        val js = """
            (function() {
              if (window.__NETIFY_ANDROID_HOOKED__) {
                if (typeof window.__NETIFY_SYNC_AUTH__ === 'function') window.__NETIFY_SYNC_AUTH__();
                return;
              }
              window.__NETIFY_ANDROID_HOOKED__ = true;

              function syncAuth() {
                try {
                  var raw = localStorage.getItem('${AppConfig.AUTH_LOCAL_STORAGE_KEY}');
                  if (!raw) {
                    window.NetifyAndroid.syncAuthToken('');
                    return;
                  }
                  var parsed = JSON.parse(raw);
                  var token = (parsed && parsed.token) ? String(parsed.token) : '';
                  window.NetifyAndroid.syncAuthToken(token);
                } catch (e) {}
              }
              window.__NETIFY_SYNC_AUTH__ = syncAuth;

              try {
                if (window.APP_VERSION) {
                  window.NetifyAndroid.onSpaVersionDetected(String(window.APP_VERSION));
                }
              } catch (e) {}

              syncAuth();
              window.addEventListener('auth:switched', syncAuth);
              window.addEventListener('hashchange', syncAuth);
              window.addEventListener('storage', syncAuth);

              window.addEventListener('notifications:push-received', function(ev) {
                try {
                  var d = (ev && ev.detail) ? ev.detail : {};
                  var id = Number(d.id || 0);
                  var title = String(d.title || 'Notifikasi Netify');
                  var body = String(d.body || d.message || '');
                  var url = '';
                  if (d.data && typeof d.data === 'object' && d.data.url) {
                    url = String(d.data.url);
                  } else if (typeof d.data === 'string') {
                    try { url = String(JSON.parse(d.data).url || ''); } catch (e2) {}
                  }
                  window.NetifyAndroid.showNativeNotification(id, title, body, url || '#notifikasi');
                } catch (e) {}
              });
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun dispatchPendingNotificationRoute() {
        val target = pendingNotificationUrl?.trim()
        if (target.isNullOrEmpty()) return
        pendingNotificationUrl = null

        val safeHash = if (target.startsWith("#")) target else "#notifikasi"
        val escaped = safeHash.replace("'", "\\'")
        webView.evaluateJavascript("window.location.hash = '$escaped';", null)
    }

    private fun loadSpaHome() {
        webView.loadUrl(AppConfig.SPA_BASE_URL)
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    val now = System.currentTimeMillis()
                    if (now - lastBackPressedMs < 2000L) {
                        finish()
                    } else {
                        lastBackPressedMs = now
                        Toast.makeText(
                            this@MainActivity,
                            getString(R.string.press_back_again),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        })
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
