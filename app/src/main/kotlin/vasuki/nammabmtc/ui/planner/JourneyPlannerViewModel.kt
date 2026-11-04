package vasuki.nammabmtc.ui.planner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vasuki.nammabmtc.data.model.RouteLegItem
import vasuki.nammabmtc.data.model.StopSearchItem
import vasuki.nammabmtc.data.repository.BmtcRepository

data class JourneyPlannerUiState(
    val originQuery: String = "",
    val destinationQuery: String = "",
    val selectedOrigin: StopSearchItem? = null,
    val selectedDestination: StopSearchItem? = null,
    val originSuggestions: List<StopSearchItem> = emptyList(),
    val destinationSuggestions: List<StopSearchItem> = emptyList(),
    val isSearchingOrigin: Boolean = false,
    val isSearchingDestination: Boolean = false,
    val isPlanning: Boolean = false,
    val routes: List<List<RouteLegItem>> = emptyList(),
    val errorMessage: String? = null
)

class JourneyPlannerViewModel(
    private val repository: BmtcRepository = BmtcRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(JourneyPlannerUiState())
    val uiState: StateFlow<JourneyPlannerUiState> = _uiState.asStateFlow()

    private var originSearchJob: Job? = null
    private var destinationSearchJob: Job? = null

    fun updateOriginQuery(query: String) {
        _uiState.update {
            it.copy(
                originQuery = query,
                selectedOrigin = null,
                routes = emptyList(),
                errorMessage = null
            )
        }
        originSearchJob?.cancel()
        if (query.trim().length >= 2) {
            originSearchJob = viewModelScope.launch {
                delay(200)
                _uiState.update { it.copy(isSearchingOrigin = true) }
                repository.searchStops(query)
                    .onSuccess { stops ->
                        _uiState.update { it.copy(originSuggestions = stops, isSearchingOrigin = false) }
                    }
                    .onFailure {
                        _uiState.update { it.copy(isSearchingOrigin = false) }
                    }
            }
        } else {
            _uiState.update { it.copy(originSuggestions = emptyList(), isSearchingOrigin = false) }
        }
    }

    fun updateDestinationQuery(query: String) {
        _uiState.update {
            it.copy(
                destinationQuery = query,
                selectedDestination = null,
                routes = emptyList(),
                errorMessage = null
            )
        }
        destinationSearchJob?.cancel()
        if (query.trim().length >= 2) {
            destinationSearchJob = viewModelScope.launch {
                delay(200)
                _uiState.update { it.copy(isSearchingDestination = true) }
                repository.searchStops(query)
                    .onSuccess { stops ->
                        _uiState.update { it.copy(destinationSuggestions = stops, isSearchingDestination = false) }
                    }
                    .onFailure {
                        _uiState.update { it.copy(isSearchingDestination = false) }
                    }
            }
        } else {
            _uiState.update { it.copy(destinationSuggestions = emptyList(), isSearchingDestination = false) }
        }
    }

    fun selectOrigin(stop: StopSearchItem) {
        _uiState.update {
            it.copy(
                selectedOrigin = stop,
                originQuery = stop.routeName.orEmpty(),
                originSuggestions = emptyList(),
                routes = emptyList(),
                errorMessage = null
            )
        }
    }

    fun selectDestination(stop: StopSearchItem) {
        _uiState.update {
            it.copy(
                selectedDestination = stop,
                destinationQuery = stop.routeName.orEmpty(),
                destinationSuggestions = emptyList(),
                routes = emptyList(),
                errorMessage = null
            )
        }
    }

    fun applyQuickChip(stopName: String) {
        val currentOrigin = _uiState.value.originQuery
        val currentDest = _uiState.value.destinationQuery

        viewModelScope.launch {
            val results = repository.searchStops(stopName).getOrNull()
            val match = results?.firstOrNull() ?: return@launch

            if (currentOrigin.isBlank()) {
                selectOrigin(match)
            } else if (currentDest.isBlank()) {
                selectDestination(match)
            } else {
                selectDestination(match)
            }
        }
    }

    fun swapStops() {
        val currentOrigin = _uiState.value.selectedOrigin
        val currentDest = _uiState.value.selectedDestination
        val currentOriginQ = _uiState.value.originQuery
        val currentDestQ = _uiState.value.destinationQuery

        _uiState.update {
            it.copy(
                selectedOrigin = currentDest,
                selectedDestination = currentOrigin,
                originQuery = currentDestQ,
                destinationQuery = currentOriginQ,
                originSuggestions = emptyList(),
                destinationSuggestions = emptyList(),
                routes = emptyList()
            )
        }
    }

    fun planTrip() {
        val originText = _uiState.value.originQuery.trim()
        val destText = _uiState.value.destinationQuery.trim()

        if (originText.isEmpty() || destText.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Please enter both origin and destination stops") }
            return
        }

        _uiState.update {
            it.copy(
                isPlanning = true,
                errorMessage = null,
                routes = emptyList(),
                originSuggestions = emptyList(),
                destinationSuggestions = emptyList()
            )
        }

        viewModelScope.launch {
            var origin = _uiState.value.selectedOrigin
            if (origin == null || !origin.routeName.equals(originText, ignoreCase = true)) {
                val originResults = repository.searchStops(originText).getOrNull()
                origin = originResults?.firstOrNull()
                if (origin != null) {
                    _uiState.update { it.copy(selectedOrigin = origin, originQuery = origin.routeName.orEmpty()) }
                }
            }

            var dest = _uiState.value.selectedDestination
            if (dest == null || !dest.routeName.equals(destText, ignoreCase = true)) {
                val destResults = repository.searchStops(destText).getOrNull()
                dest = destResults?.firstOrNull()
                if (dest != null) {
                    _uiState.update { it.copy(selectedDestination = dest, destinationQuery = dest.routeName.orEmpty()) }
                }
            }

            if (origin == null) {
                _uiState.update {
                    it.copy(
                        isPlanning = false,
                        errorMessage = "Could not find origin stop \"$originText\". Please check spelling."
                    )
                }
                return@launch
            }

            if (dest == null) {
                _uiState.update {
                    it.copy(
                        isPlanning = false,
                        errorMessage = "Could not find destination stop \"$destText\". Please check spelling."
                    )
                }
                return@launch
            }

            repository.planTrip(origin, dest)
                .onSuccess { transferRoutes ->
                    if (transferRoutes.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                isPlanning = false,
                                errorMessage = "No direct or connecting buses found between ${origin.routeName} and ${dest.routeName}."
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isPlanning = false,
                                routes = transferRoutes,
                                errorMessage = null
                            )
                        }
                    }
                }
                .onFailure {
                    _uiState.update {
                        it.copy(
                            isPlanning = false,
                            errorMessage = "Unable to fetch journey plans. Please check your network connection."
                        )
                    }
                }
        }
    }
}
