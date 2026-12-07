# Netify Mobile Android (WebView)

Aplikasi Android WebView untuk mengakses SPA `https://mobile.netify.id/` dengan dukungan **Notifikasi**, **GPS**, **Kamera/Galeri**, dan **Update Cache Otomatis saat versi SPA naik**.

## Cara Build APK

### 1. Menggunakan Android Studio
1. Buka folder `netify-mobile-android` di Android Studio.
2. Tambahkan properti `NETIFY_API_KEY` di `gradle.properties` (sesuai nilai `API_KEY` pada `ref_spa/core/api.js`) agar sinkronisasi notifikasi latar belakang dapat mengakses endpoint `/notifications`.
3. Pilih menu **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
4. File APK akan terbentuk di `app/build/outputs/apk/debug/app-debug.apk`.

### 2. Menggunakan GitHub Actions (Cloud Build)
1. Push folder `netify-mobile-android` ke repository GitHub.
2. Tambahkan Actions secret `NETIFY_API_KEY`.
3. Jalankan workflow **Build Netify Mobile APK** pada tab **Actions**, lalu unduh artefak APK.
