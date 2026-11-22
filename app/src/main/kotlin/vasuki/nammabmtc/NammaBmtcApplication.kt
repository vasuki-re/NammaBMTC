package vasuki.nammabmtc

import android.app.Application
import androidx.work.ExistingWorkPolicy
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
        val syncManager = PresetSyncManager(this)
        if (syncManager.isScheduleEnabled()) {
            syncManager.scheduleNextDailyRun(ExistingWorkPolicy.KEEP)
        }
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                syncManager.syncPinnedPresets()
            }
        }
    }
}
