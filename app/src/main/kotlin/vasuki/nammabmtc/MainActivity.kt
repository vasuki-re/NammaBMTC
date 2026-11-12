package vasuki.nammabmtc

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vasuki.nammabmtc.data.model.RouteSearchItem
import vasuki.nammabmtc.data.repository.PresetsRepository
import vasuki.nammabmtc.data.repository.ThemePreferencesRepository
import vasuki.nammabmtc.ui.components.ShadcnBadge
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

    private val themePrefsRepository by lazy { ThemePreferencesRepository(applicationContext) }
    private val presetsRepository by lazy { PresetsRepository(applicationContext) }

    private val vehicleViewModel: VehicleTrackingViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return VehicleTrackingViewModel(application) as T
            }
        }
    }
    private val routeViewModel: RouteTrackingViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return RouteTrackingViewModel(application) as T
            }
        }
    }
    private val plannerViewModel: JourneyPlannerViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return JourneyPlannerViewModel(application) as T
            }
        }
    }
    private val presetsViewModel: PresetsViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return PresetsViewModel(presetsRepository) as T
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val currentThemeMode by themePrefsRepository.themeMode.collectAsState()
            val useDynamicColor by themePrefsRepository.dynamicColor.collectAsState()
            var showThemeSheet by remember { mutableStateOf(false) }

            NammaBmtcTheme(
                themeMode = currentThemeMode,
                useDynamicColor = useDynamicColor
            ) {
                BmtcAppContent(
                    vehicleViewModel = vehicleViewModel,
                    routeViewModel = routeViewModel,
                    plannerViewModel = plannerViewModel,
                    presetsViewModel = presetsViewModel,
                    onOpenThemeSettings = { showThemeSheet = true }
                )

                if (showThemeSheet) {
                    ThemeSelectionSheet(
                        themeMode = currentThemeMode,
                        onThemeModeChange = { themePrefsRepository.setThemeMode(it) },
                        useDynamicColor = useDynamicColor,
                        onDynamicColorChange = { themePrefsRepository.setDynamicColor(it) },
                        onDismissRequest = { showThemeSheet = false }
                    )
                }
            }
        }
    }
}

private enum class BmtcTab(val title: String, val icon: ImageVector) {
    TRACK_BUS("Track Bus", Icons.Default.DirectionsBus),
    ROUTES("Routes", Icons.Default.AltRoute),
    PLANNER("Planner", Icons.Default.Route),
    PRESETS("Presets", Icons.Default.Bookmarks)
}

@Composable
private fun BmtcAppContent(
    vehicleViewModel: VehicleTrackingViewModel,
    routeViewModel: RouteTrackingViewModel,
    plannerViewModel: JourneyPlannerViewModel,
    presetsViewModel: PresetsViewModel,
    onOpenThemeSettings: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val vehicleState by vehicleViewModel.uiState.collectAsState()
    val routeState by routeViewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    val isFullscreen = (selectedTab == 0 && vehicleState.liveLocation != null) ||
            (selectedTab == 1 && routeState.routeDetails != null)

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
                    onTabSelected = { selectedTab = it }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> VehicleTrackingScreen(
                    viewModel = vehicleViewModel
                )
                1 -> RouteTrackingScreen(
                    viewModel = routeViewModel,
                    onTrackVehicle = { vehicleNo ->
                        selectedTab = 0
                        vehicleViewModel.updateSearchQuery(vehicleNo)
                        vehicleViewModel.searchVehicle(vehicleNo)
                    }
                )
                2 -> JourneyPlannerScreen(
                    viewModel = plannerViewModel,
                    onTrackBus = { busNo ->
                        selectedTab = 0
                        vehicleViewModel.updateSearchQuery(busNo)
                        vehicleViewModel.searchVehicle(busNo)
                    }
                )
                3 -> PresetsScreen(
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
                        selectedTab = 0
                        vehicleViewModel.updateSearchQuery(regNo)
                        vehicleViewModel.searchVehicle(regNo)
                    }
                )
            }
        }
    }
}

@Composable
private fun BmtcTopBar(
    onOpenThemeSettings: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.DirectionsBus,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.size(10.dp))
                Column {
                    Text(
                        text = "Namma BMTC",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Real-time Transit Tracker",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ShadcnBadge(
                    text = "BENGALURU",
                    backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    borderColor = MaterialTheme.colorScheme.outline
                )

                IconButton(
                    onClick = onOpenThemeSettings,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Palette,
                        contentDescription = "Theme Settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun BmtcBottomNavigation(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column {
            Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BmtcTab.values().forEachIndexed { index, tab ->
                    val isSelected = selectedTab == index
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.surfaceVariant else androidx.compose.ui.graphics.Color.Transparent
                            )
                            .clickable { onTabSelected(index) }
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.title,
                            tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.size(3.dp))
                        Text(
                            text = tab.title,
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
