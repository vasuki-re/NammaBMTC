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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import vasuki.nammabmtc.data.api.BmtcV1ApiStatus
import vasuki.nammabmtc.data.api.BmtcV1HealthMonitor
import vasuki.nammabmtc.data.api.apiMessageOr
import vasuki.nammabmtc.data.cache.PresetSnapshotStore
import vasuki.nammabmtc.data.cache.VehicleFleetCache
import vasuki.nammabmtc.data.model.CachedVehicleSnapshot
import vasuki.nammabmtc.data.model.LiveLocationItem
import vasuki.nammabmtc.data.model.PresetSnapshot
import vasuki.nammabmtc.data.model.RouteStopItem
import vasuki.nammabmtc.data.model.VehicleItem
import vasuki.nammabmtc.data.model.VehicleTripDetailsResponse
import vasuki.nammabmtc.data.repository.BmtcRepository
import vasuki.nammabmtc.data.repository.BmtcV2Repository
import vasuki.nammabmtc.data.repository.PresetsRepository
import vasuki.nammabmtc.data.repository.RecentSearchesRepository
import vasuki.nammabmtc.data.stalker.StalkerManager
import vasuki.nammabmtc.data.util.EtaParser
import vasuki.nammabmtc.domain.DeadReckoningEngine
import vasuki.nammabmtc.domain.RouteGeometrySanitizer
import vasuki.nammabmtc.domain.StalkerEvaluator
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeoutException
import kotlin.random.Random

data class VehicleTrackingUiState(
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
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
    val lastDataChangeAtMillis: Long? = null,
    val isSimulated: Boolean = false,
    val snapshotTimeMillis: Long? = null,
)

private data class TrackRequest(
    val vehicleId: Int,
    val nonce: Long,
)

