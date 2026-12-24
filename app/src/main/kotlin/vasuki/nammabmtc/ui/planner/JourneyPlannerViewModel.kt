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
import vasuki.nammabmtc.data.repository.BmtcV2Repository
import vasuki.nammabmtc.data.repository.PresetsRepository
import vasuki.nammabmtc.data.repository.RecentSearchesRepository
import vasuki.nammabmtc.domain.StalkerEvaluator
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
    val recentSearches: List<Pair<String, String>> = emptyList(),
    val dataSourceLabel: String? = null,
)

class JourneyPlannerViewModel
    @JvmOverloads
    constructor(
        application: Application,
        private val repository: BmtcRepository =
            vasuki.nammabmtc.AppContainer
                .get(application)
                .bmtcRepository,
        private val presetsRepository: PresetsRepository =
            vasuki.nammabmtc.AppContainer
                .get(application)
                .presetsRepository,
        private val v2Repository: BmtcV2Repository? =
            vasuki.nammabmtc.AppContainer
                .get(application)
                .bmtcV2Repository,
    ) : AndroidViewModel(application) {
        private suspend fun searchStopsWithSource(query: String): Result<List<StopSearchItem>> {
            if (v2Repository != null) {
                val v2 = v2Repository.searchStops(query).getOrNull().orEmpty()
                if (v2.isNotEmpty()) return Result.success(v2)
            }
            return repository.searchStops(query)
        }

        private val recentRepo = RecentSearchesRepository(application)
        private val _uiState = MutableStateFlow(JourneyPlannerUiState())
        val uiState: StateFlow<JourneyPlannerUiState> = _uiState.asStateFlow()

        private var originSearchJob: Job? = null
        private var destinationSearchJob: Job? = null
        private var planJob: Job? = null
        private var planGeneration: Long = 0L

        private fun cancelActivePlan() {
            planGeneration++
            planJob?.cancel()
            planJob = null
        }

        init {
            loadRecents()
            viewModelScope.launch {
                presetsRepository.presets.collect {
                    loadRecents()
                }
            }
        }

        fun loadRecents() {
            val presetJourneys =
                presetsRepository.presets.value
                    .mapNotNull { preset ->
                        val o = preset.originName?.trim()?.lowercase()
                        val d = preset.destinationName?.trim()?.lowercase()
                        if (!o.isNullOrEmpty() && !d.isNullOrEmpty()) Pair(o, d) else null
                    }.toSet()

            val filtered =
                recentRepo.getRecentJourneys().filterNot { (orig, dest) ->
                    val o = orig.trim().lowercase()
                    val d = dest.trim().lowercase()
                    Pair(o, d) in presetJourneys
                }
            _uiState.update { it.copy(recentSearches = filtered) }
        }

        fun updateOriginQuery(query: String) {
            cancelActivePlan()
            _uiState.update {
                it.copy(
                    originQuery = query,
                    selectedOrigin = null,
                    routes = emptyList(),
                    isPlanning = false,
                    errorMessage = null,
                    dataSourceLabel = null,
                )
            }
            originSearchJob?.cancel()
            val trimmed = query.trim()
            if (trimmed.length >= 2) {
                originSearchJob =
                    viewModelScope.launch {
                        delay(SEARCH_DEBOUNCE_MS)
                        _uiState.update { it.copy(isSearchingOrigin = true) }
                        searchStopsWithSource(trimmed)
                            .onSuccess { stops ->
                                _uiState.update { it.copy(originSuggestions = stops, isSearchingOrigin = false) }
                            }.onFailure {
                                _uiState.update { it.copy(isSearchingOrigin = false) }
                            }
                    }
            } else {
                _uiState.update { it.copy(originSuggestions = emptyList(), isSearchingOrigin = false) }
            }
        }

        fun updateDestinationQuery(query: String) {
            cancelActivePlan()
            _uiState.update {
                it.copy(
                    destinationQuery = query,
                    selectedDestination = null,
                    routes = emptyList(),
                    isPlanning = false,
                    errorMessage = null,
                    dataSourceLabel = null,
                )
            }
            destinationSearchJob?.cancel()
            val trimmed = query.trim()
            if (trimmed.length >= 2) {
                destinationSearchJob =
                    viewModelScope.launch {
                        delay(SEARCH_DEBOUNCE_MS)
                        _uiState.update { it.copy(isSearchingDestination = true) }
                        searchStopsWithSource(trimmed)
                            .onSuccess { stops ->
                                _uiState.update { it.copy(destinationSuggestions = stops, isSearchingDestination = false) }
                            }.onFailure {
                                _uiState.update { it.copy(isSearchingDestination = false) }
                            }
                    }
            } else {
                _uiState.update { it.copy(destinationSuggestions = emptyList(), isSearchingDestination = false) }
            }
        }

        fun selectOrigin(stop: StopSearchItem) {
            originSearchJob?.cancel()
            cancelActivePlan()
            _uiState.update {
                it.copy(
                    selectedOrigin = stop,
                    originQuery = stop.routeName.orEmpty(),
                    originSuggestions = emptyList(),
                    isSearchingOrigin = false,
                    isPlanning = false,
                    errorMessage = null,
                    dataSourceLabel = null,
                )
            }
        }

        fun selectDestination(stop: StopSearchItem) {
            destinationSearchJob?.cancel()
            cancelActivePlan()
            _uiState.update {
                it.copy(
                    selectedDestination = stop,
                    destinationQuery = stop.routeName.orEmpty(),
                    destinationSuggestions = emptyList(),
                    isSearchingDestination = false,
                    isPlanning = false,
                    errorMessage = null,
                    dataSourceLabel = null,
                )
            }
        }

        fun selectRecentJourney(pair: Pair<String, String>) {
            originSearchJob?.cancel()
            destinationSearchJob?.cancel()
            cancelActivePlan()
            _uiState.update {
                it.copy(
                    originQuery = pair.first,
                    destinationQuery = pair.second,
                    selectedOrigin = null,
                    selectedDestination = null,
                    originSuggestions = emptyList(),
                    destinationSuggestions = emptyList(),
                    isSearchingOrigin = false,
                    isSearchingDestination = false,
                    routes = emptyList(),
                    errorMessage = null,
                    dataSourceLabel = null,
                )
            }
            planTrip()
        }

        fun swapStops() {
            val current = _uiState.value
            val wasPlanning = current.isPlanning
            originSearchJob?.cancel()
            destinationSearchJob?.cancel()
            cancelActivePlan()

            _uiState.update {
                it.copy(
                    selectedOrigin = current.selectedDestination,
                    selectedDestination = current.selectedOrigin,
                    originQuery = current.destinationQuery,
                    destinationQuery = current.originQuery,
                    originSuggestions = emptyList(),
                    destinationSuggestions = emptyList(),
                    isSearchingOrigin = false,
                    isSearchingDestination = false,
                    routes = emptyList(),
                    isPlanning = false,
                    errorMessage = null,
                    dataSourceLabel = null,
                )
            }

            if (wasPlanning && current.originQuery.isNotBlank() && current.destinationQuery.isNotBlank()) {
                planTrip()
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
            cancelActivePlan()
            val generation = planGeneration

            _uiState.update {
                it.copy(
                    isPlanning = true,
                    errorMessage = null,
                    routes = emptyList(),
                    originSuggestions = emptyList(),
                    destinationSuggestions = emptyList(),
                    dataSourceLabel = null,
                )
            }

            planJob =
                viewModelScope.launch {
                    val (originResult, destinationResult) =
                        coroutineScope {
                            val originDeferred = async { resolveStop(state.selectedOrigin, originQ) }
                            val destinationDeferred = async { resolveStop(state.selectedDestination, destQ) }
                            originDeferred.await() to destinationDeferred.await()
                        }

                    if (generation != planGeneration) return@launch
                    val originError = originResult.exceptionOrNull()
                    if (originError != null) {
                        _uiState.update {
                            it.copy(
                                isPlanning = false,
                                errorMessage = originError.apiMessageOr("Unable to reach BMTC servers. Please retry."),
                            )
                        }
                        return@launch
                    }

                    val destinationError = destinationResult.exceptionOrNull()
                    if (destinationError != null) {
                        _uiState.update {
                            it.copy(
                                isPlanning = false,
                                errorMessage = destinationError.apiMessageOr("Unable to reach BMTC servers. Please retry."),
                            )
                        }
                        return@launch
                    }

                    val origin = originResult.getOrNull()
                    if (origin == null) {
                        _uiState.update {
                            it.copy(
                                isPlanning = false,
                                errorMessage = "Could not locate origin stop \"$originQ\". Please pick from suggestions.",
                            )
                        }
                        return@launch
                    }

                    val destination = destinationResult.getOrNull()
                    if (destination == null) {
                        _uiState.update {
                            it.copy(
                                isPlanning = false,
                                errorMessage = "Could not locate destination stop \"$destQ\". Please pick from suggestions.",
                            )
                        }
                        return@launch
                    }

                    if (generation != planGeneration) return@launch
                    _uiState.update {
                        it.copy(
                            selectedOrigin = origin,
                            selectedDestination = destination,
                            originQuery = origin.routeName.orEmpty(),
                            destinationQuery = destination.routeName.orEmpty(),
                        )
                    }

                    recentRepo.addRecentJourney(origin.routeName.orEmpty(), destination.routeName.orEmpty())
                    loadRecents()

                    var usedSource: String? = null
                    val tripResult: Result<List<List<RouteLegItem>>> =
                        if (v2Repository != null) {
                            val v2Res = v2Repository.planTrip(origin, destination)
                            val v2Routes = v2Res.getOrNull().orEmpty()
                            if (v2Routes.isNotEmpty()) {
                                Result.success(v2Routes)
                            } else {
                                val v1Origin = resolveV1StopForFallback(origin)
                                val v1Dest = resolveV1StopForFallback(destination)
                                if (v1Origin != null && v1Dest != null) {
                                    usedSource = "Fallback · v1"
                                    repository.planTrip(v1Origin, v1Dest)
                                } else {
                                    v2Res
                                }
                            }
                        } else {
                            repository.planTrip(origin, destination)
                        }

                    tripResult
                        .onSuccess { groupedRoutes ->
                            if (generation != planGeneration) return@onSuccess
                            if (groupedRoutes.isEmpty()) {
                                _uiState.update {
                                    it.copy(
                                        isPlanning = false,
                                        errorMessage = "No direct or transfer buses found between these stops right now.",
                                        routes = emptyList(),
                                        dataSourceLabel = usedSource,
                                    )
                                }
                            } else {
                                val dedupedRoutes =
                                    groupedRoutes.distinctBy { routeGroup ->
                                        routeGroup.joinToString("->") { leg ->
                                            "${leg.routeNo}_${leg.busNo}_${leg.fromStationName}_${leg.toStationName}"
                                        }
                                    }
                                _uiState.update {
                                    it.copy(
                                        isPlanning = false,
                                        routes = dedupedRoutes,
                                        errorMessage = null,
                                        dataSourceLabel = usedSource,
                                    )
                                }
                            }
                        }.onFailure { error ->
                            if (generation != planGeneration) return@onFailure
                            _uiState.update {
                                it.copy(
                                    isPlanning = false,
                                    errorMessage =
                                        error.apiMessageOr(
                                            "Unable to fetch trip options from BMTC servers. Please retry.",
                                        ),
                                    routes = emptyList(),
                                    dataSourceLabel = usedSource,
                                )
                            }
                        }
                }
        }

        private suspend fun resolveStop(
            selected: StopSearchItem?,
            query: String,
        ): Result<StopSearchItem?> {
            val cleanQuery = query.trim()
            if (selected != null &&
                selected.routeId != null &&
                selected.centerLat != null &&
                selected.centerLat != 0.0 &&
                selected.routeName?.trim().equals(cleanQuery, ignoreCase = true)
            ) {
                return Result.success(selected)
            }

            return searchStopsWithSource(cleanQuery).map { stops ->
                val validStops =
                    stops.filter {
                        it.routeId != null && it.centerLat != null && it.centerLat != 0.0
                    }
                if (validStops.isEmpty()) return@map null

                val exact =
                    validStops.firstOrNull {
                        it.routeName?.trim().equals(cleanQuery, ignoreCase = true)
                    }
                if (exact != null) return@map exact

                val hub =
                    validStops.firstOrNull {
                        val name =
                            it.routeName
                                ?.trim()
                                ?.lowercase(Locale.ROOT)
                                .orEmpty()
                        val q = cleanQuery.lowercase(Locale.ROOT)
                        name.contains(q) && (name.contains("bus station") || name.contains("bus stand") || name.contains("ttmc"))
                    }
                if (hub != null) return@map hub

                val prefix =
                    validStops.firstOrNull {
                        it.routeName?.trim()?.startsWith(cleanQuery, ignoreCase = true) == true
                    }
                if (prefix != null) return@map prefix

                val contains =
                    validStops.firstOrNull {
                        it.routeName?.trim()?.contains(cleanQuery, ignoreCase = true) == true
                    }
                if (contains != null) return@map contains

                validStops.first()
            }
        }

        private suspend fun resolveV1StopForFallback(stop: StopSearchItem): StopSearchItem? {
            if (stop.v2StopId == null && stop.routeId != null && stop.centerLat != null && stop.centerLat != 0.0) {
                return stop
            }
            val name = stop.routeName?.trim().orEmpty()
            if (name.isEmpty()) return null
            val normTarget = StalkerEvaluator.normalizeStopName(name)
            val normTargetBase = StalkerEvaluator.normalizeStopName(name.substringBefore("("))
            val stops =
                repository
                    .searchStops(name)
                    .getOrNull()
                    .orEmpty()
                    .filter { it.routeId != null && it.centerLat != null && it.centerLat != 0.0 }
            stops.firstOrNull { StalkerEvaluator.normalizeStopName(it.routeName) == normTarget }?.let { return it }
            val baseMatches =
                stops.filter {
                    normTargetBase.isNotEmpty() &&
                        StalkerEvaluator.normalizeStopName(it.routeName?.substringBefore("(")) == normTargetBase
                }
            return baseMatches.singleOrNull()
        }

        fun resetResults() {
            cancelActivePlan()
            _uiState.update {
                it.copy(
                    routes = emptyList(),
                    originSuggestions = emptyList(),
                    destinationSuggestions = emptyList(),
                    errorMessage = null,
                    isPlanning = false,
                    dataSourceLabel = null,
                )
            }
        }

        companion object {
            private const val SEARCH_DEBOUNCE_MS = 300L
        }
    }
