package vasuki.nammabmtc.ui.tracking

import androidx.lifecycle.ViewModel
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
import vasuki.nammabmtc.data.model.LiveLocationItem
import vasuki.nammabmtc.data.model.RouteStopItem
import vasuki.nammabmtc.data.model.VehicleItem
import vasuki.nammabmtc.data.repository.BmtcRepository

data class VehicleTrackingUiState(
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val searchResults: List<VehicleItem> = emptyList(),
    val selectedVehicle: VehicleItem? = null,
    val liveLocation: LiveLocationItem? = null,
    val routeStops: List<RouteStopItem> = emptyList(),
    val focusPosition: LatLng? = null
)

class VehicleTrackingViewModel(
    private val repository: BmtcRepository = BmtcRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(VehicleTrackingUiState())
    val uiState: StateFlow<VehicleTrackingUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query, errorMessage = null) }
    }

    fun searchVehicle(queryOverride: String? = null) {
        val query = (queryOverride ?: _uiState.value.searchQuery).trim()
        if (query.isEmpty()) return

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
                .onFailure {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = "Unable to connect to BMTC tracking servers. Please check your network and retry."
                        )
                    }
                }
        }
    }

    fun trackVehicle(vehicle: VehicleItem) {
        val id = vehicle.vehicleId ?: return
        val regNo = vehicle.vehicleRegNo.orEmpty()
        _uiState.update {
            it.copy(
                selectedVehicle = vehicle,
                isLoading = true,
                errorMessage = null
            )
        }

        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (isActive) {
                repository.getVehicleTripDetails(id)
                    .onSuccess { response ->
                        val live = response.liveLocation?.firstOrNull()
                        val stops = response.routeDetails.orEmpty()
                        val pos = if (live?.latitude != null && live.longitude != null) {
                            LatLng(live.latitude, live.longitude)
                        } else null

                        if (live == null && stops.isEmpty()) {
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    errorMessage = "Bus $regNo has no active trip running at this moment."
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    liveLocation = live,
                                    routeStops = stops,
                                    focusPosition = pos,
                                    errorMessage = null
                                )
                            }
                        }
                    }
                    .onFailure {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = "Live tracking unavailable for $regNo. Retrying..."
                            )
                        }
                    }
                delay(10_000)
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
                searchResults = emptyList(),
                focusPosition = null,
                errorMessage = null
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
