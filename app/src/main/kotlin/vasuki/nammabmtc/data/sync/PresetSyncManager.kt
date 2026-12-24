package vasuki.nammabmtc.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import vasuki.nammabmtc.data.cache.PresetSnapshotStore
import vasuki.nammabmtc.data.cache.VehicleFleetCache
import vasuki.nammabmtc.data.model.CachedLatLng
import vasuki.nammabmtc.data.model.CachedRouteSnapshot
import vasuki.nammabmtc.data.model.CachedVehicleSnapshot
import vasuki.nammabmtc.data.model.PresetItem
import vasuki.nammabmtc.data.model.PresetSnapshot
import vasuki.nammabmtc.data.model.RouteDetailsResponse
import vasuki.nammabmtc.data.model.RouteDirectionData
import vasuki.nammabmtc.data.model.RouteStopDetail
import vasuki.nammabmtc.data.repository.BmtcRepository
import vasuki.nammabmtc.data.repository.BmtcV2Repository
import vasuki.nammabmtc.data.repository.PresetsRepository
import java.io.IOException
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class SyncScheduleState(
    val enabled: Boolean = false,
    val hour: Int = 8,
    val minute: Int = 30,
    val presetIds: Set<String> = emptySet(),
)

enum class PrefetchOutcome {
    NEVER,
    SUCCESS,
    PARTIAL,
    FAILED,
    SKIPPED,
}

data class PrefetchRunStatus(
    val outcome: PrefetchOutcome = PrefetchOutcome.NEVER,
    val timestampMillis: Long = 0L,
    val succeededCount: Int = 0,
    val totalCount: Int = 0,
    val message: String = "",
)

data class SyncBatchResult(
    val totalCount: Int,
    val succeededCount: Int,
    val partialCount: Int,
    val failedCount: Int,
)

private enum class PresetFetchOutcome {
    SUCCESS,
    PARTIAL,
    FAILED,
}

