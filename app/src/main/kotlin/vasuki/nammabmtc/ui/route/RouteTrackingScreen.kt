package vasuki.nammabmtc.ui.route

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.delay
import vasuki.nammabmtc.data.api.v2.V2EtaPayload
import vasuki.nammabmtc.data.model.ActiveBusItem
import vasuki.nammabmtc.data.stalker.StalkerState
import vasuki.nammabmtc.data.stalker.StalkerStopOption
import vasuki.nammabmtc.data.stalker.StalkerTarget
import vasuki.nammabmtc.domain.StalkerEvaluator
import vasuki.nammabmtc.ui.components.ShadcnBadge
import vasuki.nammabmtc.ui.components.ShadcnButton
import vasuki.nammabmtc.ui.components.ShadcnButtonVariant
import vasuki.nammabmtc.ui.components.ShadcnCard
import vasuki.nammabmtc.ui.components.ShadcnEmptyState
import vasuki.nammabmtc.ui.components.ShadcnInput
import vasuki.nammabmtc.ui.components.ShadcnLoading
import vasuki.nammabmtc.ui.components.ShadcnRefreshIconButton
import vasuki.nammabmtc.ui.components.ShadcnSegmentedControl
import vasuki.nammabmtc.ui.map.BusMapView
import vasuki.nammabmtc.ui.map.MapMarkerData
import vasuki.nammabmtc.ui.map.MapStopData
import vasuki.nammabmtc.ui.stalker.ActiveStalkerBanner
import vasuki.nammabmtc.ui.stalker.StalkActionPill
import vasuki.nammabmtc.ui.stalker.StalkerSetupSheet

