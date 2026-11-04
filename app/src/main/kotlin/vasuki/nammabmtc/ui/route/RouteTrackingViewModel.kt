package vasuki.nammabmtc.ui.route

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vasuki.nammabmtc.data.model.ActiveBusItem
import vasuki.nammabmtc.data.model.RouteDetailsResponse
import vasuki.nammabmtc.data.model.RouteSearchItem
import vasuki.nammabmtc.data.model.RouteStopDetail
import vasuki.nammabmtc.data.repository.BmtcRepository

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
    val focusPosition: LatLng? = null
)

class RouteTrackingViewModel(
    private val repository: BmtcRepository = BmtcRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(RouteTrackingUiState())
    val uiState: StateFlow<RouteTrackingUiState> = _uiState.asStateFlow()

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query, errorMessage = null) }
    }

    fun searchRoute(queryOverride: String? = null) {
        val query = (queryOverride ?: _uiState.value.searchQuery).trim()
        if (query.isEmpty()) return

        _uiState.update { it.copy(searchQuery = query, isLoading = true, errorMessage = null) }

        viewModelScope.launch {
            repository.searchRoute(query)
                .onSuccess { list ->
                    if (list.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = "Route \"$query\" was not found. Please check route number.",
                                matchedRoutes = emptyList()
                            )
                        }
                    } else if (list.size == 1) {
                        val route = list.first()
                        _uiState.update { it.copy(matchedRoutes = list) }
                        selectRoute(route)
                    } else {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                matchedRoutes = list,
                                selectedRoute = null
                            )
                        }
                    }
                }
                .onFailure {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = "Unable to connect to BMTC route database. Please check your network and retry."
                        )
                    }
                }
        }
    }

    fun selectRoute(route: RouteSearchItem) {
        val parentId = route.routeParentId ?: return
        val routeNo = route.routeNo.orEmpty()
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
                    val upBuses = response.up?.activeBuses.orEmpty()
                    val downBuses = response.down?.activeBuses.orEmpty()
                    val defaultDir = if (upBuses.isEmpty() && downBuses.isNotEmpty()) 1 else 0
                    val dirData = if (defaultDir == 0) response.up else response.down

                    val buses = dirData?.activeBuses.orEmpty()
                    val stops = dirData?.stops.orEmpty()
                    val focus = buses.firstOrNull()?.let {
                        if (it.centerLat != null && it.centerLong != null) LatLng(it.centerLat, it.centerLong) else null
                    } ?: stops.firstOrNull()?.let {
                        if (it.centerLat != null && it.centerLong != null) LatLng(it.centerLat, it.centerLong) else null
                    }

                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            routeDetails = response,
                            selectedDirection = defaultDir,
                            activeBuses = buses,
                            stops = stops,
                            focusPosition = focus,
                            selectedBus = buses.firstOrNull()
                        )
                    }
                }
                .onFailure {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = "Unable to load stops and live buses for route $routeNo. Please retry."
                        )
                    }
                }
        }
    }

    fun setDirection(direction: Int) {
        val details = _uiState.value.routeDetails ?: return
        val dirData = if (direction == 0) details.up else details.down
        val buses = dirData?.activeBuses.orEmpty()
        val stops = dirData?.stops.orEmpty()
        val focus = buses.firstOrNull()?.let {
            if (it.centerLat != null && it.centerLong != null) LatLng(it.centerLat, it.centerLong) else null
        } ?: stops.firstOrNull()?.let {
            if (it.centerLat != null && it.centerLong != null) LatLng(it.centerLat, it.centerLong) else null
        }

        _uiState.update {
            it.copy(
                selectedDirection = direction,
                activeBuses = buses,
                stops = stops,
                focusPosition = focus,
                selectedBus = buses.firstOrNull()
            )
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

    fun resetSearch() {
        _uiState.update {
            it.copy(
                selectedRoute = null,
                routeDetails = null,
                activeBuses = emptyList(),
                stops = emptyList(),
                matchedRoutes = emptyList(),
                focusPosition = null,
                errorMessage = null
            )
        }
    }
}
