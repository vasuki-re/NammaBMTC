package vasuki.nammabmtc.ui.planner

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vasuki.nammabmtc.data.model.RouteLegItem
import vasuki.nammabmtc.data.model.StopSearchItem
import vasuki.nammabmtc.ui.components.ShadcnBadge
import vasuki.nammabmtc.ui.components.ShadcnButton
import vasuki.nammabmtc.ui.components.ShadcnCard
import vasuki.nammabmtc.ui.components.ShadcnEmptyState
import vasuki.nammabmtc.ui.components.ShadcnInput
import vasuki.nammabmtc.ui.components.ShadcnLoading
import java.util.Locale

@Composable
fun JourneyPlannerScreen(
    viewModel: JourneyPlannerViewModel,
    onTrackBus: (String) -> Unit,
    onOpenRoute: (routeNo: String, v2RouteId: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    BackHandler(
        enabled =
            state.isPlanning ||
                state.routes.isNotEmpty() ||
                state.errorMessage != null ||
                state.originSuggestions.isNotEmpty() ||
                state.destinationSuggestions.isNotEmpty(),
    ) {
        viewModel.resetResults()
    }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
        ) {
            ShadcnCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            ShadcnInput(
                                value = state.originQuery,
                                onValueChange = { viewModel.updateOriginQuery(it) },
                                placeholder = "Enter origin stop",
                                leadingIcon = Icons.Default.Place,
                            )
                            if (state.isSearchingOrigin) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 2.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 1.5.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = "Searching stops...",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            if (state.originSuggestions.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                InlineSuggestionsCard(
                                    stops = state.originSuggestions,
                                    onSelect = {
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                        viewModel.selectOrigin(it)
                                    },
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            ShadcnInput(
                                value = state.destinationQuery,
                                onValueChange = { viewModel.updateDestinationQuery(it) },
                                placeholder = "Enter destination stop",
                                leadingIcon = Icons.Default.NearMe,
                            )
                            if (state.isSearchingDestination) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 2.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 1.5.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = "Searching stops...",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            if (state.destinationSuggestions.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                InlineSuggestionsCard(
                                    stops = state.destinationSuggestions,
                                    onSelect = {
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                        viewModel.selectDestination(it)
                                    },
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        IconButton(
                            onClick = { viewModel.swapStops() },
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
                                    imageVector = Icons.Default.SwapVert,
                                    contentDescription = "Swap origin and destination stops",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    ShadcnButton(
                        text = "Find Buses",
                        onClick = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            viewModel.planTrip()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = state.originQuery.isNotBlank() && state.destinationQuery.isNotBlank() && !state.isPlanning,
                    )
                }
            }

            if (state.recentSearches.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.recentSearches.take(5)) { pair ->
                        Row(
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                    .clickable {
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                        viewModel.selectRecentJourney(pair)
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
                                text = "${pair.first} → ${pair.second}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        if (state.isPlanning) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ShadcnLoading(text = "Planning your journey...")
                Text(
                    text = "${state.originQuery.trim()} → ${state.destinationQuery.trim()}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
        } else if (state.errorMessage != null && state.routes.isEmpty()) {
            ShadcnEmptyState(
                icon = Icons.Default.DirectionsBus,
                title = "No Buses Available",
                description = state.errorMessage ?: "Try modifying your stops or searching nearby junctions.",
            )
        } else if (state.routes.isNotEmpty()) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${state.routes.size} Route Options Available",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                ShadcnBadge(
                    text = state.dataSourceLabel ?: "Live Active",
                )
            }

            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val showV2Fares = state.dataSourceLabel != "Fallback · v1"
                items(state.routes) { legs ->
                    JourneyOptionCard(
                        legs = legs,
                        showV2Fares = showV2Fares,
                        onTrackBus = onTrackBus,
                        onOpenRoute = onOpenRoute,
                    )
                }
            }
        }
    }
}

@Composable
private fun InlineSuggestionsCard(
    stops: List<StopSearchItem>,
    onSelect: (StopSearchItem) -> Unit,
) {
    ShadcnCard(
        modifier = Modifier.fillMaxWidth(),
        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
    ) {
        Column {
            stops.take(5).forEachIndexed { index, stop ->
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(stop) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Place,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stop.routeName.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                }
                if (index < stops.take(5).size - 1) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                }
            }
        }
    }
}