class PresetSyncManager(
    context: Context,
    val snapshotStore: PresetSnapshotStore = PresetSnapshotStore(context),
    val presetsRepository: PresetsRepository = PresetsRepository(context),
    private val bmtcRepository: BmtcRepository = BmtcRepository(),
    private val bmtcV2Repository: BmtcV2Repository? = null,
) {
    private val appContext = context.applicationContext
    private val syncMutexes = ConcurrentHashMap<String, Mutex>()
    private val syncingStateMutex = Mutex()
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _isSyncing = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val isSyncing: StateFlow<Map<String, Boolean>> = _isSyncing.asStateFlow()

    private val _scheduleState = MutableStateFlow(readScheduleState())
    val scheduleState: StateFlow<SyncScheduleState> = _scheduleState.asStateFlow()

    private val _scheduledPresetIds = MutableStateFlow(_scheduleState.value.presetIds)
    val scheduledPresetIds: StateFlow<Set<String>> = _scheduledPresetIds.asStateFlow()

    private val _lastRunStatus = MutableStateFlow(readRunStatus())
    val lastRunStatus: StateFlow<PrefetchRunStatus> = _lastRunStatus.asStateFlow()

    val immediateSyncRunningFlow: Flow<Boolean> =
        WorkManager
            .getInstance(appContext)
            .getWorkInfosForUniqueWorkFlow(PresetSyncWorker.MANUAL_WORK_NAME)
            .map { infos ->
                infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
            }

    fun hasPrefetchTargets(preset: PresetItem): Boolean = preset.routes.isNotEmpty() || preset.vehicles.isNotEmpty()

    suspend fun downloadPreset(preset: PresetItem): Result<PresetSnapshot> {
        val (result, _) = downloadPresetDetailed(preset)
        return result
    }

    private suspend fun downloadPresetDetailed(preset: PresetItem): Pair<Result<PresetSnapshot>, PresetFetchOutcome> =
        withContext(Dispatchers.IO) {
            if (!hasPrefetchTargets(preset)) {
                return@withContext Pair(
                    Result.failure(IllegalStateException("Preset has no routes or vehicles to prefetch")),
                    PresetFetchOutcome.FAILED,
                )
            }

            val mutex = syncMutexes.computeIfAbsent(preset.id) { Mutex() }
            mutex.withLock {
                setSyncing(preset.id, true)
                try {
                    if (preset.vehicles.isNotEmpty()) {
                        runCatching { VehicleFleetCache.prefetch() }
                    }

                    val semaphore = Semaphore(MAX_CONCURRENT_ITEM_FETCHES)
                    val fetchedVehicles =
                        coroutineScope {
                            preset.vehicles
                                .map { regNo ->
                                    async {
                                        semaphore.withPermit {
                                            fetchVehicleSnapshot(regNo)
                                        }
                                    }
                                }.awaitAll()
                                .filterNotNull()
                        }

                    val fetchedRoutes =
                        coroutineScope {
                            preset.routes
                                .map { route ->
                                    async {
                                        semaphore.withPermit {
                                            fetchRouteSnapshot(route.routeNo, route.routeParentId)
                                        }
                                    }
                                }.awaitAll()
                                .filterNotNull()
                        }.toMutableList()

                    if (fetchedRoutes.size < preset.routes.size && fetchedVehicles.isNotEmpty()) {
                        val fetchedRouteKeys = fetchedRoutes.map { normalizeKey(it.routeNo) }.toSet()
                        for (route in preset.routes) {
                            val rNorm = normalizeKey(route.routeNo)
                            if (rNorm in fetchedRouteKeys) continue
                            val extracted = extractRouteFromVehicles(route.routeNo, rNorm, fetchedVehicles)
                            if (extracted != null) {
                                fetchedRoutes.add(extracted)
                            }
                        }
                    }

                    val freshSuccessCount = fetchedVehicles.size + fetchedRoutes.size
                    val totalTargets = preset.vehicles.size + preset.routes.size
                    if (freshSuccessCount == 0) {
                        return@withContext Pair(
                            Result.failure(IOException("Unable to fetch fresh route or vehicle data from BMTC")),
                            PresetFetchOutcome.FAILED,
                        )
                    }

                    val existing = snapshotStore.getSnapshot(preset.id)

                    val freshVehicleMap = fetchedVehicles.associateBy { normalizeKey(it.regNo) }
                    val existingVehicleMap = existing?.vehicles.orEmpty().associateBy { normalizeKey(it.regNo) }
                    val mergedVehicles =
                        preset.vehicles.mapNotNull { regNo ->
                            val key = normalizeKey(regNo)
                            freshVehicleMap[key] ?: existingVehicleMap[key]
                        }

                    val freshRouteMap = fetchedRoutes.associateBy { normalizeKey(it.routeNo) }
                    val existingRouteMap = existing?.routes.orEmpty().associateBy { normalizeKey(it.routeNo) }
                    val mergedRoutes =
                        preset.routes.mapNotNull { route ->
                            val key = normalizeKey(route.routeNo)
                            freshRouteMap[key] ?: existingRouteMap[key]
                        }

                    val snapshot =
                        PresetSnapshot(
                            presetId = preset.id,
                            capturedAtMillis = System.currentTimeMillis(),
                            vehicles = mergedVehicles,
                            routes = mergedRoutes,
                        )
                    snapshotStore.saveSnapshot(snapshot)

                    val outcome =
                        if (freshSuccessCount >= totalTargets) {
                            PresetFetchOutcome.SUCCESS
                        } else {
                            PresetFetchOutcome.PARTIAL
                        }
                    Pair(Result.success(snapshot), outcome)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Pair(Result.failure(e), PresetFetchOutcome.FAILED)
                } finally {
                    setSyncing(preset.id, false)
                }
            }
        }

    private suspend fun fetchVehicleSnapshot(regNo: String): CachedVehicleSnapshot? {
        return runCatching {
            val resolvedId = resolveVehicleId(regNo) ?: return@runCatching null
            val tripDetails = bmtcRepository.getVehicleTripDetails(resolvedId).getOrNull() ?: return@runCatching null
            val routeId = tripDetails.routeDetails?.firstOrNull()?.routeId
            val waypoints =
                if (routeId != null) {
                    bmtcRepository.getRouteWaypoints(routeId).getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            CachedVehicleSnapshot(
                regNo = regNo,
                vehicleId = resolvedId,
                tripDetails = tripDetails,
                waypoints = waypoints.map { CachedLatLng.from(it) },
            )
        }.getOrNull()
    }

    private suspend fun fetchRouteSnapshot(
        routeNo: String,
        knownParentId: Int?,
    ): CachedRouteSnapshot? {
        return runCatching {
            val parentId = knownParentId ?: resolveRouteParentId(routeNo)
            if (bmtcV2Repository != null) {
                val v2Match =
                    bmtcV2Repository
                        .searchRoutes(routeNo)
                        .getOrNull()
                        .orEmpty()
                        .firstOrNull { it.routeNo.equals(routeNo, ignoreCase = true) }
                val v2Id = v2Match?.v2RouteId
                if (v2Id != null) {
                    val bundle =
                        bmtcV2Repository
                            .getRouteDetails(
                                routeId = v2Id,
                                reverseRouteId = v2Match.v2ReverseRouteId,
                                routeNoHint = routeNo,
                            ).getOrNull()
                    if (bundle != null) {
                        return@runCatching CachedRouteSnapshot(
                            routeNo = routeNo,
                            routeParentId = parentId,
                            routeDetails = bundle.routeDetails,
                            waypoints = bundle.upWaypoints.map { CachedLatLng.from(it) },
                            downWaypoints = bundle.downWaypoints.map { CachedLatLng.from(it) },
                            v2RouteId = bundle.upRouteId,
                            v2ReverseRouteId = bundle.downRouteId,
                        )
                    }
                }
            }
            val v1ParentId = parentId ?: return@runCatching null
            val details = bmtcRepository.getRouteDetails(v1ParentId).getOrNull() ?: return@runCatching null
            val routeId =
                details.up
                    ?.stops
                    ?.firstOrNull()
                    ?.routeId
                    ?: details.down
                        ?.stops
                        ?.firstOrNull()
                        ?.routeId
            val waypoints =
                if (routeId != null) {
                    bmtcRepository.getRouteWaypoints(routeId).getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            CachedRouteSnapshot(
                routeNo = routeNo,
                routeParentId = v1ParentId,
                routeDetails = details,
                waypoints = waypoints.map { CachedLatLng.from(it) },
            )
        }.getOrNull()
    }

    private fun extractRouteFromVehicles(
        routeNo: String,
        rNorm: String,
        vehicles: List<CachedVehicleSnapshot>,
    ): CachedRouteSnapshot? {
        for (v in vehicles) {
            val tripRoutes = v.tripDetails.routeDetails.orEmpty()
            val firstStop = tripRoutes.firstOrNull() ?: continue
            val stopRNorm = normalizeKey(firstStop.routeNo.orEmpty())
            if (stopRNorm.isNotEmpty() && (stopRNorm == rNorm || stopRNorm.contains(rNorm) || rNorm.contains(stopRNorm))) {
                val stops =
                    tripRoutes.map { stop ->
                        RouteStopDetail(
                            routeId = stop.routeId,
                            stationId = stop.stationId,
                            stationName = stop.stationName,
                            from = stop.sourceStation,
                            to = stop.destinationStation,
                            routeNo = stop.routeNo,
                            centerLat = stop.latitude,
                            centerLong = stop.longitude,
                        )
                    }
                val details =
                    RouteDetailsResponse(
                        up = RouteDirectionData(stops = stops, activeBuses = emptyList()),
                        down = RouteDirectionData(stops = stops.reversed(), activeBuses = emptyList()),
                        message = "Extracted from vehicle trip details",
                        isSuccess = true,
                        responseCode = 200,
                    )
                return CachedRouteSnapshot(
                    routeNo = routeNo,
                    routeParentId = firstStop.routeId ?: 0,
                    routeDetails = details,
                    waypoints = v.waypoints,
                )
            }
        }
        return null
    }

    suspend fun syncPinnedPresets(): Int =
        withContext(Dispatchers.IO) {
            val pinned = getPinnedTargets()
            val batch = syncPresets(pinned, recordStatus = false)
            batch.succeededCount + batch.partialCount
        }

    suspend fun syncPinnedIfStale(maxAgeMillis: Long = DEFAULT_STARTUP_STALE_MS): Int =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val stalePinned =
                getPinnedTargets().filter { preset ->
                    val ts = snapshotStore.getSnapshotTimestamp(preset.id)
                    ts == null || now - ts >= maxAgeMillis
                }
            if (stalePinned.isEmpty()) return@withContext 0
            val batch = syncPresets(stalePinned, recordStatus = false)
            batch.succeededCount + batch.partialCount
        }

    fun getPinnedTargets(): List<PresetItem> = presetsRepository.presets.value.filter { it.pinned && hasPrefetchTargets(it) }

    fun getScheduledTargets(): List<PresetItem> {
        val selectedIds = getScheduledPresetIds()
        if (selectedIds.isEmpty()) return emptyList()
        return presetsRepository.presets.value.filter { it.id in selectedIds && hasPrefetchTargets(it) }
    }

    suspend fun syncPresets(
        targets: List<PresetItem>,
        recordStatus: Boolean,
    ): SyncBatchResult =
        withContext(Dispatchers.IO) {
            if (targets.isEmpty()) {
                return@withContext SyncBatchResult(0, 0, 0, 0)
            }
            if (targets.any { it.vehicles.isNotEmpty() }) {
                runCatching { VehicleFleetCache.prefetch() }
            }
            var succeeded = 0
            var partial = 0
            var failed = 0
            for (preset in targets) {
                val (_, outcome) = downloadPresetDetailed(preset)
                when (outcome) {
                    PresetFetchOutcome.SUCCESS -> succeeded++
                    PresetFetchOutcome.PARTIAL -> partial++
                    PresetFetchOutcome.FAILED -> failed++
                }
            }
            val result =
                SyncBatchResult(
                    totalCount = targets.size,
                    succeededCount = succeeded,
                    partialCount = partial,
                    failedCount = failed,
                )
            if (recordStatus) {
                val completed = succeeded + partial
                when {
                    completed == targets.size && partial == 0 -> {
                        recordRunStatus(
                            outcome = PrefetchOutcome.SUCCESS,
                            succeededCount = completed,
                            totalCount = targets.size,
                            message = "$completed of ${targets.size} presets synced",
                        )
                    }

                    completed > 0 -> {
                        recordRunStatus(
                            outcome = PrefetchOutcome.PARTIAL,
                            succeededCount = completed,
                            totalCount = targets.size,
                            message = "$completed of ${targets.size} presets synced",
                        )
                    }

                    else -> {
                        recordRunStatus(
                            outcome = PrefetchOutcome.FAILED,
                            succeededCount = 0,
                            totalCount = targets.size,
                            message = "Unable to reach BMTC servers",
                        )
                    }
                }
            }
            result
        }

    fun recordRunStatus(
        outcome: PrefetchOutcome,
        succeededCount: Int,
        totalCount: Int,
        message: String,
        timestampMillis: Long = System.currentTimeMillis(),
    ) {
        val status =
            PrefetchRunStatus(
                outcome = outcome,
                timestampMillis = timestampMillis,
                succeededCount = succeededCount,
                totalCount = totalCount,
                message = message,
            )
        _lastRunStatus.value = status
        prefs
            .edit()
            .putString(KEY_LAST_OUTCOME, outcome.name)
            .putLong(KEY_LAST_RUN_AT, timestampMillis)
            .putInt(KEY_LAST_SUCCEEDED, succeededCount)
            .putInt(KEY_LAST_TOTAL, totalCount)
            .putString(KEY_LAST_MESSAGE, message)
            .apply()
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

    private suspend fun setSyncing(
        presetId: String,
        syncing: Boolean,
    ) {
        syncingStateMutex.withLock {
            val updated = _isSyncing.value.toMutableMap()
            if (syncing) {
                updated[presetId] = true
            } else {
                updated.remove(presetId)
            }
            _isSyncing.value = updated
        }
    }

    fun isScheduleEnabled(): Boolean = _scheduleState.value.enabled

    fun getScheduledHour(): Int = _scheduleState.value.hour

    fun getScheduledMinute(): Int = _scheduleState.value.minute

    fun getScheduledPresetIds(): Set<String> = _scheduleState.value.presetIds

    fun setScheduledPresetIds(ids: Set<String>) {
        val current = _scheduleState.value
        val cleaned = ids.toSet()
        _scheduledPresetIds.value = cleaned
        _scheduleState.value = current.copy(presetIds = cleaned)
        prefs.edit().putStringSet(KEY_SCHEDULED_PRESET_IDS, cleaned).apply()
    }

    fun removeScheduledPresetId(presetId: String) {
        val current = _scheduleState.value.presetIds
        if (presetId in current) {
            setScheduledPresetIds(current - presetId)
        }
    }

    fun isPresetScheduled(presetId: String): Boolean {
        val state = _scheduleState.value
        return state.enabled && presetId in state.presetIds
    }

    fun computeNextRunTimeMillis(
        hour: Int,
        minute: Int,
        nowMillis: Long = System.currentTimeMillis(),
        minTargetMillis: Long = 0L,
    ): Long {
        val target =
            Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                while (timeInMillis <= nowMillis || timeInMillis < minTargetMillis) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }
        return target.timeInMillis
    }

    fun computeNextRunDelayMillis(
        hour: Int,
        minute: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long {
        val targetMillis = computeNextRunTimeMillis(hour, minute, nowMillis)
        return (targetMillis - nowMillis).coerceAtLeast(0L)
    }

    fun getNextRunDelayMillis(): Long? {
        val state = _scheduleState.value
        if (!state.enabled) return null
        return computeNextRunDelayMillis(state.hour, state.minute)
    }

    fun scheduleNextDailyRun(minTargetMillis: Long = 0L) {
        val state = _scheduleState.value
        if (!state.enabled) return
        val now = System.currentTimeMillis()
        val targetMillis = computeNextRunTimeMillis(state.hour, state.minute, now, minTargetMillis)
        val delayMillis = (targetMillis - now).coerceAtLeast(0L)
        val workName = "${PresetSyncWorker.WORK_NAME_PREFIX}$targetMillis"

        val constraints =
            Constraints
                .Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

        val inputData =
            workDataOf(
                PresetSyncWorker.KEY_IS_SCHEDULED to true,
                PresetSyncWorker.KEY_TARGET_TIME_MILLIS to targetMillis,
            )

        val workRequest =
            OneTimeWorkRequestBuilder<PresetSyncWorker>()
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setInputData(inputData)
                .addTag(PresetSyncWorker.TAG_SCHEDULED)
                .addTag(PresetSyncWorker.TAG)
                .build()

        WorkManager.getInstance(appContext).enqueueUniqueWork(
            workName,
            ExistingWorkPolicy.KEEP,
            workRequest,
        )
    }

    fun reconcileSchedule(forceReschedule: Boolean = false) {
        val workManager = WorkManager.getInstance(appContext)
        if (!isScheduleEnabled()) {
            workManager.cancelAllWorkByTag(PresetSyncWorker.TAG_SCHEDULED)
            return
        }
        if (forceReschedule) {
            workManager.cancelAllWorkByTag(PresetSyncWorker.TAG_SCHEDULED)
            scheduleNextDailyRun()
            return
        }
        val activeInfos =
            runCatching {
                workManager.getWorkInfosByTag(PresetSyncWorker.TAG_SCHEDULED).get()
            }.getOrNull().orEmpty()
        val hasPending =
            activeInfos.any {
                it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING
            }
        if (!hasPending) {
            scheduleNextDailyRun()
        }
    }

    fun setSchedule(
        enabled: Boolean,
        hour: Int = 8,
        minute: Int = 30,
        presetIds: Set<String>? = null,
    ) {
        val currentIds = _scheduleState.value.presetIds
        val resolvedIds = (presetIds ?: currentIds).toSet()
        val updatedState =
            SyncScheduleState(
                enabled = enabled,
                hour = hour,
                minute = minute,
                presetIds = resolvedIds,
            )
        _scheduleState.value = updatedState
        _scheduledPresetIds.value = resolvedIds

        prefs
            .edit()
            .putBoolean(KEY_SCHEDULE_ENABLED, enabled)
            .putInt(KEY_SCHEDULE_HOUR, hour)
            .putInt(KEY_SCHEDULE_MINUTE, minute)
            .putStringSet(KEY_SCHEDULED_PRESET_IDS, resolvedIds)
            .apply()

        val workManager = WorkManager.getInstance(appContext)
        workManager.cancelAllWorkByTag(PresetSyncWorker.TAG_SCHEDULED)
        if (enabled) {
            scheduleNextDailyRun()
        }
    }

    fun triggerImmediateSync() {
        val constraints =
            Constraints
                .Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

        val inputData = workDataOf(PresetSyncWorker.KEY_IS_SCHEDULED to false)

        val workRequest =
            OneTimeWorkRequestBuilder<PresetSyncWorker>()
                .setConstraints(constraints)
                .setInputData(inputData)
                .addTag(PresetSyncWorker.TAG_MANUAL)
                .addTag(PresetSyncWorker.TAG)
                .build()

        WorkManager.getInstance(appContext).enqueueUniqueWork(
            PresetSyncWorker.MANUAL_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            workRequest,
        )
    }

    private fun readScheduleState(): SyncScheduleState =
        SyncScheduleState(
            enabled = prefs.getBoolean(KEY_SCHEDULE_ENABLED, false),
            hour = prefs.getInt(KEY_SCHEDULE_HOUR, 8),
            minute = prefs.getInt(KEY_SCHEDULE_MINUTE, 30),
            presetIds = prefs.getStringSet(KEY_SCHEDULED_PRESET_IDS, emptySet())?.toSet() ?: emptySet(),
        )

    private fun readRunStatus(): PrefetchRunStatus {
        val outcomeName = prefs.getString(KEY_LAST_OUTCOME, PrefetchOutcome.NEVER.name)
        val outcome =
            runCatching {
                PrefetchOutcome.valueOf(outcomeName ?: PrefetchOutcome.NEVER.name)
            }.getOrDefault(PrefetchOutcome.NEVER)
        return PrefetchRunStatus(
            outcome = outcome,
            timestampMillis = prefs.getLong(KEY_LAST_RUN_AT, 0L),
            succeededCount = prefs.getInt(KEY_LAST_SUCCEEDED, 0),
            totalCount = prefs.getInt(KEY_LAST_TOTAL, 0),
            message = prefs.getString(KEY_LAST_MESSAGE, "").orEmpty(),
        )
    }

    private fun normalizeKey(input: String): String = input.trim().uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    companion object {
        private const val PREFS_NAME = "bmtc_preset_sync"
        private const val KEY_SCHEDULED_PRESET_IDS = "scheduled_preset_ids"
        private const val KEY_SCHEDULE_ENABLED = "schedule_enabled"
        private const val KEY_SCHEDULE_HOUR = "schedule_hour"
        private const val KEY_SCHEDULE_MINUTE = "schedule_minute"
        private const val KEY_LAST_OUTCOME = "last_outcome"
        private const val KEY_LAST_RUN_AT = "last_run_at"
        private const val KEY_LAST_SUCCEEDED = "last_succeeded"
        private const val KEY_LAST_TOTAL = "last_total"
        private const val KEY_LAST_MESSAGE = "last_message"
        private const val MAX_CONCURRENT_ITEM_FETCHES = 3
        private const val DEFAULT_STARTUP_STALE_MS = 2 * 60 * 60 * 1000L
    }
}
