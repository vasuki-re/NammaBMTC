package vasuki.nammabmtc.domain

import com.google.android.gms.maps.model.LatLng
import vasuki.nammabmtc.data.model.ActiveBusItem
import vasuki.nammabmtc.data.model.LiveLocationItem
import vasuki.nammabmtc.data.model.RouteStopDetail
import vasuki.nammabmtc.data.model.RouteStopItem
import vasuki.nammabmtc.data.model.VehicleTripDetailsResponse
import vasuki.nammabmtc.data.stalker.StalkerTarget
import vasuki.nammabmtc.data.util.EtaParser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class StalkerTripEvaluation(
    val targetStopIndex: Int,
    val currentStopIndex: Int,
    val currentStopName: String?,
    val nextStopName: String?,
    val etaMinutesToTarget: Int?,
    val etaClockTime: String?,
    val stopsRemaining: Int,
    val targetReached: Boolean,
    val isAuthoritativeArrival: Boolean,
    val isLive: Boolean,
    val routeMismatch: Boolean = false,
    val tripId: Long? = null,
)

object StalkerEvaluator {
    private const val ARRIVAL_RADIUS_METERS = 90.0
    private const val ARRIVAL_PROXIMITY_KM = 0.10
    private const val STALE_ARRIVAL_DISTANCE_METERS = 1500.0
    private const val TERMINAL_LOOP_THRESHOLD_METERS = 250.0
    private const val LIVE_FEED_MAX_AGE_MS = 4 * 60_000L
    private const val LIVE_FEED_FUTURE_SKEW_MS = 2 * 60_000L
    private const val MAX_GPS_LOOKAHEAD_STOPS = 2
    private const val MIN_LAT = 11.0
    private const val MAX_LAT = 15.5
    private const val MIN_LON = 75.0
    private const val MAX_LON = 80.0

    fun normalizeStopName(name: String?): String =
        name
            .orEmpty()
            .trim()
            .lowercase(Locale.ROOT)
            .filter { it.isLetterOrDigit() }

    private fun normalizeStopBaseName(name: String?): String = normalizeStopName(name.orEmpty().substringBefore("("))

    fun isStopMarkedArrived(stop: RouteStopItem): Boolean =
        !stop.actualArrivalTime.isNullOrBlank() &&
            !stop.actualArrivalTime.equals("N/A", ignoreCase = true)

    fun isStopMarkedPassed(stop: RouteStopItem): Boolean =
        isStopMarkedArrived(stop) ||
            stop.stopStatus == 2 ||
            stop.etaStatus.equals("Skipped", ignoreCase = true) ||
            (stop.stopStatusDistance != null && stop.stopStatusDistance >= 990.0)

    fun isLiveFeed(
        live: LiveLocationItem?,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (live == null) return false
        if (live.tripStatus != null && live.tripStatus == 0.0) return false
        val refreshMillis = EtaParser.parseRefreshTimestampMillis(live.lastRefreshOn)
        if (refreshMillis != null) {
            val ageMillis = nowMillis - refreshMillis
            return ageMillis in -LIVE_FEED_FUTURE_SKEW_MS..LIVE_FEED_MAX_AGE_MS
        }
        return isValidCoordinate(live.latitude, live.longitude)
    }

    fun findTargetStopIndex(
        stops: List<RouteStopItem>,
        targetStationId: Int?,
        targetStationName: String,
        preferredIndex: Int? = null,
    ): Int {
        if (stops.isEmpty()) return -1

        fun pickBest(matches: List<Int>): Int {
            if (preferredIndex != null && preferredIndex >= 0) {
                return matches.minBy { abs(it - preferredIndex) }
            }
            return matches.first()
        }

        if (targetStationId != null && targetStationId > 0) {
            val idMatches = stops.indices.filter { stops[it].stationId == targetStationId }
            if (idMatches.isNotEmpty()) return pickBest(idMatches)
        }

        val normTarget = normalizeStopName(targetStationName)
        if (normTarget.isNotEmpty()) {
            val exactMatches = stops.indices.filter { normalizeStopName(stops[it].stationName) == normTarget }
            if (exactMatches.isNotEmpty()) return pickBest(exactMatches)

            val normTargetBase = normalizeStopBaseName(targetStationName)
            if (normTargetBase.isNotEmpty()) {
                val baseMatches =
                    stops.indices.filter {
                        normalizeStopBaseName(stops[it].stationName) == normTargetBase
                    }
                if (baseMatches.isNotEmpty()) return pickBest(baseMatches)
            }
        }
        return -1
    }

