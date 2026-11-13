package vasuki.nammabmtc.ui.tracking

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import vasuki.nammabmtc.data.api.apiMessageOr
import vasuki.nammabmtc.data.cache.VehicleFleetCache
import vasuki.nammabmtc.data.model.LiveLocationItem
import vasuki.nammabmtc.data.model.RouteStopItem
import vasuki.nammabmtc.data.model.VehicleItem
import vasuki.nammabmtc.data.model.VehicleTripDetailsResponse
import vasuki.nammabmtc.data.repository.BmtcRepository
import vasuki.nammabmtc.data.repository.RecentSearchesRepository
import java.util.concurrent.TimeoutException
import kotlin.random.Random

data class VehicleTrackingUiState(
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val searchFailed: Boolean = false,
    val searchResults: List<VehicleItem> = emptyList(),
    val selectedVehicle: VehicleItem? = null,
    val liveLocation: LiveLocationItem? = null,
    val routeStops: List<RouteStopItem> = emptyList(),
    val focusPosition: LatLng? = null,
    val routeWaypoints: List<LatLng> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val refreshError: String? = null,
    val lastCheckedAtMillis: Long? = null,
    val lastDataChangeAtMillis: Long? = null
)

private data class TrackRequest(
    val vehicleId: Int,
    val nonce: Long
)