@Composable
private fun JourneyOptionCard(
    legs: List<RouteLegItem>,
    showV2Fares: Boolean,
    onTrackBus: (String) -> Unit,
    onOpenRoute: (routeNo: String, v2RouteId: String) -> Unit,
) {
    val firstLeg = legs.firstOrNull()
    val totalDuration = firstLeg?.totalDuration ?: firstLeg?.duration ?: "N/A"
    val isFareIncomplete = firstLeg?.isV2FareIncomplete == true
    val totalFare = if (showV2Fares) firstLeg?.v2TotalFare?.takeIf { it > 0.0 } else null
    val isDirect = legs.size == 1

    ShadcnCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Approx. Journey Time - $totalDuration",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (totalFare != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    ShadcnBadge(
                        text = formatInrFare(totalFare, isFareIncomplete),
                        modifier =
                            Modifier.semantics {
                                contentDescription = formatFareDescription(totalFare, isFareIncomplete)
                            },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(8.dp))

            legs.forEachIndexed { index, leg ->
                val trackTarget = leg.busNo ?: leg.vehicleId?.toString()
                val v2RouteId = leg.v2RouteId
                val isClickable = !trackTarget.isNullOrEmpty() || !v2RouteId.isNullOrEmpty()

                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .then(
                                if (isClickable) {
                                    Modifier
                                        .clickable {
                                            if (!trackTarget.isNullOrEmpty()) {
                                                onTrackBus(trackTarget)
                                            } else if (!v2RouteId.isNullOrEmpty()) {
                                                onOpenRoute(leg.routeNo.orEmpty(), v2RouteId)
                                            }
                                        }.background(MaterialTheme.colorScheme.surfaceVariant)
                                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                } else {
                                    Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                                },
                            ),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f, fill = false),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DirectionsBus,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = leg.routeNo ?: "BMTC",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            ShadcnBadge(
                                text = if (isDirect) "Direct" else "Leg ${index + 1}",
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = leg.fromStationName.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "To: ${leg.toStationName.orEmpty()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                val legFare =
                                    if (showV2Fares && !isDirect) {
                                        leg.v2LegFare?.takeIf { it > 0.0 }
                                    } else {
                                        null
                                    }
                                val hasFrequency = leg.frequencyMinutes != null && leg.frequencyMinutes > 0
                                if (hasFrequency || legFare != null) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (hasFrequency) {
                                            Text(
                                                text = "Every ${leg.frequencyMinutes} min",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        if (hasFrequency && legFare != null) {
                                            Text(
                                                text = "·",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        if (legFare != null) {
                                            Text(
                                                text = formatInrFare(legFare),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier =
                                                    Modifier.semantics {
                                                        contentDescription = "Leg fare ${formatRupeeValue(legFare)} rupees"
                                                    },
                                            )
                                        }
                                    }
                                }
                            }

                            if (!leg.etaFromStation.isNullOrEmpty()) {
                                val timePart =
                                    leg.etaFromStation
                                        .split(" ")
                                        .getOrNull(1)
                                        ?.take(5) ?: leg.etaFromStation
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = timePart,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = "ETD",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                if (index < legs.size - 1) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.ArrowDownward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Change bus at ${leg.toStationName.orEmpty()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }
    }
}

private fun formatRupeeValue(amount: Double): String =
    if (amount % 1.0 == 0.0) {
        amount.toInt().toString()
    } else {
        String.format(Locale.US, "%.1f", amount)
    }

private fun formatInrFare(
    amount: Double,
    incomplete: Boolean = false,
): String {
    val value = formatRupeeValue(amount)
    return if (incomplete) "₹$value+" else "₹$value"
}

private fun formatFareDescription(
    amount: Double,
    incomplete: Boolean,
): String {
    val value = formatRupeeValue(amount)
    return if (incomplete) {
        "Estimated fare from $value rupees, partial"
    } else {
        "Estimated fare $value rupees"
    }
}
