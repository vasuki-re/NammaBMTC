package vasuki.nammabmtc.ui.tracking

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SensorsOff
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.delay
import vasuki.nammabmtc.data.api.BmtcV1HealthState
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
import vasuki.nammabmtc.ui.theme.Amber600

@Composable
fun VehicleTrackingScreen(
    viewModel: VehicleTrackingViewModel,
    stalkerEnabled: Boolean = false,
    stalkerState: StalkerState = StalkerState(),
    v1HealthState: BmtcV1HealthState = BmtcV1HealthState(),
    onCheckV1Health: () -> Unit = {},
    onStartVehicleStalker: (
        vehicleId: Int,
        vehicleRegNo: String,
        routeNo: String?,
        targetStop: StalkerStopOption,
        alertOnEveryStop: Boolean,
    ) -> Unit = { _, _, _, _, _ -> },
    onStopStalker: () -> Unit = {},
    hasReturnOrigin: Boolean = false,
    backContentDescription: String = "Back",
    onBack: () -> Unit = { viewModel.resetSearch() },
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()
    val pinnedVehicles by viewModel.pinnedVehicles.collectAsState()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var viewMode by remember { mutableIntStateOf(1) }
    var recenterSignal by remember { mutableIntStateOf(0) }
    var showStalkerSheet by remember { mutableStateOf(false) }
    var preselectedStopIndex by remember { mutableStateOf<Int?>(null) }
    val live = state.liveLocation
    var selectedStopKey by remember(state.selectedVehicle?.vehicleId, live?.vehicleId, viewMode) {
        mutableStateOf<String?>(null)
    }

    LifecycleResumeEffect(Unit) {
        viewModel.setTrackingActive(true)
        onPauseOrDispose { viewModel.setTrackingActive(false) }
    }

    BackHandler(enabled = viewMode == 1 && selectedStopKey != null) {
        selectedStopKey = null
    }

    BackHandler(
        enabled =
            !(viewMode == 1 && selectedStopKey != null) && (
                hasReturnOrigin ||
                    state.isLoading ||
                    state.selectedVehicle != null ||
                    live != null ||
                    state.searchResults.isNotEmpty() ||
                    state.errorMessage != null
            ),
    ) {
        onBack()
    }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
    ) {
        val hasRouteInfo = state.selectedVehicle != null && (live != null || state.routeStops.isNotEmpty())
        if (!hasRouteInfo) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                if (v1HealthState.isDown) {
                    BmtcV1OutageBanner(
                        healthState = v1HealthState,
                        onCheckNow = onCheckV1Health,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShadcnInput(
                        value = state.searchQuery,
                        onValueChange = { viewModel.updateSearchQuery(it) },
                        placeholder = "Enter vehicle number",
                        onSearch = {
                            if (!v1HealthState.isDown) {
                                keyboardController?.hide()
                                focusManager.clearFocus()
                                viewModel.searchVehicle()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    ShadcnButton(
                        text = "Track",
                        onClick = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            viewModel.searchVehicle()
                        },
                        enabled = !v1HealthState.isDown && state.searchQuery.isNotBlank() && !state.isLoading,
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
                                            viewModel.updateSearchQuery(recent)
                                            viewModel.searchVehicle(recent)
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
                                    text = recent,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }

            when {
                state.isLoading -> {
                    ShadcnLoading(
                        text = if (state.selectedVehicle != null) "Loading live tracking..." else "Locating bus...",
                        modifier = Modifier.weight(1f),
                    )
                }

                state.selectedVehicle != null && state.refreshError != null -> {
                    TrackingUnavailableState(
                        icon = Icons.Default.WifiOff,
                        title = "Can't load live location",
                        description = state.refreshError ?: "BMTC did not respond.",
                        actionLabel = "Retry",
                        onAction = viewModel::refreshNow,
                        modifier = Modifier.weight(1f),
                    )
                }

                state.selectedVehicle != null && state.routeStops.isEmpty() -> {
                    TrackingUnavailableState(
                        icon = Icons.Default.DirectionsBus,
                        title = "Waiting for live GPS",
                        description = "BMTC is not reporting this bus right now.",
                        actionLabel = "Check again",
                        onAction = viewModel::refreshNow,
                        modifier = Modifier.weight(1f),
                    )
                }

                state.errorMessage != null -> {
                    ShadcnEmptyState(
                        icon = Icons.Default.DirectionsBus,
                        title = if (state.searchFailed) "Can't search right now" else "Vehicle Not Found",
                        description = state.errorMessage ?: "Check the vehicle number and try again.",
                        modifier = Modifier.weight(1f),
                    )
                }

                state.searchResults.size > 1 && state.selectedVehicle == null -> {
                    LazyColumn(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.searchResults) { vehicle ->
                            ShadcnCard(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { viewModel.trackVehicle(vehicle) },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = vehicle.vehicleRegNo.orEmpty(),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    ShadcnBadge(text = "Track Now")
                                }
                            }
                        }
                    }
                }

                else -> {
                    Column(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        ShadcnEmptyState(
                            icon = Icons.Default.DirectionsBus,
                            title = "Track Any BMTC Bus",
                            description = "Enter vehicle number above or select an active bus to see live location on the map.",
                        )
                        if (pinnedVehicles.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "PINNED BUSES",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(pinnedVehicles) { regNo ->
                                    Row(
                                        modifier =
                                            Modifier
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                                .clickable {
                                                    keyboardController?.hide()
                                                    focusManager.clearFocus()
                                                    viewModel.updateSearchQuery(regNo)
                                                    viewModel.searchVehicle(regNo)
                                                }.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PushPin,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = regNo,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val busPos =
                if (live?.latitude != null &&
                    live.longitude != null &&
                    live.latitude in 11.0..15.5 &&
                    live.longitude in 75.0..80.0
                ) {
                    LatLng(live.latitude, live.longitude)
                } else {
                    null
                }

            val originStation =
                state.routeStops.firstOrNull()?.sourceStation
                    ?: state.routeStops.firstOrNull()?.stationName
                    ?: live?.previousStop
                    ?: "Not Available"
            val destStation =
                state.routeStops.firstOrNull()?.destinationStation
                    ?: state.routeStops.lastOrNull()?.stationName
                    ?: live?.nextStop
                    ?: "Not Available"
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
                                    onClick = onBack,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = backContentDescription,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Default.DirectionsBus,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = live?.vehicleNumber ?: state.selectedVehicle?.vehicleRegNo ?: state.searchQuery,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val displayRouteNo = live?.routeNo ?: state.routeStops.firstOrNull()?.routeNo
                                if (!displayRouteNo.isNullOrEmpty()) {
                                    ShadcnBadge(
                                        text = displayRouteNo,
                                        backgroundColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    )
                                }
                                if (state.isSimulated) {
                                    ShadcnBadge(
                                        text = "ESTIMATED",
                                        backgroundColor = MaterialTheme.colorScheme.tertiaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                    )
                                } else if (live != null) {
                                    LiveStatusBadge(
                                        isTrackerOff = !StalkerEvaluator.isLiveFeed(live, System.currentTimeMillis()),
                                        lastDataChangeAtMillis = state.lastDataChangeAtMillis,
                                    )
                                } else {
                                    ShadcnBadge(
                                        text = "GPS IDLE",
                                        backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (state.isSimulated) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SensorsOff,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Column {
                                            Text(
                                                text = "Estimated Position (API Offline)",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            )
                                            Text(
                                                text = "Simulated along route based on ETA",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
                                            )
                                        }
                                    }
                                    ShadcnButton(
                                        text = if (state.isRefreshing) "Checking..." else "Retry Live",
                                        onClick = viewModel::refreshNow,
                                        enabled = !state.isRefreshing,
                                        variant = ShadcnButtonVariant.OUTLINE,
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = originStation,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color =
                                    if (originStation ==
                                        "Not Available"
                                    ) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = destStation,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color =
                                    if (destStation ==
                                        "Not Available"
                                    ) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                FreshnessLabel(
                                    lastCheckedAtMillis = state.lastCheckedAtMillis,
                                    feedTime = live?.lastRefreshOn,
                                    refreshError =
                                        if (v1HealthState.isDown) {
                                            "BMTC 1.0 API down · showing last known position"
                                        } else {
                                            state.refreshError
                                        },
                                    isSimulated = state.isSimulated,
                                    onRetry = if (v1HealthState.isDown) onCheckV1Health else viewModel::refreshNow,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (stalkerEnabled && !v1HealthState.isDown && !state.isSimulated && state.routeStops.isNotEmpty() &&
                                    state.selectedVehicle?.vehicleId != null
                                ) {
                                    val isCurrentVehicleStalked =
                                        stalkerState.isActive &&
                                            (stalkerState.target as? StalkerTarget.Vehicle)?.vehicleId == state.selectedVehicle?.vehicleId
                                    StalkActionPill(
                                        isStalking = isCurrentVehicleStalked,
                                        onClick = {
                                            preselectedStopIndex = null
                                            showStalkerSheet = true
                                        },
                                    )
                                }
                                ShadcnRefreshIconButton(
                                    isRefreshing = state.isRefreshing || v1HealthState.isChecking,
                                    onClick = if (v1HealthState.isDown) onCheckV1Health else viewModel::refreshNow,
                                    contentDescription = if (v1HealthState.isDown) "Check server status" else "Refresh vehicle location",
                                )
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
                    onItemSelected = { viewMode = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            val currentStopIndex =
                remember(
                    state.routeStops,
                    live?.latitude,
                    live?.longitude,
                    live?.nextStop,
                    live?.previousStop,
                ) {
                    StalkerEvaluator.resolveVehicleStopIndex(state.routeStops, live)
                }

            if (viewMode == 1) {
                val markers =
                    remember(busPos, live?.heading, live?.vehicleNumber, live?.routeNo, live?.nextStop, live?.vehicleId) {
                        if (busPos != null && live != null) {
                            listOf(
                                MapMarkerData(
                                    id = live.vehicleId?.toString() ?: "bus",
                                    position = busPos,
                                    title = (live.vehicleNumber ?: "BMTC Bus") + if (state.isSimulated) " (Estimated)" else "",
                                    snippet =
                                        if (state.isSimulated) {
                                            "Status: Simulated ETA | Next: ${live.nextStop.orEmpty()}"
                                        } else {
                                            "Route: ${live.routeNo.orEmpty()} | Next: ${live.nextStop.orEmpty()}"
                                        },
                                    heading = live.heading ?: 0f,
                                    isBus = true,
                                ),
                            )
                        } else {
                            emptyList()
                        }
                    }

                val stopEntries =
                    remember(state.routeStops) {
                        state.routeStops.mapIndexedNotNull { index, stop ->
                            val lat = stop.latitude
                            val lon = stop.longitude
                            if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                                val key = "${index}_${stop.stationName.orEmpty()}"
                                Triple(key, index, stop)
                            } else {
                                null
                            }
                        }
                    }
                val stopMarkers =
                    remember(stopEntries) {
                        stopEntries.map { (key, _, stop) ->
                            MapStopData(
                                id = key,
                                position = LatLng(stop.latitude!!, stop.longitude!!),
                                name = stop.stationName.orEmpty(),
                                etaText = stop.etaStatus?.takeIf { it.isNotBlank() && it != "N/A" },
                            )
                        }
                    }
                val selectedEntry =
                    remember(selectedStopKey, stopEntries) {
                        stopEntries.firstOrNull { it.first == selectedStopKey }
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
                        busMarkers = markers,
                        stopMarkers = stopMarkers,
                        selectedStopId = selectedStopKey,
                        routeGeometry = state.routeWaypoints,
                        focusPosition = state.focusPosition ?: busPos,
                        trackingKey = state.selectedVehicle?.vehicleId ?: live?.vehicleId,
                        recenterSignal = recenterSignal,
                        onStopClick = { stopMarker ->
                            selectedStopKey = stopMarker.id
                        },
                    )

                    Column(
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (busPos != null) {
                            FloatingActionButton(
                                onClick = { recenterSignal++ },
                                modifier =
                                    Modifier
                                        .align(Alignment.End)
                                        .size(56.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MyLocation,
                                    contentDescription = "Recenter on bus",
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = selectedEntry != null,
                            enter = fadeIn(),
                            exit = fadeOut(),
                        ) {
                            if (selectedEntry != null) {
                                val (_, stopIdx, stop) = selectedEntry
                                val isCurrent = currentStopIndex != -1 && stopIdx == currentStopIndex
                                val isPassed = currentStopIndex != -1 && stopIdx < currentStopIndex
                                val statusLabel =
                                    when {
                                        isCurrent -> "CURRENT"
                                        isPassed -> "PASSED"
                                        else -> "UPCOMING"
                                    }
                                val etaText = stop.etaStatus?.takeIf { it.isNotBlank() && it != "N/A" }
                                val arrivalText = stop.actualArrivalTime?.takeIf { it.isNotBlank() && it != "N/A" }

                                ShadcnCard(modifier = Modifier.fillMaxWidth()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                                    text = stop.stationName.orEmpty().ifBlank { "Selected Stop" },
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            IconButton(
                                                onClick = { selectedStopKey = null },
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

                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            ShadcnBadge(
                                                text = statusLabel,
                                                backgroundColor =
                                                    if (isCurrent) {
                                                        MaterialTheme.colorScheme.primaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.surfaceVariant
                                                    },
                                                contentColor =
                                                    if (isCurrent) {
                                                        MaterialTheme.colorScheme.onPrimaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                            )
                                            val subtitle =
                                                when {
                                                    etaText != null -> "ETA: $etaText"
                                                    arrivalText != null -> "Arrived: $arrivalText"
                                                    else -> "ETA unavailable"
                                                }
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Medium,
                                                color =
                                                    if (isCurrent) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (state.routeStops.isEmpty()) {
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
                                imageVector = Icons.Default.DirectionsBus,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.size(40.dp),
                            )
                            Text(
                                text = "No running trips are available",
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
                        val canStalkStops = stalkerEnabled && !state.isSimulated && state.selectedVehicle?.vehicleId != null
                        if (canStalkStops) {
                            item {
                                Text(
                                    text = "Tap any stop to set a stalk alert",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                            }
                        }
                        itemsIndexed(state.routeStops) { index, stop ->
                            val isCurrent = currentStopIndex != -1 && index == currentStopIndex
                            val isPassed = currentStopIndex != -1 && index < currentStopIndex
                            val activeVehicleTarget = stalkerState.target as? StalkerTarget.Vehicle
                            val isStalkTarget =
                                stalkerState.isActive &&
                                    activeVehicleTarget != null &&
                                    activeVehicleTarget.vehicleId == state.selectedVehicle?.vehicleId &&
                                    activeVehicleTarget.targetStopIndex == index

                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (canStalkStops) {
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
                                    if (isCurrent) {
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
                                    } else if (isPassed) {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .size(20.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(12.dp),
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
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = stop.stationName.orEmpty(),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isCurrent || isStalkTarget) FontWeight.Bold else FontWeight.Normal,
                                            color =
                                                if (isPassed) {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                },
                                            modifier = Modifier.weight(1f, fill = false),
                                        )

                                        if (isCurrent) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            ShadcnBadge(
                                                text = "CURRENT BUS LOCATION",
                                            )
                                        } else if (isStalkTarget) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            ShadcnBadge(
                                                text = "TARGET",
                                                backgroundColor = MaterialTheme.colorScheme.primaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                borderColor = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }

                                    if (!stop.etaStatus.isNullOrEmpty() && stop.etaStatus != "N/A") {
                                        Text(
                                            text = "ETA: ${stop.etaStatus}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color =
                                                if (isCurrent) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        }
                    }
                }
            }

            if (showStalkerSheet) {
                val vehicle = state.selectedVehicle
                val vId = vehicle?.vehicleId
                if (vId != null && state.routeStops.isNotEmpty()) {
                    val regNo = live?.vehicleNumber ?: vehicle.vehicleRegNo ?: state.searchQuery
                    val displayRoute = live?.routeNo ?: state.routeStops.firstOrNull()?.routeNo
                    val currentStopIdx =
                        remember(
                            state.routeStops,
                            live?.latitude,
                            live?.longitude,
                            live?.nextStop,
                            live?.previousStop,
                        ) {
                            StalkerEvaluator.resolveVehicleStopIndex(state.routeStops, live)
                        }
                    val options =
                        remember(state.routeStops, currentStopIdx) {
                            StalkerStopOption.fromVehicleStops(state.routeStops, currentStopIdx)
                        }
                    StalkerSetupSheet(
                        title = "Stalk $regNo",
                        subtitle = displayRoute?.let { "Route $it" } ?: "$originStation → $destStation",
                        stops = options,
                        initialSelectedIndex = preselectedStopIndex,
                        onStartStalking = { targetStop, alertEveryStop ->
                            showStalkerSheet = false
                            onStartVehicleStalker(
                                vId,
                                regNo,
                                displayRoute,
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
private fun BmtcV1OutageBanner(
    healthState: BmtcV1HealthState,
    onCheckNow: () -> Unit,
) {
    val reasonSuffix = healthState.reason?.let { " · $it" }.orEmpty()
    Surface(
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Default.SensorsOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Live tracking unavailable",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = "BMTC 1.0 servers are down$reasonSuffix",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            if (healthState.isChecking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            } else {
                TextButton(onClick = onCheckNow) {
                    Text(
                        text = "Check now",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveStatusBadge(
    isTrackerOff: Boolean,
    lastDataChangeAtMillis: Long?,
) {
    val now by produceState(System.currentTimeMillis(), lastDataChangeAtMillis) {
        while (true) {
            value = System.currentTimeMillis()
            delay(5_000)
        }
    }
    val isStale =
        !isTrackerOff &&
            lastDataChangeAtMillis != null &&
            now - lastDataChangeAtMillis >= 90_000L

    val label =
        when {
            isTrackerOff -> "LAST KNOWN"
            isStale -> "STALE"
            else -> "LIVE"
        }
    val background = MaterialTheme.colorScheme.surfaceVariant
    val content =
        when {
            isTrackerOff -> MaterialTheme.colorScheme.onSurfaceVariant
            isStale -> Amber600
            else -> MaterialTheme.colorScheme.onSurface
        }
    val border =
        when {
            isTrackerOff -> MaterialTheme.colorScheme.outline
            isStale -> Amber600
            else -> MaterialTheme.colorScheme.outline
        }

    ShadcnBadge(
        text = label,
        backgroundColor = background,
        contentColor = content,
        borderColor = border,
    )
}

@Composable
private fun FreshnessLabel(
    lastCheckedAtMillis: Long?,
    feedTime: String?,
    refreshError: String?,
    isSimulated: Boolean,
    onRetry: () -> Unit,
) {
    if (lastCheckedAtMillis == null && feedTime.isNullOrBlank() && refreshError == null) return

    val now by produceState(System.currentTimeMillis(), lastCheckedAtMillis) {
        while (true) {
            value = System.currentTimeMillis()
            delay(5_000)
        }
    }

    val age = lastCheckedAtMillis?.let { (now - it).coerceAtLeast(0L) }
    val ageLabel =
        when {
            age == null -> null
            age < 10_000L -> "checked just now"
            age < 60_000L -> "checked ${age / 1_000}s ago"
            else -> "checked ${age / 60_000}m ago"
        }
    val detail =
        listOfNotNull(
            feedTime?.takeIf { it.isNotBlank() }?.let { "Feed $it" },
            ageLabel,
        ).joinToString(" · ")

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (detail.isNotEmpty()) {
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (refreshError != null) {
            TextButton(
                onClick = onRetry,
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isSimulated) refreshError else "Reconnecting to BMTC · tap to retry",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun TrackingUnavailableState(
    icon: ImageVector,
    title: String,
    description: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ShadcnEmptyState(
            icon = icon,
            title = title,
            description = description,
        )
        ShadcnButton(
            text = actionLabel,
            onClick = onAction,
            leadingIcon = Icons.Default.Refresh,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp),
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}
