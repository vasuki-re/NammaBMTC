package vasuki.nammabmtc.ui.tracking

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import vasuki.nammabmtc.data.api.apiMessageOr
import vasuki.nammabmtc.data.cache.VehicleFleetCache
import vasuki.nammabmtc.data.model.LiveLocationItem
import vasuki.nammabmtc.data.model.RouteStopItem
import vasuki.nammabmtc.data.model.VehicleItem
import vasuki.nammabmtc.data.repository.BmtcRepository
import vasuki.nammabmtc.data.repository.RecentSearchesRepository

data class VehicleTrackingUiState(
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val searchResults: List<VehicleItem> = emptyList(),
    val selectedVehicle: VehicleItem? = null,
    val liveLocation: LiveLocationItem? = null,
    val routeStops: List<RouteStopItem> = emptyList(),
    val focusPosition: LatLng? = null,
    val routeWaypoints: List<LatLng> = emptyList(),
    val recentSearches: List<String> = emptyList()
)

class VehicleTrackingViewModel @JvmOverloads constructor(
    application: Application,
    private val repository: BmtcRepository = BmtcRepository()
) : AndroidViewModel(application) {

    private val recentRepo = RecentSearchesRepository(application)
    private val _uiState = MutableStateFlow(VehicleTrackingUiState())
    val uiState: StateFlow<VehicleTrackingUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null

    init {
        loadRecents()
        viewModelScope.launch { VehicleFleetCache.prefetch() }
    }

    fun loadRecents() {
        _uiState.update { it.copy(recentSearches = recentRepo.getRecentVehicles()) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query, errorMessage = null) }
    }

    fun searchVehicle(queryOverride: String? = null) {
        val query = (queryOverride ?: _uiState.value.searchQuery).trim()
        if (query.isEmpty()) return

        val numericId = query.toIntOrNull()
        if (numericId != null) {
            _uiState.update { it.copy(searchQuery = query, isLoading = true, errorMessage = null) }
            trackVehicle(VehicleItem(vehicleId = numericId, vehicleRegNo = "Bus #$numericId"))
            return
        }

        _uiState.update { it.copy(searchQuery = query, isLoading = true, errorMessage = null) }

        viewModelScope.launch {
            repository.searchVehicle(query)
                .onSuccess { list ->
                    if (list.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = "Bus \"$query\" is not currently in service or registered.",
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
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = error.apiMessageOr(
                                "Unable to connect to BMTC tracking servers. Please retry."
                            ),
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

        stopTracking()
        _uiState.update {
            it.copy(
                selectedVehicle = vehicle,
                isLoading = true,
                errorMessage = null,
                liveLocation = null,
                routeStops = emptyList(),
                focusPosition = null,
                routeWaypoints = emptyList()
            )
        }

        pollingJob = viewModelScope.launch {
            while (isActive) {
                repository.getVehicleTripDetails(id)
                    .onSuccess { response ->
                        val live = response.liveLocation?.firstOrNull()
                        val stops = response.routeDetails.orEmpty()
                        val lat = live?.latitude
                        val lon = live?.longitude
                        val pos = if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                            LatLng(lat, lon)
                        } else null

                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                liveLocation = live,
                                routeStops = stops,
                                focusPosition = pos,
                                errorMessage = if (live == null) "Live GPS data is currently unavailable for this vehicle." else null
                            )
                        }
                        val rId = stops.firstOrNull()?.routeId
                        if (rId != null && _uiState.value.routeWaypoints.isEmpty()) {
                            viewModelScope.launch {
                                repository.getRouteWaypoints(rId)
                                    .onSuccess { pts ->
                                        val currentRouteId = _uiState.value.routeStops.firstOrNull()?.routeId
                                        if (currentRouteId == rId) {
                                            _uiState.update { it.copy(routeWaypoints = pts) }
                                        }
                                    }
                            }
                        }
                    }
                    .onFailure { error ->
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = error.apiMessageOr("Failed to update bus location.")
                            )
                        }
                    }
                delay(10000)
            }
        }
    }

    fun resetSearch() {
        stopTracking()
        _uiState.update {
            it.copy(
                selectedVehicle = null,
                liveLocation = null,
                routeStops = emptyList(),
                focusPosition = null,
                routeWaypoints = emptyList(),
                errorMessage = null,
                isLoading = false
            )
        }
    }

    fun stopTracking() {
        pollingJob?.cancel()
        pollingJob = null
    }

    override fun onCleared() {
        super.onCleared()
        stopTracking()
    }
}
