package id.netify.mobile

import com.google.androidbrowserhelper.locationdelegation.LocationDelegationExtraCommandHandler
import com.google.androidbrowserhelper.trusted.DelegationService

/**
 * Mengaktifkan delegasi Notifikasi Web Push sekaligus delegasi GPS (Location Delegation)
 * agar navigator.geolocation di dalam TWA langsung memakai izin GPS native APK Netify.
 */
class NetifyDelegationService : DelegationService() {
    override fun onCreate() {
        super.onCreate()
        registerExtraCommandHandler(LocationDelegationExtraCommandHandler())
    }
}
