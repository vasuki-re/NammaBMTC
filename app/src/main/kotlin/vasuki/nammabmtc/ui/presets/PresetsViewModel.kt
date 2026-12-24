package vasuki.nammabmtc.ui.presets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import vasuki.nammabmtc.data.cache.PresetSnapshotStore
import vasuki.nammabmtc.data.model.PresetItem
import vasuki.nammabmtc.data.model.PresetRoute
import vasuki.nammabmtc.data.model.RouteSearchItem
import vasuki.nammabmtc.data.model.StopSearchItem
import vasuki.nammabmtc.data.repository.BmtcRepository
import vasuki.nammabmtc.data.repository.PresetsRepository
import vasuki.nammabmtc.data.sync.PrefetchRunStatus
import vasuki.nammabmtc.data.sync.PresetSyncManager
import vasuki.nammabmtc.data.sync.SyncScheduleState
import java.util.Calendar
import java.util.UUID

data class PresetEditUiState(
    val editingId: String? = null,
    val name: String = "",
    val originQuery: String = "",
    val destinationQuery: String = "",
    val originSuggestions: List<StopSearchItem> = emptyList(),
    val destinationSuggestions: List<StopSearchItem> = emptyList(),
    val isSearchingOrigin: Boolean = false,
    val isSearchingDestination: Boolean = false,
    val routeQuery: String = "",
    val routeResults: List<RouteSearchItem> = emptyList(),
    val isSearchingRoutes: Boolean = false,
    val vehicleInput: String = "",
    val selectedRoutes: List<PresetRoute> = emptyList(),
    val selectedVehicles: List<String> = emptyList(),
)

