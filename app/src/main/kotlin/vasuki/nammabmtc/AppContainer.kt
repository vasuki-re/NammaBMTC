package vasuki.nammabmtc

import android.content.Context
import vasuki.nammabmtc.data.cache.PresetSnapshotStore
import vasuki.nammabmtc.data.repository.BmtcRepository
import vasuki.nammabmtc.data.repository.PresetsRepository
import vasuki.nammabmtc.data.sync.PresetSyncManager

class AppContainer private constructor(context: Context) {
    private val appContext = context.applicationContext

    val bmtcRepository: BmtcRepository = BmtcRepository()
    val presetsRepository: PresetsRepository = PresetsRepository(appContext)
    val snapshotStore: PresetSnapshotStore = PresetSnapshotStore(appContext)
    val syncManager: PresetSyncManager = PresetSyncManager(
        context = appContext,
        snapshotStore = snapshotStore,
        presetsRepository = presetsRepository,
        bmtcRepository = bmtcRepository
    )

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun get(context: Context): AppContainer {
            return instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
        }
    }
}
