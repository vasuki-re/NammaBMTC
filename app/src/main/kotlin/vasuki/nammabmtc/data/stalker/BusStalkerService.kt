package vasuki.nammabmtc.data.stalker

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import vasuki.nammabmtc.AppContainer
import vasuki.nammabmtc.data.api.BmtcV1HealthMonitor
import vasuki.nammabmtc.data.model.RouteStopDetail
import vasuki.nammabmtc.data.model.VehicleTripDetailsResponse
import vasuki.nammabmtc.domain.StalkerEvaluator
import vasuki.nammabmtc.domain.StalkerTripEvaluation
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

class BusStalkerService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private lateinit var notificationHelper: StalkerNotificationHelper
    private var lastOngoingSignature: String? = null

    override fun onCreate() {
        super.onCreate()
        notificationHelper = StalkerNotificationHelper(applicationContext)
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val container = AppContainer.get(applicationContext)
        val stalkerManager = container.stalkerManager

        if (intent?.action == ACTION_STOP) {
            monitorJob?.cancel()
            stalkerManager.clearActiveStateFromService()
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val target = stalkerManager.getCurrentTarget()
        if (target == null || !container.themePreferencesRepository.stalkerEnabled.value) {
            stalkerManager.clearActiveStateFromService()
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        notificationHelper.clearAlerts()
        lastOngoingSignature = null

        val initialNotification = notificationHelper.buildOngoingNotification(stalkerManager.state.value)
        ServiceCompat.startForeground(
            this,
            StalkerNotificationHelper.NOTIFICATION_ID_ONGOING,
            initialNotification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

        startMonitoring(container)
        return START_NOT_STICKY
    }

    private fun startMonitoring(container: AppContainer) {
        monitorJob?.cancel()
        monitorJob =
            serviceScope.launch {
                val stalkerManager = container.stalkerManager
                val repository = container.bmtcRepository
                val healthMonitor = container.bmtcV1HealthMonitor
                val prefs = container.themePreferencesRepository
                val startedAtMillis = System.currentTimeMillis()
                var lastTargetIdentity: StalkerTarget? = null
                var lastNotifiedStopIndex = -1
                var approachingAlertSent = false
                var lockedVehicleId: Int? = null
                var lockedVehicleRegNo: String? = null
                var lockedTripId: Long? = null
                var lastConfirmedStopIndex = 0
                var gpsArrivalConfirmCount = 0
                var lockedOfflineStreak = 0
                var lastRouteRevalidateAtMillis = 0L
                var lastMismatchClearedAtMillis = 0L
                var consecutiveErrors = 0
                var cachedRouteStops: List<RouteStopDetail> = emptyList()
                val mismatchedVehicleIds = mutableSetOf<Int>()
                val activeLockedVehicleId = AtomicInteger(-1)
                val pendingVehicleTrip = Channel<ForegroundVehicleTripUpdate>(Channel.CONFLATED)
                val pendingRouteDetails = Channel<ForegroundRouteDetailsUpdate>(Channel.CONFLATED)
                val wakeupSignal = Channel<Unit>(Channel.CONFLATED)

                launch {
                    stalkerManager.foregroundVehicleTrips.collect { update ->
                        val active = stalkerManager.getCurrentTarget() ?: return@collect
                        val matches =
                            when (active) {
                                is StalkerTarget.Vehicle -> active.vehicleId == update.vehicleId
                                is StalkerTarget.Route -> activeLockedVehicleId.get() == update.vehicleId
                            }
                        if (!matches) return@collect
                        pendingVehicleTrip.trySend(update)
                        wakeupSignal.trySend(Unit)
                    }
                }
                launch {
                    stalkerManager.foregroundRouteDetails.collect { update ->
                        val active = stalkerManager.getCurrentTarget() as? StalkerTarget.Route ?: return@collect
                        if (active.routeParentId != update.routeParentId || active.direction != update.direction) {
                            return@collect
                        }
                        pendingRouteDetails.trySend(update)
                        wakeupSignal.trySend(Unit)
                    }
                }

                while (isActive) {
                    if (!prefs.stalkerEnabled.value) {
                        stalkerManager.clearActiveStateFromService()
                        stopForegroundAndSelf()
                        return@launch
                    }
                    val target = stalkerManager.getCurrentTarget()
                    if (target == null) {
                        stalkerManager.clearActiveStateFromService()
                        stopForegroundAndSelf()
                        return@launch
                    }

                    if (target !== lastTargetIdentity) {
                        lastTargetIdentity = target
                        lastNotifiedStopIndex = -1
                        approachingAlertSent = false
                        lockedVehicleId = (target as? StalkerTarget.Vehicle)?.vehicleId
                        activeLockedVehicleId.set(lockedVehicleId ?: -1)
                        lockedVehicleRegNo = (target as? StalkerTarget.Vehicle)?.vehicleRegNo
                        lockedTripId = null
                        lastConfirmedStopIndex = 0
                        gpsArrivalConfirmCount = 0
                        lockedOfflineStreak = 0
                        lastRouteRevalidateAtMillis = 0L
                        lastMismatchClearedAtMillis = 0L
                        cachedRouteStops = emptyList()
                        mismatchedVehicleIds.clear()
                        lastOngoingSignature = null
                        pendingVehicleTrip.drain()
                        pendingRouteDetails.drain()
                        wakeupSignal.drain()
                    }

                    if (System.currentTimeMillis() - startedAtMillis >= MAX_SESSION_MS) {
                        notificationHelper.postAlert(
                            title = "Bus Stalker Stopped",
                            body = "Stopped monitoring ${target.targetStationName} after 3 hours.",
                            target = target,
                        )
                        stalkerManager.clearActiveStateFromService()
                        stopForegroundAndSelf()
                        return@launch
                    }

                    if (!isNetworkAvailable()) {
                        val offlineStatus = "Waiting for internet · ${target.targetStationName}"
                        if (stalkerManager.state.value.statusText != offlineStatus) {
                            stalkerManager.updateState {
                                it.copy(
                                    statusText = offlineStatus,
                                    errorMessage = "No internet connection",
                                )
                            }
                            refreshOngoingIfChanged(stalkerManager.state.value)
                        }
                        awaitNetworkAvailable(OFFLINE_WAIT_TIMEOUT_MS)
                        continue
                    }

                    var pollDelayMs = NORMAL_POLL_MS
                    try {
                        when (target) {
                            is StalkerTarget.Vehicle -> {
                                val pushedTrip =
                                    pendingVehicleTrip
                                        .tryReceive()
                                        .getOrNull()
                                        ?.takeIf { it.vehicleId == target.vehicleId }
                                val response: VehicleTripDetailsResponse? =
                                    if (pushedTrip != null) {
                                        consecutiveErrors = 0
                                        pushedTrip.response
                                    } else {
                                        val tripResult = repository.getVehicleTripDetails(target.vehicleId)
                                        if (tripResult.isFailure) {
                                            consecutiveErrors++
                                            handleTransientError(
                                                stalkerManager = stalkerManager,
                                                healthMonitor = healthMonitor,
                                                target = target,
                                                consecutiveErrors = consecutiveErrors,
                                            )?.let { return@launch }
                                            pollDelayMs = errorBackoffMs(consecutiveErrors)
                                            null
                                        } else {
                                            consecutiveErrors = 0
                                            tripResult.getOrNull()!!.also {
                                                stalkerManager.publishServiceVehicleTrip(target.vehicleId, it)
                                            }
                                        }
                                    }
                                if (response != null) {
                                    val rawEval =
                                        StalkerEvaluator.evaluateVehicleTrip(
                                            response = response,
                                            target = target,
                                            minStopIndex = lastConfirmedStopIndex,
                                        )
                                    val eval =
                                        if (rawEval != null &&
                                            lockedTripId != null &&
                                            rawEval.tripId != null &&
                                            rawEval.tripId != lockedTripId
                                        ) {
                                            lastConfirmedStopIndex = 0
                                            gpsArrivalConfirmCount = 0
                                            lastNotifiedStopIndex = -1
                                            approachingAlertSent = false
                                            lockedTripId = rawEval.tripId
                                            StalkerEvaluator.evaluateVehicleTrip(
                                                response = response,
                                                target = target,
                                                minStopIndex = 0,
                                            )
                                        } else {
                                            if (rawEval?.tripId != null && lockedTripId == null) {
                                                lockedTripId = rawEval.tripId
                                            }
                                            rawEval
                                        }

                                    if (eval == null) {
                                        gpsArrivalConfirmCount = 0
                                        stalkerManager.updateState {
                                            it.copy(
                                                statusText = "Waiting for live GPS from ${target.vehicleRegNo}...",
                                                lastUpdatedMillis = System.currentTimeMillis(),
                                                errorMessage = null,
                                            )
                                        }
                                        refreshOngoingIfChanged(stalkerManager.state.value)
                                        pollDelayMs = computeAdaptiveDelayMs(null, isWaiting = true)
                                    } else {
                                        if (eval.currentStopIndex > lastConfirmedStopIndex) {
                                            lastConfirmedStopIndex = eval.currentStopIndex
                                        }
                                        if (!eval.targetReached) {
                                            gpsArrivalConfirmCount = 0
                                        } else if (!eval.isAuthoritativeArrival) {
                                            gpsArrivalConfirmCount++
                                        }
                                        val liveReg =
                                            response.liveLocation?.firstOrNull()?.vehicleNumber
                                                ?: target.vehicleRegNo
                                        val confirmNow =
                                            eval.isAuthoritativeArrival ||
                                                gpsArrivalConfirmCount >= REQUIRED_GPS_CONFIRMATIONS
                                        val finished =
                                            handleEvaluation(
                                                stalkerManager = stalkerManager,
                                                target = target,
                                                vehicleId = target.vehicleId,
                                                vehicleRegNo = liveReg,
                                                eval = eval,
                                                confirmArrival = confirmNow,
                                                lastNotifiedStopIndex = lastNotifiedStopIndex,
                                                approachingAlertSent = approachingAlertSent,
                                                onStopNotified = { lastNotifiedStopIndex = it },
                                                onApproachingSent = { approachingAlertSent = true },
                                            )
                                        if (finished) return@launch
                                        pollDelayMs =
                                            if (eval.targetReached) {
                                                CONFIRM_ARRIVAL_POLL_MS
                                            } else {
                                                computeAdaptiveDelayMs(eval, isWaiting = false)
                                            }
                                    }
                                }
                            }

                            is StalkerTarget.Route -> {
                                val now = System.currentTimeMillis()
                                val pushedRoute =
                                    pendingRouteDetails
                                        .tryReceive()
                                        .getOrNull()
                                        ?.takeIf { it.routeParentId == target.routeParentId && it.direction == target.direction }
                                val pushedTrip = pendingVehicleTrip.tryReceive().getOrNull()
                                val hasMatchingPushedTrip = pushedTrip != null && pushedTrip.vehicleId == lockedVehicleId
                                val shouldCheckRoute =
                                    pushedRoute != null ||
                                        (
                                            !hasMatchingPushedTrip && (
                                                lockedVehicleId == null ||
                                                    lockedOfflineStreak >= MAX_LOCKED_OFFLINE_STREAK ||
                                                    (
                                                        now - lastRouteRevalidateAtMillis >= ROUTE_REVALIDATE_MS &&
                                                            (stalkerManager.state.value.stopsRemaining ?: 99) > 5
                                                    )
                                            )
                                        )

                                if (shouldCheckRoute) {
                                    if (now - lastMismatchClearedAtMillis >= ROUTE_REVALIDATE_MS) {
                                        mismatchedVehicleIds.clear()
                                        lastMismatchClearedAtMillis = now
                                    }
                                    val details =
                                        if (pushedRoute != null) {
                                            consecutiveErrors = 0
                                            pushedRoute.response
                                        } else {
                                            val routeResult = repository.getRouteDetails(target.routeParentId)
                                            if (routeResult.isFailure) {
                                                if (lockedVehicleId == null) {
                                                    consecutiveErrors++
                                                    handleTransientError(
                                                        stalkerManager = stalkerManager,
                                                        healthMonitor = healthMonitor,
                                                        target = target,
                                                        consecutiveErrors = consecutiveErrors,
                                                    )?.let { return@launch }
                                                    pollDelayMs = errorBackoffMs(consecutiveErrors)
                                                    waitForNextPollOrSync(pollDelayMs, wakeupSignal)
                                                    continue
                                                }
                                                null
                                            } else {
                                                routeResult.getOrNull()!!.also {
                                                    stalkerManager.publishServiceRouteDetails(
                                                        target.routeParentId,
                                                        target.direction,
                                                        it,
                                                    )
                                                }
                                            }
                                        }
                                    if (details != null) {
                                        lastRouteRevalidateAtMillis = now
                                        val dirData = if (target.direction == 0) details.up else details.down
                                        val stops = dirData?.stops.orEmpty()
                                        if (stops.isNotEmpty()) {
                                            cachedRouteStops = stops
                                        }
                                        val activeBuses = dirData?.activeBuses.orEmpty()
                                        val candidate =
                                            StalkerEvaluator.selectUpstreamCandidate(
                                                activeBuses = activeBuses,
                                                routeStops = cachedRouteStops,
                                                targetStopIndex = target.targetStopIndex,
                                                preferredVehicleId =
                                                    if (lockedOfflineStreak >=
                                                        MAX_LOCKED_OFFLINE_STREAK
                                                    ) {
                                                        null
                                                    } else {
                                                        lockedVehicleId
                                                    },
                                                excludedVehicleIds = mismatchedVehicleIds,
                                            )

                                        if (candidate == null || candidate.vehicleId == null) {
                                            consecutiveErrors = 0
                                            lockedVehicleId = null
                                            activeLockedVehicleId.set(-1)
                                            lockedVehicleRegNo = null
                                            lockedTripId = null
                                            lastConfirmedStopIndex = 0
                                            gpsArrivalConfirmCount = 0
                                            lockedOfflineStreak = 0
                                            mismatchedVehicleIds.clear()
                                            stalkerManager.updateState {
                                                it.copy(
                                                    trackedVehicleId = null,
                                                    trackedVehicleRegNo = null,
                                                    currentStopName = null,
                                                    nextStopName = null,
                                                    etaMinutesToTarget = null,
                                                    etaClockTime = null,
                                                    stopsRemaining = null,
                                                    statusText = "Waiting for an approaching bus before ${target.targetStationName}...",
                                                    lastUpdatedMillis = now,
                                                    errorMessage = null,
                                                )
                                            }
                                            refreshOngoingIfChanged(stalkerManager.state.value)
                                            pollDelayMs = computeAdaptiveDelayMs(null, isWaiting = true)
                                            waitForNextPollOrSync(pollDelayMs, wakeupSignal)
                                            continue
                                        }

                                        if (lockedVehicleId != candidate.vehicleId) {
                                            lockedVehicleId = candidate.vehicleId
                                            activeLockedVehicleId.set(candidate.vehicleId)
                                            lockedVehicleRegNo = candidate.vehicleNumber
                                            lockedTripId = null
                                            lastConfirmedStopIndex = 0
                                            gpsArrivalConfirmCount = 0
                                            lockedOfflineStreak = 0
                                            lastNotifiedStopIndex = -1
                                            approachingAlertSent = false
                                        } else if (!candidate.vehicleNumber.isNullOrBlank()) {
                                            lockedVehicleRegNo = candidate.vehicleNumber
                                        }
                                    }
                                }

                                val currentVehicleId = lockedVehicleId
                                if (currentVehicleId == null) {
                                    pollDelayMs = computeAdaptiveDelayMs(null, isWaiting = true)
                                } else {
                                    val matchingPushedTrip = pushedTrip?.takeIf { it.vehicleId == currentVehicleId }
                                    val response: VehicleTripDetailsResponse? =
                                        if (matchingPushedTrip != null) {
                                            consecutiveErrors = 0
                                            matchingPushedTrip.response
                                        } else {
                                            val tripResult = repository.getVehicleTripDetails(currentVehicleId)
                                            if (tripResult.isFailure) {
                                                consecutiveErrors++
                                                handleTransientError(
                                                    stalkerManager = stalkerManager,
                                                    healthMonitor = healthMonitor,
                                                    target = target,
                                                    consecutiveErrors = consecutiveErrors,
                                                )?.let { return@launch }
                                                pollDelayMs = errorBackoffMs(consecutiveErrors)
                                                null
                                            } else {
                                                consecutiveErrors = 0
                                                tripResult.getOrNull()!!.also {
                                                    stalkerManager.publishServiceVehicleTrip(currentVehicleId, it)
                                                }
                                            }
                                        }
                                    if (response != null) {
                                        val rawEval =
                                            StalkerEvaluator.evaluateVehicleTrip(
                                                response = response,
                                                target = target,
                                                minStopIndex = lastConfirmedStopIndex,
                                            )

                                        if (rawEval?.routeMismatch == true) {
                                            mismatchedVehicleIds.add(currentVehicleId)
                                            lockedVehicleId = null
                                            activeLockedVehicleId.set(-1)
                                            lockedVehicleRegNo = null
                                            lockedTripId = null
                                            lastConfirmedStopIndex = 0
                                            gpsArrivalConfirmCount = 0
                                            lockedOfflineStreak = 0
                                            waitForNextPollOrSync(MISMATCH_RETRY_MS, wakeupSignal)
                                            continue
                                        }

                                        val eval =
                                            if (rawEval != null &&
                                                lockedTripId != null &&
                                                rawEval.tripId != null &&
                                                rawEval.tripId != lockedTripId
                                            ) {
                                                lastConfirmedStopIndex = 0
                                                gpsArrivalConfirmCount = 0
                                                lastNotifiedStopIndex = -1
                                                approachingAlertSent = false
                                                lockedTripId = rawEval.tripId
                                                StalkerEvaluator.evaluateVehicleTrip(
                                                    response = response,
                                                    target = target,
                                                    minStopIndex = 0,
                                                )
                                            } else {
                                                if (rawEval?.tripId != null && lockedTripId == null) {
                                                    lockedTripId = rawEval.tripId
                                                }
                                                rawEval
                                            }

                                        val regNo =
                                            response.liveLocation?.firstOrNull()?.vehicleNumber
                                                ?: lockedVehicleRegNo
                                                ?: "Bus #$currentVehicleId"
                                        lockedVehicleRegNo = regNo

                                        if (eval == null) {
                                            gpsArrivalConfirmCount = 0
                                            lockedOfflineStreak++
                                            if (lockedOfflineStreak >= MAX_LOCKED_OFFLINE_STREAK) {
                                                lockedVehicleId = null
                                                activeLockedVehicleId.set(-1)
                                            }
                                            stalkerManager.updateState {
                                                it.copy(
                                                    trackedVehicleId = currentVehicleId,
                                                    trackedVehicleRegNo = regNo,
                                                    statusText = "Tracking $regNo toward ${target.targetStationName}...",
                                                    lastUpdatedMillis = System.currentTimeMillis(),
                                                    errorMessage = null,
                                                )
                                            }
                                            refreshOngoingIfChanged(stalkerManager.state.value)
                                            pollDelayMs = computeAdaptiveDelayMs(null, isWaiting = true)
                                        } else {
                                            if (eval.currentStopIndex > lastConfirmedStopIndex) {
                                                lastConfirmedStopIndex = eval.currentStopIndex
                                            }
                                            if (!eval.targetReached) {
                                                gpsArrivalConfirmCount = 0
                                            } else if (!eval.isAuthoritativeArrival) {
                                                gpsArrivalConfirmCount++
                                            }
                                            lockedOfflineStreak = if (eval.isLive) 0 else lockedOfflineStreak + 1
                                            val confirmNow =
                                                eval.isAuthoritativeArrival ||
                                                    gpsArrivalConfirmCount >= REQUIRED_GPS_CONFIRMATIONS
                                            val finished =
                                                handleEvaluation(
                                                    stalkerManager = stalkerManager,
                                                    target = target,
                                                    vehicleId = currentVehicleId,
                                                    vehicleRegNo = regNo,
                                                    eval = eval,
                                                    confirmArrival = confirmNow,
                                                    lastNotifiedStopIndex = lastNotifiedStopIndex,
                                                    approachingAlertSent = approachingAlertSent,
                                                    onStopNotified = { lastNotifiedStopIndex = it },
                                                    onApproachingSent = { approachingAlertSent = true },
                                                )
                                            if (finished) return@launch
                                            pollDelayMs =
                                                if (eval.targetReached) {
                                                    CONFIRM_ARRIVAL_POLL_MS
                                                } else {
                                                    computeAdaptiveDelayMs(eval, isWaiting = false)
                                                }
                                        }
                                    }
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        consecutiveErrors++
                        handleTransientError(
                            stalkerManager = stalkerManager,
                            healthMonitor = healthMonitor,
                            target = target,
                            consecutiveErrors = consecutiveErrors,
                        )?.let { return@launch }
                        pollDelayMs = errorBackoffMs(consecutiveErrors)
                    }

                    waitForNextPollOrSync(pollDelayMs, wakeupSignal)
                }
            }
    }

    private suspend fun waitForNextPollOrSync(
        delayMs: Long,
        wakeupSignal: Channel<Unit>,
    ) {
        withTimeoutOrNull(delayMs) {
            wakeupSignal.receive()
        }
    }

    private fun handleEvaluation(
        stalkerManager: StalkerManager,
        target: StalkerTarget,
        vehicleId: Int,
        vehicleRegNo: String,
        eval: StalkerTripEvaluation,
        confirmArrival: Boolean,
        lastNotifiedStopIndex: Int,
        approachingAlertSent: Boolean,
        onStopNotified: (Int) -> Unit,
        onApproachingSent: () -> Unit,
    ): Boolean {
        val labelPrefix =
            when (target) {
                is StalkerTarget.Route -> "${target.routeNo} ($vehicleRegNo)"
                is StalkerTarget.Vehicle -> vehicleRegNo
            }

        if (eval.targetReached && confirmArrival) {
            notificationHelper.postAlert(
                title = "Arrived at ${target.targetStationName}",
                body = "$labelPrefix has reached ${target.targetStationName}. Stalking ended.",
                target = target,
            )
            stalkerManager.clearActiveStateFromService()
            stopForegroundAndSelf()
            return true
        }

        val statusLine =
            when {
                eval.targetReached -> "$labelPrefix arriving at ${target.targetStationName}"
                eval.etaMinutesToTarget == null -> "Tracking $labelPrefix toward ${target.targetStationName}"
                eval.etaMinutesToTarget == 0 -> "$labelPrefix arriving at ${target.targetStationName}"
                eval.etaMinutesToTarget == 1 -> "Reaching ${target.targetStationName} in ~1 min"
                else -> "Reaching ${target.targetStationName} in ~${eval.etaMinutesToTarget} mins"
            }

        stalkerManager.updateState {
            it.copy(
                trackedVehicleId = vehicleId,
                trackedVehicleRegNo = vehicleRegNo,
                currentStopName = eval.currentStopName,
                nextStopName = eval.nextStopName,
                etaMinutesToTarget = if (eval.targetReached) 0 else eval.etaMinutesToTarget,
                etaClockTime = eval.etaClockTime,
                stopsRemaining = if (eval.targetReached) 0 else eval.stopsRemaining,
                statusText = statusLine,
                lastUpdatedMillis = System.currentTimeMillis(),
                errorMessage = null,
            )
        }
        refreshOngoingIfChanged(stalkerManager.state.value)

        val currentIdx = eval.currentStopIndex
        val stopName = eval.currentStopName
        val shouldAdvanceStop =
            target.alertOnEveryStop &&
                currentIdx >= 0 &&
                currentIdx > lastNotifiedStopIndex &&
                !stopName.isNullOrBlank()
        if (shouldAdvanceStop) {
            maybePostStopAlert(
                target = target,
                labelPrefix = labelPrefix,
                stopName = stopName.orEmpty(),
                eval = eval,
                lastNotifiedStopIndex = lastNotifiedStopIndex,
            )
            onStopNotified(currentIdx)
        }

        val isApproaching = (eval.stopsRemaining <= 1) || (eval.etaMinutesToTarget != null && eval.etaMinutesToTarget <= 3)
        if (isApproaching && !approachingAlertSent) {
            val minsText = eval.etaMinutesToTarget?.let { "in ~$it min${if (it == 1) "" else "s"}" } ?: "next stop"
            notificationHelper.postAlert(
                title = "$labelPrefix approaching ${target.targetStationName}",
                body = "Reaching ${target.targetStationName} $minsText",
                target = target,
            )
            onApproachingSent()
        }

        return false
    }

    private fun maybePostStopAlert(
        target: StalkerTarget,
        labelPrefix: String,
        stopName: String,
        eval: StalkerTripEvaluation,
        lastNotifiedStopIndex: Int,
    ) {
        if (lastNotifiedStopIndex == -1) return
        val etaHint =
            eval.etaMinutesToTarget
                ?.let {
                    " · ~$it min${if (it == 1) "" else "s"} to ${target.targetStationName}"
                }.orEmpty()
        notificationHelper.postAlert(
            title = "$labelPrefix reached $stopName",
            body = "${eval.stopsRemaining} stop${if (eval.stopsRemaining == 1) "" else "s"} left$etaHint",
            target = target,
        )
    }

    private suspend fun handleTransientError(
        stalkerManager: StalkerManager,
        healthMonitor: BmtcV1HealthMonitor,
        target: StalkerTarget,
        consecutiveErrors: Int,
    ): Unit? {
        if (healthMonitor.isDown()) {
            stopForegroundAndSelf()
            return Unit
        }
        if (consecutiveErrors >= OUTAGE_CONFIRM_ERRORS) {
            val stillUp = healthMonitor.confirmOutage()
            if (!stillUp) {
                stalkerManager.pauseForApiOutage()
                stopForegroundAndSelf()
                return Unit
            }
        }
        if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
            notificationHelper.postAlert(
                title = "Bus Stalker Paused",
                body = "Stopped monitoring ${target.targetStationName} because BMTC servers didn't respond.",
                target = target,
            )
            stalkerManager.clearActiveStateFromService()
            stopForegroundAndSelf()
            return Unit
        }
        stalkerManager.updateState {
            it.copy(
                errorMessage = "Reconnecting to BMTC...",
                statusText = "Reconnecting · ${target.targetStationName}",
            )
        }
        refreshOngoingIfChanged(stalkerManager.state.value)
        return null
    }

    private fun computeAdaptiveDelayMs(
        eval: StalkerTripEvaluation?,
        isWaiting: Boolean,
    ): Long {
        val screenOn = isScreenInteractive()
        if (isWaiting || eval == null) {
            return if (screenOn) WAITING_SCREEN_ON_MS else WAITING_SCREEN_OFF_MS
        }
        val stops = eval.stopsRemaining
        val eta = eval.etaMinutesToTarget
        if (stops <= 2 || (eta != null && eta <= 5)) {
            return FAST_POLL_MS
        }
        if (!eval.isLive) {
            return if (screenOn) WAITING_SCREEN_ON_MS else WAITING_SCREEN_OFF_MS
        }
        if (stops <= 7 || (eta != null && eta <= 15)) {
            return if (screenOn) NORMAL_POLL_MS else MID_SCREEN_OFF_MS
        }
        return if (screenOn) FAR_SCREEN_ON_MS else FAR_SCREEN_OFF_MS
    }

    private fun errorBackoffMs(consecutiveErrors: Int): Long =
        when {
            consecutiveErrors <= 1 -> 20_000L
            consecutiveErrors == 2 -> 35_000L
            else -> 60_000L
        }

    private fun isScreenInteractive(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isInteractive
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private suspend fun awaitNetworkAvailable(timeoutMs: Long) {
        if (isNetworkAvailable()) return
        val cm =
            getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: run {
                delay(timeoutMs)
                return
            }
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Unit> { cont ->
                val callback =
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            if (cont.isActive) {
                                runCatching { cm.unregisterNetworkCallback(this) }
                                cont.resume(Unit)
                            }
                        }
                    }
                val registered =
                    runCatching {
                        cm.registerDefaultNetworkCallback(callback)
                        true
                    }.getOrDefault(false)

                if (!registered) {
                    if (cont.isActive) cont.resume(Unit)
                    return@suspendCancellableCoroutine
                }

                cont.invokeOnCancellation {
                    runCatching { cm.unregisterNetworkCallback(callback) }
                }

                if (isNetworkAvailable() && cont.isActive) {
                    runCatching { cm.unregisterNetworkCallback(callback) }
                    cont.resume(Unit)
                }
            }
        }
    }

    private fun refreshOngoingIfChanged(state: StalkerState) {
        val signature =
            buildString {
                append(state.trackedVehicleRegNo.orEmpty())
                append('|')
                append(state.etaMinutesToTarget)
                append('|')
                append(state.stopsRemaining)
                append('|')
                append(state.currentStopName.orEmpty())
                append('|')
                append(state.statusText)
            }
        if (signature == lastOngoingSignature) return
        lastOngoingSignature = signature
        val notification = notificationHelper.buildOngoingNotification(state)
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(StalkerNotificationHelper.NOTIFICATION_ID_ONGOING, notification)
    }

    private fun stopForegroundAndSelf() {
        lastOngoingSignature = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        notificationHelper.cancelOngoing()
        stopSelf()
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun Channel<*>.drain() {
        while (tryReceive().isSuccess) Unit
    }

    companion object {
        const val ACTION_START = "vasuki.nammabmtc.action.START_STALKER"
        const val ACTION_STOP = "vasuki.nammabmtc.action.STOP_STALKER"
        private const val CONFIRM_ARRIVAL_POLL_MS = 8_000L
        private const val MISMATCH_RETRY_MS = 2_000L
        private const val REQUIRED_GPS_CONFIRMATIONS = 2
        private const val FAST_POLL_MS = 15_000L
        private const val NORMAL_POLL_MS = 25_000L
        private const val MID_SCREEN_OFF_MS = 35_000L
        private const val FAR_SCREEN_ON_MS = 45_000L
        private const val FAR_SCREEN_OFF_MS = 60_000L
        private const val WAITING_SCREEN_ON_MS = 45_000L
        private const val WAITING_SCREEN_OFF_MS = 60_000L
        private const val OFFLINE_WAIT_TIMEOUT_MS = 120_000L
        private const val ROUTE_REVALIDATE_MS = 3 * 60 * 1000L
        private const val MAX_LOCKED_OFFLINE_STREAK = 3
        private const val OUTAGE_CONFIRM_ERRORS = 2
        private const val MAX_CONSECUTIVE_ERRORS = 15
        private const val MAX_SESSION_MS = 3 * 60 * 60 * 1000L
    }
}
