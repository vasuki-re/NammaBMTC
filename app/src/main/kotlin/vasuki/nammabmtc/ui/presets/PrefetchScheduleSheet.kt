package vasuki.nammabmtc.ui.presets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vasuki.nammabmtc.data.model.PresetItem
import vasuki.nammabmtc.data.sync.PrefetchOutcome
import vasuki.nammabmtc.data.sync.PrefetchRunStatus
import vasuki.nammabmtc.data.sync.SyncScheduleState
import vasuki.nammabmtc.ui.components.ShadcnButton
import vasuki.nammabmtc.ui.components.ShadcnButtonVariant
import vasuki.nammabmtc.ui.components.ShadcnCard
import vasuki.nammabmtc.ui.components.ShadcnSegmentedControl
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class QuickCommuteSlot(
    val label: String,
    val hour: Int,
    val minute: Int,
)

private val QUICK_SLOTS =
    listOf(
        QuickCommuteSlot("07:30 AM", 7, 30),
        QuickCommuteSlot("08:30 AM", 8, 30),
        QuickCommuteSlot("05:30 PM", 17, 30),
        QuickCommuteSlot("06:30 PM", 18, 30),
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrefetchScheduleSheet(
    scheduleState: SyncScheduleState,
    lastRunStatus: PrefetchRunStatus,
    isImmediateSyncRunning: Boolean,
    presets: List<PresetItem>,
    hasPrefetchTargets: (PresetItem) -> Boolean,
    computeNextRunDelayMillis: (Int, Int) -> Long,
    onRunNow: () -> Unit,
    onSave: (Boolean, Int, Int, Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val eligiblePresets = remember(presets) { presets.filter(hasPrefetchTargets) }
    val eligibleIds = remember(eligiblePresets) { eligiblePresets.map { it.id }.toSet() }
    val journeyOnlyCount = presets.size - eligiblePresets.size

    var scheduleEnabled by remember { mutableStateOf(scheduleState.enabled) }
    var selectedHour by remember { mutableIntStateOf(scheduleState.hour) }
    var selectedMinute by remember { mutableIntStateOf(scheduleState.minute) }
    var selectedPresetIds by remember(eligibleIds) {
        mutableStateOf(scheduleState.presetIds.intersect(eligibleIds))
    }

    val isPm = selectedHour >= 12
    val hour12 =
        when (val h = selectedHour % 12) {
            0 -> 12
            else -> h
        }
    val formattedTime = String.format(Locale.US, "%02d:%02d %s", hour12, selectedMinute, if (isPm) "PM" else "AM")
    val nextDelayMillis = computeNextRunDelayMillis(selectedHour, selectedMinute)
    val nextRunAtMillis = System.currentTimeMillis() + nextDelayMillis
    val nextDayLabel = if (isSameCalendarDay(nextRunAtMillis, System.currentTimeMillis())) "Today" else "Tomorrow"
    val countdownHours = nextDelayMillis / (1000 * 60 * 60)
    val countdownMinutes = (nextDelayMillis / (1000 * 60)) % 60
    val canSave = !scheduleEnabled || selectedPresetIds.isNotEmpty()
    val hasAnyRunNowTarget = selectedPresetIds.isNotEmpty() || eligiblePresets.any { it.pinned }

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
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Daily Prefetch",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Pre-download routes and buses before peak hours",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.size(12.dp))

            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PrefetchStatusCard(
                    lastRunStatus = lastRunStatus,
                    isRunning = isImmediateSyncRunning,
                    canRunNow = hasAnyRunNowTarget && !isImmediateSyncRunning,
                    onRunNow = onRunNow,
                )

                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                            .clickable {
                                val next = !scheduleEnabled
                                scheduleEnabled = next
                                if (next && selectedPresetIds.isEmpty() && eligiblePresets.isNotEmpty()) {
                                    val pinnedEligible = eligiblePresets.filter { it.pinned }.map { it.id }.toSet()
                                    selectedPresetIds = pinnedEligible.ifEmpty { eligibleIds }
                                }
                            }.padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Scheduled Daily Prefetch",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (scheduleEnabled) "Runs automatically every day" else "Turn on to sync on a daily schedule",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Switch(
                        checked = scheduleEnabled,
                        onCheckedChange = { next ->
                            scheduleEnabled = next
                            if (next && selectedPresetIds.isEmpty() && eligiblePresets.isNotEmpty()) {
                                val pinnedEligible = eligiblePresets.filter { it.pinned }.map { it.id }.toSet()
                                selectedPresetIds = pinnedEligible.ifEmpty { eligibleIds }
                            }
                        },
                    )
                }

                if (scheduleEnabled) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Prefetch Time",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = formattedTime,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            QUICK_SLOTS.forEach { slot ->
                                val isSlotSelected = selectedHour == slot.hour && selectedMinute == slot.minute
                                val chipShape = RoundedCornerShape(10.dp)
                                Row(
                                    modifier =
                                        Modifier
                                            .defaultMinSize(minHeight = 40.dp)
                                            .clip(chipShape)
                                            .background(
                                                if (isSlotSelected) {
                                                    MaterialTheme.colorScheme.primaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.surfaceVariant
                                                },
                                            ).border(
                                                width = 1.dp,
                                                color =
                                                    if (isSlotSelected) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.outline
                                                    },
                                                shape = chipShape,
                                            ).clickable {
                                                selectedHour = slot.hour
                                                selectedMinute = slot.minute
                                            }.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = slot.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSlotSelected) FontWeight.Bold else FontWeight.Medium,
                                        color =
                                            if (isSlotSelected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Hour",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                IconButton(
                                    onClick = { selectedHour = (selectedHour - 1 + 24) % 24 },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Default.Remove, contentDescription = "Decrease hour")
                                }
                                Text(
                                    text = String.format(Locale.US, "%02d", hour12),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                IconButton(
                                    onClick = { selectedHour = (selectedHour + 1) % 24 },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Increase hour")
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Minute",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                IconButton(
                                    onClick = { selectedMinute = (selectedMinute - 5 + 60) % 60 },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Default.Remove, contentDescription = "Decrease minute")
                                }
                                Text(
                                    text = String.format(Locale.US, "%02d", selectedMinute),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                IconButton(
                                    onClick = { selectedMinute = (selectedMinute + 5) % 60 },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Increase minute")
                                }
                            }
                        }

                        ShadcnSegmentedControl(
                            items = listOf("AM", "PM"),
                            selectedIndex = if (isPm) 1 else 0,
                            onItemSelected = { index ->
                                if (index == 0 && selectedHour >= 12) {
                                    selectedHour -= 12
                                } else if (index == 1 && selectedHour < 12) {
                                    selectedHour += 12
                                }
                            },
                        )

                        Text(
                            text = "Next run: $nextDayLabel at $formattedTime (in ${countdownHours}h ${countdownMinutes}m)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Presets (Routes & Buses)",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (eligiblePresets.isNotEmpty()) {
                                val allSelected = selectedPresetIds.size == eligiblePresets.size
                                TextButton(
                                    onClick = {
                                        selectedPresetIds = if (allSelected) emptySet() else eligibleIds
                                    },
                                ) {
                                    Text(if (allSelected) "Clear all" else "Select all")
                                }
                            }
                        }

                        if (eligiblePresets.isEmpty()) {
                            Text(
                                text =
                                    "No presets with routes or buses yet. " +
                                        "Add a route or vehicle number to a preset to schedule daily prefetch.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            eligiblePresets.forEach { preset ->
                                val isChecked = preset.id in selectedPresetIds
                                val rowShape = RoundedCornerShape(10.dp)
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .clip(rowShape)
                                            .background(
                                                if (isChecked) {
                                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                                } else {
                                                    MaterialTheme.colorScheme.surfaceVariant
                                                },
                                            ).border(
                                                width = 1.dp,
                                                color =
                                                    if (isChecked) {
                                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                                    } else {
                                                        MaterialTheme.colorScheme.outline
                                                    },
                                                shape = rowShape,
                                            ).clickable {
                                                selectedPresetIds =
                                                    if (isChecked) {
                                                        selectedPresetIds - preset.id
                                                    } else {
                                                        selectedPresetIds + preset.id
                                                    }
                                            }.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            selectedPresetIds =
                                                if (checked) {
                                                    selectedPresetIds + preset.id
                                                } else {
                                                    selectedPresetIds - preset.id
                                                }
                                        },
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = preset.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = routeAndVehicleSummary(preset),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }

                            if (selectedPresetIds.isEmpty()) {
                                Text(
                                    text = "Select at least one preset to enable scheduled prefetch.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }

                        if (journeyOnlyCount > 0) {
                            val suffix = if (journeyOnlyCount == 1) "" else "s"
                            Text(
                                text = "$journeyOnlyCount journey-only preset$suffix excluded (live-only).",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Text(
                            text =
                                "Note: Android battery optimization or Doze mode may delay exact " +
                                    "background timing when the device is idle.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.size(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ShadcnButton(
                    text = "Cancel",
                    onClick = onDismiss,
                    variant = ShadcnButtonVariant.OUTLINE,
                    modifier = Modifier.weight(1f),
                )
                ShadcnButton(
                    text = "Save",
                    onClick = {
                        onSave(scheduleEnabled, selectedHour, selectedMinute, selectedPresetIds)
                    },
                    enabled = canSave,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PrefetchStatusCard(
    lastRunStatus: PrefetchRunStatus,
    isRunning: Boolean,
    canRunNow: Boolean,
    onRunNow: () -> Unit,
) {
    val (statusIcon, statusTint, statusTitle) =
        when {
            isRunning -> {
                Triple(
                    Icons.Default.Sync,
                    MaterialTheme.colorScheme.primary,
                    "Prefetch in progress",
                )
            }

            lastRunStatus.outcome == PrefetchOutcome.SUCCESS -> {
                Triple(
                    Icons.Default.CheckCircle,
                    MaterialTheme.colorScheme.primary,
                    "Last prefetch succeeded",
                )
            }

            lastRunStatus.outcome == PrefetchOutcome.PARTIAL -> {
                Triple(
                    Icons.Default.WarningAmber,
                    MaterialTheme.colorScheme.tertiary,
                    "Last prefetch partially synced",
                )
            }

            lastRunStatus.outcome == PrefetchOutcome.FAILED -> {
                Triple(
                    Icons.Default.ErrorOutline,
                    MaterialTheme.colorScheme.error,
                    "Last prefetch failed",
                )
            }

            lastRunStatus.outcome == PrefetchOutcome.SKIPPED -> {
                Triple(
                    Icons.Default.Info,
                    MaterialTheme.colorScheme.onSurfaceVariant,
                    "Last prefetch skipped",
                )
            }

            else -> {
                Triple(
                    Icons.Default.Schedule,
                    MaterialTheme.colorScheme.onSurfaceVariant,
                    "No prefetch runs yet",
                )
            }
        }

    val detailText =
        when {
            isRunning -> {
                "Downloading selected routes and buses..."
            }

            lastRunStatus.timestampMillis > 0L -> {
                val timeLabel = formatRelativeTimestamp(lastRunStatus.timestampMillis)
                if (lastRunStatus.message.isNotBlank()) {
                    "$timeLabel · ${lastRunStatus.message}"
                } else {
                    timeLabel
                }
            }

            else -> {
                "Run now to cache offline snapshots immediately"
            }
        }

    ShadcnCard(
        modifier = Modifier.fillMaxWidth(),
        backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (isRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = null,
                        tint = statusTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = statusTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = detailText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ShadcnButton(
                text = if (isRunning) "Prefetching..." else "Prefetch Now",
                onClick = onRunNow,
                variant = ShadcnButtonVariant.OUTLINE,
                enabled = canRunNow,
                leadingIcon = if (isRunning) null else Icons.Default.Sync,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun routeAndVehicleSummary(item: PresetItem): String {
    val parts = mutableListOf<String>()
    if (item.routes.isNotEmpty()) {
        parts.add("${item.routes.size} route${if (item.routes.size == 1) "" else "s"}")
    }
    if (item.vehicles.isNotEmpty()) {
        parts.add("${item.vehicles.size} bus${if (item.vehicles.size == 1) "" else "es"}")
    }
    return parts.joinToString(" · ")
}

private fun isSameCalendarDay(
    aMillis: Long,
    bMillis: Long,
): Boolean {
    val calA = Calendar.getInstance().apply { timeInMillis = aMillis }
    val calB = Calendar.getInstance().apply { timeInMillis = bMillis }
    return calA.get(Calendar.YEAR) == calB.get(Calendar.YEAR) &&
        calA.get(Calendar.DAY_OF_YEAR) == calB.get(Calendar.DAY_OF_YEAR)
}

fun formatRelativeTimestamp(timestampMillis: Long): String {
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { timeInMillis = timestampMillis }
    val timeStr = SimpleDateFormat("hh:mm a", Locale.US).format(Date(timestampMillis))
    if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    ) {
        return "Today, $timeStr"
    }
    val yesterday = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    if (yesterday.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        yesterday.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    ) {
        return "Yesterday, $timeStr"
    }
    val dateStr = SimpleDateFormat("MMM dd", Locale.US).format(Date(timestampMillis))
    return "$dateStr, $timeStr"
}