@OptIn(ExperimentalCoroutinesApi::class)
class VehicleTrackingViewModel @JvmOverloads constructor(
    application: Application,
    private val repository: BmtcRepository = BmtcRepository()
) : AndroidViewModel(application) {

    private val recentRepo = RecentSearchesRepository(application)
    private val _uiState = MutableStateFlow(VehicleTrackingUiState())
    val uiState: StateFlow<VehicleTrackingUiState> = _uiState.asStateFlow()

    private val trackingEnabled = MutableStateFlow(false)
    private val trackingRequest = MutableStateFlow<TrackRequest?>(null)

    private var waypointJob: Job? = null
    private var waypointAttemptRouteId: Int? = null
    private var searchJob: Job? = null
    private var searchGeneration = 0
    private var lastFeedKey: String? = null

    init {
        loadRecents()
        viewModelScope.launch { VehicleFleetCache.prefetch() }
        viewModelScope.launch {
            combine(trackingEnabled, trackingRequest) { enabled, request ->
                request.takeIf { enabled }
            }
                .distinctUntilChanged()
                .flatMapLatest { request ->
                    if (request == null) emptyFlow<Unit>() else trackingFlow(request.vehicleId)
                }
                .collect { }
        }
    }

    fun setTrackingActive(active: Boolean) {
        trackingEnabled.value = active
    }

    fun loadRecents() {
        _uiState.update { it.copy(recentSearches = recentRepo.getRecentVehicles()) }
    }

    fun updateSearchQuery(query: String) {
        searchJob?.cancel()
        searchJob = null
        searchGeneration++
        _uiState.update {
            it.copy(
                searchQuery = query,
                isLoading = false,
                errorMessage = null,
                searchFailed = false
            )
        }
    }

    fun searchVehicle(queryOverride: String? = null) {
        val query = (queryOverride ?: _uiState.value.searchQuery).trim()
        if (query.isEmpty()) return

        clearTrackingState()
        val generation = ++searchGeneration
        _uiState.update {
            it.copy(
                searchQuery = query,
                isLoading = true,
                errorMessage = null,
                searchFailed = false,
                searchResults = emptyList()
            )
        }

        val numericId = query.toIntOrNull()
        if (numericId != null) {
            trackVehicle(VehicleItem(vehicleId = numericId, vehicleRegNo = "Bus #$numericId"))
            return
        }

        searchJob = viewModelScope.launch {
            repository.searchVehicle(query)
                .onSuccess { list ->
                    if (generation != searchGeneration) return@onSuccess
                    if (list.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = "Bus \"$query\" is not currently in service or registered.",
                                searchFailed = false,
                                searchResults = emptyList()
                            )
                        }
                    } else if (list.size == 1) {
                        val item = list.first()
                        _uiState.update { it.copy(searchResults = list) }
                        trackVehicle(item)
                    } else {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                searchResults = list,
                                selectedVehicle = null
                            )
                        }
                    }
                }
                .onFailure { error ->
                    if (generation != searchGeneration) return@onFailure
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = error.apiMessageOr(
                                "Unable to connect to BMTC tracking servers. Please retry."
                            ),
                            searchFailed = true,
                            searchResults = emptyList()
                        )
                    }
                }
        }
    }

    fun trackVehicle(vehicle: VehicleItem) {
        val id = vehicle.vehicleId ?: run {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    errorMessage = "Vehicle identifier not found for this bus."
                )
            }
            return
        }
        val regNo = vehicle.vehicleRegNo.orEmpty()
        if (regNo.isNotBlank()) {
            recentRepo.addRecentVehicle(regNo)
            loadRecents()
        }

        clearTrackingState()
        _uiState.update {
            it.copy(
                selectedVehicle = vehicle,
                isLoading = true,
                errorMessage = null,
                searchFailed = false
            )
        }
        trackingRequest.value = TrackRequest(id, System.nanoTime())
    }

    fun refreshNow() {
        val request = trackingRequest.value
        if (request == null) {
            _uiState.value.selectedVehicle?.let { trackVehicle(it) }
            return
        }
        trackingRequest.value = request.copy(nonce = System.nanoTime())
        _uiState.update {
            it.copy(
                refreshError = null,
                isLoading = it.liveLocation == null
            )
        }
    }

    fun resetSearch() {
        clearTrackingState()
        _uiState.update {
            it.copy(
                errorMessage = null,
                searchFailed = false
            )
        }
    }

    private fun clearTrackingState() {
        searchJob?.cancel()
        searchJob = null
        searchGeneration++
        trackingRequest.value = null
        waypointJob?.cancel()
        waypointJob = null
        waypointAttemptRouteId = null
        lastFeedKey = null
        _uiState.update {
            it.copy(
                selectedVehicle = null,
                liveLocation = null,
                routeStops = emptyList(),
                focusPosition = null,
                routeWaypoints = emptyList(),
                refreshError = null,
                lastCheckedAtMillis = null,
                lastDataChangeAtMillis = null,
                isLoading = false
            )
        }
    }

    private fun trackingFlow(vehicleId: Int): Flow<Unit> = flow {
        var unchangedPolls = 0
        var errorStreak = 0
        var lastMovementKey: String? = null

        while (currentCoroutineContext().isActive) {
            if (!trackingEnabled.value || trackingRequest.value?.vehicleId != vehicleId) {
                return@flow
            }

            val startedAt = SystemClock.elapsedRealtime()
            val result = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                repository.getVehicleTripDetails(vehicleId)
            } ?: Result.failure<VehicleTripDetailsResponse>(
                TimeoutException("Live tracking timed out.")
            )

            if (!trackingEnabled.value || trackingRequest.value?.vehicleId != vehicleId) {
                return@flow
            }

            var trackerOffline = false
            var hasLive = false

            result
                .onSuccess { response ->
                    val live = response.liveLocation?.firstOrNull()
                    val stops = response.routeDetails.orEmpty()
                    val lat = live?.latitude
                    val lon = live?.longitude
                    val position = if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                        LatLng(lat, lon)
                    } else {
                        null
                    }
                    val now = System.currentTimeMillis()
                    val feedKey = live?.let {
                        "${it.lastRefreshOn}|${it.latitude}|${it.longitude}|${it.nextStop}"
                    }
                    val movementKey = live?.let {
                        "${it.latitude}|${it.longitude}|${it.nextStop}|${it.previousStop}"
                    }
                    val feedChanged = feedKey != null && feedKey != lastFeedKey
                    val movementChanged = movementKey != null && movementKey != lastMovementKey

                    when {
                        movementKey == null -> Unit
                        movementChanged -> unchangedPolls = 0
                        else -> unchangedPolls++
                    }
                    lastFeedKey = feedKey
                    lastMovementKey = movementKey

                    trackerOffline = live?.lastReceivedDateTimeFlag == 1
                    hasLive = live != null

                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            liveLocation = live,
                            routeStops = if (stops == it.routeStops) it.routeStops else stops,
                            focusPosition = position,
                            refreshError = null,
                            lastCheckedAtMillis = now,
                            lastDataChangeAtMillis = if (feedChanged) {
                                now
                            } else {
                                it.lastDataChangeAtMillis
                            }
                        )
                    }
                    errorStreak = 0

                    val routeId = stops.firstOrNull()?.routeId
                    if (routeId != null &&
                        _uiState.value.routeWaypoints.isEmpty() &&
                        waypointAttemptRouteId != routeId
                    ) {
                        fetchWaypoints(vehicleId, routeId)
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            refreshError = error.apiMessageOr("Live updates paused. Retrying…")
                        )
                    }
                    errorStreak++
                }

            val interval = when {
                errorStreak > 0 -> errorBackoffMs(errorStreak)
                trackerOffline || !hasLive -> OFFLINE_POLL_INTERVAL_MS
                unchangedPolls >= 4 -> MAX_POLL_INTERVAL_MS
                unchangedPolls >= 2 -> IDLE_POLL_INTERVAL_MS
                else -> LIVE_POLL_INTERVAL_MS
            }

            val waitMs = if (errorStreak > 0) {
                interval
            } else {
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                (interval - elapsed).coerceAtLeast(MIN_POLL_GAP_MS)
            }
            delay(waitMs)
        }
    }

    private fun fetchWaypoints(vehicleId: Int, routeId: Int) {
        if (waypointJob?.isActive == true) return
        waypointAttemptRouteId = routeId
        waypointJob = viewModelScope.launch {
            repository.getRouteWaypoints(routeId)
                .onSuccess { points ->
                    val stillCurrent = trackingRequest.value?.vehicleId == vehicleId &&
                        _uiState.value.routeStops.firstOrNull()?.routeId == routeId
                    if (stillCurrent && _uiState.value.routeWaypoints.isEmpty()) {
                        _uiState.update { it.copy(routeWaypoints = points) }
                    }
                }
                .onFailure {
                    if (waypointAttemptRouteId == routeId) {
                        waypointAttemptRouteId = null
                    }
                }
        }
    }

    private fun errorBackoffMs(streak: Int): Long {
        val base = when {
            streak <= 1 -> ERROR_BACKOFF_FIRST_MS
            streak == 2 -> ERROR_BACKOFF_SECOND_MS
            else -> ERROR_BACKOFF_MAX_MS
        }
        return (base * (JITTER_MIN + Random.nextDouble() * JITTER_SPAN))
            .toLong()
            .coerceAtLeast(1L)
    }

    private companion object {
        const val LIVE_POLL_INTERVAL_MS = 30_000L
        const val IDLE_POLL_INTERVAL_MS = 45_000L
        const val MAX_POLL_INTERVAL_MS = 60_000L
        const val OFFLINE_POLL_INTERVAL_MS = 60_000L
        const val MIN_POLL_GAP_MS = 2_000L
        const val REQUEST_TIMEOUT_MS = 25_000L
        const val ERROR_BACKOFF_FIRST_MS = 15_000L
        const val ERROR_BACKOFF_SECOND_MS = 30_000L
        const val ERROR_BACKOFF_MAX_MS = 60_000L
        const val JITTER_MIN = 0.8
        const val JITTER_SPAN = 0.4
    }
}
