package vasuki.nammabmtc.ui.route

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vasuki.nammabmtc.data.api.apiMessageOr
import vasuki.nammabmtc.data.api.v2.V2EtaPayload
import vasuki.nammabmtc.data.api.v2.V2RouteDetailsBundle
import vasuki.nammabmtc.data.cache.PresetSnapshotStore
import vasuki.nammabmtc.data.model.ActiveBusItem
import vasuki.nammabmtc.data.model.CachedRouteSnapshot
import vasuki.nammabmtc.data.model.PresetSnapshot
import vasuki.nammabmtc.data.model.RouteDetailsResponse
import vasuki.nammabmtc.data.model.RouteDirectionData
import vasuki.nammabmtc.data.model.RouteSearchItem
import vasuki.nammabmtc.data.model.RouteStopDetail
import vasuki.nammabmtc.data.repository.BmtcRepository
import vasuki.nammabmtc.data.repository.BmtcV2Repository
import vasuki.nammabmtc.data.repository.PresetsRepository
import vasuki.nammabmtc.data.repository.RecentRouteItem
import vasuki.nammabmtc.data.repository.RecentSearchesRepository
import vasuki.nammabmtc.data.stalker.StalkerManager
import vasuki.nammabmtc.data.stalker.StalkerTarget
import vasuki.nammabmtc.data.util.EtaParser
import vasuki.nammabmtc.domain.RouteGeometrySanitizer

data class RouteTrackingUiState(
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val refreshError: String? = null,
    val lastCheckedAtMillis: Long? = null,
    val matchedRoutes: List<RouteSearchItem> = emptyList(),
    val selectedRoute: RouteSearchItem? = null,
    val routeDetails: RouteDetailsResponse? = null,
    val selectedDirection: Int = 0,
    val activeBuses: List<ActiveBusItem> = emptyList(),
    val stops: List<RouteStopDetail> = emptyList(),
    val selectedBus: ActiveBusItem? = null,
    val selectedStop: RouteStopDetail? = null,
    val selectedStopKey: String? = null,
    val isLoadingStopEta: Boolean = false,
    val stopEtaItems: List<V2EtaPayload> = emptyList(),
    val stopEtaPassedOnly: Boolean = false,
    val stopEtaError: String? = null,
    val focusPosition: LatLng? = null,
    val routeWaypoints: List<LatLng> = emptyList(),
    val recentSearches: List<RecentRouteItem> = emptyList(),
    val isOfflineSnapshot: Boolean = false,
    val snapshotCapturedAtMillis: Long? = null,
    val viewMode: Int = 1,
    val dataSourceLabel: String? = null,
)