@Composable
fun RouteTrackingScreen(
    viewModel: RouteTrackingViewModel,
    onTrackVehicle: (String) -> Unit,
    stalkerEnabled: Boolean = false,
    stalkerState: StalkerState = StalkerState(),
    v1ApiDown: Boolean = false,
    onStartRouteStalker: (
        routeNo: String,
        routeParentId: Int,
        direction: Int,
        routeId: Int?,
        targetStop: StalkerStopOption,
        alertOnEveryStop: Boolean,
    ) -> Unit = { _, _, _, _, _, _ -> },
    onStopStalker: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val viewMode = state.viewMode
    var showStalkerSheet by remember { mutableStateOf(false) }
    var preselectedStopIndex by remember { mutableStateOf<Int?>(null) }
    LifecycleResumeEffect(Unit) {
        viewModel.setScreenActive(true)
        onPauseOrDispose { viewModel.setScreenActive(false) }
    }
    BackHandler(enabled = state.selectedBus != null) {
        viewModel.clearSelectedBus()
    }
    BackHandler(enabled = state.selectedBus == null && state.selectedStop != null) {
        viewModel.clearSelectedStop()
    }
    BackHandler(
        enabled =
            state.selectedBus == null && state.selectedStop == null && (state.routeDetails != null || state.matchedRoutes.isNotEmpty()),
    ) {
        viewModel.resetSearch()
    }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
    ) {
        if (state.routeDetails == null) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShadcnInput(
                        value = state.searchQuery,
                        onValueChange = { viewModel.updateSearchQuery(it) },
                        placeholder = "Enter bus route",
                        onSearch = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            viewModel.searchRoute()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    ShadcnButton(
                        text = "Search",
                        onClick = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            viewModel.searchRoute()
                        },
                        enabled = state.searchQuery.isNotBlank() && !state.isLoading,
                    )
                }

                if (state.recentSearches.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.recentSearches.take(5)) { recent ->
                            Row(
                                modifier =
                                    Modifier
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                        .clickable {
                                            keyboardController?.hide()
                                            focusManager.clearFocus()
                                            viewModel.selectRecentRoute(recent)
                                        }.padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = recent.routeNo,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }

            if (state.isLoading) {
                ShadcnLoading(text = "Searching route...")
            } else if (state.errorMessage != null) {
                ShadcnEmptyState(
                    icon = Icons.AutoMirrored.Filled.AltRoute,
                    title = "Route Not Found",
                    description = state.errorMessage ?: "Check route number and try again",
                )
            } else if (state.matchedRoutes.size > 1 && state.selectedRoute == null) {
                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.matchedRoutes) { route ->
                        ShadcnCard(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.selectRoute(route) },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = route.routeNo.orEmpty(),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                ShadcnBadge(text = "View Route")
                            }
                        }
                    }
                }
            } else {
                ShadcnEmptyState(
                    icon = Icons.AutoMirrored.Filled.AltRoute,
                    title = "Search Any BMTC Route",
                    description = "Enter route number to see live running buses on the map.",
                )
            }
        } else {
            val details = state.routeDetails!!
            val upStops = details.up?.stops.orEmpty()
            val downStops = details.down?.stops.orEmpty()

            val currentStops = if (state.selectedDirection == 0) upStops else downStops
            val originName = currentStops.firstOrNull()?.stationName ?: "Origin"
            val destName = currentStops.lastOrNull()?.stationName ?: "Destination"

            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                ShadcnCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                IconButton(
                                    onClick = { viewModel.resetSearch() },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.DirectionsBus,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = state.selectedRoute?.routeNo ?: state.searchQuery,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        if (state.isOfflineSnapshot) {
                                            ShadcnBadge(
                                                text = "OFFLINE",
                                                backgroundColor = MaterialTheme.colorScheme.tertiaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                            )
                                        } else {
                                            ShadcnBadge(
                                                text = "${state.activeBuses.size} LIVE",
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "$originName → $destName",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ShadcnRefreshIconButton(
                                    isRefreshing = state.isRefreshing,
                                    onClick = viewModel::refreshRoute,
                                    contentDescription = "Refresh route details",
                                )
                                IconButton(
                                    onClick = {
                                        viewModel.setDirection(if (state.selectedDirection == 0) 1 else 0)
                                    },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SwapHoriz,
                                            contentDescription = "Switch direction",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }

                        val canShowStalk =
                            stalkerEnabled && !v1ApiDown && state.stops.isNotEmpty() && state.selectedRoute?.routeParentId != null
                        val showStalkPausedHint = stalkerEnabled && v1ApiDown && state.stops.isNotEmpty()
                        val hasFooterContent =
                            canShowStalk || showStalkPausedHint || state.isOfflineSnapshot || state.lastCheckedAtMillis != null ||
                                state.refreshError != null
                        if (hasFooterContent) {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = 52.dp, top = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    RouteFreshnessLabel(
                                        isOfflineSnapshot = state.isOfflineSnapshot,
                                        lastCheckedAtMillis = state.lastCheckedAtMillis,
                                        refreshError = state.refreshError,
                                        dataSourceLabel = state.dataSourceLabel,
                                        onRetry = viewModel::refreshRoute,
                                    )
                                }
                                if (canShowStalk) {
                                    val isCurrentRouteStalked =
                                        stalkerState.isActive &&
                                            (stalkerState.target as? StalkerTarget.Route)?.let {
                                                it.routeParentId == state.selectedRoute?.routeParentId &&
                                                    it.direction == state.selectedDirection
                                            } == true
                                    Spacer(modifier = Modifier.width(8.dp))
                                    StalkActionPill(
                                        isStalking = isCurrentRouteStalked,
                                        onClick = {
                                            preselectedStopIndex = null
                                            showStalkerSheet = true
                                        },
                                    )
                                } else if (showStalkPausedHint) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Stalker paused · v1 down",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }

                if (stalkerEnabled && stalkerState.isActive) {
                    Spacer(modifier = Modifier.height(8.dp))
                    ActiveStalkerBanner(
                        stalkerState = stalkerState,
                        onStop = onStopStalker,
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                ShadcnSegmentedControl(
                    items = listOf("List View", "Map View"),
                    selectedIndex = viewMode,
                    onItemSelected = viewModel::setViewMode,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (viewMode == 1) {
                val busMarkers =
                    remember(state.activeBuses) {
                        state.activeBuses.mapNotNull { bus ->
                            val lat = bus.centerLat
                            val lon = bus.centerLong
                            if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                                MapMarkerData(
                                    id = bus.vehicleId?.toString() ?: bus.vehicleNumber.orEmpty(),
                                    position = LatLng(lat, lon),
                                    title = bus.vehicleNumber ?: "BMTC Bus",
                                    snippet = "Status: Live | ETA: ${bus.eta.orEmpty()}",
                                    heading = bus.heading ?: 0f,
                                    isBus = true,
                                )
                            } else {
                                null
                            }
                        }
                    }

                val stopEntries =
                    remember(state.stops) {
                        state.stops.mapIndexedNotNull { index, stop ->
                            val lat = stop.centerLat
                            val lon = stop.centerLong
                            if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                                val key = stop.v2StopId ?: "${index}_${stop.stationName.orEmpty()}"
                                key to stop
                            } else {
                                null
                            }
                        }
                    }
                val stopByKey = remember(stopEntries) { stopEntries.toMap() }
                val stopMarkers =
                    remember(stopEntries) {
                        stopEntries.map { (key, stop) ->
                            MapStopData(
                                id = key,
                                position = LatLng(stop.centerLat!!, stop.centerLong!!),
                                name = stop.stationName.orEmpty(),
                                v2StopId = stop.v2StopId,
                            )
                        }
                    }

                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .weight(1f)
                            .clipToBounds(),
                ) {
                    BusMapView(
                        modifier = Modifier.fillMaxSize(),
                        busMarkers = busMarkers,
                        stopMarkers = stopMarkers,
                        selectedStopId = state.selectedStopKey,
                        routeGeometry = state.routeWaypoints,
                        focusPosition = state.focusPosition,
                        onMarkerClick = { marker ->
                            val bus =
                                state.activeBuses.firstOrNull {
                                    it.vehicleId?.toString() == marker.id || it.vehicleNumber == marker.id
                                }
                            if (bus != null) viewModel.selectBus(bus)
                        },
                        onStopClick = { stopMarker ->
                            val stop = stopByKey[stopMarker.id]
                            if (stop != null) {
                                viewModel.selectStop(stop, stopMarker.id)
                            }
                        },
                    )

                    Row(
                        modifier =
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(12.dp),
                    ) {
                        ShadcnBadge(
                            text = "${state.activeBuses.size} Active Buses Running",
                            backgroundColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                            borderColor = MaterialTheme.colorScheme.outline,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    if (state.selectedBus != null) {
                        val bus = state.selectedBus!!
                        val busPlate = bus.vehicleNumber ?: "KA Bus"
                        val service = bus.serviceType ?: "BMTC Ordinary"
                        val eta = bus.eta.orEmpty()

                        ShadcnCard(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(16.dp),
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.DirectionsBus,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(24.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column {
                                            Text(
                                                text = busPlate,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Text(
                                                text = service,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { viewModel.clearSelectedBus() },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Close",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }

                                if (eta.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = "ETA: $eta",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }

                                Spacer(modifier = Modifier.height(12.dp))
                                ShadcnButton(
                                    text = "Track Bus $busPlate",
                                    onClick = { onTrackVehicle(busPlate) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    val selectedStop = state.selectedStop
                    androidx.compose.animation.AnimatedVisibility(
                        visible = selectedStop != null,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(16.dp),
                    ) {
                        if (selectedStop != null) {
                            val canRefreshEta = !state.isOfflineSnapshot && selectedStop.v2StopId != null
                            RouteStopEtaCard(
                                stopName = selectedStop.stationName.orEmpty(),
                                isLoading = state.isLoadingStopEta,
                                etaItems = state.stopEtaItems,
                                hasPassedOnly = state.stopEtaPassedOnly,
                                errorMessage = state.stopEtaError,
                                isLiveEtaAvailable = canRefreshEta,
                                onRefresh = { viewModel.refreshSelectedStopEta() },
                                onClose = { viewModel.clearSelectedStop() },
                                onTrackVehicle = onTrackVehicle,
                            )
                        }
                    }
                }
            } else {
                val stopBusesMap =
                    remember(state.stops, state.activeBuses) {
                        if (state.stops.isEmpty() || state.activeBuses.isEmpty()) {
                            emptyMap<Int, List<ActiveBusItem>>()
                        } else {
                            val map = mutableMapOf<Int, MutableList<ActiveBusItem>>()
                            state.activeBuses.forEach { bus ->
                                val closestStopIndex =
                                    StalkerEvaluator.findClosestRouteStopIndex(
                                        stops = state.stops,
                                        lat = bus.centerLat,
                                        lon = bus.centerLong,
                                    )
                                if (closestStopIndex != -1) {
                                    map.getOrPut(closestStopIndex) { mutableListOf() }.add(bus)
                                }
                            }
                            map
                        }
                    }
                if (state.stops.isEmpty()) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .weight(1f)
                                .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.AltRoute,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.size(40.dp),
                            )
                            Text(
                                text = "No route stops available",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .weight(1f)
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        item {
                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Route Stops (${state.stops.size})",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    ShadcnBadge(
                                        text = "${state.activeBuses.size} Active Buses",
                                    )
                                }
                                if (stalkerEnabled && !v1ApiDown && state.selectedRoute?.routeParentId != null) {
                                    Text(
                                        text = "Tap any stop to stalk this route",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else if (stalkerEnabled && v1ApiDown) {
                                    Text(
                                        text = "Stalker paused while BMTC 1.0 API is down",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                        }

                        itemsIndexed(state.stops) { index, stop ->
                            val busesAtStop = stopBusesMap[index].orEmpty()
                            val hasBus = busesAtStop.isNotEmpty()
                            val activeRouteTarget = stalkerState.target as? StalkerTarget.Route
                            val isStalkTarget =
                                stalkerState.isActive &&
                                    activeRouteTarget != null &&
                                    activeRouteTarget.routeParentId == state.selectedRoute?.routeParentId &&
                                    activeRouteTarget.direction == state.selectedDirection &&
                                    activeRouteTarget.targetStopIndex == index

                            val canStalkStop = stalkerEnabled && !v1ApiDown && state.selectedRoute?.routeParentId != null
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (canStalkStop) {
                                                Modifier.clickable {
                                                    preselectedStopIndex = index
                                                    showStalkerSheet = true
                                                }
                                            } else {
                                                Modifier
                                            },
                                        ).padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.width(32.dp),
                                ) {
                                    if (hasBus) {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .size(26.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DirectionsBus,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    } else {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .size(14.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.surface)
                                                    .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(10.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = stop.stationName.orEmpty(),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (hasBus || isStalkTarget) FontWeight.Bold else FontWeight.Normal,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (isStalkTarget) {
                                            ShadcnBadge(
                                                text = "TARGET",
                                                backgroundColor = MaterialTheme.colorScheme.primaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                borderColor = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    Text(
                                        text = "Stop ${index + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (hasBus) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        busesAtStop.forEach { matchingBus ->
                                            ShadcnButton(
                                                text = "Track ${matchingBus.vehicleNumber.orEmpty()}",
                                                onClick = {
                                                    matchingBus.vehicleNumber?.let { onTrackVehicle(it) }
                                                },
                                                variant = ShadcnButtonVariant.OUTLINE,
                                                modifier = Modifier.height(34.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        }
                    }
                }
            }

            if (showStalkerSheet) {
                val parentId = state.selectedRoute?.routeParentId
                val routeNo = state.selectedRoute?.routeNo ?: state.searchQuery
                if (parentId != null && state.stops.isNotEmpty()) {
                    val options =
                        remember(state.stops) {
                            StalkerStopOption.fromRouteDetails(state.stops)
                        }
                    StalkerSetupSheet(
                        title = "Stalk Route $routeNo",
                        subtitle = "$originName → $destName",
                        stops = options,
                        initialSelectedIndex = preselectedStopIndex,
                        onStartStalking = { targetStop, alertEveryStop ->
                            showStalkerSheet = false
                            val firstStop = state.stops.firstOrNull()
                            onStartRouteStalker(
                                routeNo,
                                parentId,
                                state.selectedDirection,
                                if (firstStop?.v2StopId != null) null else firstStop?.routeId,
                                targetStop,
                                alertEveryStop,
                            )
                        },
                        onDismiss = { showStalkerSheet = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun RouteFreshnessLabel(
    isOfflineSnapshot: Boolean,
    lastCheckedAtMillis: Long?,
    refreshError: String?,
    dataSourceLabel: String? = null,
    onRetry: () -> Unit,
) {
    if (!isOfflineSnapshot && lastCheckedAtMillis == null && refreshError == null) return

    val now by produceState(System.currentTimeMillis(), lastCheckedAtMillis) {
        while (true) {
            value = System.currentTimeMillis()
            delay(5_000)
        }
    }

    val age = lastCheckedAtMillis?.let { (now - it).coerceAtLeast(0L) }
    val baseStatusText =
        when {
            isOfflineSnapshot -> "Saved snapshot (Live API offline)"
            age == null -> null
            age < 10_000L -> "Updated just now"
            age < 60_000L -> "Updated ${age / 1_000}s ago"
            else -> "Updated ${age / 60_000}m ago"
        }
    val statusText =
        if (!isOfflineSnapshot && baseStatusText != null && !dataSourceLabel.isNullOrBlank()) {
            "$baseStatusText · $dataSourceLabel"
        } else {
            baseStatusText
        }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (!statusText.isNullOrEmpty()) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = if (isOfflineSnapshot) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (isOfflineSnapshot) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
        if (refreshError != null) {
            TextButton(
                onClick = onRetry,
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 36.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = refreshError,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun RouteStopEtaCard(
    stopName: String,
    isLoading: Boolean,
    etaItems: List<V2EtaPayload>,
    hasPassedOnly: Boolean,
    errorMessage: String?,
    isLiveEtaAvailable: Boolean,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
    onTrackVehicle: (String) -> Unit,
) {
    ShadcnCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Place,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stopName.ifBlank { "Selected Stop" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isLiveEtaAvailable) {
                        IconButton(
                            onClick = onRefresh,
                            enabled = !isLoading,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Refresh stop ETA",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close stop details",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            when {
                !isLiveEtaAvailable -> {
                    Text(
                        text = "Live stop ETA unavailable on offline/fallback data",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                isLoading -> {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 32.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = "Fetching live ETA...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                errorMessage != null -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onRefresh) {
                            Text(text = "Retry")
                        }
                    }
                }

                etaItems.isNotEmpty() -> {
                    val displayed = etaItems.take(3)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        displayed.forEach { item ->
                            val plate = item.vehicleNumber?.takeIf { it.isNotBlank() } ?: "BMTC Bus"
                            val canTrack = !item.vehicleNumber.isNullOrBlank()
                            val etaLabel = formatEtaSeconds(item.etaSeconds)
                            val distLabel = formatDistanceMeters(item.distanceMeters)
                            val haltedSuffix = if (item.isHalted == true) " · Halted" else ""
                            val spokenDist = distLabel?.let { ", $it away" }.orEmpty()
                            val spokenHalted = if (item.isHalted == true) ", halted" else ""
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .then(if (canTrack) Modifier.clickable { onTrackVehicle(plate) } else Modifier)
                                        .clearAndSetSemantics {
                                            contentDescription = "$plate $etaLabel$spokenDist$spokenHalted"
                                        },
                            ) {
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DirectionsBus,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = plate,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = etaLabel,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        if (distLabel != null || haltedSuffix.isNotEmpty()) {
                                            Text(
                                                text =
                                                    (distLabel.orEmpty()) +
                                                        if (distLabel != null) haltedSuffix else haltedSuffix.removePrefix(" · "),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                hasPassedOnly -> {
                    Text(
                        text = "Active buses have already passed this stop",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                else -> {
                    Text(
                        text = "No upcoming live buses for this stop",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun formatEtaSeconds(seconds: Int?): String {
    if (seconds == null || seconds < 0) return "ETA unavailable"
    return when {
        seconds <= 30 -> {
            "Arriving now"
        }

        seconds < 60 -> {
            "< 1 min"
        }

        else -> {
            val mins = ((seconds + 30) / 60).coerceAtLeast(1)
            "In $mins min"
        }
    }
}

private fun formatDistanceMeters(meters: Int?): String? {
    if (meters == null || meters <= 0) return null
    return if (meters < 1000) {
        "$meters m"
    } else {
        String.format(java.util.Locale.US, "%.1f km", meters / 1000.0)
    }
}
