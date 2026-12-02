package vasuki.nammabmtc

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import vasuki.nammabmtc.data.api.ApiClient
import vasuki.nammabmtc.data.cache.VehicleFleetCache
import java.io.File

class NammaBmtcApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        ApiClient.init(this)
        VehicleFleetCache.init(this)

        val config = Configuration.getInstance()
        config.userAgentValue = "$packageName/1.0 (Android; BMTC Transit Tracker)"
        config.osmdroidBasePath = File(cacheDir, "osmdroid")
        config.osmdroidTileCache = File(cacheDir, "osmdroid/tiles")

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