    fun resolveVehicleStopIndex(
        stops: List<RouteStopItem>,
        live: LiveLocationItem?,
        minIndex: Int = 0,
    ): Int {
        if (stops.isEmpty()) return -1

        val lastMarkedPassed = stops.indexOfLast { isStopMarkedPassed(it) }
        val floorIndex = maxOf(minIndex.coerceAtLeast(0), lastMarkedPassed).coerceIn(0, stops.lastIndex)

        val nextStopIdx = findMatchingStopIndexForward(stops, live?.nextStop, floorIndex)
        val prevStopIdx = findMatchingStopIndexForward(stops, live?.previousStop, floorIndex)

        if (lastMarkedPassed >= 0) {
            val firstUpcoming = (lastMarkedPassed + 1).coerceAtMost(stops.lastIndex)
            val boundIdx = if (nextStopIdx != null && nextStopIdx >= floorIndex) nextStopIdx else firstUpcoming
            if (boundIdx <= stops.lastIndex &&
                live != null &&
                isValidCoordinate(live.latitude, live.longitude) &&
                isValidCoordinate(stops[boundIdx].latitude, stops[boundIdx].longitude)
            ) {
                val distToBound =
                    EtaParser.distanceMeters(
                        LatLng(live.latitude!!, live.longitude!!),
                        LatLng(stops[boundIdx].latitude!!, stops[boundIdx].longitude!!),
                    )
                if (distToBound <= ARRIVAL_RADIUS_METERS) {
                    return boundIdx
                }
            }
            if (nextStopIdx != null && nextStopIdx > floorIndex) {
                return (nextStopIdx - 1).coerceAtLeast(floorIndex)
            }
            return floorIndex
        }

        if (prevStopIdx != null) {
            return prevStopIdx.coerceAtLeast(floorIndex)
        }
        if (nextStopIdx != null) {
            return (nextStopIdx - 1).coerceAtLeast(floorIndex)
        }

        val upcomingByDist =
            (floorIndex..stops.lastIndex)
                .filter { stops[it].stopStatusDistance != null && stops[it].stopStatusDistance!! < 990.0 }
                .minByOrNull { stops[it].stopStatusDistance!! }
        if (upcomingByDist != null) {
            val dKm = stops[upcomingByDist].stopStatusDistance!!
            return if (dKm <= ARRIVAL_PROXIMITY_KM) upcomingByDist else (upcomingByDist - 1).coerceAtLeast(floorIndex)
        }

        val searchEnd =
            if (minIndex > 0) {
                (floorIndex + MAX_GPS_LOOKAHEAD_STOPS).coerceAtMost(stops.lastIndex)
            } else if (isLoopVehicleRoute(stops) && isNearStop(live?.latitude, live?.longitude, stops.first())) {
                0
            } else {
                stops.lastIndex
            }

        val gpsIdx = findClosestStopIndexInRange(stops, live?.latitude, live?.longitude, floorIndex, searchEnd)
        return if (gpsIdx != -1) gpsIdx else floorIndex
    }

    private fun findMatchingStopIndexForward(
        stops: List<RouteStopItem>,
        stopNameRaw: String?,
        fromIndex: Int,
    ): Int? {
        val normFull = normalizeStopName(stopNameRaw)
        val normBase = normalizeStopBaseName(stopNameRaw)
        if (normFull.isEmpty() && normBase.isEmpty()) return null

        for (i in fromIndex..stops.lastIndex) {
            val sFull = normalizeStopName(stops[i].stationName)
            val sBase = normalizeStopBaseName(stops[i].stationName)
            if ((normFull.isNotEmpty() && sFull == normFull) ||
                (normBase.isNotEmpty() && sBase == normBase)
            ) {
                return i
            }
        }
        return null
    }

    private fun findClosestStopIndexInRange(
        stops: List<RouteStopItem>,
        lat: Double?,
        lon: Double?,
        startIndex: Int,
        endIndex: Int,
    ): Int {
        if (stops.isEmpty() || !isValidCoordinate(lat, lon) || startIndex > endIndex) return -1
        val busPos = LatLng(lat!!, lon!!)
        var closestIndex = -1
        var minDist = Double.MAX_VALUE
        val safeStart = startIndex.coerceIn(0, stops.lastIndex)
        val safeEnd = endIndex.coerceIn(safeStart, stops.lastIndex)
        for (index in safeStart..safeEnd) {
            val stop = stops[index]
            if (isValidCoordinate(stop.latitude, stop.longitude)) {
                val dist = EtaParser.distanceMeters(busPos, LatLng(stop.latitude!!, stop.longitude!!))
                if (dist < minDist) {
                    minDist = dist
                    closestIndex = index
                }
            }
        }
        return closestIndex
    }

