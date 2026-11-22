package vasuki.nammabmtc.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import vasuki.nammabmtc.data.cache.PresetSnapshotStore
import vasuki.nammabmtc.data.cache.VehicleFleetCache
import vasuki.nammabmtc.data.model.CachedLatLng
import vasuki.nammabmtc.data.model.CachedRouteSnapshot
import vasuki.nammabmtc.data.model.CachedVehicleSnapshot
import vasuki.nammabmtc.data.model.PresetItem
import vasuki.nammabmtc.data.model.PresetSnapshot
import vasuki.nammabmtc.data.repository.BmtcRepository
import vasuki.nammabmtc.data.repository.PresetsRepository
import java.util.Calendar

class PresetSyncManager(
    private val context: Context,
    val snapshotStore: PresetSnapshotStore = PresetSnapshotStore(context),
    val presetsRepository: PresetsRepository = PresetsRepository(context),
    private val bmtcRepository: BmtcRepository = BmtcRepository()
) {
    private val syncMutexes = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
    private val prefs = context.getSharedPreferences("bmtc_preset_sync", Context.MODE_PRIVATE)
    private val _isSyncing = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val isSyncing: StateFlow<Map<String, Boolean>> = _isSyncing.asStateFlow()
    private val _scheduledPresetIds = MutableStateFlow<Set<String>>(
        prefs.getStringSet(KEY_SCHEDULED_PRESET_IDS, emptySet()) ?: emptySet()
    )
    val scheduledPresetIds: StateFlow<Set<String>> = _scheduledPresetIds.asStateFlow()

    fun isPresetSyncing(presetId: String): Boolean = _isSyncing.value[presetId] == true

    suspend fun downloadPreset(preset: PresetItem): Result<PresetSnapshot> = withContext(Dispatchers.IO) {
        val mutex = syncMutexes.computeIfAbsent(preset.id) { kotlinx.coroutines.sync.Mutex() }
        mutex.lock()
        setSyncing(preset.id, true)
        try {
            val vehicles = mutableListOf<CachedVehicleSnapshot>()
            for (regNo in preset.vehicles) {
                val resolvedId = resolveVehicleId(regNo)
                if (resolvedId != null) {
                    val tripResult = bmtcRepository.getVehicleTripDetails(resolvedId)
                    tripResult.onSuccess { tripDetails ->
                        val routeId = tripDetails.routeDetails?.firstOrNull()?.routeId
                        val waypoints = if (routeId != null) {
                            bmtcRepository.getRouteWaypoints(routeId).getOrDefault(emptyList())
                        } else emptyList()
                        vehicles.add(
                            CachedVehicleSnapshot(
                                regNo = regNo,
                                vehicleId = resolvedId,
                                tripDetails = tripDetails,
                                waypoints = waypoints.map { CachedLatLng.from(it) }
                            )
                        )
                    }
                }
            }

            val routes = mutableListOf<CachedRouteSnapshot>()
            for (route in preset.routes) {
                var parentId = route.routeParentId
                if (parentId == null) {
                    parentId = resolveRouteParentId(route.routeNo)
                }
                if (parentId != null) {
                    val detailsResult = bmtcRepository.getRouteDetails(parentId)
                    detailsResult.onSuccess { details ->
                        val routeId = details.up?.stops?.firstOrNull()?.routeId
                            ?: details.down?.stops?.firstOrNull()?.routeId
                        val waypoints = if (routeId != null) {
                            bmtcRepository.getRouteWaypoints(routeId).getOrDefault(emptyList())
                        } else emptyList()
                        routes.add(
                            CachedRouteSnapshot(
                                routeNo = route.routeNo,
                                routeParentId = parentId,
                                routeDetails = details,
                                waypoints = waypoints.map { CachedLatLng.from(it) }
                            )
                        )
                    }
                }
            }

            // Fallback: If no routes could be fetched via route search, try to extract any matching vehicle route
            if (routes.isEmpty() && preset.routes.isNotEmpty() && vehicles.isNotEmpty()) {
                for (route in preset.routes) {
                    val rNorm = route.routeNo.uppercase(java.util.Locale.ROOT).filter { it.isLetterOrDigit() }
                    for (v in vehicles) {
                        val tripRoutes = v.tripDetails.routeDetails.orEmpty()
                        val firstStop = tripRoutes.firstOrNull()
                        val stopRNorm = firstStop?.routeNo?.uppercase(java.util.Locale.ROOT)?.filter { it.isLetterOrDigit() }.orEmpty()
                        if (stopRNorm == rNorm || stopRNorm.contains(rNorm) || rNorm.contains(stopRNorm)) {
                            val stops = tripRoutes.map { stop ->
                                vasuki.nammabmtc.data.model.RouteStopDetail(
                                    routeId = stop.routeId,
                                    stationId = stop.stationId,
                                    stationName = stop.stationName,
                                    from = stop.sourceStation,
                                    to = stop.destinationStation,
                                    routeNo = stop.routeNo,
                                    centerLat = stop.latitude,
                                    centerLong = stop.longitude
                                )
                            }
                            val details = vasuki.nammabmtc.data.model.RouteDetailsResponse(
                                up = vasuki.nammabmtc.data.model.RouteDirectionData(stops = stops, activeBuses = emptyList()),
                                down = vasuki.nammabmtc.data.model.RouteDirectionData(stops = stops.reversed(), activeBuses = emptyList()),
                                message = "Extracted from vehicle trip details",
                                isSuccess = true,
                                responseCode = 200
                            )
                            routes.add(
                                CachedRouteSnapshot(
                                    routeNo = route.routeNo,
                                    routeParentId = firstStop?.routeId ?: 0,
                                    routeDetails = details,
                                    waypoints = v.waypoints
                                )
                            )
                            break
                        }
                    }
                }
            }
            val existing = snapshotStore.getSnapshot(preset.id)
            val mergedVehicles = if (vehicles.isNotEmpty()) {
                vehicles
            } else {
                existing?.vehicles.orEmpty()
            }

            val mergedRoutes = if (routes.isNotEmpty()) {
                routes
            } else {
                existing?.routes.orEmpty()
            }

            val hadTargetItems = preset.vehicles.isNotEmpty() || preset.routes.isNotEmpty()
            if (hadTargetItems && mergedVehicles.isEmpty() && mergedRoutes.isEmpty()) {
                return@withContext Result.failure(java.io.IOException("Unable to fetch fresh route or vehicle data from BMTC"))
            }

            val capturedAt = if (vehicles.isNotEmpty() || routes.isNotEmpty()) {
                System.currentTimeMillis()
            } else {
                existing?.capturedAtMillis ?: System.currentTimeMillis()
            }

            val snapshot = PresetSnapshot(
                presetId = preset.id,
                capturedAtMillis = capturedAt,
                vehicles = mergedVehicles,
                routes = mergedRoutes
            )
            snapshotStore.saveSnapshot(snapshot)
            Result.success(snapshot)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            setSyncing(preset.id, false)
            mutex.unlock()
        }
    }

    suspend fun syncPinnedPresets(): Int = withContext(Dispatchers.IO) {
        val pinned = presetsRepository.presets.value.filter { it.pinned }
        var successCount = 0
        for (preset in pinned) {
            val res = downloadPreset(preset)
            if (res.isSuccess) successCount++
        }
        successCount
    }

    suspend fun syncScheduledPresets(): Int = withContext(Dispatchers.IO) {
        val selectedIds = getScheduledPresetIds()
        val targets = if (selectedIds.isNotEmpty()) {
            presetsRepository.presets.value.filter { it.id in selectedIds }
        } else {
            presetsRepository.presets.value.filter { it.pinned }
        }
        var successCount = 0
        for (preset in targets) {
            val res = downloadPreset(preset)
            if (res.isSuccess) successCount++
        }
        successCount
    }

    private suspend fun resolveVehicleId(regNo: String): Int? {
        val localMatches = VehicleFleetCache.find(regNo)
        localMatches?.firstOrNull()?.vehicleId?.let { return it }
        val search = bmtcRepository.searchVehicle(regNo).getOrNull()
        return search?.firstOrNull()?.vehicleId
    }

    private suspend fun resolveRouteParentId(routeNo: String): Int? {
        val search = bmtcRepository.searchRoute(routeNo).getOrNull()
        val exact = search?.firstOrNull { it.routeNo.equals(routeNo, ignoreCase = true) }
        return exact?.routeParentId ?: search?.firstOrNull()?.routeParentId
    }

    private fun setSyncing(presetId: String, syncing: Boolean) {
        val updated = _isSyncing.value.toMutableMap()
        if (syncing) {
            updated[presetId] = true
        } else {
            updated.remove(presetId)
        }
        _isSyncing.value = updated
    }

    fun isScheduleEnabled(): Boolean = prefs.getBoolean(KEY_SCHEDULE_ENABLED, false)

    fun getScheduledHour(): Int = prefs.getInt(KEY_SCHEDULE_HOUR, 8)

    fun getScheduledMinute(): Int = prefs.getInt(KEY_SCHEDULE_MINUTE, 30)

    fun getScheduledPresetIds(): Set<String> {
        return prefs.getStringSet(KEY_SCHEDULED_PRESET_IDS, emptySet()) ?: emptySet()
    }

    fun setScheduledPresetIds(ids: Set<String>) {
        _scheduledPresetIds.value = ids
        prefs.edit().putStringSet(KEY_SCHEDULED_PRESET_IDS, ids).apply()
    }

    fun removeScheduledPresetId(presetId: String) {
        val current = _scheduledPresetIds.value
        if (presetId in current) {
            val updated = current - presetId
            _scheduledPresetIds.value = updated
            prefs.edit().putStringSet(KEY_SCHEDULED_PRESET_IDS, updated).apply()
        }
    }

    fun isPresetScheduled(presetId: String): Boolean {
        val selected = _scheduledPresetIds.value
        return if (selected.isNotEmpty()) {
            presetId in selected
        } else {
            false
        }
    }

    fun getNextRunDelayMillis(): Long? {
        if (!isScheduleEnabled()) return null
        val hour = getScheduledHour()
        val minute = getScheduledMinute()
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now.timeInMillis) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return (target.timeInMillis - now.timeInMillis).coerceAtLeast(0L)
    }

    fun scheduleNextDailyRun(policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        if (!isScheduleEnabled()) return
        val delayMillis = getNextRunDelayMillis() ?: return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val workRequest = OneTimeWorkRequestBuilder<PresetSyncWorker>()
            .setInitialDelay(delayMillis, java.util.concurrent.TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .addTag(PresetSyncWorker.TAG)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            PresetSyncWorker.WORK_NAME,
            policy,
            workRequest
        )
    }

    fun setSchedule(enabled: Boolean, hour: Int = 8, minute: Int = 30, presetIds: Set<String>? = null) {
        val editor = prefs.edit()
            .putBoolean(KEY_SCHEDULE_ENABLED, enabled)
            .putInt(KEY_SCHEDULE_HOUR, hour)
            .putInt(KEY_SCHEDULE_MINUTE, minute)
        if (presetIds != null) {
            _scheduledPresetIds.value = presetIds
            editor.putStringSet(KEY_SCHEDULED_PRESET_IDS, presetIds)
        }
        editor.apply()

        val workManager = WorkManager.getInstance(context)
        if (!enabled) {
            workManager.cancelUniqueWork(PresetSyncWorker.WORK_NAME)
            return
        }

        scheduleNextDailyRun()
    }

    fun triggerImmediateSync() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val workRequest = OneTimeWorkRequestBuilder<PresetSyncWorker>()
            .setConstraints(constraints)
            .addTag(PresetSyncWorker.TAG)
            .build()

        WorkManager.getInstance(context).enqueue(workRequest)
    }

    companion object {
        private const val KEY_SCHEDULED_PRESET_IDS = "scheduled_preset_ids"
        private const val KEY_SCHEDULE_ENABLED = "schedule_enabled"
        private const val KEY_SCHEDULE_HOUR = "schedule_hour"
        private const val KEY_SCHEDULE_MINUTE = "schedule_minute"
    }
}
