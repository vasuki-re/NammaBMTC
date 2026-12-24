package vasuki.nammabmtc.data.stalker

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import vasuki.nammabmtc.data.api.BmtcV1ApiStatus
import vasuki.nammabmtc.data.api.BmtcV1HealthMonitor
import vasuki.nammabmtc.data.model.RouteDetailsResponse
import vasuki.nammabmtc.data.model.VehicleTripDetailsResponse
import vasuki.nammabmtc.data.repository.ThemePreferencesRepository

data class ForegroundVehicleTripUpdate(
    val vehicleId: Int,
    val response: VehicleTripDetailsResponse,
    val timestampMillis: Long = System.currentTimeMillis(),
)

data class ForegroundRouteDetailsUpdate(
    val routeParentId: Int,
    val direction: Int,
    val response: RouteDetailsResponse,
    val timestampMillis: Long = System.currentTimeMillis(),
)

class StalkerManager(
    context: Context,
    private val themePreferencesRepository: ThemePreferencesRepository,
    private val healthMonitor: BmtcV1HealthMonitor? = null,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(StalkerState())
    val state: StateFlow<StalkerState> = _state.asStateFlow()

    private val _foregroundVehicleTrips =
        MutableSharedFlow<ForegroundVehicleTripUpdate>(
            extraBufferCapacity = 4,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val foregroundVehicleTrips: SharedFlow<ForegroundVehicleTripUpdate> = _foregroundVehicleTrips.asSharedFlow()

    private val _foregroundRouteDetails =
        MutableSharedFlow<ForegroundRouteDetailsUpdate>(
            extraBufferCapacity = 4,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val foregroundRouteDetails: SharedFlow<ForegroundRouteDetailsUpdate> = _foregroundRouteDetails.asSharedFlow()

    private val _serviceVehicleTrips =
        MutableSharedFlow<ForegroundVehicleTripUpdate>(
            extraBufferCapacity = 4,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val serviceVehicleTrips: SharedFlow<ForegroundVehicleTripUpdate> = _serviceVehicleTrips.asSharedFlow()

    private val _serviceRouteDetails =
        MutableSharedFlow<ForegroundRouteDetailsUpdate>(
            extraBufferCapacity = 4,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val serviceRouteDetails: SharedFlow<ForegroundRouteDetailsUpdate> = _serviceRouteDetails.asSharedFlow()

    @Volatile
    private var activeTarget: StalkerTarget? = null

    init {
        scope.launch {
            themePreferencesRepository.stalkerEnabled.collect { enabled ->
                if (!enabled && _state.value.isActive) {
                    stopStalking()
                }
            }
        }
        healthMonitor?.let { monitor ->
            scope.launch {
                monitor.state.collect { health ->
                    if (health.status == BmtcV1ApiStatus.DOWN && _state.value.isActive) {
                        pauseForApiOutage()
                    }
                }
            }
        }
    }

    fun getCurrentTarget(): StalkerTarget? = activeTarget

    fun publishForegroundVehicleTrip(
        vehicleId: Int,
        response: VehicleTripDetailsResponse,
    ) {
        val target = activeTarget ?: return
        val matches =
            when (target) {
                is StalkerTarget.Vehicle -> target.vehicleId == vehicleId
                is StalkerTarget.Route -> _state.value.trackedVehicleId == vehicleId
            }
        if (matches) {
            _foregroundVehicleTrips.tryEmit(ForegroundVehicleTripUpdate(vehicleId, response))
        }
    }

    fun publishForegroundRouteDetails(
        routeParentId: Int,
        direction: Int,
        response: RouteDetailsResponse,
    ) {
        val target = activeTarget as? StalkerTarget.Route ?: return
        if (target.routeParentId == routeParentId && target.direction == direction) {
            _foregroundRouteDetails.tryEmit(ForegroundRouteDetailsUpdate(routeParentId, direction, response))
        }
    }

    fun publishServiceVehicleTrip(
        vehicleId: Int,
        response: VehicleTripDetailsResponse,
    ) {
        _serviceVehicleTrips.tryEmit(ForegroundVehicleTripUpdate(vehicleId, response))
    }

    fun publishServiceRouteDetails(
        routeParentId: Int,
        direction: Int,
        response: RouteDetailsResponse,
    ) {
        _serviceRouteDetails.tryEmit(ForegroundRouteDetailsUpdate(routeParentId, direction, response))
    }

    fun startVehicleStalking(
        vehicleId: Int,
        vehicleRegNo: String,
        routeNo: String?,
        targetStationId: Int?,
        targetStationName: String,
        targetStopIndex: Int?,
        targetLat: Double?,
        targetLon: Double?,
        alertOnEveryStop: Boolean,
    ) {
        if (!themePreferencesRepository.stalkerEnabled.value) return
        if (healthMonitor?.isDown() == true) return
        val target =
            StalkerTarget.Vehicle(
                vehicleId = vehicleId,
                vehicleRegNo = vehicleRegNo,
                routeNo = routeNo,
                targetStationId = targetStationId,
                targetStationName = targetStationName,
                targetStopIndex = targetStopIndex,
                targetLat = targetLat,
                targetLon = targetLon,
                alertOnEveryStop = alertOnEveryStop,
            )
        startTarget(target, initialRegNo = vehicleRegNo, initialVehicleId = vehicleId)
    }

    fun startRouteStalking(
        routeNo: String,
        routeParentId: Int,
        direction: Int,
        routeId: Int?,
        targetStationId: Int?,
        targetStationName: String,
        targetStopIndex: Int,
        targetLat: Double?,
        targetLon: Double?,
        alertOnEveryStop: Boolean,
    ) {
        if (!themePreferencesRepository.stalkerEnabled.value) return
        if (healthMonitor?.isDown() == true) return
        val target =
            StalkerTarget.Route(
                routeNo = routeNo,
                routeParentId = routeParentId,
                direction = direction,
                routeId = routeId,
                targetStationId = targetStationId,
                targetStationName = targetStationName,
                targetStopIndex = targetStopIndex,
                targetLat = targetLat,
                targetLon = targetLon,
                alertOnEveryStop = alertOnEveryStop,
            )
        startTarget(target, initialRegNo = null, initialVehicleId = null)
    }

    private fun startTarget(
        target: StalkerTarget,
        initialRegNo: String?,
        initialVehicleId: Int?,
    ) {
        activeTarget = target
        _state.value =
            StalkerState(
                isActive = true,
                target = target,
                trackedVehicleId = initialVehicleId,
                trackedVehicleRegNo = initialRegNo,
                statusText = "Starting live stalker for ${target.targetStationName}...",
                lastUpdatedMillis = System.currentTimeMillis(),
            )
        val intent =
            Intent(appContext, BusStalkerService::class.java).apply {
                action = BusStalkerService.ACTION_START
            }
        ContextCompat.startForegroundService(appContext, intent)
    }

    fun updateState(transform: (StalkerState) -> StalkerState) {
        _state.value = transform(_state.value)
    }

    fun stopStalking() {
        activeTarget = null
        _state.value = StalkerState()
        val stopIntent =
            Intent(appContext, BusStalkerService::class.java).apply {
                action = BusStalkerService.ACTION_STOP
            }
        runCatching {
            appContext.stopService(stopIntent)
        }
        StalkerNotificationHelper(appContext).cancelOngoing()
    }

    fun clearActiveStateFromService() {
        activeTarget = null
        _state.value = StalkerState()
    }

    @Synchronized
    fun pauseForApiOutage() {
        val target = activeTarget ?: return
        if (!_state.value.isActive) return
        activeTarget = null
        _state.value = StalkerState()
        StalkerNotificationHelper(appContext).postAlert(
            title = "Bus Stalker Paused",
            body = "BMTC 1.0 tracking servers are currently down. Stalker will re-enable automatically when they recover.",
            target = target,
        )
        val stopIntent =
            Intent(appContext, BusStalkerService::class.java).apply {
                action = BusStalkerService.ACTION_STOP
            }
        runCatching {
            appContext.stopService(stopIntent)
        }
        StalkerNotificationHelper(appContext).cancelOngoing()
    }
}
