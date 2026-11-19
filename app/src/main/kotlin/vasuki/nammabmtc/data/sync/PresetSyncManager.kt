package vasuki.nammabmtc.data.sync

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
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
    private val snapshotStore: PresetSnapshotStore = PresetSnapshotStore(context),
    private val presetsRepository: PresetsRepository = PresetsRepository(context),
    private val bmtcRepository: BmtcRepository = BmtcRepository()
) {
    private val prefs = context.getSharedPreferences("bmtc_preset_sync", Context.MODE_PRIVATE)
    private val _isSyncing = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val isSyncing: StateFlow<Map<String, Boolean>> = _isSyncing.asStateFlow()
    private val _scheduledPresetIds = MutableStateFlow<Set<String>>(
        prefs.getStringSet(KEY_SCHEDULED_PRESET_IDS, emptySet()) ?: emptySet()
    )
    val scheduledPresetIds: StateFlow<Set<String>> = _scheduledPresetIds.asStateFlow()

    fun isPresetSyncing(presetId: String): Boolean = _isSyncing.value[presetId] == true

    suspend fun downloadPreset(preset: PresetItem): Result<PresetSnapshot> = withContext(Dispatchers.IO) {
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
                val parentId = route.routeParentId ?: resolveRouteParentId(route.routeNo)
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

            val snapshot = PresetSnapshot(
                presetId = preset.id,
                capturedAtMillis = System.currentTimeMillis(),
                vehicles = vehicles,
                routes = routes
            )
            snapshotStore.saveSnapshot(snapshot)
            Result.success(snapshot)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            setSyncing(preset.id, false)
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
        return search?.firstOrNull()?.routeParentId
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

    fun isPresetScheduled(presetId: String): Boolean {
        val selected = _scheduledPresetIds.value
        return if (selected.isNotEmpty()) {
            presetId in selected
        } else {
            false
        }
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

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, PresetSyncReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (!enabled) {
            alarmManager.cancel(pendingIntent)
            return
        }

        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        alarmManager.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            cal.timeInMillis,
            AlarmManager.INTERVAL_DAY,
            pendingIntent
        )
    }
    companion object {
        private const val KEY_SCHEDULED_PRESET_IDS = "scheduled_preset_ids"
        private const val KEY_SCHEDULE_ENABLED = "schedule_enabled"
        private const val KEY_SCHEDULE_HOUR = "schedule_hour"
        private const val KEY_SCHEDULE_MINUTE = "schedule_minute"
        private const val ALARM_REQUEST_CODE = 4421
    }
}
