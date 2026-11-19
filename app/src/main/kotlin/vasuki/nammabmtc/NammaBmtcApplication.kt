package vasuki.nammabmtc

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import vasuki.nammabmtc.data.sync.PresetSyncManager
import vasuki.nammabmtc.data.api.ApiClient
import vasuki.nammabmtc.data.cache.VehicleFleetCache

class NammaBmtcApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        ApiClient.init(this)
        VehicleFleetCache.init(this)
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                PresetSyncManager(this@NammaBmtcApplication).syncPinnedPresets()
            }
        }
    }
}
