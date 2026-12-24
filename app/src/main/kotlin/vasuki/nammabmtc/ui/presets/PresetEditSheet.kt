package vasuki.nammabmtc.ui.presets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vasuki.nammabmtc.data.model.StopSearchItem
import vasuki.nammabmtc.ui.components.ShadcnButton
import vasuki.nammabmtc.ui.components.ShadcnButtonVariant
import vasuki.nammabmtc.ui.components.ShadcnInput

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PresetEditSheet(
    viewModel: PresetsViewModel,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state = viewModel.editState.collectAsState().value ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isEditing = state.editingId != null
    val hasJourney = state.originQuery.isNotBlank() && state.destinationQuery.isNotBlank()
    val partialJourney = state.originQuery.isNotBlank() != state.destinationQuery.isNotBlank()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = null,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isEditing) "Edit Preset" else "New Preset",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.size(16.dp))

            SectionLabel("PRESET NAME")
            Spacer(modifier = Modifier.size(6.dp))
            ShadcnInput(
                value = state.name,
                onValueChange = { viewModel.updateName(it) },
                placeholder = "e.g. Daily Commute",
                leadingIcon = null,
                imeAction = ImeAction.Next,
            )

            Spacer(modifier = Modifier.size(16.dp))

            SectionLabel("JOURNEY PLANNER")
            Spacer(modifier = Modifier.size(6.dp))
            ShadcnInput(
                value = state.originQuery,
                onValueChange = { viewModel.updateOriginQuery(it) },
                placeholder = "Origin stop",
                leadingIcon = Icons.Default.Place,
                imeAction = ImeAction.Next,
            )
            if (state.originSuggestions.isNotEmpty()) {
                Spacer(modifier = Modifier.size(4.dp))
                StopSuggestionList(
                    stops = state.originSuggestions,
                    onSelect = { viewModel.selectOrigin(it) },
                )
            }
            Spacer(modifier = Modifier.size(8.dp))
            ShadcnInput(
                value = state.destinationQuery,
                onValueChange = { viewModel.updateDestinationQuery(it) },
                placeholder = "Destination stop",
                leadingIcon = Icons.Default.NearMe,
                imeAction = ImeAction.Next,
            )
            if (state.destinationSuggestions.isNotEmpty()) {
                Spacer(modifier = Modifier.size(4.dp))
                StopSuggestionList(
                    stops = state.destinationSuggestions,
                    onSelect = { viewModel.selectDestination(it) },
                )
            }
            if (partialJourney && !hasJourney) {
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = "Add both stops to save the journey.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.size(16.dp))

            SectionLabel("ROUTE NUMBERS")
            Spacer(modifier = Modifier.size(6.dp))
            ShadcnInput(
                value = state.routeQuery,
                onValueChange = { viewModel.updateRouteQuery(it) },
                placeholder = "Search route number",
                leadingIcon = Icons.AutoMirrored.Filled.AltRoute,
                imeAction = ImeAction.Next,
            )
            if (state.routeQuery.trim().length >= 2 && state.isSearchingRoutes && state.routeResults.isEmpty()) {
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = "Searching routes...",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.routeResults.isNotEmpty()) {
                Spacer(modifier = Modifier.size(4.dp))
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    state.routeResults.forEach { route ->
                        RouteResultRow(
                            label = route.routeNo.orEmpty(),
                            onClick = { viewModel.addRoute(route) },
                        )
                    }
                }
            }
            if (state.routeQuery.isNotBlank() &&
                state.routeQuery.trim().length >= 2 &&
                state.routeResults.none { it.routeNo.equals(state.routeQuery.trim(), ignoreCase = true) } &&
                state.selectedRoutes.none { it.routeNo.equals(state.routeQuery.trim(), ignoreCase = true) }
            ) {
                RouteResultRow(
                    label = "Use \"${state.routeQuery.trim()}\" as typed",
                    onClick = { viewModel.addRouteManual() },
                )
            }
            if (state.selectedRoutes.isNotEmpty()) {
                Spacer(modifier = Modifier.size(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.selectedRoutes.forEach { route ->
                        SelectedChipRow(
                            icon = Icons.AutoMirrored.Filled.AltRoute,
                            label = route.routeNo,
                            onRemove = { viewModel.removeRoute(route.routeNo) },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.size(16.dp))

            SectionLabel("VEHICLE NUMBERS")
            Spacer(modifier = Modifier.size(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ShadcnInput(
                    value = state.vehicleInput,
                    onValueChange = { viewModel.updateVehicleInput(it) },
                    placeholder = "e.g. KA-01-F-1234",
                    leadingIcon = Icons.Default.DirectionsBus,
                    imeAction = ImeAction.Done,
                    onSearch = { viewModel.addVehicle() },
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                ShadcnButton(
                    text = "Add",
                    onClick = { viewModel.addVehicle() },
                    variant = ShadcnButtonVariant.OUTLINE,
                )
            }
            if (state.selectedVehicles.isNotEmpty()) {
                Spacer(modifier = Modifier.size(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.selectedVehicles.forEach { vehicle ->
                        SelectedChipRow(
                            icon = Icons.Default.DirectionsBus,
                            label = vehicle,
                            onRemove = { viewModel.removeVehicle(vehicle) },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.size(20.dp))

            ShadcnButton(
                text = if (isEditing) "Save Changes" else "Save Preset",
                onClick = onSave,
                modifier = Modifier.fillMaxWidth(),
                enabled = state.name.isNotBlank(),
            )
        }
    }
}

@Composable
private fun SectionLabel(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun StopSuggestionList(
    stops: List<StopSearchItem>,
    onSelect: (StopSearchItem) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(max = 180.dp)
                .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        stops.forEach { stop ->
            SuggestionRow(
                icon = Icons.Default.Place,
                label = stop.routeName.orEmpty(),
                onClick = { onSelect(stop) },
            )
        }
    }
}

@Composable
private fun SuggestionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outline, shape)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RouteResultRow(
    label: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outline, shape)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.AltRoute,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "Add",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun SelectedChipRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onRemove: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outline, shape)
                .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Remove",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