class PresetsViewModel(
    private val presetsRepository: PresetsRepository,
    private val repository: BmtcRepository = BmtcRepository(),
    private val snapshotStore: PresetSnapshotStore? = null,
    private val syncManager: PresetSyncManager? = null,
) : ViewModel() {
    val snapshotTimestamps: StateFlow<Map<String, Long>> =
        snapshotStore?.snapshotTimestamps ?: MutableStateFlow(emptyMap())

    val isSyncing: StateFlow<Map<String, Boolean>> =
        syncManager?.isSyncing ?: MutableStateFlow(emptyMap())

    val scheduledPresetIds: StateFlow<Set<String>> =
        syncManager?.scheduledPresetIds ?: MutableStateFlow(emptySet())

    val scheduleState: StateFlow<SyncScheduleState> =
        syncManager?.scheduleState ?: MutableStateFlow(SyncScheduleState())

    val lastRunStatus: StateFlow<PrefetchRunStatus> =
        syncManager?.lastRunStatus ?: MutableStateFlow(PrefetchRunStatus())

    val isImmediateSyncRunning: StateFlow<Boolean> =
        syncManager?.immediateSyncRunningFlow?.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false,
        ) ?: MutableStateFlow(false)

    private val _syncMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val syncMessages: SharedFlow<String> = _syncMessages.asSharedFlow()

    fun hasPrefetchTargets(preset: PresetItem): Boolean =
        syncManager?.hasPrefetchTargets(preset) ?: (preset.routes.isNotEmpty() || preset.vehicles.isNotEmpty())

    fun downloadPreset(preset: PresetItem) {
        if (!hasPrefetchTargets(preset)) {
            _syncMessages.tryEmit("Add a route or bus to download an offline snapshot")
            return
        }
        viewModelScope.launch {
            val result = syncManager?.downloadPreset(preset)
            if (result != null && result.isFailure) {
                _syncMessages.tryEmit("Could not refresh ${preset.name}. Check connection.")
            }
        }
    }

    fun syncAllPinnedPresets() {
        val targets = presets.value.filter { it.pinned && hasPrefetchTargets(it) }
        if (targets.isEmpty()) {
            _syncMessages.tryEmit("Pin a preset with routes or buses to sync")
            return
        }
        viewModelScope.launch {
            val synced = syncManager?.syncPinnedPresets() ?: 0
            if (synced == 0) {
                _syncMessages.tryEmit("Unable to reach BMTC servers")
            } else {
                _syncMessages.tryEmit("Synced $synced pinned preset${if (synced == 1) "" else "s"}")
            }
        }
    }

    fun isScheduleEnabled(): Boolean = syncManager?.isScheduleEnabled() ?: false

    fun getScheduledHour(): Int = syncManager?.getScheduledHour() ?: 8

    fun getScheduledMinute(): Int = syncManager?.getScheduledMinute() ?: 30

    fun getScheduledPresetIds(): Set<String> = syncManager?.getScheduledPresetIds() ?: emptySet()

    fun isPresetScheduled(presetId: String): Boolean = syncManager?.isPresetScheduled(presetId) ?: false

    fun setSchedule(
        enabled: Boolean,
        hour: Int,
        minute: Int,
        presetIds: Set<String>? = null,
    ) {
        syncManager?.setSchedule(enabled, hour, minute, presetIds)
    }

    fun getNextRunDelayMillis(): Long? = syncManager?.getNextRunDelayMillis()

    fun computeNextRunDelayMillis(
        hour: Int,
        minute: Int,
    ): Long {
        syncManager?.let { return it.computeNextRunDelayMillis(hour, minute) }
        val now = Calendar.getInstance()
        val target =
            Calendar.getInstance().apply {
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

    fun triggerImmediateSync() {
        syncManager?.triggerImmediateSync()
    }

    val presets: StateFlow<List<PresetItem>> = presetsRepository.presets
    private val _editState = MutableStateFlow<PresetEditUiState?>(null)
    val editState: StateFlow<PresetEditUiState?> = _editState.asStateFlow()

    private var originSearchJob: Job? = null
    private var destinationSearchJob: Job? = null
    private var routeSearchJob: Job? = null

    fun startNewPreset() {
        originSearchJob?.cancel()
        destinationSearchJob?.cancel()
        routeSearchJob?.cancel()
        _editState.value = PresetEditUiState()
    }

    fun startEdit(item: PresetItem) {
        originSearchJob?.cancel()
        destinationSearchJob?.cancel()
        routeSearchJob?.cancel()
        _editState.value =
            PresetEditUiState(
                editingId = item.id,
                name = item.name,
                originQuery = item.originName.orEmpty(),
                destinationQuery = item.destinationName.orEmpty(),
                selectedRoutes = item.routes,
                selectedVehicles = item.vehicles,
            )
    }

    fun dismissEdit() {
        originSearchJob?.cancel()
        destinationSearchJob?.cancel()
        routeSearchJob?.cancel()
        _editState.value = null
    }

    fun updateName(value: String) {
        updateEdit { it.copy(name = value.take(MAX_NAME_LENGTH)) }
    }

    fun updateOriginQuery(query: String) {
        updateEdit { it.copy(originQuery = query) }
        originSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length >= 2) {
            originSearchJob =
                viewModelScope.launch {
                    delay(SEARCH_DEBOUNCE_MS)
                    updateEdit { it.copy(isSearchingOrigin = true) }
                    repository
                        .searchStops(trimmed)
                        .onSuccess { stops ->
                            updateEdit { it.copy(originSuggestions = stops, isSearchingOrigin = false) }
                        }.onFailure {
                            updateEdit { it.copy(isSearchingOrigin = false) }
                        }
                }
        } else {
            updateEdit { it.copy(originSuggestions = emptyList(), isSearchingOrigin = false) }
        }
    }

    fun selectOrigin(stop: StopSearchItem) {
        originSearchJob?.cancel()
        updateEdit {
            it.copy(
                originQuery = stop.routeName.orEmpty(),
                originSuggestions = emptyList(),
                isSearchingOrigin = false,
            )
        }
    }

    fun updateDestinationQuery(query: String) {
        updateEdit { it.copy(destinationQuery = query) }
        destinationSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length >= 2) {
            destinationSearchJob =
                viewModelScope.launch {
                    delay(SEARCH_DEBOUNCE_MS)
                    updateEdit { it.copy(isSearchingDestination = true) }
                    repository
                        .searchStops(trimmed)
                        .onSuccess { stops ->
                            updateEdit { it.copy(destinationSuggestions = stops, isSearchingDestination = false) }
                        }.onFailure {
                            updateEdit { it.copy(isSearchingDestination = false) }
                        }
                }
        } else {
            updateEdit { it.copy(destinationSuggestions = emptyList(), isSearchingDestination = false) }
        }
    }

    fun selectDestination(stop: StopSearchItem) {
        destinationSearchJob?.cancel()
        updateEdit {
            it.copy(
                destinationQuery = stop.routeName.orEmpty(),
                destinationSuggestions = emptyList(),
                isSearchingDestination = false,
            )
        }
    }

    fun updateRouteQuery(query: String) {
        updateEdit { it.copy(routeQuery = query) }
        routeSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length >= 2) {
            routeSearchJob =
                viewModelScope.launch {
                    delay(SEARCH_DEBOUNCE_MS)
                    updateEdit { it.copy(isSearchingRoutes = true) }
                    repository
                        .searchRoute(trimmed)
                        .onSuccess { routes ->
                            updateEdit { it.copy(routeResults = routes, isSearchingRoutes = false) }
                        }.onFailure {
                            updateEdit { it.copy(isSearchingRoutes = false) }
                        }
                }
        } else {
            updateEdit { it.copy(routeResults = emptyList(), isSearchingRoutes = false) }
        }
    }

    fun addRoute(route: RouteSearchItem) {
        addRouteInternal(route.routeNo.orEmpty(), route.routeParentId)
    }

    fun addRouteManual() {
        val query =
            _editState.value
                ?.routeQuery
                ?.trim()
                .orEmpty()
        addRouteInternal(query, null)
    }

    private fun addRouteInternal(
        routeNo: String,
        routeParentId: Int?,
    ) {
        val no = routeNo.trim()
        if (no.isEmpty()) return
        routeSearchJob?.cancel()
        updateEdit { current ->
            if (current.selectedRoutes.any { it.routeNo.equals(no, ignoreCase = true) }) {
                current.copy(
                    routeQuery = "",
                    routeResults = emptyList(),
                    isSearchingRoutes = false,
                )
            } else {
                current.copy(
                    selectedRoutes = current.selectedRoutes + PresetRoute(no, routeParentId),
                    routeQuery = "",
                    routeResults = emptyList(),
                    isSearchingRoutes = false,
                )
            }
        }
    }

    fun removeRoute(routeNo: String) {
        updateEdit {
            it.copy(
                selectedRoutes =
                    it.selectedRoutes.filterNot { route ->
                        route.routeNo.equals(routeNo, ignoreCase = true)
                    },
            )
        }
    }

    fun updateVehicleInput(value: String) {
        updateEdit { it.copy(vehicleInput = value) }
    }

    fun addVehicle() {
        val input =
            _editState.value
                ?.vehicleInput
                ?.trim()
                ?.uppercase()
                .orEmpty()
        if (input.isEmpty()) return
        updateEdit { current ->
            if (current.selectedVehicles.any { it.equals(input, ignoreCase = true) }) {
                current.copy(vehicleInput = "")
            } else {
                current.copy(
                    selectedVehicles = current.selectedVehicles + input,
                    vehicleInput = "",
                )
            }
        }
    }

    fun removeVehicle(regNo: String) {
        updateEdit {
            it.copy(
                selectedVehicles =
                    it.selectedVehicles.filterNot { vehicle ->
                        vehicle.equals(regNo, ignoreCase = true)
                    },
            )
        }
    }

    fun savePreset(): Boolean {
        val state = _editState.value ?: return false
        val name = state.name.trim()
        if (name.isEmpty()) return false
        val origin = state.originQuery.trim()
        val destination = state.destinationQuery.trim()
        val hasJourney = origin.isNotEmpty() && destination.isNotEmpty()
        val existing = state.editingId?.let { id -> presets.value.firstOrNull { it.id == id } }
        val createdAt = existing?.createdAt ?: System.currentTimeMillis()
        val presetId = state.editingId ?: UUID.randomUUID().toString()
        val item =
            PresetItem(
                id = presetId,
                name = name,
                createdAt = createdAt,
                originName = if (hasJourney) origin else null,
                destinationName = if (hasJourney) destination else null,
                routes = state.selectedRoutes,
                vehicles = state.selectedVehicles,
                pinned = existing?.pinned ?: false,
                collapsed = existing?.collapsed ?: false,
            )
        presetsRepository.upsert(item)
        if (!hasPrefetchTargets(item)) {
            syncManager?.removeScheduledPresetId(presetId)
        }
        originSearchJob?.cancel()
        destinationSearchJob?.cancel()
        routeSearchJob?.cancel()
        _editState.value = null
        return true
    }

    fun removePreset(id: String): PresetItem? {
        val removed = presetsRepository.remove(id)
        if (removed != null) {
            viewModelScope.launch {
                snapshotStore?.deleteSnapshot(id)
                syncManager?.removeScheduledPresetId(id)
            }
        }
        return removed
    }

    fun restorePreset(item: PresetItem) {
        presetsRepository.restore(item)
    }

    fun togglePinned(id: String) {
        val current = presets.value.firstOrNull { it.id == id } ?: return
        presetsRepository.setPinned(id, !current.pinned)
    }

    fun toggleCollapsed(id: String) {
        val current = presets.value.firstOrNull { it.id == id } ?: return
        presetsRepository.setCollapsed(id, !current.collapsed)
    }

    private fun updateEdit(transform: (PresetEditUiState) -> PresetEditUiState) {
        val current = _editState.value ?: return
        _editState.value = transform(current)
    }

    companion object {
        private const val MAX_NAME_LENGTH = 40
        private const val SEARCH_DEBOUNCE_MS = 300L
    }
}
