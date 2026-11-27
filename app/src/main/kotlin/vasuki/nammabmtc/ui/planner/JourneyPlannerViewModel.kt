package vasuki.nammabmtc.ui.planner

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vasuki.nammabmtc.data.api.apiMessageOr
import vasuki.nammabmtc.data.model.RouteLegItem
import vasuki.nammabmtc.data.model.StopSearchItem
import vasuki.nammabmtc.data.repository.BmtcRepository
import vasuki.nammabmtc.data.repository.RecentSearchesRepository
import vasuki.nammabmtc.data.repository.PresetsRepository
import java.util.Locale

data class JourneyPlannerUiState(
    val originQuery: String = "",
    val destinationQuery: String = "",
    val isSearchingOrigin: Boolean = false,
    val isSearchingDestination: Boolean = false,
    val originSuggestions: List<StopSearchItem> = emptyList(),
    val destinationSuggestions: List<StopSearchItem> = emptyList(),
    val selectedOrigin: StopSearchItem? = null,
    val selectedDestination: StopSearchItem? = null,
    val isPlanning: Boolean = false,
    val errorMessage: String? = null,
    val routes: List<List<RouteLegItem>> = emptyList(),
    val recentSearches: List<Pair<String, String>> = emptyList()
)

class JourneyPlannerViewModel @JvmOverloads constructor(
    application: Application,
    private val repository: BmtcRepository = BmtcRepository(),
    private val presetsRepository: PresetsRepository = PresetsRepository(application)
) : AndroidViewModel(application) {

    private val recentRepo = RecentSearchesRepository(application)
    private val _uiState = MutableStateFlow(JourneyPlannerUiState())
    val uiState: StateFlow<JourneyPlannerUiState> = _uiState.asStateFlow()

    private var originSearchJob: Job? = null
    private var destinationSearchJob: Job? = null

    init {
        loadRecents()
        viewModelScope.launch {
            presetsRepository.presets.collect {
                loadRecents()
            }
        }
    }

    fun loadRecents() {
        val presetJourneys = presetsRepository.presets.value
            .mapNotNull { preset ->
                val o = preset.originName?.trim()?.lowercase()
                val d = preset.destinationName?.trim()?.lowercase()
                if (!o.isNullOrEmpty() && !d.isNullOrEmpty()) Pair(o, d) else null
            }
            .toSet()

        val filtered = recentRepo.getRecentJourneys().filterNot { (orig, dest) ->
            val o = orig.trim().lowercase()
            val d = dest.trim().lowercase()
            Pair(o, d) in presetJourneys
        }
        _uiState.update { it.copy(recentSearches = filtered) }
    }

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
        val trimmed = query.trim()
        if (trimmed.length >= 2) {
            originSearchJob = viewModelScope.launch {
                delay(SEARCH_DEBOUNCE_MS)
                _uiState.update { it.copy(isSearchingOrigin = true) }
                repository.searchStops(trimmed)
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
        val trimmed = query.trim()
        if (trimmed.length >= 2) {
            destinationSearchJob = viewModelScope.launch {
                delay(SEARCH_DEBOUNCE_MS)
                _uiState.update { it.copy(isSearchingDestination = true) }
                repository.searchStops(trimmed)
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
        originSearchJob?.cancel()
        _uiState.update {
            it.copy(
                selectedOrigin = stop,
                originQuery = stop.routeName.orEmpty(),
                originSuggestions = emptyList(),
                isSearchingOrigin = false,
                errorMessage = null
            )
        }
    }

    fun selectDestination(stop: StopSearchItem) {
        destinationSearchJob?.cancel()
        _uiState.update {
            it.copy(
                selectedDestination = stop,
                destinationQuery = stop.routeName.orEmpty(),
                destinationSuggestions = emptyList(),
                isSearchingDestination = false,
                errorMessage = null
            )
        }
    }

    fun selectRecentJourney(pair: Pair<String, String>) {
        updateOriginQuery(pair.first)
        updateDestinationQuery(pair.second)
        planTrip()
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
                routes = emptyList(),
                errorMessage = null
            )
        }
    }

    fun planTrip() {
        val state = _uiState.value
        val originQ = state.originQuery.trim()
        val destQ = state.destinationQuery.trim()

        if (originQ.isEmpty() || destQ.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Please enter both Origin and Destination stops.") }
            return
        }

        originSearchJob?.cancel()
        destinationSearchJob?.cancel()

        _uiState.update {
            it.copy(
                isPlanning = true,
                errorMessage = null,
                originSuggestions = emptyList(),
                destinationSuggestions = emptyList()
            )
        }

        viewModelScope.launch {
            val (originResult, destinationResult) = coroutineScope {
                val originDeferred = async { resolveStop(state.selectedOrigin, originQ) }
                val destinationDeferred = async { resolveStop(state.selectedDestination, destQ) }
                originDeferred.await() to destinationDeferred.await()
            }

            val originError = originResult.exceptionOrNull()
            if (originError != null) {
                _uiState.update {
                    it.copy(
                        isPlanning = false,
                        errorMessage = originError.apiMessageOr("Unable to reach BMTC servers. Please retry.")
                    )
                }
                return@launch
            }

            val destinationError = destinationResult.exceptionOrNull()
            if (destinationError != null) {
                _uiState.update {
                    it.copy(
                        isPlanning = false,
                        errorMessage = destinationError.apiMessageOr("Unable to reach BMTC servers. Please retry.")
                    )
                }
                return@launch
            }

            val origin = originResult.getOrNull()
            if (origin == null) {
                _uiState.update {
                    it.copy(
                        isPlanning = false,
                        errorMessage = "Could not locate origin stop \"$originQ\". Please pick from suggestions."
                    )
                }
                return@launch
            }

            val destination = destinationResult.getOrNull()
            if (destination == null) {
                _uiState.update {
                    it.copy(
                        isPlanning = false,
                        errorMessage = "Could not locate destination stop \"$destQ\". Please pick from suggestions."
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    selectedOrigin = origin,
                    selectedDestination = destination,
                    originQuery = origin.routeName.orEmpty(),
                    destinationQuery = destination.routeName.orEmpty()
                )
            }

            recentRepo.addRecentJourney(origin.routeName.orEmpty(), destination.routeName.orEmpty())
            loadRecents()

            repository.planTrip(origin, destination)
                .onSuccess { groupedRoutes ->
                    if (groupedRoutes.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                isPlanning = false,
                                errorMessage = "No direct or transfer buses found between these stops right now.",
                                routes = emptyList()
                            )
                        }
                    } else {
                        val dedupedRoutes = groupedRoutes.distinctBy { routeGroup ->
                            routeGroup.joinToString("->") { leg ->
                                "${leg.routeNo}_${leg.busNo}_${leg.fromStationName}_${leg.toStationName}"
                            }
                        }
                        _uiState.update {
                            it.copy(
                                isPlanning = false,
                                routes = dedupedRoutes,
                                errorMessage = null
                            )
                        }
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isPlanning = false,
                            errorMessage = error.apiMessageOr(
                                "Unable to fetch trip options from BMTC servers. Please retry."
                            ),
                            routes = emptyList()
                        )
                    }
                }
        }
    }

    /**
     * Never guesses a stop: uses the explicit selection, otherwise requires an
     * exact name match from the suggestions. Picking an arbitrary first result
     * can silently plan a trip between the wrong stops.
     */
    private suspend fun resolveStop(selected: StopSearchItem?, query: String): Result<StopSearchItem?> {
        val cleanQuery = query.trim()
        if (selected != null &&
            selected.routeId != null &&
            selected.centerLat != null &&
            selected.centerLat != 0.0 &&
            selected.routeName?.trim().equals(cleanQuery, ignoreCase = true)
        ) {
            return Result.success(selected)
        }

        return repository.searchStops(cleanQuery).map { stops ->
            val validStops = stops.filter {
                it.routeId != null && it.centerLat != null && it.centerLat != 0.0
            }
            if (validStops.isEmpty()) return@map null

            val exact = validStops.firstOrNull {
                it.routeName?.trim().equals(cleanQuery, ignoreCase = true)
            }
            if (exact != null) return@map exact

            val hub = validStops.firstOrNull {
                val name = it.routeName?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val q = cleanQuery.lowercase(Locale.ROOT)
                name.contains(q) && (name.contains("bus station") || name.contains("bus stand") || name.contains("ttmc"))
            }
            if (hub != null) return@map hub

            val prefix = validStops.firstOrNull {
                it.routeName?.trim()?.startsWith(cleanQuery, ignoreCase = true) == true
            }
            if (prefix != null) return@map prefix

            val contains = validStops.firstOrNull {
                it.routeName?.trim()?.contains(cleanQuery, ignoreCase = true) == true
            }
            if (contains != null) return@map contains

            validStops.first()
        }
    }

    fun resetResults() {
        _uiState.update {
            it.copy(
                routes = emptyList(),
                originSuggestions = emptyList(),
                destinationSuggestions = emptyList(),
                errorMessage = null,
                isPlanning = false
            )
        }
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 300L
    }
}