    fun findClosestRouteStopIndex(
        stops: List<RouteStopDetail>,
        lat: Double?,
        lon: Double?,
    ): Int {
        if (stops.isEmpty() || !isValidCoordinate(lat, lon)) return -1
        if (isLoopRouteDetail(stops) && isNearRouteDetailStop(lat, lon, stops.first())) {
            return 0
        }
        val busPos = LatLng(lat!!, lon!!)
        var closestIndex = -1
        var minDist = Double.MAX_VALUE
        stops.forEachIndexed { index, stop ->
            if (isValidCoordinate(stop.centerLat, stop.centerLong)) {
                val dist = EtaParser.distanceMeters(busPos, LatLng(stop.centerLat!!, stop.centerLong!!))
                if (dist < minDist) {
                    minDist = dist
                    closestIndex = index
                }
            }
        }
        return closestIndex
    }

    fun selectUpstreamCandidate(
        activeBuses: List<ActiveBusItem>,
        routeStops: List<RouteStopDetail>,
        targetStopIndex: Int,
        preferredVehicleId: Int?,
        excludedVehicleIds: Set<Int> = emptySet(),
    ): ActiveBusItem? {
        if (activeBuses.isEmpty() || routeStops.isEmpty()) return null
        val boundedTarget = targetStopIndex.coerceIn(0, routeStops.lastIndex)
        val maxCandidateIndex = if (boundedTarget == 0) 0 else boundedTarget - 1

        val candidates =
            activeBuses.mapNotNull { bus ->
                val vId = bus.vehicleId ?: return@mapNotNull null
                if (vId in excludedVehicleIds) return@mapNotNull null
                val busStopIdx = findClosestRouteStopIndex(routeStops, bus.centerLat, bus.centerLong)
                if (busStopIdx == -1) return@mapNotNull null
                val limitIndex =
                    if (preferredVehicleId != null && vId == preferredVehicleId) {
                        boundedTarget
                    } else {
                        maxCandidateIndex
                    }
                if (busStopIdx <= limitIndex) {
                    Triple(bus, vId, busStopIdx)
                } else {
                    null
                }
            }
        if (candidates.isEmpty()) return null

        if (preferredVehicleId != null) {
            candidates.firstOrNull { it.second == preferredVehicleId }?.let { return it.first }
        }

        val now = System.currentTimeMillis()
        return candidates
            .maxWithOrNull(
                compareBy<Triple<ActiveBusItem, Int, Int>> {
                    val ts = EtaParser.parseRefreshTimestampMillis(it.first.lastRefreshOn)
                    val fresh = ts != null && (now - ts) in -LIVE_FEED_FUTURE_SKEW_MS..LIVE_FEED_MAX_AGE_MS
                    if (fresh) 1 else 0
                }.thenBy { it.third },
            )?.first
    }

