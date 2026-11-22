package vasuki.nammabmtc.ui.presets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableIntStateOf
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import vasuki.nammabmtc.data.model.PresetItem
import vasuki.nammabmtc.data.model.PresetRoute
import vasuki.nammabmtc.ui.components.ShadcnButton
import vasuki.nammabmtc.ui.components.ShadcnButtonVariant
import vasuki.nammabmtc.ui.components.ShadcnCard
import vasuki.nammabmtc.ui.components.ShadcnEmptyState

@Composable
fun PresetsScreen(
    viewModel: PresetsViewModel,
    snackbarHostState: SnackbarHostState,
    onApplyJourney: (String, String) -> Unit,
    onApplyRoute: (PresetRoute) -> Unit,
    onApplyVehicle: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val presets by viewModel.presets.collectAsState()
    val editState by viewModel.editState.collectAsState()
    val snapshotTimestamps by viewModel.snapshotTimestamps.collectAsState()
    val isSyncingMap by viewModel.isSyncing.collectAsState()
    val scheduledPresetIds by viewModel.scheduledPresetIds.collectAsState()
    val scope = rememberCoroutineScope()
    var pillForId by remember { mutableStateOf<String?>(null) }
    var showScheduleDialog by remember { mutableStateOf(false) }

    LaunchedEffect(pillForId) {
        if (pillForId != null) {
            delay(4000)
            pillForId = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ShadcnButton(
                    text = "New Preset",
                    onClick = viewModel::startNewPreset,
                    modifier = Modifier.weight(1f),
                    leadingIcon = Icons.Default.Add
                )
                ShadcnButton(
                    text = "Sync",
                    onClick = viewModel::syncAllPinnedPresets,
                    leadingIcon = Icons.Default.Sync
                )
                IconButton(
                    onClick = { showScheduleDialog = true },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = "Commute Sync Schedule",
                        tint = if (viewModel.isScheduleEnabled()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (presets.isNotEmpty()) {
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = "Long press a preset to pin it",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (presets.isEmpty()) {
            ShadcnEmptyState(
                icon = Icons.Default.Bookmarks,
                title = "No Presets Yet",
                description = "Create a preset with a name, then add your journey, route numbers, and bus numbers for one-tap access."
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(
                    presets.sortedWith(
                        compareByDescending<PresetItem> { it.pinned }.thenByDescending { it.createdAt }
                    ),
                    key = { it.id }
                ) { item ->
                    val isSyncing = isSyncingMap[item.id] == true
                    val snapshotTimestamp = snapshotTimestamps[item.id]
                    PresetCard(
                        item = item,
                        isSyncing = isSyncing,
                        snapshotTimestamp = snapshotTimestamp,
                        isScheduled = item.id in scheduledPresetIds,
                        onDownload = { viewModel.downloadPreset(item) },
                        onApplyJourney = onApplyJourney,
                        onApplyRoute = onApplyRoute,
                        onApplyVehicle = onApplyVehicle,
                        onToggleCollapse = { viewModel.toggleCollapsed(item.id) },
                        onTogglePin = {
                            viewModel.togglePinned(item.id)
                            pillForId = null
                        },
                        onLongPress = {
                            pillForId = if (pillForId == item.id) null else item.id
                        },
                        showPinPill = pillForId == item.id,
                        onEdit = { viewModel.startEdit(item) },
                        onDelete = {
                            val removed = viewModel.removePreset(item.id)
                            if (removed != null) {
                                scope.showPresetRemovedSnackbar(snackbarHostState) {
                                    viewModel.restorePreset(removed)
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    if (editState != null) {
        PresetEditSheet(
            viewModel = viewModel,
            snackbarHostState = snackbarHostState,
            onSave = {
                if (viewModel.savePreset()) {
                    scope.showPresetSavedSnackbar(snackbarHostState, "Preset saved")
                }
            },
            onDismiss = viewModel::dismissEdit
        )
    }
    if (showScheduleDialog) {
        var scheduleEnabled by remember { mutableStateOf(viewModel.isScheduleEnabled()) }
        var selectedHour by remember { mutableIntStateOf(viewModel.getScheduledHour()) }
        var selectedMinute by remember { mutableIntStateOf(viewModel.getScheduledMinute()) }
        var selectedPresetIds by remember { mutableStateOf(viewModel.getScheduledPresetIds()) }

        val isPm = selectedHour >= 12
        val hour12 = when (val h = selectedHour % 12) {
            0 -> 12
            else -> h
        }
        val formattedTime = String.format(Locale.US, "%02d:%02d %s", hour12, selectedMinute, if (isPm) "PM" else "AM")

        AlertDialog(
            onDismissRequest = { showScheduleDialog = false },
            title = { Text("Daily Commute Sync") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Automatically pre-download selected preset data before peak hours when the BMTC API is running normally.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Scheduled Prefetch",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Switch(
                            checked = scheduleEnabled,
                            onCheckedChange = { scheduleEnabled = it }
                        )
                    }
                    if (scheduleEnabled) {
                        Divider()
                        Text(
                            text = "Prefetch Time: $formattedTime",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "Hour:", style = MaterialTheme.typography.bodyMedium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        selectedHour = (selectedHour - 1 + 24) % 24
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Remove, contentDescription = "Minus hour")
                                }
                                Text(
                                    text = String.format(Locale.US, "%02d", hour12),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                )
                                IconButton(
                                    onClick = {
                                        selectedHour = (selectedHour + 1) % 24
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Add hour")
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "Minute:", style = MaterialTheme.typography.bodyMedium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        selectedMinute = (selectedMinute - 5 + 60) % 60
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Remove, contentDescription = "Minus minute")
                                }
                                Text(
                                    text = String.format(Locale.US, "%02d", selectedMinute),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                )
                                IconButton(
                                    onClick = {
                                        selectedMinute = (selectedMinute + 5) % 60
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Add minute")
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "Period:", style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ShadcnButton(
                                    text = "AM",
                                    onClick = {
                                        if (selectedHour >= 12) selectedHour -= 12
                                    }
                                )
                                ShadcnButton(
                                    text = "PM",
                                    onClick = {
                                        if (selectedHour < 12) selectedHour += 12
                                    }
                                )
                            }
                        }
                        Divider()
                        Text(
                            text = "Select Presets to Download",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        if (presets.isEmpty()) {
                            Text(
                                text = "No presets available yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 180.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                presets.forEach { p ->
                                    val isChecked = p.id in selectedPresetIds
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                selectedPresetIds = if (isChecked) {
                                                    selectedPresetIds - p.id
                                                } else {
                                                    selectedPresetIds + p.id
                                                }
                                            }
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = isChecked,
                                            onCheckedChange = { checked ->
                                                selectedPresetIds = if (checked) {
                                                    selectedPresetIds + p.id
                                                } else {
                                                    selectedPresetIds - p.id
                                                }
                                            }
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Column {
                                            Text(
                                                text = p.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = summaryLabel(p),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        val nextDelayMillis = viewModel.getNextRunDelayMillis()
                        if (nextDelayMillis != null) {
                            val hours = nextDelayMillis / (1000 * 60 * 60)
                            val minutes = (nextDelayMillis / (1000 * 60)) % 60
                            Text(
                                text = "Next scheduled run in ${hours}h ${minutes}m",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setSchedule(scheduleEnabled, selectedHour, selectedMinute, selectedPresetIds)
                        showScheduleDialog = false
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showScheduleDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun PresetCard(
    item: PresetItem,
    isSyncing: Boolean,
    snapshotTimestamp: Long?,
    isScheduled: Boolean,
    onDownload: () -> Unit,
    onApplyJourney: (String, String) -> Unit,
    onApplyRoute: (PresetRoute) -> Unit,
    onApplyVehicle: (String) -> Unit,
    showPinPill: Boolean,
    onToggleCollapse: () -> Unit,
    onTogglePin: () -> Unit,
    onLongPress: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val hasJourney = item.originName != null && item.destinationName != null
    val dataRows = (if (hasJourney) 1 else 0) + item.routes.size + item.vehicles.size
    val isCollapsible = dataRows > 1
    val isExpanded = !item.collapsed || !isCollapsible

    ShadcnCard(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(item.id) {
                detectTapGestures(onLongPress = { onLongPress() })
            }
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (isCollapsible) {
                                Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(onClick = onToggleCollapse)
                            } else {
                                Modifier
                            }
                        )
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = summaryLabel(item),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (snapshotTimestamp != null) {
                        val timeStr = SimpleDateFormat("hh:mm a", Locale.US).format(Date(snapshotTimestamp))
                        Text(
                            text = "Offline snapshot: $timeStr",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (isScheduled) {
                        Text(
                            text = "Daily prefetch enabled",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                if (isCollapsible) {
                    IconButton(onClick = onToggleCollapse, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (isExpanded) "Collapse preset" else "Expand preset",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                if (item.pinned) {
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = "Pinned",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .size(16.dp)
                    )
                }
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .size(18.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    IconButton(onClick = onDownload, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = Icons.Default.CloudDownload,
                            contentDescription = "Download snapshot",
                            tint = if (snapshotTimestamp != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit preset",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete preset",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = showPinPill,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    Row(
                        modifier = Modifier
                            .shadow(elevation = 4.dp, shape = RoundedCornerShape(50), clip = false)
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(width = 1.dp, color = MaterialTheme.colorScheme.outline, shape = RoundedCornerShape(50))
                            .clickable(onClick = onTogglePin)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = null,
                            tint = if (item.pinned) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (item.pinned) "Unpin" else "Pin",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (hasJourney && isExpanded) {
                Spacer(modifier = Modifier.size(10.dp))
                SectionLabel("JOURNEY PLANNER")
                Spacer(modifier = Modifier.size(4.dp))
                ApplyRow(
                    icon = Icons.Default.Place,
                    label = "${item.originName} → ${item.destinationName}"
                ) {
                    onApplyJourney(item.originName.orEmpty(), item.destinationName.orEmpty())
                }
            }

            if (item.routes.isNotEmpty() && isExpanded) {
                Spacer(modifier = Modifier.size(10.dp))
                SectionLabel("ROUTE NUMBERS")
                Spacer(modifier = Modifier.size(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.routes.forEach { route ->
                        ApplyRow(icon = Icons.Default.AltRoute, label = route.routeNo) {
                            onApplyRoute(route)
                        }
                    }
                }
            }

            if (item.vehicles.isNotEmpty() && isExpanded) {
                Spacer(modifier = Modifier.size(10.dp))
                SectionLabel("VEHICLE NUMBERS")
                Spacer(modifier = Modifier.size(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.vehicles.forEach { regNo ->
                        ApplyRow(icon = Icons.Default.DirectionsBus, label = regNo) {
                            onApplyVehicle(regNo)
                        }
                    }
                }
            }

            if (isExpanded && !hasJourney && item.routes.isEmpty() && item.vehicles.isEmpty()) {
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = "Nothing added yet. Tap edit to add a journey, route, or bus.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ApplyRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.size(16.dp)
        )
    }
}

private fun summaryLabel(item: PresetItem): String {
    val parts = mutableListOf<String>()
    if (item.originName != null && item.destinationName != null) {
        parts.add("journey")
    }
    if (item.routes.isNotEmpty()) {
        parts.add("${item.routes.size} route${if (item.routes.size == 1) "" else "s"}")
    }
    if (item.vehicles.isNotEmpty()) {
        parts.add("${item.vehicles.size} bus${if (item.vehicles.size == 1) "" else "es"}")
    }
    return if (parts.isEmpty()) "Empty preset" else parts.joinToString(" · ")
}
