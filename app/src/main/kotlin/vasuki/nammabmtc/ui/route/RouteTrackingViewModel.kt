package vasuki.nammabmtc.ui.route

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.maps.model.LatLng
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

data class RouteTrackingUiState(
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val matchedRoutes: List<RouteSearchItem> = emptyList(),
    val selectedRoute: RouteSearchItem? = null,
    val routeDetails: RouteDetailsResponse? = null,
    val selectedDirection: Int = 0,
    val activeBuses: List<ActiveBusItem> = emptyList(),
    val stops: List<RouteStopDetail> = emptyList(),
    val selectedBus: ActiveBusItem? = null,
    val focusPosition: LatLng? = null,
    val routeWaypoints: List<LatLng> = emptyList(),
    val recentSearches: List<String> = emptyList()
)

class RouteTrackingViewModel @JvmOverloads constructor(
    application: Application,
    private val repository: BmtcRepository = BmtcRepository()
) : AndroidViewModel(application) {

    private val recentRepo = RecentSearchesRepository(application)
    private val _uiState = MutableStateFlow(RouteTrackingUiState())
    val uiState: StateFlow<RouteTrackingUiState> = _uiState.asStateFlow()

    init {
        loadRecents()
    }

    fun loadRecents() {
        _uiState.update { it.copy(recentSearches = recentRepo.getRecentRoutes()) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query, errorMessage = null) }
    }

    fun searchRoute(queryOverride: String? = null) {
        val query = (queryOverride ?: _uiState.value.searchQuery).trim()
        if (query.isEmpty()) return

        _uiState.update { it.copy(searchQuery = query, isLoading = true, errorMessage = null) }

        viewModelScope.launch {
            repository.searchRoute(query)
                .onSuccess { routes ->
                    if (routes.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = "Route \"$query\" not found. Check route number.",
                                matchedRoutes = emptyList()
                            )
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

    fun selectRoute(route: RouteSearchItem) {
        val parentId = route.routeParentId ?: return
        val routeNo = route.routeNo.orEmpty()
        if (routeNo.isNotBlank()) {
            recentRepo.addRecentRoute(routeNo)
            loadRecents()
        }

        _uiState.update {
            it.copy(
                selectedRoute = route,
                isLoading = true,
                errorMessage = null
            )
        }

        viewModelScope.launch {
            repository.getRouteDetails(parentId)
                .onSuccess { response ->
                    val upBuses = response.up?.activeBuses.orEmpty().distinctBy { it.vehicleId ?: it.vehicleNumber }
                    val upStops = response.up?.stops.orEmpty()
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            routeDetails = response,
                            selectedDirection = 0,
                            activeBuses = upBuses,
                            stops = upStops,
                            focusPosition = null,
                            selectedBus = null,
                            errorMessage = if (upBuses.isEmpty() && response.down?.activeBuses.isNullOrEmpty()) {
                                "No active buses are currently reporting live on route ${route.routeNo.orEmpty()}."
                            } else null
                        )
                    }
                    val rId = upStops.firstOrNull()?.routeId
                    if (rId != null) {
                        loadWaypoints(rId)
                    } else {
                        _uiState.update { it.copy(routeWaypoints = emptyList()) }
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = error.apiMessageOr("Failed to load route details. Please retry.")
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
                focusPosition = null,
                selectedBus = null
            )
        }
        val rId = stops.firstOrNull()?.routeId
        if (rId != null) {
            loadWaypoints(rId)
        } else {
            _uiState.update { it.copy(routeWaypoints = emptyList()) }
        }
    }

    private fun loadWaypoints(routeId: Int) {
        viewModelScope.launch {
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

    fun resetSearch() {
        _uiState.update {
            it.copy(
                selectedRoute = null,
                routeDetails = null,
                activeBuses = emptyList(),
                stops = emptyList(),
                selectedBus = null,
                focusPosition = null,
                errorMessage = null,
                routeWaypoints = emptyList(),
                isLoading = false
            )
        }
    }
}
