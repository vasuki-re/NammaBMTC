package vasuki.nammabmtc.ui.tracking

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
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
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
import com.google.android.gms.maps.model.LatLng
import vasuki.nammabmtc.ui.components.ShadcnBadge
import vasuki.nammabmtc.ui.components.ShadcnButton
import vasuki.nammabmtc.ui.components.ShadcnCard
import vasuki.nammabmtc.ui.components.ShadcnEmptyState
import vasuki.nammabmtc.ui.components.ShadcnInput
import vasuki.nammabmtc.ui.components.ShadcnLoading
import vasuki.nammabmtc.ui.components.ShadcnSegmentedControl
import vasuki.nammabmtc.ui.map.BusMapView
import vasuki.nammabmtc.ui.map.MapMarkerData
import vasuki.nammabmtc.ui.theme.Green100
import vasuki.nammabmtc.ui.theme.Green600

@Composable
fun VehicleTrackingScreen(
    viewModel: VehicleTrackingViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    var viewMode by remember { mutableIntStateOf(1) }

    BackHandler(enabled = state.liveLocation != null || state.searchResults.isNotEmpty()) {
        viewModel.resetSearch()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (state.liveLocation == null) {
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
                        placeholder = "Enter vehicle number",
                        onSearch = { viewModel.searchVehicle() },
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    ShadcnButton(
                        text = "Track",
                        onClick = { viewModel.searchVehicle() },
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
                                        viewModel.updateSearchQuery(recent)
                                        viewModel.searchVehicle(recent)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = recent,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            if (state.isLoading) {
                ShadcnLoading(text = "Locating bus...")
            } else if (state.errorMessage != null) {
                ShadcnEmptyState(
                    icon = Icons.Default.DirectionsBus,
                    title = "Vehicle Not Found",
                    description = state.errorMessage ?: "Check vehicle number and try again"
                )
            } else if (state.searchResults.size > 1 && state.selectedVehicle == null) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(state.searchResults) { vehicle ->
                        ShadcnCard(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.trackVehicle(vehicle) }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = vehicle.vehicleRegNo.orEmpty(),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                ShadcnBadge(text = "Track Now")
                            }
                        }
                    }
                }
            } else {
                ShadcnEmptyState(
                    icon = Icons.Default.DirectionsBus,
                    title = "Track Any BMTC Bus",
                    description = "Enter vehicle number above or select an active bus to see live location on the map."
                )
            }
        } else {
            val live = state.liveLocation!!
            val busPos = if (live.latitude != null &&
                live.longitude != null &&
                live.latitude in 11.0..15.5 &&
                live.longitude in 75.0..80.0
            ) {
                LatLng(live.latitude, live.longitude)
            } else null

            val originStation = state.routeStops.firstOrNull()?.sourceStation
                ?: state.routeStops.firstOrNull()?.stationName
                ?: live.previousStop
                ?: "Origin Terminal"
            val destStation = state.routeStops.firstOrNull()?.destinationStation
                ?: state.routeStops.lastOrNull()?.stationName
                ?: live.nextStop
                ?: "Destination Terminal"

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                ShadcnCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { viewModel.resetSearch() },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowBack,
                                        contentDescription = "Back",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Default.DirectionsBus,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = live.vehicleNumber ?: state.searchQuery,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (!live.routeNo.isNullOrEmpty()) {
                                    ShadcnBadge(
                                        text = live.routeNo,
                                        backgroundColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                                val isTrackerOff = live.lastReceivedDateTimeFlag == 1
                                ShadcnBadge(
                                    text = if (isTrackerOff) "LAST KNOWN" else "LIVE",
                                    backgroundColor = if (isTrackerOff) MaterialTheme.colorScheme.surfaceVariant else Green100,
                                    contentColor = if (isTrackerOff) MaterialTheme.colorScheme.onSurfaceVariant else Green600,
                                    borderColor = if (isTrackerOff) MaterialTheme.colorScheme.outline else Green600
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(Green600)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = originStation,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = destStation,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        if (!live.lastRefreshOn.isNullOrEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Last tracked : ${live.lastRefreshOn}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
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
                val markers = remember(busPos, live.heading, live.vehicleNumber, live.routeNo, live.nextStop) {
                    if (busPos != null) {
                        listOf(
                            MapMarkerData(
                                id = live.vehicleId?.toString() ?: "bus",
                                position = busPos,
                                title = live.vehicleNumber ?: "BMTC Bus",
                                snippet = "Route: ${live.routeNo.orEmpty()} | Next: ${live.nextStop.orEmpty()}",
                                heading = live.heading ?: 0f,
                                isBus = true
                            )
                        )
                    } else emptyList()
                }

                val stopPositions = remember(state.routeStops) {
                    state.routeStops.mapNotNull { stop ->
                        val lat = stop.latitude
                        val lon = stop.longitude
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
                        busMarkers = markers,
                        stopPositions = stopPositions,
                        routeGeometry = state.routeWaypoints,
                        focusPosition = state.focusPosition ?: busPos
                    )
                }
            } else {
                val currentStopIndex = remember(state.routeStops, live) {
                    if (state.routeStops.isEmpty()) return@remember -1

                    val cleanNext = live.nextStop?.replace(Regex("\\s*\\(.*?\\)"), "")?.trim()
                    val cleanPrev = live.previousStop?.replace(Regex("\\s*\\(.*?\\)"), "")?.trim()
                    val nameIndex = state.routeStops.indexOfFirst { stop ->
                        val sName = stop.stationName.orEmpty().trim()
                        if (sName.isEmpty()) false
                        else (cleanNext != null && cleanNext.contains(sName, ignoreCase = true)) ||
                                (cleanPrev != null && cleanPrev.contains(sName, ignoreCase = true))
                    }

                    if (nameIndex != -1) {
                        return@remember nameIndex
                    }

                    val busLat = live.latitude
                    val busLon = live.longitude
                    var closestIndex = -1
                    var minDistanceSq = Double.MAX_VALUE
                    if (busLat != null && busLon != null && busLat in 11.0..15.5 && busLon in 75.0..80.0) {
                        state.routeStops.forEachIndexed { index, stop ->
                            val sLat = stop.latitude
                            val sLon = stop.longitude
                            if (sLat != null && sLon != null && sLat in 11.0..15.5 && sLon in 75.0..80.0) {
                                val dLat = sLat - busLat
                                val dLon = sLon - busLon
                                val distSq = dLat * dLat + dLon * dLon
                                if (distSq < minDistanceSq) {
                                    minDistanceSq = distSq
                                    closestIndex = index
                                }
                            }
                        }
                    }

                    if (closestIndex != -1 && minDistanceSq < 0.002) {
                        return@remember closestIndex
                    }

                    val firstUpcoming = state.routeStops.indexOfFirst {
                        it.actualArrivalTime.isNullOrBlank() || it.actualArrivalTime == "N/A"
                    }
                    if (firstUpcoming != -1) firstUpcoming else -1
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(state.routeStops) { index, stop ->
                        val isCurrent = currentStopIndex != -1 && index == currentStopIndex
                        val isPassed = currentStopIndex != -1 && index < currentStopIndex

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(36.dp)
                            ) {
                                if (isCurrent) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(Green600),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DirectionsBus,
                                            contentDescription = null,
                                            tint = androidx.compose.ui.graphics.Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else if (isPassed) {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(12.dp)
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
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = stop.stationName.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isPassed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                                    )

                                    if (isCurrent) {
                                        ShadcnBadge(
                                            text = "CURRENT BUS LOCATION",
                                            backgroundColor = Green100,
                                            contentColor = Green600,
                                            borderColor = Green600
                                        )
                                    }
                                }

                                if (!stop.etaStatus.isNullOrEmpty() && stop.etaStatus != "N/A") {
                                    Text(
                                        text = "ETA: ${stop.etaStatus}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isCurrent) Green600 else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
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
