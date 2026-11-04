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
import vasuki.nammabmtc.ui.components.ShadcnButtonVariant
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
fun RouteTrackingScreen(
    viewModel: RouteTrackingViewModel,
    onTrackVehicle: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    var viewMode by remember { mutableIntStateOf(1) }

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
                        placeholder = "Enter bus route (e.g. 401-AN, 258-C)",
                        onSearch = { viewModel.searchRoute() },
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    ShadcnButton(
                        text = "Search",
                        onClick = { viewModel.searchRoute() },
                        enabled = state.searchQuery.isNotBlank() && !state.isLoading
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val samples = listOf("401-AN", "258-C", "KIA-9", "335-E")
                    items(samples) { sample ->
                        ShadcnBadge(
                            text = sample,
                            modifier = Modifier.clickable {
                                viewModel.updateSearchQuery(sample)
                                viewModel.searchRoute(sample)
                            }
                        )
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
                    description = "Enter route number like 401-AN, 258-C, KIA-9 to see live running buses on the map."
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
                                modifier = Modifier.size(32.dp)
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
                                    ShadcnBadge(
                                        text = "${state.activeBuses.size} LIVE",
                                        backgroundColor = Green100,
                                        contentColor = Green600,
                                        borderColor = Green600
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "$originName → $destName",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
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
                val busMarkers = state.activeBuses.mapNotNull { bus ->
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

                val stopPositions = state.stops.mapNotNull { stop ->
                    val lat = stop.centerLat
                    val lon = stop.centerLong
                    if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                        LatLng(lat, lon)
                    } else null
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
                            borderColor = Green600,
                            contentColor = Green600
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
                                text = "${state.activeBuses.size} Active Buses",
                                backgroundColor = Green100,
                                contentColor = Green600,
                                borderColor = Green600
                            )
                        }
                        Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    }

                    itemsIndexed(state.stops) { index, stop ->
                        val matchingBus = state.activeBuses.firstOrNull { bus ->
                            bus.centerLat != null && stop.centerLat != null &&
                                    Math.abs(bus.centerLat - stop.centerLat) < 0.003 &&
                                    Math.abs((bus.centerLong ?: 0.0) - (stop.centerLong ?: 0.0)) < 0.003
                        }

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
                                if (matchingBus != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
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
                                    fontWeight = if (matchingBus != null) FontWeight.Bold else FontWeight.Normal
                                )
                                Text(
                                    text = "Stop ${index + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (matchingBus != null) {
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

                        Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    }
                }
            }
        }
    }
}