class RouteTrackingViewModel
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
    ) : AndroidViewModel(application) {
        private val recentRepo = RecentSearchesRepository(application)
        private val _uiState = MutableStateFlow(RouteTrackingUiState())
        val uiState: StateFlow<RouteTrackingUiState> = _uiState.asStateFlow()
        private var routeLoadJob: Job? = null
        private var waypointJob: Job? = null
        private var liveSocketJob: Job? = null
        private var v1StalkerResolveJob: Job? = null
        private var stopEtaJob: Job? = null
        private var activeV2Bundle: V2RouteDetailsBundle? = null
        private var cachedUpWaypoints: List<LatLng> = emptyList()
        private var cachedDownWaypoints: List<LatLng> = emptyList()
        private var isScreenActive: Boolean = false

        fun setScreenActive(active: Boolean) {
            isScreenActive = active
            if (active) {
                startV2LiveStreamIfNeeded()
            } else {
                liveSocketJob?.cancel()
                liveSocketJob = null
            }
        }

        init {
            loadRecents()
            viewModelScope.launch {
                presetsRepository.presets.collect {
                    loadRecents()
                }
            }
            viewModelScope.launch {
                stalkerManager?.serviceRouteDetails?.collect { update ->
                    val current = _uiState.value
                    if (!current.isOfflineSnapshot &&
                        activeV2Bundle == null &&
                        current.selectedRoute?.routeParentId == update.routeParentId &&
                        current.selectedDirection == update.direction
                    ) {
                        applyServiceRouteUpdate(update.response, update.direction, update.timestampMillis)
                    }
                }
            }
            viewModelScope.launch {
                stalkerManager?.serviceVehicleTrips?.collect { update ->
                    val current = _uiState.value
                    if (!current.isOfflineSnapshot && current.routeDetails != null) {
                        val live = update.response.liveLocation?.firstOrNull() ?: return@collect
                        val lat = live.latitude
                        val lon = live.longitude
                        if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                            val idx = current.activeBuses.indexOfFirst { it.vehicleId == update.vehicleId }
                            if (idx >= 0) {
                                val updatedBus =
                                    current.activeBuses[idx].copy(
                                        centerLat = lat,
                                        centerLong = lon,
                                        lastRefreshOn = live.lastRefreshOn ?: current.activeBuses[idx].lastRefreshOn,
                                        lastReceivedDateTimeFlag =
                                            live.lastReceivedDateTimeFlag ?: current.activeBuses[idx].lastReceivedDateTimeFlag,
                                    )
                                val updatedBuses = current.activeBuses.toMutableList().apply { set(idx, updatedBus) }
                                val updatedSelected =
                                    if (current.selectedBus?.vehicleId == update.vehicleId) {
                                        updatedBus
                                    } else {
                                        current.selectedBus
                                    }
                                _uiState.update {
                                    it.copy(
                                        activeBuses = updatedBuses,
                                        selectedBus = updatedSelected,
                                        lastCheckedAtMillis = update.timestampMillis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        fun loadRecents() {
            val presetRouteKeys =
                presetsRepository.presets.value
                    .flatMap { it.routes }
                    .map {
                        it.routeNo
                            .trim()
                            .replace("-", "")
                            .replace(" ", "")
                            .uppercase()
                    }.toSet()

            val filtered =
                recentRepo.getRecentRoutes().filterNot { item ->
                    val clean =
                        item.routeNo
                            .trim()
                            .replace("-", "")
                            .replace(" ", "")
                            .uppercase()
                    clean in presetRouteKeys
                }
            _uiState.update { it.copy(recentSearches = filtered) }
        }

        fun selectRecentRoute(recent: RecentRouteItem) {
            updateSearchQuery(recent.routeNo)
            if (recent.routeParentId != null) {
                selectRoute(RouteSearchItem(recent.routeNo, recent.routeParentId))
            } else {
                searchRoute(recent.routeNo)
            }
        }

        fun updateSearchQuery(query: String) {
            _uiState.update { it.copy(searchQuery = query, errorMessage = null) }
        }

        fun searchRoute(queryOverride: String? = null) {
            val query = (queryOverride ?: _uiState.value.searchQuery).trim()
            if (query.isEmpty()) return

            routeLoadJob?.cancel()
            waypointJob?.cancel()
            liveSocketJob?.cancel()
            liveSocketJob = null
            v1StalkerResolveJob?.cancel()
            v1StalkerResolveJob = null
            stopEtaJob?.cancel()
            stopEtaJob = null
            activeV2Bundle = null
            cachedUpWaypoints = emptyList()
            cachedDownWaypoints = emptyList()
            _uiState.update {
                it.copy(
                    searchQuery = query,
                    isLoading = true,
                    isRefreshing = false,
                    errorMessage = null,
                    refreshError = null,
                    lastCheckedAtMillis = null,
                    selectedRoute = null,
                    routeDetails = null,
                    dataSourceLabel = null,
                )
            }

            routeLoadJob =
                viewModelScope.launch {
                    if (!isNetworkAvailable()) {
                        val cached = snapshotStore.findRouteSnapshotByRouteNo(query)
                        if (cached != null) {
                            loadCachedRoute(cached.first, cached.second)
                        } else {
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    errorMessage = "You are offline and no snapshot exists for route \"$query\".",
                                    matchedRoutes = emptyList(),
                                )
                            }
                        }
                        return@launch
                    }

                    if (v2Repository != null) {
                        val v2Matches = v2Repository.searchRoutes(query).getOrNull().orEmpty()
                        if (v2Matches.size == 1) {
                            _uiState.update { it.copy(matchedRoutes = v2Matches) }
                            selectRoute(v2Matches.first())
                            return@launch
                        } else if (v2Matches.size > 1) {
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    matchedRoutes = v2Matches,
                                    selectedRoute = null,
                                )
                            }
                            return@launch
                        }
                    }

                    repository
                        .searchRoute(query)
                        .onSuccess { routes ->
                            if (routes.isEmpty()) {
                                val cached = snapshotStore.findRouteSnapshotByRouteNo(query)
                                if (cached != null) {
                                    loadCachedRoute(cached.first, cached.second)
                                } else {
                                    val matches = snapshotStore.findMatchingRouteSnapshots(query)
                                    if (matches.size == 1) {
                                        loadCachedRoute(matches.first().first, matches.first().second)
                                    } else if (matches.size > 1) {
                                        val items = matches.map { RouteSearchItem(it.second.routeNo, it.second.routeParentId) }
                                        _uiState.update {
                                            it.copy(
                                                isLoading = false,
                                                matchedRoutes = items,
                                                selectedRoute = null,
                                            )
                                        }
                                    } else {
                                        _uiState.update {
                                            it.copy(
                                                isLoading = false,
                                                errorMessage = "Route \"$query\" not found. Check route number.",
                                                matchedRoutes = emptyList(),
                                            )
                                        }
                                    }
                                }
                            } else if (routes.size == 1) {
                                val route = routes.first()
                                _uiState.update { it.copy(matchedRoutes = routes) }
                                selectRoute(route)
                            } else {
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        matchedRoutes = routes,
                                        selectedRoute = null,
                                    )
                                }
                            }
                        }.onFailure { error ->
                            val cached =
                                snapshotStore.findRouteSnapshotByRouteNo(query)
                                    ?: snapshotStore.findMatchingRouteSnapshots(query).firstOrNull()
                            if (cached != null) {
                                loadCachedRoute(cached.first, cached.second)
                            } else {
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        errorMessage =
                                            error.apiMessageOr(
                                                "Unable to connect to BMTC route servers. Please retry.",
                                            ),
                                        matchedRoutes = emptyList(),
                                    )
                                }
                            }
                        }
                }
        }

        fun selectRoute(route: RouteSearchItem) {
            val parentId = route.routeParentId
            val routeNo = route.routeNo.orEmpty()
            if (routeNo.isNotBlank()) {
                recentRepo.addRecentRoute(routeNo, parentId)
                loadRecents()
            }

            routeLoadJob?.cancel()
            waypointJob?.cancel()
            liveSocketJob?.cancel()
            liveSocketJob = null
            v1StalkerResolveJob?.cancel()
            v1StalkerResolveJob = null
            stopEtaJob?.cancel()
            stopEtaJob = null
            activeV2Bundle = null
            cachedUpWaypoints = emptyList()
            cachedDownWaypoints = emptyList()
            _uiState.update {
                it.copy(
                    selectedRoute = route,
                    selectedBus = null,
                    selectedStop = null,
                    selectedStopKey = null,
                    isLoadingStopEta = false,
                    stopEtaItems = emptyList(),
                    stopEtaPassedOnly = false,
                    stopEtaError = null,
                    isLoading = true,
                    isRefreshing = false,
                    errorMessage = null,
                    refreshError = null,
                    lastCheckedAtMillis = null,
                    routeWaypoints = emptyList(),
                    dataSourceLabel = null,
                )
            }

            routeLoadJob =
                viewModelScope.launch {
                    if (!isNetworkAvailable()) {
                        val cached =
                            (parentId?.let { snapshotStore.findRouteSnapshot(it) })
                                ?: snapshotStore.findMatchingRouteSnapshots(routeNo).firstOrNull()
                        if (cached != null) {
                            loadCachedRoute(cached.first, cached.second)
                        } else {
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    selectedRoute = null,
                                    errorMessage = "You are offline and no snapshot exists for route \"$routeNo\".",
                                )
                            }
                        }
                        return@launch
                    }

                    val resolvedV2Route =
                        if (route.v2RouteId != null) {
                            route
                        } else if (v2Repository != null && routeNo.isNotBlank()) {
                            val v2Match =
                                v2Repository
                                    .searchRoutes(routeNo)
                                    .getOrNull()
                                    .orEmpty()
                                    .firstOrNull { it.routeNo.equals(routeNo, ignoreCase = true) }
                            v2Match?.copy(routeParentId = route.routeParentId) ?: route
                        } else {
                            route
                        }

                    val v2Repo = v2Repository
                    val v2Id = resolvedV2Route.v2RouteId
                    val fellBackFromV2 = v2Id != null && v2Repo != null
                    if (v2Id != null && v2Repo != null) {
                        val v2Result =
                            v2Repo.getRouteDetails(
                                routeId = v2Id,
                                reverseRouteId = resolvedV2Route.v2ReverseRouteId,
                                routeNoHint = routeNo,
                            )
                        if (v2Result.isSuccess) {
                            applyV2Bundle(resolvedV2Route, v2Result.getOrThrow(), isInitialLoad = true)
                            return@launch
                        }
                        if (parentId == null && routeNo.isNotBlank()) {
                            val v1Matches = repository.searchRoute(routeNo).getOrNull().orEmpty()
                            val v1Route =
                                v1Matches.firstOrNull { it.routeNo.equals(routeNo, ignoreCase = true) }
                                    ?: v1Matches.firstOrNull()
                            if (v1Route?.routeParentId != null) {
                                val v1Resp = repository.getRouteDetails(v1Route.routeParentId)
                                if (v1Resp.isSuccess) {
                                    val response = v1Resp.getOrThrow()
                                    val upBuses =
                                        response.up
                                            ?.activeBuses
                                            .orEmpty()
                                            .distinctBy { it.vehicleId ?: it.vehicleNumber }
                                    val upStops = response.up?.stops.orEmpty()
                                    _uiState.update {
                                        it.copy(
                                            isLoading = false,
                                            isRefreshing = false,
                                            selectedRoute = v1Route,
                                            routeDetails = response,
                                            selectedDirection = 0,
                                            activeBuses = upBuses,
                                            stops = upStops,
                                            focusPosition = null,
                                            selectedBus = null,
                                            isOfflineSnapshot = false,
                                            snapshotCapturedAtMillis = null,
                                            lastCheckedAtMillis = System.currentTimeMillis(),
                                            refreshError = null,
                                            dataSourceLabel = "Fallback · v1",
                                            errorMessage =
                                                if (upBuses.isEmpty() && response.down?.activeBuses.isNullOrEmpty()) {
                                                    "No active buses are currently reporting live on route ${v1Route.routeNo.orEmpty()}."
                                                } else {
                                                    null
                                                },
                                        )
                                    }
                                    stalkerManager?.publishForegroundRouteDetails(v1Route.routeParentId, 0, response)
                                    upStops.firstOrNull()?.routeId?.let { loadWaypoints(it) }
                                    return@launch
                                }
                            }
                        }
                    }

                    if (parentId == null) {
                        val cached =
                            snapshotStore.findRouteSnapshotByRouteNo(routeNo)
                                ?: snapshotStore.findMatchingRouteSnapshots(routeNo).firstOrNull()
                        if (cached != null) {
                            loadCachedRoute(cached.first, cached.second)
                        } else {
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    selectedRoute = null,
                                    errorMessage = "Route identifier not found.",
                                )
                            }
                        }
                        return@launch
                    }

                    repository
                        .getRouteDetails(parentId)
                        .onSuccess { response ->
                            val upBuses =
                                response.up
                                    ?.activeBuses
                                    .orEmpty()
                                    .distinctBy { it.vehicleId ?: it.vehicleNumber }
                            val upStops = response.up?.stops.orEmpty()
                            val now = System.currentTimeMillis()
                            val v1Selected =
                                if (fellBackFromV2) {
                                    route.copy(v2RouteId = null, v2ReverseRouteId = null)
                                } else {
                                    route
                                }
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    isRefreshing = false,
                                    selectedRoute = v1Selected,
                                    routeDetails = response,
                                    selectedDirection = 0,
                                    activeBuses = upBuses,
                                    stops = upStops,
                                    focusPosition = null,
                                    selectedBus = null,
                                    isOfflineSnapshot = false,
                                    snapshotCapturedAtMillis = null,
                                    lastCheckedAtMillis = now,
                                    refreshError = null,
                                    dataSourceLabel = if (fellBackFromV2) "Fallback · v1" else null,
                                    errorMessage =
                                        if (upBuses.isEmpty() && response.down?.activeBuses.isNullOrEmpty()) {
                                            "No active buses are currently reporting live on route ${route.routeNo.orEmpty()}."
                                        } else {
                                            null
                                        },
                                )
                            }
                            stalkerManager?.publishForegroundRouteDetails(parentId, 0, response)
                            val rId = upStops.firstOrNull()?.routeId
                            if (rId != null) {
                                loadWaypoints(rId)
                            } else {
                                _uiState.update { it.copy(routeWaypoints = emptyList()) }
                            }
                        }.onFailure { error ->
                            val cached =
                                snapshotStore.findRouteSnapshot(parentId)
                                    ?: snapshotStore.findRouteSnapshotByRouteNo(routeNo)
                                    ?: snapshotStore.findMatchingRouteSnapshots(routeNo).firstOrNull()
                            if (cached != null) {
                                loadCachedRoute(cached.first, cached.second)
                            } else {
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        selectedRoute = null,
                                        errorMessage = error.apiMessageOr("Failed to load route details. Please retry."),
                                    )
                                }
                            }
                        }
                }
        }

        fun refreshRoute() {
            val current = _uiState.value
            if (current.isRefreshing || current.isLoading || current.routeDetails == null) return
            val route = current.selectedRoute ?: RouteSearchItem(current.searchQuery, null)
            val routeNo = route.routeNo?.takeIf { it.isNotBlank() } ?: current.searchQuery.trim()
            if (routeNo.isBlank() && route.routeParentId == null) return

            _uiState.update {
                it.copy(
                    isRefreshing = true,
                    refreshError = null,
                )
            }

            routeLoadJob?.cancel()
            routeLoadJob =
                viewModelScope.launch {
                    if (!isNetworkAvailable()) {
                        _uiState.update {
                            it.copy(
                                isRefreshing = false,
                                refreshError =
                                    if (it.isOfflineSnapshot) {
                                        "Still offline · showing saved snapshot"
                                    } else {
                                        "You are offline · tap to retry"
                                    },
                            )
                        }
                        return@launch
                    }

                    val v2Bundle = activeV2Bundle
                    if (v2Bundle != null && v2Repository != null) {
                        val direction = _uiState.value.selectedDirection
                        val targetRouteId = if (direction == 0) v2Bundle.upRouteId else v2Bundle.downRouteId
                        val serviceType = if (direction == 0) v2Bundle.upServiceType else v2Bundle.downServiceType
                        val alternateIds = if (direction == 0) v2Bundle.upAlternateIds else v2Bundle.downAlternateIds
                        if (targetRouteId != null) {
                            val activeTarget = stalkerManager?.getCurrentTarget() as? StalkerTarget.Route
                            val stalkerParentId = _uiState.value.selectedRoute?.routeParentId
                            if (activeTarget != null &&
                                stalkerParentId != null &&
                                activeTarget.routeParentId == stalkerParentId &&
                                activeTarget.direction == direction
                            ) {
                                launch {
                                    repository.getRouteDetails(stalkerParentId).onSuccess { v1Resp ->
                                        stalkerManager.publishForegroundRouteDetails(stalkerParentId, direction, v1Resp)
                                    }
                                }
                            }
                            if (_uiState.value.selectedStopKey != null) {
                                refreshSelectedStopEta()
                            }
                            v2Repository
                                .refreshLiveBuses(targetRouteId, serviceType, alternateIds)
                                .onSuccess { buses ->
                                    applyLiveBusesUpdate(buses, System.currentTimeMillis(), null)
                                }.onFailure { error ->
                                    _uiState.update {
                                        it.copy(
                                            isRefreshing = false,
                                            refreshError = error.apiMessageOr("Couldn't refresh · tap to retry"),
                                        )
                                    }
                                }
                        } else {
                            _uiState.update { it.copy(isRefreshing = false) }
                        }
                        return@launch
                    }

                    var resolvedRoute = route
                    var parentId = route.routeParentId
                    if (parentId == null) {
                        val searchResult = repository.searchRoute(routeNo)
                        if (searchResult.isFailure) {
                            val err = searchResult.exceptionOrNull()
                            _uiState.update {
                                it.copy(
                                    isRefreshing = false,
                                    refreshError =
                                        if (it.isOfflineSnapshot) {
                                            "Still offline · showing saved snapshot"
                                        } else {
                                            err?.apiMessageOr("Couldn't refresh · tap to retry") ?: "Couldn't refresh · tap to retry"
                                        },
                                )
                            }
                            return@launch
                        }
                        val matches = searchResult.getOrNull().orEmpty()
                        val exact =
                            matches.firstOrNull { it.routeNo.equals(routeNo, ignoreCase = true) }
                                ?: matches.firstOrNull()
                        parentId = exact?.routeParentId
                        if (exact != null && parentId != null) {
                            resolvedRoute = exact
                        }
                    }

                    if (parentId == null) {
                        _uiState.update {
                            it.copy(
                                isRefreshing = false,
                                refreshError = "Route identifier not found.",
                            )
                        }
                        return@launch
                    }

                    repository
                        .getRouteDetails(parentId)
                        .onSuccess { response ->
                            val direction = _uiState.value.selectedDirection
                            val dirData = if (direction == 0) response.up else response.down
                            val buses = dirData?.activeBuses.orEmpty().distinctBy { it.vehicleId ?: it.vehicleNumber }
                            val stops = dirData?.stops.orEmpty()
                            val previousSelectedBus = _uiState.value.selectedBus
                            val updatedSelectedBus =
                                previousSelectedBus?.let { prev ->
                                    buses.firstOrNull { bus ->
                                        (prev.vehicleId != null && bus.vehicleId == prev.vehicleId) ||
                                            (!prev.vehicleNumber.isNullOrBlank() && bus.vehicleNumber == prev.vehicleNumber)
                                    }
                                }
                            val updatedFocus =
                                updatedSelectedBus?.let { bus ->
                                    if (bus.centerLat != null && bus.centerLong != null) {
                                        LatLng(bus.centerLat, bus.centerLong)
                                    } else {
                                        null
                                    }
                                }
                            val now = System.currentTimeMillis()
                            _uiState.update {
                                it.copy(
                                    isRefreshing = false,
                                    selectedRoute = resolvedRoute,
                                    routeDetails = response,
                                    activeBuses = buses,
                                    stops = stops,
                                    selectedBus = updatedSelectedBus,
                                    focusPosition = if (updatedSelectedBus != null) updatedFocus else it.focusPosition,
                                    isOfflineSnapshot = false,
                                    snapshotCapturedAtMillis = null,
                                    lastCheckedAtMillis = now,
                                    refreshError = null,
                                    errorMessage = null,
                                )
                            }
                            stalkerManager?.publishForegroundRouteDetails(parentId, direction, response)
                            val rId = stops.firstOrNull()?.routeId
                            if (rId != null && _uiState.value.routeWaypoints.isEmpty()) {
                                loadWaypoints(rId)
                            }
                        }.onFailure { error ->
                            _uiState.update {
                                it.copy(
                                    isRefreshing = false,
                                    refreshError =
                                        if (it.isOfflineSnapshot) {
                                            "Still offline · showing saved snapshot"
                                        } else {
                                            error.apiMessageOr("Couldn't refresh · tap to retry")
                                        },
                                )
                            }
                        }
                }
        }

        fun setDirection(direction: Int) {
            val details = _uiState.value.routeDetails ?: return
            val dirData = if (direction == 0) details.up else details.down
            val buses = dirData?.activeBuses.orEmpty().distinctBy { it.vehicleId ?: it.vehicleNumber }
            val stops = dirData?.stops.orEmpty()
            val v2Bundle = activeV2Bundle
            val isOffline = _uiState.value.isOfflineSnapshot
            val v2Waypoints =
                if (v2Bundle != null) {
                    if (direction == 0) v2Bundle.upWaypoints else v2Bundle.downWaypoints
                } else if (isOffline) {
                    if (direction == 0) cachedUpWaypoints else cachedDownWaypoints
                } else {
                    emptyList()
                }
            stopEtaJob?.cancel()
            stopEtaJob = null
            _uiState.update {
                it.copy(
                    selectedDirection = direction,
                    activeBuses = buses,
                    stops = stops,
                    routeWaypoints = if (v2Bundle != null || isOffline) v2Waypoints else emptyList(),
                    focusPosition = null,
                    selectedBus = null,
                    selectedStop = null,
                    selectedStopKey = null,
                    isLoadingStopEta = false,
                    stopEtaItems = emptyList(),
                    stopEtaPassedOnly = false,
                    stopEtaError = null,
                )
            }
            if (v2Bundle != null) {
                startV2LiveStreamIfNeeded()
                return
            }
            if (isOffline) {
                return
            }
            val parentId = _uiState.value.selectedRoute?.routeParentId
            if (parentId != null && !_uiState.value.isOfflineSnapshot) {
                stalkerManager?.publishForegroundRouteDetails(parentId, direction, details)
            }
            val rId = stops.firstOrNull()?.routeId
            if (rId != null) {
                loadWaypoints(rId)
            }
        }

        private fun applyV2Bundle(
            route: RouteSearchItem,
            bundle: V2RouteDetailsBundle,
            isInitialLoad: Boolean,
        ) {
            activeV2Bundle = bundle
            if (isInitialLoad) {
                stopEtaJob?.cancel()
                stopEtaJob = null
            }
            val direction = if (isInitialLoad) 0 else _uiState.value.selectedDirection
            val dirData = if (direction == 0) bundle.routeDetails.up else bundle.routeDetails.down
            val buses = dirData?.activeBuses.orEmpty().distinctBy { it.vehicleNumber ?: it.vehicleId }
            val stops = dirData?.stops.orEmpty()
            val waypoints = if (direction == 0) bundle.upWaypoints else bundle.downWaypoints
            val routeNo = route.routeNo.orEmpty()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    selectedRoute = route,
                    routeDetails = bundle.routeDetails,
                    selectedDirection = direction,
                    activeBuses = buses,
                    stops = stops,
                    routeWaypoints = waypoints,
                    focusPosition = null,
                    selectedBus = null,
                    selectedStop = if (isInitialLoad) null else it.selectedStop,
                    selectedStopKey = if (isInitialLoad) null else it.selectedStopKey,
                    isLoadingStopEta = if (isInitialLoad) false else it.isLoadingStopEta,
                    stopEtaItems = if (isInitialLoad) emptyList() else it.stopEtaItems,
                    stopEtaPassedOnly = if (isInitialLoad) false else it.stopEtaPassedOnly,
                    stopEtaError = if (isInitialLoad) null else it.stopEtaError,
                    isOfflineSnapshot = false,
                    snapshotCapturedAtMillis = null,
                    lastCheckedAtMillis = System.currentTimeMillis(),
                    refreshError = null,
                    dataSourceLabel = null,
                    errorMessage =
                        if (buses.isEmpty() &&
                            bundle.routeDetails.down
                                ?.activeBuses
                                .isNullOrEmpty()
                        ) {
                            "No active buses are currently reporting live on route $routeNo."
                        } else {
                            null
                        },
                )
            }
            if (routeNo.isNotBlank()) {
                resolveV1ParentIdAndGeometry(route, bundle)
            }
            startV2LiveStreamIfNeeded()
        }

        private fun resolveV1ParentIdAndGeometry(
            route: RouteSearchItem,
            bundle: V2RouteDetailsBundle,
        ) {
            val routeNo = route.routeNo.orEmpty()
            val v2Id = route.v2RouteId ?: return
            v1StalkerResolveJob?.cancel()
            v1StalkerResolveJob =
                viewModelScope.launch {
                    val parentId =
                        route.routeParentId ?: repository
                            .searchRoute(routeNo)
                            .getOrNull()
                            .orEmpty()
                            .firstOrNull { it.routeNo.equals(routeNo, ignoreCase = true) }
                            ?.routeParentId
                            ?: return@launch

                    _uiState.update { state ->
                        if (state.selectedRoute?.v2RouteId == v2Id && state.selectedRoute.routeParentId == null) {
                            state.copy(selectedRoute = state.selectedRoute.copy(routeParentId = parentId))
                        } else {
                            state
                        }
                    }

                    val upStops =
                        toLatLngList(
                            bundle.routeDetails.up
                                ?.stops
                                .orEmpty(),
                        )
                    val downStops =
                        toLatLngList(
                            bundle.routeDetails.down
                                ?.stops
                                .orEmpty(),
                        )
                    val upNeedsUpgrade = RouteGeometrySanitizer.hasGeometryAnomaly(bundle.upWaypoints, upStops)
                    val downNeedsUpgrade =
                        bundle.downRouteId != null &&
                            RouteGeometrySanitizer.hasGeometryAnomaly(bundle.downWaypoints, downStops)
                    if (!upNeedsUpgrade && !downNeedsUpgrade) return@launch

                    val v1Details = repository.getRouteDetails(parentId).getOrNull() ?: return@launch
                    val candidates = listOfNotNull(v1Details.up, v1Details.down)

                    if (upNeedsUpgrade) {
                        tryUpgradeDirectionGeometry(
                            bundle = bundle,
                            direction = 0,
                            currentPoints = bundle.upWaypoints,
                            targetStops = upStops,
                            v1Directions = candidates,
                        )
                    }
                    if (downNeedsUpgrade) {
                        tryUpgradeDirectionGeometry(
                            bundle = bundle,
                            direction = 1,
                            currentPoints = bundle.downWaypoints,
                            targetStops = downStops,
                            v1Directions = candidates,
                        )
                    }
                }
        }

        private suspend fun tryUpgradeDirectionGeometry(
            bundle: V2RouteDetailsBundle,
            direction: Int,
            currentPoints: List<LatLng>,
            targetStops: List<LatLng>,
            v1Directions: List<RouteDirectionData>,
        ) {
            if (targetStops.size < 2) return
            val matchedDir =
                v1Directions
                    .filter { v1Dir ->
                        val v1Stops = toLatLngList(v1Dir.stops.orEmpty())
                        v1Stops.size >= 2 &&
                            EtaParser.distanceMeters(v1Stops.first(), targetStops.first()) <= DIRECTION_MATCH_TOLERANCE_METERS &&
                            EtaParser.distanceMeters(v1Stops.last(), targetStops.last()) <= DIRECTION_MATCH_TOLERANCE_METERS
                    }.minByOrNull { kotlin.math.abs(it.stops.orEmpty().size - targetStops.size) } ?: return
            val v1RouteId = matchedDir.stops?.firstOrNull()?.routeId ?: return
            val v1Waypoints = repository.getRouteWaypoints(v1RouteId).getOrNull() ?: return
            if (!RouteGeometrySanitizer.isCleanerGeometry(v1Waypoints, currentPoints, targetStops)) return
            val currentBundle = activeV2Bundle ?: return
            if (currentBundle.upRouteId != bundle.upRouteId || currentBundle.downRouteId != bundle.downRouteId) return
            activeV2Bundle =
                if (direction == 0) {
                    currentBundle.copy(upWaypoints = v1Waypoints)
                } else {
                    currentBundle.copy(downWaypoints = v1Waypoints)
                }
            if (_uiState.value.selectedDirection == direction && !_uiState.value.isOfflineSnapshot) {
                _uiState.update { it.copy(routeWaypoints = v1Waypoints) }
            }
        }

        private fun toLatLngList(stops: List<RouteStopDetail>): List<LatLng> =
            stops.mapNotNull { stop ->
                val lat = stop.centerLat
                val lon = stop.centerLong
                if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                    LatLng(lat, lon)
                } else {
                    null
                }
            }

        private fun applyLiveBusesUpdate(
            buses: List<ActiveBusItem>,
            now: Long,
            sourceLabel: String?,
        ) {
            val deduped = buses.distinctBy { it.vehicleId ?: it.vehicleNumber }
            val currentDirection = _uiState.value.selectedDirection
            val existingBundle = activeV2Bundle
            val updatedDetails =
                if (existingBundle != null) {
                    val prevDetails = existingBundle.routeDetails
                    val nextDetails =
                        if (currentDirection == 0) {
                            prevDetails.copy(up = prevDetails.up?.copy(activeBuses = deduped))
                        } else {
                            prevDetails.copy(down = prevDetails.down?.copy(activeBuses = deduped))
                        }
                    activeV2Bundle = existingBundle.copy(routeDetails = nextDetails)
                    nextDetails
                } else {
                    null
                }
            val previousSelectedBus = _uiState.value.selectedBus
            val updatedSelectedBus =
                previousSelectedBus?.let { prev ->
                    deduped.firstOrNull { bus ->
                        (prev.vehicleId != null && bus.vehicleId == prev.vehicleId) ||
                            (!prev.vehicleNumber.isNullOrBlank() && bus.vehicleNumber == prev.vehicleNumber)
                    }
                }
            val updatedFocus =
                updatedSelectedBus?.let { bus ->
                    if (bus.centerLat != null && bus.centerLong != null) {
                        LatLng(bus.centerLat, bus.centerLong)
                    } else {
                        null
                    }
                }
            _uiState.update {
                it.copy(
                    isRefreshing = false,
                    routeDetails = updatedDetails ?: it.routeDetails,
                    activeBuses = deduped,
                    selectedBus = updatedSelectedBus,
                    focusPosition = if (updatedSelectedBus != null) updatedFocus else it.focusPosition,
                    lastCheckedAtMillis = now,
                    refreshError = null,
                    errorMessage = null,
                    dataSourceLabel = sourceLabel,
                )
            }
        }

        private fun startV2LiveStreamIfNeeded() {
            liveSocketJob?.cancel()
            liveSocketJob = null
            val bundle = activeV2Bundle ?: return
            val repo = v2Repository ?: return
            if (!isScreenActive || _uiState.value.isOfflineSnapshot) return
            val direction = _uiState.value.selectedDirection
            val targetRouteId = (if (direction == 0) bundle.upRouteId else bundle.downRouteId) ?: return
            val alternateIds = if (direction == 0) bundle.upAlternateIds else bundle.downAlternateIds
            val serviceType = if (direction == 0) bundle.upServiceType else bundle.downServiceType
            liveSocketJob =
                viewModelScope.launch {
                    repo.observeLiveBuses(targetRouteId, serviceType, alternateIds).collect { buses ->
                        if (activeV2Bundle?.upRouteId == bundle.upRouteId &&
                            activeV2Bundle?.downRouteId == bundle.downRouteId &&
                            _uiState.value.selectedDirection == direction
                        ) {
                            applyLiveBusesUpdate(buses, System.currentTimeMillis(), null)
                        }
                    }
                }
        }

        private fun applyServiceRouteUpdate(
            response: RouteDetailsResponse,
            direction: Int,
            now: Long,
        ) {
            val dirData = if (direction == 0) response.up else response.down
            val buses = dirData?.activeBuses.orEmpty().distinctBy { it.vehicleId ?: it.vehicleNumber }
            val stops = dirData?.stops.orEmpty()
            val previousSelectedBus = _uiState.value.selectedBus
            val updatedSelectedBus =
                previousSelectedBus?.let { prev ->
                    buses.firstOrNull { bus ->
                        (prev.vehicleId != null && bus.vehicleId == prev.vehicleId) ||
                            (!prev.vehicleNumber.isNullOrBlank() && bus.vehicleNumber == prev.vehicleNumber)
                    }
                }
            val updatedFocus =
                updatedSelectedBus?.let { bus ->
                    if (bus.centerLat != null && bus.centerLong != null) {
                        LatLng(bus.centerLat, bus.centerLong)
                    } else {
                        null
                    }
                }
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    routeDetails = response,
                    activeBuses = buses,
                    stops = if (stops.isNotEmpty()) stops else it.stops,
                    selectedBus = updatedSelectedBus,
                    focusPosition = if (updatedSelectedBus != null) updatedFocus else it.focusPosition,
                    lastCheckedAtMillis = now,
                    refreshError = null,
                )
            }
        }

        private fun loadWaypoints(routeId: Int) {
            waypointJob?.cancel()
            waypointJob =
                viewModelScope.launch {
                    repository
                        .getRouteWaypoints(routeId)
                        .onSuccess { waypoints ->
                            _uiState.update { it.copy(routeWaypoints = waypoints) }
                        }.onFailure {
                            _uiState.update { it.copy(routeWaypoints = emptyList()) }
                        }
                }
        }

        fun selectBus(bus: ActiveBusItem) {
            stopEtaJob?.cancel()
            stopEtaJob = null
            val pos =
                if (bus.centerLat != null && bus.centerLong != null) {
                    LatLng(bus.centerLat, bus.centerLong)
                } else {
                    null
                }
            _uiState.update {
                it.copy(
                    selectedBus = bus,
                    selectedStop = null,
                    selectedStopKey = null,
                    isLoadingStopEta = false,
                    stopEtaItems = emptyList(),
                    stopEtaPassedOnly = false,
                    stopEtaError = null,
                    focusPosition = pos,
                )
            }
        }

        fun clearSelectedBus() {
            _uiState.update { it.copy(selectedBus = null) }
        }

        fun selectStop(
            stop: RouteStopDetail,
            stopKey: String,
        ) {
            stopEtaJob?.cancel()
            stopEtaJob = null
            val state = _uiState.value
            val v2StopId = stop.v2StopId
            val v2Bundle = activeV2Bundle
            val v2Repo = v2Repository
            val direction = state.selectedDirection
            val targetRouteId = if (direction == 0) v2Bundle?.upRouteId else v2Bundle?.downRouteId
            val alternateIds = if (direction == 0) v2Bundle?.upAlternateIds.orEmpty() else v2Bundle?.downAlternateIds.orEmpty()
            val canFetchLive = !state.isOfflineSnapshot && v2StopId != null && targetRouteId != null && v2Repo != null

            _uiState.update {
                it.copy(
                    selectedBus = null,
                    selectedStop = stop,
                    selectedStopKey = stopKey,
                    isLoadingStopEta = canFetchLive,
                    stopEtaItems = emptyList(),
                    stopEtaPassedOnly = false,
                    stopEtaError = null,
                )
            }

            if (state.isOfflineSnapshot || v2StopId == null || targetRouteId == null || v2Repo == null) return

            stopEtaJob =
                viewModelScope.launch {
                    if (!isNetworkAvailable()) {
                        _uiState.update {
                            if (it.selectedStopKey != stopKey) return@update it
                            it.copy(
                                isLoadingStopEta = false,
                                stopEtaError = "You are offline · tap Retry",
                            )
                        }
                        return@launch
                    }
                    v2Repo
                        .fetchStopEtas(v2StopId, targetRouteId, alternateIds)
                        .onSuccess { result ->
                            _uiState.update {
                                if (it.selectedStopKey != stopKey) return@update it
                                it.copy(
                                    isLoadingStopEta = false,
                                    stopEtaItems = result.upcoming,
                                    stopEtaPassedOnly = result.hasPassedOnly,
                                    stopEtaError = null,
                                )
                            }
                        }.onFailure { error ->
                            _uiState.update {
                                if (it.selectedStopKey != stopKey) return@update it
                                it.copy(
                                    isLoadingStopEta = false,
                                    stopEtaError = error.apiMessageOr("Couldn't fetch stop ETA"),
                                )
                            }
                        }
                }
        }

        fun refreshSelectedStopEta() {
            val state = _uiState.value
            val stop = state.selectedStop ?: return
            val key = state.selectedStopKey ?: return
            selectStop(stop, key)
        }

        fun clearSelectedStop() {
            stopEtaJob?.cancel()
            stopEtaJob = null
            _uiState.update {
                it.copy(
                    selectedStop = null,
                    selectedStopKey = null,
                    isLoadingStopEta = false,
                    stopEtaItems = emptyList(),
                    stopEtaPassedOnly = false,
                    stopEtaError = null,
                )
            }
        }

        fun loadCachedRoute(
            presetSnapshot: PresetSnapshot,
            cachedRoute: CachedRouteSnapshot,
        ) {
            val upBuses =
                cachedRoute.routeDetails.up
                    ?.activeBuses
                    .orEmpty()
                    .distinctBy { it.vehicleId ?: it.vehicleNumber }
            val upStops =
                cachedRoute.routeDetails.up
                    ?.stops
                    .orEmpty()
            val upWps =
                RouteGeometrySanitizer.sanitizeWaypoints(
                    cachedRoute.waypoints.orEmpty().map { wp -> wp.toLatLng() },
                )
            val downWps =
                RouteGeometrySanitizer.sanitizeWaypoints(
                    cachedRoute.downWaypoints.orEmpty().map { wp -> wp.toLatLng() },
                )
            stopEtaJob?.cancel()
            stopEtaJob = null
            cachedUpWaypoints = upWps
            cachedDownWaypoints = downWps
            _uiState.update {
                val resolvedSelected =
                    it.selectedRoute?.copy(
                        routeParentId = it.selectedRoute.routeParentId ?: cachedRoute.routeParentId,
                        v2RouteId = it.selectedRoute.v2RouteId ?: cachedRoute.v2RouteId,
                        v2ReverseRouteId = it.selectedRoute.v2ReverseRouteId ?: cachedRoute.v2ReverseRouteId,
                    ) ?: RouteSearchItem(
                        routeNo = cachedRoute.routeNo,
                        routeParentId = cachedRoute.routeParentId,
                        v2RouteId = cachedRoute.v2RouteId,
                        v2ReverseRouteId = cachedRoute.v2ReverseRouteId,
                    )
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    selectedRoute = resolvedSelected,
                    routeDetails = cachedRoute.routeDetails,
                    selectedDirection = 0,
                    activeBuses = upBuses,
                    stops = upStops,
                    routeWaypoints = upWps,
                    isOfflineSnapshot = true,
                    snapshotCapturedAtMillis = presetSnapshot.capturedAtMillis,
                    lastCheckedAtMillis = null,
                    refreshError = null,
                    focusPosition = null,
                    selectedBus = null,
                    selectedStop = null,
                    selectedStopKey = null,
                    isLoadingStopEta = false,
                    stopEtaItems = emptyList(),
                    stopEtaPassedOnly = false,
                    stopEtaError = null,
                    errorMessage = null,
                )
            }
        }

        fun setViewMode(mode: Int) {
            _uiState.update { it.copy(viewMode = mode) }
        }

        fun resetSearch() {
            routeLoadJob?.cancel()
            waypointJob?.cancel()
            liveSocketJob?.cancel()
            liveSocketJob = null
            v1StalkerResolveJob?.cancel()
            v1StalkerResolveJob = null
            stopEtaJob?.cancel()
            stopEtaJob = null
            activeV2Bundle = null
            cachedUpWaypoints = emptyList()
            cachedDownWaypoints = emptyList()
            _uiState.update {
                it.copy(
                    selectedRoute = null,
                    routeDetails = null,
                    activeBuses = emptyList(),
                    stops = emptyList(),
                    selectedBus = null,
                    selectedStop = null,
                    selectedStopKey = null,
                    isLoadingStopEta = false,
                    stopEtaItems = emptyList(),
                    stopEtaPassedOnly = false,
                    stopEtaError = null,
                    focusPosition = null,
                    errorMessage = null,
                    refreshError = null,
                    lastCheckedAtMillis = null,
                    routeWaypoints = emptyList(),
                    isLoading = false,
                    isRefreshing = false,
                    isOfflineSnapshot = false,
                    snapshotCapturedAtMillis = null,
                    viewMode = 1,
                    dataSourceLabel = null,
                )
            }
        }

        private fun isNetworkAvailable(): Boolean {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val net = cm.activeNetwork ?: return false
            val act = cm.getNetworkCapabilities(net) ?: return false
            return act.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }

        companion object {
            private const val DIRECTION_MATCH_TOLERANCE_METERS = 800.0
        }
    }
