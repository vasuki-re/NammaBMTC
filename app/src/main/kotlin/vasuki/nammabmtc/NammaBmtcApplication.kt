package vasuki.nammabmtc

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import vasuki.nammabmtc.data.api.ApiClient
import vasuki.nammabmtc.data.cache.VehicleFleetCache

class NammaBmtcApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        ApiClient.init(this)
        VehicleFleetCache.init(this)
        MapLibre.getInstance(this)

        val syncManager = AppContainer.get(this).syncManager
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                syncManager.reconcileSchedule(forceReschedule = false)
            }
            runCatching {
                syncManager.syncPinnedIfStale()
            }
        }
    }
}