    fun evaluateVehicleTrip(
        response: VehicleTripDetailsResponse,
        target: StalkerTarget,
        minStopIndex: Int = 0,
        nowMillis: Long = System.currentTimeMillis(),
    ): StalkerTripEvaluation? {
        val stops = response.routeDetails.orEmpty()
        val live = response.liveLocation?.firstOrNull()
        val isLive = isLiveFeed(live, nowMillis)
        val tripId = stops.firstOrNull()?.tripId

        if (target is StalkerTarget.Route && target.routeId != null && stops.isNotEmpty()) {
            val matchesDirection = stops.any { it.routeId == target.routeId }
            if (!matchesDirection) {
                return StalkerTripEvaluation(
                    targetStopIndex = -1,
                    currentStopIndex = -1,
                    currentStopName = null,
                    nextStopName = null,
                    etaMinutesToTarget = null,
                    etaClockTime = null,
                    stopsRemaining = 0,
                    targetReached = false,
                    isAuthoritativeArrival = false,
                    isLive = isLive,
                    routeMismatch = true,
                    tripId = tripId,
                )
            }
        }

        val preferredIndex =
            when (target) {
                is StalkerTarget.Vehicle -> target.targetStopIndex
                is StalkerTarget.Route -> target.targetStopIndex
            }
        val targetIndex =
            findTargetStopIndex(
                stops = stops,
                targetStationId = target.targetStationId,
                targetStationName = target.targetStationName,
                preferredIndex = preferredIndex,
            )

        if (stops.isEmpty() || targetIndex == -1) {
            val targetLat = target.targetLat
            val targetLon = target.targetLon
            val reachedByGps =
                isLive &&
                    live != null &&
                    isValidCoordinate(live.latitude, live.longitude) &&
                    isValidCoordinate(targetLat, targetLon) &&
                    EtaParser.distanceMeters(
                        LatLng(live.latitude!!, live.longitude!!),
                        LatLng(targetLat!!, targetLon!!),
                    ) <= ARRIVAL_RADIUS_METERS
            return if (live != null) {
                StalkerTripEvaluation(
                    targetStopIndex = -1,
                    currentStopIndex = -1,
                    currentStopName = live.previousStop ?: live.location,
                    nextStopName = live.nextStop,
                    etaMinutesToTarget = if (reachedByGps) 0 else null,
                    etaClockTime = null,
                    stopsRemaining = if (reachedByGps) 0 else 1,
                    targetReached = reachedByGps,
                    isAuthoritativeArrival = false,
                    isLive = isLive,
                    tripId = tripId,
                )
            } else {
                null
            }
        }

        val targetStop = stops[targetIndex]
        val currentStopIndex = resolveVehicleStopIndex(stops, live, minIndex = minStopIndex)
        val lastMarkedArrivedIndex = stops.indexOfLast { isStopMarkedArrived(it) }

        val targetLat = targetStop.latitude ?: target.targetLat
        val targetLon = targetStop.longitude ?: target.targetLon
        val distanceToTarget =
            if (live != null &&
                isValidCoordinate(live.latitude, live.longitude) &&
                isValidCoordinate(targetLat, targetLon)
            ) {
                EtaParser.distanceMeters(LatLng(live.latitude!!, live.longitude!!), LatLng(targetLat!!, targetLon!!))
            } else {
                Double.MAX_VALUE
            }

        val distanceToPrevStop =
            if (targetIndex > 0 &&
                live != null &&
                isValidCoordinate(live.latitude, live.longitude) &&
                isValidCoordinate(stops[targetIndex - 1].latitude, stops[targetIndex - 1].longitude)
            ) {
                EtaParser.distanceMeters(
                    LatLng(live.latitude!!, live.longitude!!),
                    LatLng(stops[targetIndex - 1].latitude!!, stops[targetIndex - 1].longitude!!),
                )
            } else {
                null
            }

        val targetArrived = isStopMarkedArrived(targetStop)
        val hasUnpassedGapBeforeTarget =
            currentStopIndex in 0 until targetIndex &&
                (currentStopIndex + 1 until targetIndex).any { !isStopMarkedPassed(stops[it]) }
        val isStaleArrival =
            targetArrived &&
                isLive &&
                distanceToTarget > STALE_ARRIVAL_DISTANCE_METERS &&
                hasUnpassedGapBeforeTarget
        val validTargetArrived = targetArrived && !isStaleArrival
        val passedTargetAuthoritative =
            (lastMarkedArrivedIndex > targetIndex && !isStaleArrival) ||
                (targetStop.stopStatus == 2 && (lastMarkedArrivedIndex > targetIndex || currentStopIndex > targetIndex))

        val isLoopStartAtFirst =
            isLoopVehicleRoute(stops) &&
                minStopIndex == 0 &&
                targetIndex == stops.lastIndex &&
                isNearStop(live?.latitude, live?.longitude, stops.first())

        val reachedByStopProgression =
            isLive &&
                currentStopIndex >= targetIndex &&
                !isStaleArrival &&
                !isLoopStartAtFirst

        val isAuthoritativeArrival = validTargetArrived || passedTargetAuthoritative || reachedByStopProgression

        val nextStopMatchesTarget =
            live?.nextStop?.let { ns ->
                val nBase = normalizeStopBaseName(ns)
                val tBase = normalizeStopBaseName(targetStop.stationName ?: target.targetStationName)
                nBase.isNotEmpty() && tBase.isNotEmpty() && nBase == tBase
            } ?: false
        val stopDistNear =
            targetStop.stopStatusDistance != null &&
                targetStop.stopStatusDistance <= ARRIVAL_PROXIMITY_KM
        val isCloserToTargetThanPrev = distanceToPrevStop == null || distanceToTarget <= distanceToPrevStop

        val nearTargetGps =
            isLive &&
                distanceToTarget <= ARRIVAL_RADIUS_METERS &&
                currentStopIndex >= (targetIndex - 1).coerceAtLeast(0) &&
                (currentStopIndex >= targetIndex || isCloserToTargetThanPrev || nextStopMatchesTarget || stopDistNear)

        val targetReached = isAuthoritativeArrival || nearTargetGps
        val stopsRemaining = if (targetReached) 0 else (targetIndex - currentStopIndex).coerceAtLeast(0)

        val etaMillis =
            if (targetReached) {
                nowMillis
            } else {
                EtaParser.parseEtaToArrivalMillis(targetStop.etaStatus, nowMillis)
                    ?: estimateArrivalMillis(stops, currentStopIndex, targetIndex, live?.latitude, live?.longitude, nowMillis)
            }

        val etaMinutes =
            etaMillis?.let {
                ((it - nowMillis) / 60_000L).toInt().coerceAtLeast(0)
            }
        val etaClockTime =
            etaMillis?.let {
                SimpleDateFormat("hh:mm a", Locale.US).format(Date(it))
            }

        val currentStopName = stops.getOrNull(currentStopIndex)?.stationName ?: live?.previousStop ?: live?.location
        val nextStopName = live?.nextStop ?: stops.getOrNull(currentStopIndex + 1)?.stationName

        return StalkerTripEvaluation(
            targetStopIndex = targetIndex,
            currentStopIndex = currentStopIndex,
            currentStopName = currentStopName,
            nextStopName = nextStopName,
            etaMinutesToTarget = if (targetReached) 0 else etaMinutes,
            etaClockTime = etaClockTime,
            stopsRemaining = stopsRemaining,
            targetReached = targetReached,
            isAuthoritativeArrival = isAuthoritativeArrival,
            isLive = isLive,
            tripId = tripId,
        )
    }

