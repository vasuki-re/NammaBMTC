package vasuki.nammabmtc.ui.route

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.google.android.gms.maps.model.LatLng
import vasuki.nammabmtc.data.model.ActiveBusItem
import vasuki.nammabmtc.ui.components.ShadcnBadge
import vasuki.nammabmtc.ui.components.ShadcnButton
import vasuki.nammabmtc.ui.components.ShadcnButtonVariant
import vasuki.nammabmtc.ui.components.ShadcnCard
import vasuki.nammabmtc.ui.components.ShadcnEmptyState
import vasuki.nammabmtc.ui.components.ShadcnInput
import vasuki.nammabmtc.ui.components.ShadcnLoading
import vasuki.nammabmtc.ui.components.ShadcnSegmentedControl
import vasuki.nammabmtc.ui.map.BusMapView
import vasuki.nammabmtc.ui.map.MapMarkerData

@Composable
fun RouteTrackingScreen(
    viewModel: RouteTrackingViewModel,
    onTrackVehicle: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var viewMode by remember { mutableIntStateOf(1) }
    BackHandler(enabled = state.selectedBus != null) {
        viewModel.clearSelectedBus()
    }

    BackHandler(enabled = state.selectedBus == null && (state.routeDetails != null || state.matchedRoutes.isNotEmpty())) {
        viewModel.resetSearch()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (state.routeDetails == null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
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
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    ShadcnButton(
                        text = "Search",
                        onClick = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            viewModel.searchRoute()
                        },
                        enabled = state.searchQuery.isNotBlank() && !state.isLoading
                    )
                }

                if (state.recentSearches.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.recentSearches.take(5)) { recent ->
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                    .clickable {
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                        viewModel.selectRecentRoute(recent)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = recent.routeNo,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium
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
                    icon = Icons.Default.AltRoute,
                    title = "Route Not Found",
                    description = state.errorMessage ?: "Check route number and try again"
                )
            } else if (state.matchedRoutes.size > 1 && state.selectedRoute == null) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(state.matchedRoutes) { route ->
                        ShadcnCard(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.selectRoute(route) }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = route.routeNo.orEmpty(),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                ShadcnBadge(text = "View Route")
                            }
                        }
                    }
                }
            } else {
                ShadcnEmptyState(
                    icon = Icons.Default.AltRoute,
                    title = "Search Any BMTC Route",
                    description = "Enter route number to see live running buses on the map."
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
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                ShadcnCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            IconButton(
                                onClick = { viewModel.resetSearch() },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowBack,
                                    contentDescription = "Back",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.DirectionsBus,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = state.selectedRoute?.routeNo ?: state.searchQuery,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    if (state.isOfflineSnapshot) {
                                        ShadcnBadge(
                                            text = "OFFLINE",
                                            backgroundColor = MaterialTheme.colorScheme.tertiaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                    } else {
                                        ShadcnBadge(
                                            text = "${state.activeBuses.size} LIVE"
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "$originName → $destName",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (state.isOfflineSnapshot) {
                                    Text(
                                        text = "Saved snapshot (Live API offline)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        IconButton(
                            onClick = {
                                viewModel.setDirection(if (state.selectedDirection == 0) 1 else 0)
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SwapHoriz,
                                contentDescription = "Switch direction",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                ShadcnSegmentedControl(
                    items = listOf("List View", "Map View"),
                    selectedIndex = viewMode,
                    onItemSelected = { viewMode = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (viewMode == 1) {
                val busMarkers = remember(state.activeBuses) {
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
                                isBus = true
                            )
                        } else null
                    }
                }

                val stopPositions = remember(state.stops) {
                    state.stops.mapNotNull { stop ->
                        val lat = stop.centerLat
                        val lon = stop.centerLong
                        if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                            LatLng(lat, lon)
                        } else null
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f)
                        .clipToBounds()
                ) {
                    BusMapView(
                        modifier = Modifier.fillMaxSize(),
                        busMarkers = busMarkers,
                        stopPositions = stopPositions,
                        routeGeometry = state.routeWaypoints,
                        focusPosition = state.focusPosition,
                        onMarkerClick = { marker ->
                            val bus = state.activeBuses.firstOrNull {
                                it.vehicleId?.toString() == marker.id || it.vehicleNumber == marker.id
                            }
                            if (bus != null) viewModel.selectBus(bus)
                        }
                    )

                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(12.dp)
                    ) {
                        ShadcnBadge(
                            text = "${state.activeBuses.size} Active Buses Running",
                            backgroundColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                            borderColor = MaterialTheme.colorScheme.outline,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    if (state.selectedBus != null) {
                        val bus = state.selectedBus!!
                        val busPlate = bus.vehicleNumber ?: "KA Bus"
                        val service = bus.serviceType ?: "BMTC Ordinary"
                        val eta = bus.eta.orEmpty()

                        ShadcnCard(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.DirectionsBus,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(24.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column {
                                            Text(
                                                text = busPlate,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = service,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { viewModel.clearSelectedBus() },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Close",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }

                                if (eta.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = "ETA: $eta",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }

                                Spacer(modifier = Modifier.height(12.dp))
                                ShadcnButton(
                                    text = "Track Bus $busPlate",
                                    onClick = { onTrackVehicle(busPlate) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            } else {
                val stopBusesMap = remember(state.stops, state.activeBuses) {
                    if (state.stops.isEmpty() || state.activeBuses.isEmpty()) {
                        emptyMap<Int, List<ActiveBusItem>>()
                    } else {
                        val map = mutableMapOf<Int, MutableList<ActiveBusItem>>()
                        val validStops = state.stops.mapIndexedNotNull { index, stop ->
                            val lat = stop.centerLat
                            val lon = stop.centerLong
                            if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                                Triple(index, lat, lon)
                            } else null
                        }

                        if (validStops.isNotEmpty()) {
                            state.activeBuses.forEach { bus ->
                                val bLat = bus.centerLat
                                val bLon = bus.centerLong
                                if (bLat != null && bLon != null && bLat in 11.0..15.5 && bLon in 75.0..80.0) {
                                    var closestStopIndex = -1
                                    var minDistanceSq = Double.MAX_VALUE
                                    for (stop in validStops) {
                                        val dLat = bLat - stop.second
                                        val dLon = bLon - stop.third
                                        val dSq = dLat * dLat + dLon * dLon
                                        if (dSq < minDistanceSq) {
                                            minDistanceSq = dSq
                                            closestStopIndex = stop.first
                                        }
                                    }
                                    if (closestStopIndex != -1) {
                                        map.getOrPut(closestStopIndex) { mutableListOf() }.add(bus)
                                    }
                                }
                            }
                        }
                        map
                    }
                }
                if (state.stops.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AltRoute,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = "No route stops available",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .weight(1f)
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Route Stops (${state.stops.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            ShadcnBadge(
                                text = "${state.activeBuses.size} Active Buses"
                            )
                        }
                        Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    }

                    itemsIndexed(state.stops) { index, stop ->
                        val busesAtStop = stopBusesMap[index].orEmpty()
                        val hasBus = busesAtStop.isNotEmpty()

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(32.dp)
                            ) {
                                if (hasBus) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DirectionsBus,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stop.stationName.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (hasBus) FontWeight.Bold else FontWeight.Normal
                                )
                                Text(
                                    text = "Stop ${index + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (hasBus) {
                                Column(
                                    horizontalAlignment = Alignment.End,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    busesAtStop.forEach { matchingBus ->
                                        ShadcnButton(
                                            text = "Track ${matchingBus.vehicleNumber.orEmpty()}",
                                            onClick = {
                                                matchingBus.vehicleNumber?.let { onTrackVehicle(it) }
                                            },
                                            variant = ShadcnButtonVariant.OUTLINE,
                                            modifier = Modifier.height(34.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    }
                }
                }
            }
        }
    }
}
