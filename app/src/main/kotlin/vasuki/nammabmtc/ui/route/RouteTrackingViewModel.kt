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
import vasuki.nammabmtc.data.model.ActiveBusItem
import vasuki.nammabmtc.data.model.RouteDetailsResponse
import vasuki.nammabmtc.data.model.RouteSearchItem
import vasuki.nammabmtc.data.model.RouteStopDetail
import vasuki.nammabmtc.data.repository.BmtcRepository
import vasuki.nammabmtc.data.repository.RecentSearchesRepository
import vasuki.nammabmtc.data.repository.RecentRouteItem
import vasuki.nammabmtc.data.repository.PresetsRepository
import vasuki.nammabmtc.data.cache.PresetSnapshotStore
import vasuki.nammabmtc.data.model.CachedRouteSnapshot
import vasuki.nammabmtc.data.model.PresetSnapshot
import vasuki.nammabmtc.data.stalker.StalkerManager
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
    val focusPosition: LatLng? = null,
    val routeWaypoints: List<LatLng> = emptyList(),
    val recentSearches: List<RecentRouteItem> = emptyList(),
    val isOfflineSnapshot: Boolean = false,
    val snapshotCapturedAtMillis: Long? = null,
    val viewMode: Int = 1
)
class RouteTrackingViewModel @JvmOverloads constructor(
    application: Application,
    private val repository: BmtcRepository = vasuki.nammabmtc.AppContainer.get(application).bmtcRepository,
    private val snapshotStore: PresetSnapshotStore = vasuki.nammabmtc.AppContainer.get(application).snapshotStore,
    private val presetsRepository: PresetsRepository = vasuki.nammabmtc.AppContainer.get(application).presetsRepository,
    private val stalkerManager: StalkerManager? = vasuki.nammabmtc.AppContainer.get(application).stalkerManager
) : AndroidViewModel(application) {

    private val recentRepo = RecentSearchesRepository(application)
    private val _uiState = MutableStateFlow(RouteTrackingUiState())
    val uiState: StateFlow<RouteTrackingUiState> = _uiState.asStateFlow()
    private var routeLoadJob: Job? = null
    private var waypointJob: Job? = null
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
                            val updatedBus = current.activeBuses[idx].copy(
                                centerLat = lat,
                                centerLong = lon,
                                lastRefreshOn = live.lastRefreshOn ?: current.activeBuses[idx].lastRefreshOn,
                                lastReceivedDateTimeFlag = live.lastReceivedDateTimeFlag ?: current.activeBuses[idx].lastReceivedDateTimeFlag
                            )
                            val updatedBuses = current.activeBuses.toMutableList().apply { set(idx, updatedBus) }
                            val updatedSelected = if (current.selectedBus?.vehicleId == update.vehicleId) {
                                updatedBus
                            } else {
                                current.selectedBus
                            }
                            _uiState.update {
                                it.copy(
                                    activeBuses = updatedBuses,
                                    selectedBus = updatedSelected,
                                    lastCheckedAtMillis = update.timestampMillis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    fun loadRecents() {
        val presetRouteKeys = presetsRepository.presets.value
            .flatMap { it.routes }
            .map { it.routeNo.trim().replace("-", "").replace(" ", "").uppercase() }
            .toSet()

        val filtered = recentRepo.getRecentRoutes().filterNot { item ->
            val clean = item.routeNo.trim().replace("-", "").replace(" ", "").uppercase()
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
        _uiState.update {
            it.copy(
                searchQuery = query,
                isLoading = true,
                isRefreshing = false,
                errorMessage = null,
                refreshError = null,
                lastCheckedAtMillis = null,
                selectedRoute = null,
                routeDetails = null
            )
        }

        routeLoadJob = viewModelScope.launch {
            if (!isNetworkAvailable()) {
                val cached = snapshotStore.findRouteSnapshotByRouteNo(query)
                if (cached != null) {
                    loadCachedRoute(cached.first, cached.second)
                } else {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = "You are offline and no snapshot exists for route \"$query\".",
                            matchedRoutes = emptyList()
                        )
                    }
                }
                return@launch
            }

            repository.searchRoute(query)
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
                                        selectedRoute = null
                                    )
                                }
                            } else {
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        errorMessage = "Route \"$query\" not found. Check route number.",
                                        matchedRoutes = emptyList()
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
                                selectedRoute = null
                            )
                        }
                    }
                }
                .onFailure { error ->
                    val cached = snapshotStore.findRouteSnapshotByRouteNo(query)
                        ?: snapshotStore.findMatchingRouteSnapshots(query).firstOrNull()
                    if (cached != null) {
                        loadCachedRoute(cached.first, cached.second)
                    } else {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = error.apiMessageOr(
                                    "Unable to connect to BMTC route servers. Please retry."
                                ),
                                matchedRoutes = emptyList()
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
        _uiState.update {
            it.copy(
                selectedRoute = route,
                isLoading = true,
                isRefreshing = false,
                errorMessage = null,
                refreshError = null,
                lastCheckedAtMillis = null,
                routeWaypoints = emptyList()
            )
        }

        routeLoadJob = viewModelScope.launch {
            if (!isNetworkAvailable()) {
                val cached = (parentId?.let { snapshotStore.findRouteSnapshot(it) })
                    ?: snapshotStore.findMatchingRouteSnapshots(routeNo).firstOrNull()
                if (cached != null) {
                    loadCachedRoute(cached.first, cached.second)
                } else {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            selectedRoute = null,
                            errorMessage = "You are offline and no snapshot exists for route \"$routeNo\"."
                        )
                    }
                }
                return@launch
            }

            if (parentId == null) {
                val cached = snapshotStore.findRouteSnapshotByRouteNo(routeNo)
                    ?: snapshotStore.findMatchingRouteSnapshots(routeNo).firstOrNull()
                if (cached != null) {
                    loadCachedRoute(cached.first, cached.second)
                } else {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            selectedRoute = null,
                            errorMessage = "Route identifier not found."
                        )
                    }
                }
                return@launch
            }

            repository.getRouteDetails(parentId)
                .onSuccess { response ->
                    val upBuses = response.up?.activeBuses.orEmpty().distinctBy { it.vehicleId ?: it.vehicleNumber }
                    val upStops = response.up?.stops.orEmpty()
                    val now = System.currentTimeMillis()
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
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
                            errorMessage = if (upBuses.isEmpty() && response.down?.activeBuses.isNullOrEmpty()) {
                                "No active buses are currently reporting live on route ${route.routeNo.orEmpty()}."
                            } else null
                        )
                    }
                    stalkerManager?.publishForegroundRouteDetails(parentId, 0, response)
                    val rId = upStops.firstOrNull()?.routeId
                    if (rId != null) {
                        loadWaypoints(rId)
                    } else {
                        _uiState.update { it.copy(routeWaypoints = emptyList()) }
                    }
                }
                .onFailure { error ->
                    val cached = snapshotStore.findRouteSnapshot(parentId)
                        ?: snapshotStore.findRouteSnapshotByRouteNo(routeNo)
                        ?: snapshotStore.findMatchingRouteSnapshots(routeNo).firstOrNull()
                    if (cached != null) {
                        loadCachedRoute(cached.first, cached.second)
                    } else {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                selectedRoute = null,
                                errorMessage = error.apiMessageOr("Failed to load route details. Please retry.")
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
                refreshError = null
            )
        }

        routeLoadJob?.cancel()
        routeLoadJob = viewModelScope.launch {
            if (!isNetworkAvailable()) {
                _uiState.update {
                    it.copy(
                        isRefreshing = false,
                        refreshError = if (it.isOfflineSnapshot) {
                            "Still offline · showing saved snapshot"
                        } else {
                            "You are offline · tap to retry"
                        }
                    )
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
                            refreshError = if (it.isOfflineSnapshot) {
                                "Still offline · showing saved snapshot"
                            } else {
                                err?.apiMessageOr("Couldn't refresh · tap to retry") ?: "Couldn't refresh · tap to retry"
                            }
                        )
                    }
                    return@launch
                }
                val matches = searchResult.getOrNull().orEmpty()
                val exact = matches.firstOrNull { it.routeNo.equals(routeNo, ignoreCase = true) }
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
                        refreshError = "Route identifier not found."
                    )
                }
                return@launch
            }

            repository.getRouteDetails(parentId)
                .onSuccess { response ->
                    val direction = _uiState.value.selectedDirection
                    val dirData = if (direction == 0) response.up else response.down
                    val buses = dirData?.activeBuses.orEmpty().distinctBy { it.vehicleId ?: it.vehicleNumber }
                    val stops = dirData?.stops.orEmpty()
                    val previousSelectedBus = _uiState.value.selectedBus
                    val updatedSelectedBus = previousSelectedBus?.let { prev ->
                        buses.firstOrNull { bus ->
                            (prev.vehicleId != null && bus.vehicleId == prev.vehicleId) ||
                                (!prev.vehicleNumber.isNullOrBlank() && bus.vehicleNumber == prev.vehicleNumber)
                        }
                    }
                    val updatedFocus = updatedSelectedBus?.let { bus ->
                        if (bus.centerLat != null && bus.centerLong != null) {
                            LatLng(bus.centerLat, bus.centerLong)
                        } else null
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
                            errorMessage = null
                        )
                    }
                    stalkerManager?.publishForegroundRouteDetails(parentId, direction, response)
                    val rId = stops.firstOrNull()?.routeId
                    if (rId != null && _uiState.value.routeWaypoints.isEmpty()) {
                        loadWaypoints(rId)
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isRefreshing = false,
                            refreshError = if (it.isOfflineSnapshot) {
                                "Still offline · showing saved snapshot"
                            } else {
                                error.apiMessageOr("Couldn't refresh · tap to retry")
                            }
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
        _uiState.update {
            it.copy(
                selectedDirection = direction,
                activeBuses = buses,
                stops = stops,
                routeWaypoints = emptyList(),
                focusPosition = null,
                selectedBus = null
            )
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

    private fun applyServiceRouteUpdate(
        response: RouteDetailsResponse,
        direction: Int,
        now: Long
    ) {
        val dirData = if (direction == 0) response.up else response.down
        val buses = dirData?.activeBuses.orEmpty().distinctBy { it.vehicleId ?: it.vehicleNumber }
        val stops = dirData?.stops.orEmpty()
        val previousSelectedBus = _uiState.value.selectedBus
        val updatedSelectedBus = previousSelectedBus?.let { prev ->
            buses.firstOrNull { bus ->
                (prev.vehicleId != null && bus.vehicleId == prev.vehicleId) ||
                    (!prev.vehicleNumber.isNullOrBlank() && bus.vehicleNumber == prev.vehicleNumber)
            }
        }
        val updatedFocus = updatedSelectedBus?.let { bus ->
            if (bus.centerLat != null && bus.centerLong != null) {
                LatLng(bus.centerLat, bus.centerLong)
            } else null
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
                refreshError = null
            )
        }
    }

    private fun loadWaypoints(routeId: Int) {
        waypointJob?.cancel()
        waypointJob = viewModelScope.launch {
            repository.getRouteWaypoints(routeId)
                .onSuccess { waypoints ->
                    _uiState.update { it.copy(routeWaypoints = waypoints) }
                }
                .onFailure {
                    _uiState.update { it.copy(routeWaypoints = emptyList()) }
                }
        }
    }

    fun selectBus(bus: ActiveBusItem) {
        val pos = if (bus.centerLat != null && bus.centerLong != null) {
            LatLng(bus.centerLat, bus.centerLong)
        } else null
        _uiState.update {
            it.copy(
                selectedBus = bus,
                focusPosition = pos
            )
        }
    }

    fun clearSelectedBus() {
        _uiState.update { it.copy(selectedBus = null) }
    }

    fun loadCachedRoute(presetSnapshot: PresetSnapshot, cachedRoute: CachedRouteSnapshot) {
        val upBuses = cachedRoute.routeDetails.up?.activeBuses.orEmpty().distinctBy { it.vehicleId ?: it.vehicleNumber }
        val upStops = cachedRoute.routeDetails.up?.stops.orEmpty()
        _uiState.update {
            it.copy(
                isLoading = false,
                isRefreshing = false,
                selectedRoute = it.selectedRoute ?: RouteSearchItem(cachedRoute.routeNo, cachedRoute.routeParentId),
                routeDetails = cachedRoute.routeDetails,
                selectedDirection = 0,
                activeBuses = upBuses,
                stops = upStops,
                routeWaypoints = RouteGeometrySanitizer.sanitizeWaypoints(
                    cachedRoute.waypoints.map { wp -> wp.toLatLng() }
                ),
                isOfflineSnapshot = true,
                snapshotCapturedAtMillis = presetSnapshot.capturedAtMillis,
                lastCheckedAtMillis = null,
                refreshError = null,
                focusPosition = null,
                selectedBus = null,
                errorMessage = null
            )
        }
    }

    fun setViewMode(mode: Int) {
        _uiState.update { it.copy(viewMode = mode) }
    }

    fun resetSearch() {
        routeLoadJob?.cancel()
        waypointJob?.cancel()
        _uiState.update {
            it.copy(
                selectedRoute = null,
                routeDetails = null,
                activeBuses = emptyList(),
                stops = emptyList(),
                selectedBus = null,
                focusPosition = null,
                errorMessage = null,
                refreshError = null,
                lastCheckedAtMillis = null,
                routeWaypoints = emptyList(),
                isLoading = false,
                isRefreshing = false,
                isOfflineSnapshot = false,
                snapshotCapturedAtMillis = null,
                viewMode = 1
            )
        }
    }
    private fun isNetworkAvailable(): Boolean {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val act = cm.getNetworkCapabilities(net) ?: return false
        return act.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