    private fun estimateArrivalMillis(
        stops: List<RouteStopItem>,
        currentStopIndex: Int,
        targetStopIndex: Int,
        busLat: Double?,
        busLon: Double?,
        nowMillis: Long,
    ): Long? {
        if (targetStopIndex <= currentStopIndex) return nowMillis
        var totalMillis = 0L
        var prevLat: Double? = if (isValidCoordinate(busLat, busLon)) busLat else null
        var prevLon: Double? = if (isValidCoordinate(busLat, busLon)) busLon else null

        for (i in currentStopIndex..targetStopIndex) {
            val s = stops[i]
            if (isValidCoordinate(s.latitude, s.longitude)) {
                if (prevLat != null && prevLon != null) {
                    totalMillis +=
                        EtaParser.estimateDurationBetweenStopsMillis(
                            LatLng(prevLat, prevLon),
                            LatLng(s.latitude!!, s.longitude!!),
                        )
                }
                prevLat = s.latitude
                prevLon = s.longitude
            }
        }
        return if (totalMillis > 0L) nowMillis + totalMillis else null
    }

    private fun isLoopVehicleRoute(stops: List<RouteStopItem>): Boolean {
        if (stops.size <= 3) return false
        val first = stops.first()
        val last = stops.last()
        if (!isValidCoordinate(first.latitude, first.longitude) || !isValidCoordinate(last.latitude, last.longitude)) {
            return false
        }
        return EtaParser.distanceMeters(
            LatLng(first.latitude!!, first.longitude!!),
            LatLng(last.latitude!!, last.longitude!!),
        ) <= TERMINAL_LOOP_THRESHOLD_METERS
    }

    private fun isLoopRouteDetail(stops: List<RouteStopDetail>): Boolean {
        if (stops.size <= 3) return false
        val first = stops.first()
        val last = stops.last()
        if (!isValidCoordinate(first.centerLat, first.centerLong) || !isValidCoordinate(last.centerLat, last.centerLong)) {
            return false
        }
        return EtaParser.distanceMeters(
            LatLng(first.centerLat!!, first.centerLong!!),
            LatLng(last.centerLat!!, last.centerLong!!),
        ) <= TERMINAL_LOOP_THRESHOLD_METERS
    }

    private fun isNearStop(
        lat: Double?,
        lon: Double?,
        stop: RouteStopItem,
    ): Boolean {
        if (!isValidCoordinate(lat, lon) || !isValidCoordinate(stop.latitude, stop.longitude)) return false
        return EtaParser.distanceMeters(
            LatLng(lat!!, lon!!),
            LatLng(stop.latitude!!, stop.longitude!!),
        ) <= TERMINAL_LOOP_THRESHOLD_METERS
    }

    private fun isNearRouteDetailStop(
        lat: Double?,
        lon: Double?,
        stop: RouteStopDetail,
    ): Boolean {
        if (!isValidCoordinate(lat, lon) || !isValidCoordinate(stop.centerLat, stop.centerLong)) return false
        return EtaParser.distanceMeters(
            LatLng(lat!!, lon!!),
            LatLng(stop.centerLat!!, stop.centerLong!!),
        ) <= TERMINAL_LOOP_THRESHOLD_METERS
    }

    private fun isValidCoordinate(
        lat: Double?,
        lon: Double?,
    ): Boolean = lat != null && lon != null && lat in MIN_LAT..MAX_LAT && lon in MIN_LON..MAX_LON
}