@OptIn(ExperimentalCoroutinesApi::class)
class VehicleTrackingViewModel
    @JvmOverloads
    constructor(
        application: Application,
        private val repository: BmtcRepository =
            vasuki.nammabmtc.AppContainer
                .get(application)
                .bmtcRepository,
        private val snapshotStore: PresetSnapshotStore =
            vasuki.nammabmtc.AppContainer
                .get(application)
                .snapshotStore,
        private val presetsRepository: PresetsRepository =
            vasuki.nammabmtc.AppContainer
                .get(application)
                .presetsRepository,
        private val stalkerManager: StalkerManager? =
            vasuki.nammabmtc.AppContainer
                .get(application)
                .stalkerManager,
        private val v2Repository: BmtcV2Repository? =
            vasuki.nammabmtc.AppContainer
                .get(application)
                .bmtcV2Repository,
        private val healthMonitor: BmtcV1HealthMonitor? =
            vasuki.nammabmtc.AppContainer
                .get(application)
                .bmtcV1HealthMonitor,
    ) : AndroidViewModel(application) {
        private val recentRepo = RecentSearchesRepository(application)
        private val _uiState = MutableStateFlow(VehicleTrackingUiState())
        val uiState: StateFlow<VehicleTrackingUiState> = _uiState.asStateFlow()
        private val _pinnedVehicles = MutableStateFlow<List<String>>(emptyList())
        val pinnedVehicles: StateFlow<List<String>> = _pinnedVehicles.asStateFlow()
        private val trackingEnabled = MutableStateFlow(false)
        private val trackingRequest = MutableStateFlow<TrackRequest?>(null)

        private var waypointJob: Job? = null
        private var waypointAttemptRouteId: Int? = null
        private var currentWaypointsRouteId: Int? = null
        private var searchJob: Job? = null
        private var searchGeneration = 0
        private var lastFeedKey: String? = null
        private var simulationJob: Job? = null
        private var manualCheckJob: Job? = null

        init {
            loadRecents()
            viewModelScope.launch { VehicleFleetCache.prefetch() }
            viewModelScope.launch {
                presetsRepository.presets.collect { presets ->
                    _pinnedVehicles.value = presets.filter { it.pinned }.flatMap { it.vehicles }.distinct()
                    loadRecents()
                }
            }
            viewModelScope.launch {
                combine(trackingEnabled, trackingRequest) { enabled, request ->
                    request.takeIf { enabled }
                }.distinctUntilChanged()
                    .flatMapLatest { request ->
                        if (request == null) emptyFlow<Unit>() else trackingFlow(request.vehicleId)
                    }.collect { }
            }
            viewModelScope.launch {
                stalkerManager?.serviceVehicleTrips?.collect { update ->
                    val activeReq = trackingRequest.value
                    if (trackingEnabled.value &&
                        activeReq?.vehicleId == update.vehicleId &&
                        !_uiState.value.isSimulated
                    ) {
                        applyServiceTripUpdate(update.vehicleId, update.response, update.timestampMillis)
                    }
                }
            }
        }

        fun setTrackingActive(active: Boolean) {
            trackingEnabled.value = active
        }

        fun loadRecents() {
            val presetVehicleKeys =
                presetsRepository.presets.value
                    .flatMap { it.vehicles }
                    .map {
                        it
                            .trim()
                            .replace("-", "")
                            .replace(" ", "")
                            .uppercase()
                    }.toSet()

            val filtered =
                recentRepo.getRecentVehicles().filterNot { regNo ->
                    val clean =
                        regNo
                            .trim()
                            .replace("-", "")
                            .replace(" ", "")
                            .uppercase()
                    clean in presetVehicleKeys
                }
            _uiState.update { it.copy(recentSearches = filtered) }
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
                    searchFailed = false,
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
                    searchResults = emptyList(),
                )
            }

            val numericId = query.toIntOrNull()
            if (numericId != null) {
                trackVehicle(VehicleItem(vehicleId = numericId, vehicleRegNo = "Bus #$numericId"))
                return
            }

            searchJob =
                viewModelScope.launch {
                    if (healthMonitor?.isDown() == true) {
                        val cached = snapshotStore.findVehicleSnapshot(query)
                        if (cached != null) {
                            startSimulation(cached.first, cached.second)
                        } else {
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    errorMessage = "BMTC 1.0 tracking servers are currently down.",
                                    searchFailed = true,
                                    searchResults = emptyList(),
                                )
                            }
                        }
                        return@launch
                    }
                    repository
                        .searchVehicle(query)
                        .onSuccess { list ->
                            if (generation != searchGeneration) return@onSuccess
                            if (list.isEmpty()) {
                                val cached = snapshotStore.findVehicleSnapshot(query)
                                if (cached != null) {
                                    startSimulation(cached.first, cached.second)
                                } else {
                                    _uiState.update {
                                        it.copy(
                                            isLoading = false,
                                            errorMessage = "Bus \"$query\" is not currently in service or registered.",
                                            searchFailed = false,
                                            searchResults = emptyList(),
                                        )
                                    }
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
                                        selectedVehicle = null,
                                    )
                                }
                            }
                        }.onFailure { error ->
                            if (generation != searchGeneration) return@onFailure
                            val cached = snapshotStore.findVehicleSnapshot(query)
                            if (cached != null) {
                                startSimulation(cached.first, cached.second)
                            } else {
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        errorMessage =
                                            error.apiMessageOr(
                                                "Unable to connect to BMTC tracking servers. Please retry.",
                                            ),
                                        searchFailed = true,
                                        searchResults = emptyList(),
                                    )
                                }
                            }
                        }
                }
        }

        fun trackVehicle(vehicle: VehicleItem) {
            val id =
                vehicle.vehicleId ?: run {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = "Vehicle identifier not found for this bus.",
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
                    searchFailed = false,
                )
            }
            trackingRequest.value = TrackRequest(id, System.nanoTime())
        }

        fun refreshNow() {
            val current = _uiState.value
            if (current.isRefreshing) return
            if (current.isSimulated) {
                refreshFromSimulation()
                return
            }
            val request = trackingRequest.value
            if (request == null) {
                current.selectedVehicle?.let { trackVehicle(it) }
                return
            }
            _uiState.update {
                it.copy(
                    isRefreshing = true,
                    refreshError = null,
                    isLoading = it.liveLocation == null,
                )
            }
            trackingRequest.value = request.copy(nonce = System.nanoTime())
        }

        private fun refreshFromSimulation() {
            val vehicle = _uiState.value.selectedVehicle ?: return
            manualCheckJob?.cancel()
            _uiState.update { it.copy(isRefreshing = true, refreshError = null) }

            manualCheckJob =
                viewModelScope.launch {
                    val regNo = vehicle.vehicleRegNo.orEmpty()
                    var resolvedId = vehicle.vehicleId?.takeIf { it > 0 }
                    if (resolvedId == null && regNo.isNotBlank()) {
                        resolvedId = VehicleFleetCache.find(regNo)?.firstOrNull()?.vehicleId
                            ?: repository
                                .searchVehicle(regNo)
                                .getOrNull()
                                ?.firstOrNull()
                                ?.vehicleId
                    }
                    if (resolvedId == null) {
                        _uiState.update {
                            it.copy(
                                isRefreshing = false,
                                refreshError = "Still offline · showing estimated position",
                            )
                        }
                        return@launch
                    }

                    val result =
                        withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                            repository.getVehicleTripDetails(resolvedId)
                        }
                    val response = result?.getOrNull()
                    val live = response?.liveLocation?.firstOrNull()
                    if (response != null && live != null) {
                        simulationJob?.cancel()
                        simulationJob = null
                        val stops = response.routeDetails.orEmpty()
                        val lat = live.latitude
                        val lon = live.longitude
                        val position =
                            if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                                LatLng(lat, lon)
                            } else {
                                null
                            }
                        val now = System.currentTimeMillis()
                        lastFeedKey = "${live.lastRefreshOn}|${live.latitude}|${live.longitude}|${live.nextStop}"
                        val resolvedVehicle =
                            if (vehicle.vehicleId == resolvedId) {
                                vehicle
                            } else {
                                vehicle.copy(vehicleId = resolvedId)
                            }
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isSimulated = false,
                                snapshotTimeMillis = null,
                                selectedVehicle = resolvedVehicle,
                                liveLocation = live,
                                routeStops = if (stops.isNotEmpty()) stops else it.routeStops,
                                focusPosition = position,
                                refreshError = null,
                                lastCheckedAtMillis = now,
                                lastDataChangeAtMillis = now,
                            )
                        }
                        stalkerManager?.publishForegroundVehicleTrip(resolvedId, response)
                        val routeId = stops.firstOrNull()?.routeId
                        if (routeId != null && routeId != currentWaypointsRouteId && waypointAttemptRouteId != routeId) {
                            fetchWaypoints(resolvedId, routeId)
                        }
                        trackingRequest.value = TrackRequest(resolvedId, System.nanoTime())
                    } else {
                        _uiState.update {
                            it.copy(
                                isRefreshing = false,
                                refreshError = "Still offline · showing estimated position",
                            )
                        }
                    }
                }
        }

        fun resetSearch(clearResults: Boolean = false) {
            clearTrackingState()
            _uiState.update {
                it.copy(
                    errorMessage = null,
                    searchFailed = false,
                    searchResults = if (clearResults) emptyList() else it.searchResults,
                )
            }
        }

        private fun clearTrackingState() {
            manualCheckJob?.cancel()
            manualCheckJob = null
            simulationJob?.cancel()
            simulationJob = null
            searchJob?.cancel()
            searchJob = null
            searchGeneration++
            trackingRequest.value = null
            waypointJob?.cancel()
            waypointJob = null
            waypointAttemptRouteId = null
            currentWaypointsRouteId = null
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
                    isLoading = false,
                    isRefreshing = false,
                    isSimulated = false,
                    snapshotTimeMillis = null,
                )
            }
        }

        private fun trackingFlow(vehicleId: Int): Flow<Unit> =
            flow {
                var unchangedPolls = 0
                var errorStreak = 0
                var lastMovementKey: String? = null

                while (currentCoroutineContext().isActive) {
                    if (!trackingEnabled.value || trackingRequest.value?.vehicleId != vehicleId) {
                        _uiState.update { it.copy(isRefreshing = false) }
                        return@flow
                    }

                    if (healthMonitor?.isDown() == true) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                refreshError = "BMTC 1.0 API down · showing last known position",
                            )
                        }
                        healthMonitor.state.first { it.status != BmtcV1ApiStatus.DOWN }
                        if (!trackingEnabled.value || trackingRequest.value?.vehicleId != vehicleId) {
                            return@flow
                        }
                        errorStreak = 0
                        continue
                    }

                    val startedAt = SystemClock.elapsedRealtime()
                    val timedOutResult =
                        withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                            repository.getVehicleTripDetails(vehicleId)
                        }
                    val result =
                        if (timedOutResult == null) {
                            healthMonitor?.recordFailure(SocketTimeoutException("Live tracking timed out."))
                            Result.failure<VehicleTripDetailsResponse>(
                                TimeoutException("Live tracking timed out."),
                            )
                        } else {
                            timedOutResult
                        }

                    if (!trackingEnabled.value || trackingRequest.value?.vehicleId != vehicleId) {
                        _uiState.update { it.copy(isRefreshing = false) }
                        return@flow
                    }

                    var trackerOffline = false
                    var hasLive = false

                    result
                        .onSuccess { response ->
                            val rawLive = response.liveLocation?.firstOrNull()
                            val live = enrichLiveWithV2Gps(rawLive)
                            val stops = response.routeDetails.orEmpty()
                            val lat = live?.latitude
                            val lon = live?.longitude
                            val position =
                                if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                                    LatLng(lat, lon)
                                } else {
                                    null
                                }
                            val now = System.currentTimeMillis()
                            val feedKey =
                                live?.let {
                                    "${it.lastRefreshOn}|${it.latitude}|${it.longitude}|${it.nextStop}"
                                }
                            val movementKey =
                                live?.let {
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

                            trackerOffline = !StalkerEvaluator.isLiveFeed(live, now)
                            hasLive = live != null
                            if (live == null) {
                                val regNo =
                                    _uiState.value.selectedVehicle
                                        ?.vehicleRegNo
                                        .orEmpty()
                                val cached = if (regNo.isNotBlank()) snapshotStore.findVehicleSnapshot(regNo) else null
                                if (cached != null && !_uiState.value.isSimulated) {
                                    startSimulation(cached.first, cached.second)
                                    return@flow
                                }
                            }

                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    isRefreshing = false,
                                    liveLocation = live,
                                    routeStops = if (stops == it.routeStops) it.routeStops else stops,
                                    focusPosition = position,
                                    refreshError = null,
                                    lastCheckedAtMillis = now,
                                    lastDataChangeAtMillis =
                                        if (feedChanged) {
                                            now
                                        } else {
                                            it.lastDataChangeAtMillis
                                        },
                                )
                            }
                            val responseForStalker =
                                if (live != null && live !== rawLive) {
                                    val existing = response.liveLocation.orEmpty()
                                    response.copy(
                                        liveLocation =
                                            if (existing.isNotEmpty()) {
                                                listOf(live) + existing.drop(1)
                                            } else {
                                                listOf(live)
                                            },
                                    )
                                } else {
                                    response
                                }
                            stalkerManager?.publishForegroundVehicleTrip(vehicleId, responseForStalker)
                            errorStreak = 0

                            val routeId = stops.firstOrNull()?.routeId
                            if (routeId != null &&
                                routeId != currentWaypointsRouteId &&
                                waypointAttemptRouteId != routeId
                            ) {
                                fetchWaypoints(vehicleId, routeId)
                            }
                        }.onFailure { error ->
                            val regNo =
                                _uiState.value.selectedVehicle
                                    ?.vehicleRegNo
                                    .orEmpty()
                            val cached = if (regNo.isNotBlank()) snapshotStore.findVehicleSnapshot(regNo) else null
                            if (cached != null && !_uiState.value.isSimulated && _uiState.value.liveLocation == null) {
                                startSimulation(cached.first, cached.second)
                                return@flow
                            }
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    isRefreshing = false,
                                    refreshError = error.apiMessageOr("Live updates paused. Retrying…"),
                                )
                            }
                            errorStreak++
                        }

                    val interval =
                        when {
                            errorStreak > 0 -> errorBackoffMs(errorStreak)
                            trackerOffline || !hasLive -> OFFLINE_POLL_INTERVAL_MS
                            unchangedPolls >= 4 -> MAX_POLL_INTERVAL_MS
                            unchangedPolls >= 2 -> IDLE_POLL_INTERVAL_MS
                            else -> LIVE_POLL_INTERVAL_MS
                        }

                    val waitMs =
                        if (errorStreak > 0) {
                            interval
                        } else {
                            val elapsed = SystemClock.elapsedRealtime() - startedAt
                            (interval - elapsed).coerceAtLeast(MIN_POLL_GAP_MS)
                        }
                    delay(waitMs)
                }
            }

        private fun fetchWaypoints(
            vehicleId: Int,
            routeId: Int,
        ) {
            if (waypointJob?.isActive == true && waypointAttemptRouteId == routeId) return
            waypointJob?.cancel()
            waypointAttemptRouteId = routeId
            waypointJob =
                viewModelScope.launch {
                    repository
                        .getRouteWaypoints(routeId)
                        .onSuccess { points ->
                            val stillCurrent =
                                trackingRequest.value?.vehicleId == vehicleId &&
                                    _uiState.value.routeStops
                                        .firstOrNull()
                                        ?.routeId == routeId
                            if (stillCurrent) {
                                currentWaypointsRouteId = routeId
                                _uiState.update { it.copy(routeWaypoints = points) }
                            }
                        }.onFailure {
                            if (waypointAttemptRouteId == routeId) {
                                waypointAttemptRouteId = null
                            }
                        }
                }
        }

        fun startSimulation(
            presetSnapshot: PresetSnapshot,
            vehicleSnapshot: CachedVehicleSnapshot,
        ) {
            simulationJob?.cancel()
            val vehicle =
                VehicleItem(
                    vehicleId = vehicleSnapshot.vehicleId,
                    vehicleRegNo = vehicleSnapshot.regNo,
                )
            val stops = vehicleSnapshot.tripDetails.routeDetails.orEmpty()
            val waypoints =
                RouteGeometrySanitizer.sanitizeWaypoints(
                    vehicleSnapshot.waypoints.map { it.toLatLng() },
                )
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = null,
                    searchFailed = false,
                    selectedVehicle = vehicle,
                    routeStops = stops,
                    routeWaypoints = waypoints,
                    isSimulated = true,
                    snapshotTimeMillis = presetSnapshot.capturedAtMillis,
                )
            }

            simulationJob =
                viewModelScope.launch {
                    while (isActive) {
                        val now = System.currentTimeMillis()
                        val result =
                            DeadReckoningEngine.calculate(
                                stops = stops,
                                waypoints = waypoints,
                                snapshotTimeMillis = presetSnapshot.capturedAtMillis,
                                currentTimeMillis = now,
                                lastKnownPosition =
                                    _uiState.value.liveLocation?.let {
                                        if (it.latitude != null && it.longitude != null) LatLng(it.latitude, it.longitude) else null
                                    },
                                lastKnownHeading = _uiState.value.liveLocation?.heading,
                            )

                        if (result != null) {
                            val simTimeStr = SimpleDateFormat("hh:mm a", Locale.US).format(Date(presetSnapshot.capturedAtMillis))
                            val statusLabel =
                                when {
                                    result.isExpired -> "Trip Concluded ($simTimeStr)"
                                    result.isCompleted -> "At Terminus ($simTimeStr)"
                                    else -> "Simulated ($simTimeStr)"
                                }
                            val simLive =
                                LiveLocationItem(
                                    latitude = result.position.latitude,
                                    longitude = result.position.longitude,
                                    heading = result.heading,
                                    nextStop = result.nextStopName,
                                    previousStop = result.previousStopName,
                                    vehicleId = vehicleSnapshot.vehicleId,
                                    vehicleNumber = vehicleSnapshot.regNo,
                                    lastRefreshOn = statusLabel,
                                    tripStatus = if (result.isCompleted) 1.0 else 0.0,
                                    lastReceivedDateTimeFlag = 0,
                                )
                            _uiState.update {
                                it.copy(
                                    liveLocation = simLive,
                                    focusPosition = result.position,
                                    lastCheckedAtMillis = now,
                                )
                            }
                            if (result.isCompleted) {
                                delay(30_000L)
                            } else {
                                delay(1000L)
                            }
                        } else {
                            delay(5000L)
                        }
                    }
                }
        }

        private fun applyServiceTripUpdate(
            vehicleId: Int,
            response: VehicleTripDetailsResponse,
            now: Long,
        ) {
            val live = response.liveLocation?.firstOrNull() ?: return
            val stops = response.routeDetails.orEmpty()
            val lat = live.latitude
            val lon = live.longitude
            val position =
                if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                    LatLng(lat, lon)
                } else {
                    null
                }
            val feedKey = "${live.lastRefreshOn}|${live.latitude}|${live.longitude}|${live.nextStop}"
            val feedChanged = feedKey != lastFeedKey
            lastFeedKey = feedKey
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    liveLocation = live,
                    routeStops = if (stops.isNotEmpty() && stops != it.routeStops) stops else it.routeStops,
                    focusPosition = position ?: it.focusPosition,
                    refreshError = null,
                    lastCheckedAtMillis = now,
                    lastDataChangeAtMillis = if (feedChanged) now else it.lastDataChangeAtMillis,
                )
            }
            val routeId = stops.firstOrNull()?.routeId
            if (routeId != null && routeId != currentWaypointsRouteId && waypointAttemptRouteId != routeId) {
                fetchWaypoints(vehicleId, routeId)
            }
        }

        private suspend fun enrichLiveWithV2Gps(live: LiveLocationItem?): LiveLocationItem? {
            if (live == null || v2Repository == null) return live
            val regNo = live.vehicleNumber ?: _uiState.value.selectedVehicle?.vehicleRegNo ?: return live
            val v2 =
                withTimeoutOrNull(V2_GPS_ENRICH_TIMEOUT_MS) {
                    v2Repository.getVehicleLocation(regNo).getOrNull()
                } ?: return live
            val pt = v2.lastPoint ?: return live
            val v2Lat = pt.latitude
            val v2Lon = pt.longitude
            val v2Ts = pt.timestampMillis
            if (v2Lat == null || v2Lon == null || v2Ts == null) return live
            if (v2Lat !in 11.0..15.5 || v2Lon !in 75.0..80.0) return live
            val now = System.currentTimeMillis()
            if ((now - v2Ts) !in -V2_GPS_MAX_FUTURE_SKEW_MS..V2_GPS_MAX_AGE_MS) return live
            val v1Ts = EtaParser.parseRefreshTimestampMillis(live.lastRefreshOn) ?: 0L
            if (v2Ts <= v1Ts) return live
            val v1Lat = live.latitude
            val v1Lon = live.longitude
            val jumpedFar =
                v1Lat != null && v1Lon != null &&
                    v1Lat in 11.0..15.5 && v1Lon in 75.0..80.0 &&
                    EtaParser.distanceMeters(LatLng(v1Lat, v1Lon), LatLng(v2Lat, v2Lon)) > V2_STOP_STALE_DISTANCE_METERS
            val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            return live.copy(
                latitude = v2Lat,
                longitude = v2Lon,
                heading = v2.bearing ?: live.heading,
                lastRefreshOn = formatter.format(Date(v2Ts)),
                nextStop = if (jumpedFar) null else live.nextStop,
                previousStop = if (jumpedFar) null else live.previousStop,
            )
        }

        fun checkV1Health() {
            val monitor = healthMonitor ?: return
            viewModelScope.launch {
                val up = monitor.checkNow(force = true)
                if (up && _uiState.value.selectedVehicle != null) {
                    refreshNow()
                }
            }
        }

        private fun errorBackoffMs(streak: Int): Long {
            val base =
                when {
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
            const val REQUEST_TIMEOUT_MS = 10_000L
            const val V2_GPS_ENRICH_TIMEOUT_MS = 2_500L
            const val V2_GPS_MAX_AGE_MS = 5 * 60_000L
            const val V2_GPS_MAX_FUTURE_SKEW_MS = 2 * 60_000L
            const val V2_STOP_STALE_DISTANCE_METERS = 200.0
            const val ERROR_BACKOFF_FIRST_MS = 15_000L
            const val ERROR_BACKOFF_SECOND_MS = 30_000L
            const val ERROR_BACKOFF_MAX_MS = 60_000L
            const val JITTER_MIN = 0.8
            const val JITTER_SPAN = 0.4
        }
    }
