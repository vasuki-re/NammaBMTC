package vasuki.nammabmtc
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import vasuki.nammabmtc.data.api.BmtcV1HealthState
import vasuki.nammabmtc.data.model.RouteSearchItem
import vasuki.nammabmtc.data.stalker.StalkerMode
import vasuki.nammabmtc.data.stalker.StalkerNotificationHelper
import vasuki.nammabmtc.data.stalker.StalkerState
import vasuki.nammabmtc.data.stalker.StalkerStopOption
import vasuki.nammabmtc.data.updater.AppUpdateInfo
import vasuki.nammabmtc.data.updater.AppUpdateRepository
import vasuki.nammabmtc.ui.components.UpdateAvailableDialog
import vasuki.nammabmtc.ui.planner.JourneyPlannerScreen
import vasuki.nammabmtc.ui.planner.JourneyPlannerViewModel
import vasuki.nammabmtc.ui.presets.PresetsScreen
import vasuki.nammabmtc.ui.presets.PresetsViewModel
import vasuki.nammabmtc.ui.route.RouteTrackingScreen
import vasuki.nammabmtc.ui.route.RouteTrackingViewModel
import vasuki.nammabmtc.ui.theme.NammaBmtcTheme
import vasuki.nammabmtc.ui.theme.ThemeSelectionSheet
import vasuki.nammabmtc.ui.tracking.VehicleTrackingScreen
import vasuki.nammabmtc.ui.tracking.VehicleTrackingViewModel

