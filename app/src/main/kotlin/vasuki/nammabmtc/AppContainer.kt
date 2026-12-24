package vasuki.nammabmtc

import android.content.Context
import vasuki.nammabmtc.data.api.ApiClient
import vasuki.nammabmtc.data.api.BmtcV1HealthMonitor
import vasuki.nammabmtc.data.cache.PresetSnapshotStore
import vasuki.nammabmtc.data.cache.V2CatalogCache
import vasuki.nammabmtc.data.repository.BmtcRepository
import vasuki.nammabmtc.data.repository.BmtcV2Repository
import vasuki.nammabmtc.data.repository.PresetsRepository
import vasuki.nammabmtc.data.repository.ThemePreferencesRepository
import vasuki.nammabmtc.data.stalker.StalkerManager
import vasuki.nammabmtc.data.sync.PresetSyncManager

class AppContainer private constructor(
    context: Context,
) {
    private val appContext = context.applicationContext

    val themePreferencesRepository: ThemePreferencesRepository = ThemePreferencesRepository(appContext)
    val bmtcV1HealthMonitor: BmtcV1HealthMonitor =
        BmtcV1HealthMonitor(
            context = appContext,
            probeService = ApiClient.probeService,
        )
    val bmtcRepository: BmtcRepository =
        BmtcRepository(
            healthMonitor = bmtcV1HealthMonitor,
        )
    val v2CatalogCache: V2CatalogCache = V2CatalogCache(appContext)
    val bmtcV2Repository: BmtcV2Repository = BmtcV2Repository(v2CatalogCache)
    val presetsRepository: PresetsRepository = PresetsRepository(appContext)
    val snapshotStore: PresetSnapshotStore = PresetSnapshotStore(appContext)
    val syncManager: PresetSyncManager =
        PresetSyncManager(
            context = appContext,
            snapshotStore = snapshotStore,
            presetsRepository = presetsRepository,
            bmtcRepository = bmtcRepository,
            bmtcV2Repository = bmtcV2Repository,
        )
    val stalkerManager: StalkerManager =
        StalkerManager(
            context = appContext,
            themePreferencesRepository = themePreferencesRepository,
            healthMonitor = bmtcV1HealthMonitor,
        )

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
    }
}
