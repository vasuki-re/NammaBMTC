package vasuki.nammabmtc.ui.planner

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vasuki.nammabmtc.data.model.RouteLegItem
import vasuki.nammabmtc.data.model.StopSearchItem
import vasuki.nammabmtc.ui.components.ShadcnBadge
import vasuki.nammabmtc.ui.components.ShadcnButton
import vasuki.nammabmtc.ui.components.ShadcnButtonVariant
import vasuki.nammabmtc.ui.components.ShadcnCard
import vasuki.nammabmtc.ui.components.ShadcnEmptyState
import vasuki.nammabmtc.ui.components.ShadcnInput
import vasuki.nammabmtc.ui.components.ShadcnLoading
import vasuki.nammabmtc.ui.theme.Green100
import vasuki.nammabmtc.ui.theme.Green600

@Composable
fun JourneyPlannerScreen(
    viewModel: JourneyPlannerViewModel,
    onTrackBus: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            ShadcnCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            ShadcnInput(
                                value = state.originQuery,
                                onValueChange = { viewModel.updateOriginQuery(it) },
                                placeholder = "From (Origin stop)",
                                leadingIcon = Icons.Default.Place
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            ShadcnInput(
                                value = state.destinationQuery,
                                onValueChange = { viewModel.updateDestinationQuery(it) },
                                placeholder = "To (Destination stop)",
                                leadingIcon = Icons.Default.NearMe
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        IconButton(
                            onClick = { viewModel.swapStops() },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SwapVert,
                                contentDescription = "Swap stops",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    ShadcnButton(
                        text = "Find Buses",
                        onClick = { viewModel.planTrip() },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = state.originQuery.isNotBlank() && state.destinationQuery.isNotBlank() && !state.isPlanning
                    )
                }
            }

            if (state.originSuggestions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                SuggestionsCard(
                    title = "Select Origin Stop",
                    stops = state.originSuggestions,
                    onSelect = { viewModel.selectOrigin(it) }
                )
            } else if (state.destinationSuggestions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                SuggestionsCard(
                    title = "Select Destination Stop",
                    stops = state.destinationSuggestions,
                    onSelect = { viewModel.selectDestination(it) }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val samples = listOf(
                    "Kempegowda Bus Station",
                    "Shivajinagar",
                    "Nelamangala Bus Station",
                    "Basavanahalli",
                    "Jalahalli Cross",
                    "Electronic City"
                )
                items(samples) { name ->
                    ShadcnBadge(
                        text = name,
                        modifier = Modifier.clickable {
                            viewModel.applyQuickChip(name)
                        }
                    )
                }
            }
        }

        if (state.isPlanning) {
            ShadcnLoading(text = "Planning your journey...")
        } else if (state.errorMessage != null && state.routes.isEmpty()) {
            ShadcnEmptyState(
                icon = Icons.Default.DirectionsBus,
                title = "No Buses Available",
                description = state.errorMessage ?: "Try different stops"
            )
        } else if (state.routes.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text(
                        text = "Available Buses (${state.routes.size} Options)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }

                itemsIndexed(state.routes) { index, legs ->
                    JourneyOptionCard(
                        optionNumber = index + 1,
                        legs = legs,
                        onTrackBus = onTrackBus
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        } else {
            ShadcnEmptyState(
                icon = Icons.Default.DirectionsBus,
                title = "BMTC Journey Planner",
                description = "Enter origin and destination to see available buses and track them live."
            )
        }
    }
}

@Composable
private fun SuggestionsCard(
    title: String,
    stops: List<StopSearchItem>,
    onSelect: (StopSearchItem) -> Unit
) {
    ShadcnCard(
        modifier = Modifier.fillMaxWidth(),
        backgroundColor = MaterialTheme.colorScheme.surface
    ) {
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(6.dp))
            stops.take(5).forEach { stop ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(stop) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Place,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stop.routeName.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            }
        }
    }
}

@Composable
private fun JourneyOptionCard(
    optionNumber: Int,
    legs: List<RouteLegItem>,
    onTrackBus: (String) -> Unit
) {
    val firstLeg = legs.firstOrNull()
    val totalDuration = firstLeg?.totalDuration ?: firstLeg?.duration ?: "N/A"
    val totalFare = legs.mapNotNull { it.approxFare }.sum()
    val isDirect = legs.size == 1

    ShadcnCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Approx. Journey Time - $totalDuration",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (totalFare > 0.0) "Approx. Fare - Rs. ${totalFare.toInt()}" else "Fare: Standard",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    color = Green600
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(8.dp))

            legs.forEachIndexed { index, leg ->
                Column(modifier = Modifier.fillMaxWidth()) {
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
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = leg.routeNo ?: "BMTC",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            ShadcnBadge(
                                text = if (isDirect) "Direct" else "Leg ${index + 1}",
                                backgroundColor = if (isDirect) Green100 else MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = if (isDirect) Green600 else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        val trackTarget = leg.busNo ?: leg.vehicleId?.toString()
                        if (!trackTarget.isNullOrEmpty()) {
                            ShadcnButton(
                                text = "Track ${leg.busNo ?: ""}".trim(),
                                onClick = { onTrackBus(trackTarget) },
                                variant = ShadcnButtonVariant.OUTLINE,
                                modifier = Modifier.height(34.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = leg.fromStationName.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "To: ${leg.toStationName.orEmpty()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (!leg.etaFromStation.isNullOrEmpty()) {
                            val timePart = leg.etaFromStation.split(" ").getOrNull(1)?.take(5) ?: leg.etaFromStation
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = timePart,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "ETD",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (index < legs.size - 1) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.ArrowDownward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Change bus at ${leg.toStationName.orEmpty()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}