class MainActivity : ComponentActivity() {
    private val container by lazy { AppContainer.get(applicationContext) }
    private val themePrefsRepository by lazy { container.themePreferencesRepository }
    private val presetsRepository by lazy { container.presetsRepository }
    private val snapshotStore by lazy { container.snapshotStore }
    private val syncManager by lazy { container.syncManager }
    private val bmtcRepository by lazy { container.bmtcRepository }
    private val bmtcV2Repository by lazy { container.bmtcV2Repository }
    private val bmtcV1HealthMonitor by lazy { container.bmtcV1HealthMonitor }
    private val stalkerManager by lazy { container.stalkerManager }
    private val appUpdateRepository by lazy { AppUpdateRepository(applicationContext) }
    private var pendingStalkerIntent by mutableStateOf<Intent?>(null)
    private val vehicleViewModel: VehicleTrackingViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return VehicleTrackingViewModel(
                    application = application,
                    repository = bmtcRepository,
                    snapshotStore = snapshotStore,
                    presetsRepository = presetsRepository,
                    stalkerManager = stalkerManager,
                    v2Repository = bmtcV2Repository,
                    healthMonitor = bmtcV1HealthMonitor,
                ) as T
            }
        }
    }
    private val routeViewModel: RouteTrackingViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return RouteTrackingViewModel(
                    application = application,
                    repository = bmtcRepository,
                    snapshotStore = snapshotStore,
                    presetsRepository = presetsRepository,
                    stalkerManager = stalkerManager,
                    v2Repository = bmtcV2Repository,
                ) as T
            }
        }
    }
    private val plannerViewModel: JourneyPlannerViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return JourneyPlannerViewModel(
                    application = application,
                    repository = bmtcRepository,
                    presetsRepository = presetsRepository,
                    v2Repository = bmtcV2Repository,
                ) as T
            }
        }
    }
    private val presetsViewModel: PresetsViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return PresetsViewModel(
                    presetsRepository = presetsRepository,
                    repository = bmtcRepository,
                    snapshotStore = snapshotStore,
                    syncManager = syncManager,
                ) as T
            }
        }
    }

    override fun onStart() {
        super.onStart()
        bmtcV1HealthMonitor.startForegroundMonitoring()
    }

    override fun onStop() {
        bmtcV1HealthMonitor.stopForegroundMonitoring()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingStalkerIntent = intent
        enableEdgeToEdge()
        setContent {
            val currentThemeMode by themePrefsRepository.themeMode.collectAsState()
            val useDynamicColor by themePrefsRepository.dynamicColor.collectAsState()
            val checkUpdates by themePrefsRepository.checkUpdates.collectAsState()
            val stalkerEnabled by themePrefsRepository.stalkerEnabled.collectAsState()
            val stalkerDisclaimerAccepted by themePrefsRepository.stalkerDisclaimerAccepted.collectAsState()
            val stalkerState by stalkerManager.state.collectAsState()
            val v1HealthState by bmtcV1HealthMonitor.state.collectAsState()
            var showThemeSheet by remember { mutableStateOf(false) }
            var availableUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }

            LaunchedEffect(checkUpdates) {
                if (checkUpdates) {
                    delay(1500L)
                    val update = appUpdateRepository.checkForUpdate()
                    if (update != null) {
                        availableUpdate = update
                    }
                }
            }

            NammaBmtcTheme(
                themeMode = currentThemeMode,
                useDynamicColor = useDynamicColor,
            ) {
                BmtcAppContent(
                    vehicleViewModel = vehicleViewModel,
                    routeViewModel = routeViewModel,
                    plannerViewModel = plannerViewModel,
                    presetsViewModel = presetsViewModel,
                    stalkerEnabled = stalkerEnabled,
                    stalkerState = stalkerState,
                    v1HealthState = v1HealthState,
                    onCheckV1Health = { vehicleViewModel.checkV1Health() },
                    pendingStalkerIntent = pendingStalkerIntent,
                    onConsumeStalkerIntent = { pendingStalkerIntent = null },
                    onStartRouteStalker = { routeNo, parentId, direction, routeId, targetStop, alertEveryStop ->
                        stalkerManager.startRouteStalking(
                            routeNo = routeNo,
                            routeParentId = parentId,
                            direction = direction,
                            routeId = routeId,
                            targetStationId = targetStop.stationId,
                            targetStationName = targetStop.stationName,
                            targetStopIndex = targetStop.index,
                            targetLat = targetStop.latitude,
                            targetLon = targetStop.longitude,
                            alertOnEveryStop = alertEveryStop,
                        )
                    },
                    onStartVehicleStalker = { vehicleId, regNo, routeNo, targetStop, alertEveryStop ->
                        stalkerManager.startVehicleStalking(
                            vehicleId = vehicleId,
                            vehicleRegNo = regNo,
                            routeNo = routeNo,
                            targetStationId = targetStop.stationId,
                            targetStationName = targetStop.stationName,
                            targetStopIndex = targetStop.index,
                            targetLat = targetStop.latitude,
                            targetLon = targetStop.longitude,
                            alertOnEveryStop = alertEveryStop,
                        )
                    },
                    onStopStalker = { stalkerManager.stopStalking() },
                    onOpenThemeSettings = { showThemeSheet = true },
                )

                if (showThemeSheet) {
                    ThemeSelectionSheet(
                        themeMode = currentThemeMode,
                        onThemeModeChange = { themePrefsRepository.setThemeMode(it) },
                        useDynamicColor = useDynamicColor,
                        onDynamicColorChange = { themePrefsRepository.setDynamicColor(it) },
                        checkUpdates = checkUpdates,
                        onCheckUpdatesChange = { themePrefsRepository.setCheckUpdates(it) },
                        stalkerEnabled = stalkerEnabled,
                        stalkerDisclaimerAccepted = stalkerDisclaimerAccepted,
                        onStalkerEnabledChange = { themePrefsRepository.setStalkerEnabled(it) },
                        onAcceptStalkerDisclaimer = { themePrefsRepository.markStalkerDisclaimerAccepted() },
                        v1HealthState = v1HealthState,
                        onCheckV1Health = { vehicleViewModel.checkV1Health() },
                        onDismissRequest = { showThemeSheet = false },
                    )
                }
                availableUpdate?.let { info ->
                    UpdateAvailableDialog(
                        updateInfo = info,
                        onDismissRequest = { availableUpdate = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingStalkerIntent = intent
    }
}

private enum class BmtcTab(
    val title: String,
    val icon: ImageVector,
) {
    TRACK_BUS("Track Bus", Icons.Default.DirectionsBus),
    ROUTES("Routes", Icons.AutoMirrored.Filled.AltRoute),
    PLANNER("Planner", Icons.Default.Route),
    PRESETS("Presets", Icons.Default.Bookmarks),
}

@Composable
private fun BmtcAppContent(
    vehicleViewModel: VehicleTrackingViewModel,
    routeViewModel: RouteTrackingViewModel,
    plannerViewModel: JourneyPlannerViewModel,
    presetsViewModel: PresetsViewModel,
    stalkerEnabled: Boolean,
    stalkerState: StalkerState,
    v1HealthState: BmtcV1HealthState,
    onCheckV1Health: () -> Unit,
    pendingStalkerIntent: Intent?,
    onConsumeStalkerIntent: () -> Unit,
    onStartRouteStalker: (String, Int, Int, Int?, StalkerStopOption, Boolean) -> Unit,
    onStartVehicleStalker: (Int, String, String?, StalkerStopOption, Boolean) -> Unit,
    onStopStalker: () -> Unit,
    onOpenThemeSettings: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var vehicleReturnTab by remember { mutableStateOf<Int?>(null) }
    val vehicleState by vehicleViewModel.uiState.collectAsState()
    val routeState by routeViewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val openVehicle: (String, Int?) -> Unit = { vehicleNo, returnTab ->
        if (returnTab != null && v1HealthState.isDown) {
            coroutineScope.launch {
                snackbarHostState.showSnackbar("Live bus tracking is unavailable — BMTC 1.0 API is down.")
            }
        } else {
            vehicleReturnTab = returnTab
            selectedTab = 0
            vehicleViewModel.updateSearchQuery(vehicleNo)
            vehicleViewModel.searchVehicle(vehicleNo)
        }
    }

    val navigateBackFromVehicle: () -> Unit = {
        val targetTab = vehicleReturnTab
        vehicleViewModel.resetSearch(clearResults = targetTab != null)
        if (targetTab != null) {
            vehicleReturnTab = null
            selectedTab = targetTab
        }
    }

    LaunchedEffect(pendingStalkerIntent) {
        val intent = pendingStalkerIntent ?: return@LaunchedEffect
        val modeName = intent.getStringExtra(StalkerNotificationHelper.EXTRA_STALK_MODE)
        if (modeName != null) {
            when (modeName) {
                StalkerMode.VEHICLE.name -> {
                    val regNo = intent.getStringExtra(StalkerNotificationHelper.EXTRA_VEHICLE_REG_NO)
                    if (!regNo.isNullOrBlank()) {
                        openVehicle(regNo, null)
                    }
                }

                StalkerMode.ROUTE.name -> {
                    val routeNo = intent.getStringExtra(StalkerNotificationHelper.EXTRA_ROUTE_NO)
                    val parentId = intent.getIntExtra(StalkerNotificationHelper.EXTRA_ROUTE_PARENT_ID, -1)
                    if (!routeNo.isNullOrBlank() && parentId > 0) {
                        vehicleReturnTab = null
                        selectedTab = 1
                        routeViewModel.selectRoute(RouteSearchItem(routeNo, parentId))
                    }
                }
            }
            onConsumeStalkerIntent()
        }
    }

    val hasVehicleDetail =
        selectedTab == 0 && vehicleState.selectedVehicle != null &&
            (vehicleState.liveLocation != null || vehicleState.routeStops.isNotEmpty() || vehicleState.isSimulated)
    val hasRouteDetail = selectedTab == 1 && routeState.routeDetails != null
    val isFullscreen = hasVehicleDetail || hasRouteDetail
    BackHandler(enabled = selectedTab != 0 && !isFullscreen) {
        selectedTab = 0
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (!isFullscreen) {
                BmtcTopBar(onOpenThemeSettings = onOpenThemeSettings)
            }
        },
        bottomBar = {
            if (!isFullscreen) {
                BmtcBottomNavigation(
                    selectedTab = selectedTab,
                    onTabSelected = {
                        vehicleReturnTab = null
                        selectedTab = it
                    },
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
        ) {
            when (selectedTab) {
                0 -> {
                    VehicleTrackingScreen(
                        viewModel = vehicleViewModel,
                        stalkerEnabled = stalkerEnabled,
                        stalkerState = stalkerState,
                        v1HealthState = v1HealthState,
                        onCheckV1Health = onCheckV1Health,
                        onStartVehicleStalker = onStartVehicleStalker,
                        onStopStalker = onStopStalker,
                        hasReturnOrigin = vehicleReturnTab != null,
                        backContentDescription =
                            when (vehicleReturnTab) {
                                1 -> "Back to Routes"
                                2 -> "Back to Planner"
                                else -> "Back"
                            },
                        onBack = navigateBackFromVehicle,
                    )
                }

                1 -> {
                    RouteTrackingScreen(
                        viewModel = routeViewModel,
                        onTrackVehicle = { vehicleNo ->
                            openVehicle(vehicleNo, 1)
                        },
                        stalkerEnabled = stalkerEnabled,
                        stalkerState = stalkerState,
                        v1ApiDown = v1HealthState.isDown,
                        onStartRouteStalker = onStartRouteStalker,
                        onStopStalker = onStopStalker,
                    )
                }

                2 -> {
                    JourneyPlannerScreen(
                        viewModel = plannerViewModel,
                        onTrackBus = { busNo ->
                            openVehicle(busNo, 2)
                        },
                        onOpenRoute = { routeNo, v2RouteId ->
                            vehicleReturnTab = null
                            selectedTab = 1
                            routeViewModel.updateSearchQuery(routeNo)
                            routeViewModel.selectRoute(
                                RouteSearchItem(
                                    routeNo = routeNo,
                                    routeParentId = null,
                                    v2RouteId = v2RouteId,
                                ),
                            )
                        },
                    )
                }

                3 -> {
                    PresetsScreen(
                        viewModel = presetsViewModel,
                        snackbarHostState = snackbarHostState,
                        onApplyJourney = { origin, destination ->
                            selectedTab = 2
                            plannerViewModel.selectRecentJourney(origin to destination)
                        },
                        onApplyRoute = { route ->
                            selectedTab = 1
                            val parentId = route.routeParentId
                            if (parentId != null) {
                                routeViewModel.selectRoute(RouteSearchItem(route.routeNo, parentId))
                            } else {
                                routeViewModel.searchRoute(route.routeNo)
                            }
                        },
                        onApplyVehicle = { regNo ->
                            openVehicle(regNo, null)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BmtcTopBar(onOpenThemeSettings: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.DirectionsBus,
                    contentDescription = "App Logo",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp),
                )

                Column {
                    Text(
                        text = "Namma BMTC",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Real-time Transit Tracker",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            IconButton(
                onClick = onOpenThemeSettings,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Menu,
                    contentDescription = "Menu",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
private fun BmtcBottomNavigation(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BmtcTab.values().forEachIndexed { index, tab ->
                    val isSelected = selectedTab == index
                    Column(
                        modifier =
                            Modifier
                                .weight(1f)
                                .clickable(
                                    interactionSource =
                                        remember {
                                            androidx.compose.foundation.interaction
                                                .MutableInteractionSource()
                                        },
                                    indication = null,
                                ) { onTabSelected(index) }
                                .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .width(52.dp)
                                    .height(28.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        } else {
                                            androidx.compose.ui.graphics.Color.Transparent
                                        },
                                    ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.title,
                                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = tab.title,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
