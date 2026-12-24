package vasuki.nammabmtc.domain

import com.google.android.gms.maps.model.LatLng
import vasuki.nammabmtc.data.model.RouteStopItem
import vasuki.nammabmtc.data.util.EtaParser
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

data class SimulatedPositionResult(
    val position: LatLng,
    val heading: Float,
    val currentStopIndex: Int,
    val nextStopName: String?,
    val previousStopName: String?,
    val isCompleted: Boolean,
    val progressFraction: Float,
    val isExpired: Boolean = false,
    val elapsedSinceEndMillis: Long = 0L,
)

object DeadReckoningEngine {
    fun calculate(
        stops: List<RouteStopItem>,
        waypoints: List<LatLng>,
        snapshotTimeMillis: Long,
        currentTimeMillis: Long,
        lastKnownPosition: LatLng? = null,
        lastKnownHeading: Float? = null,
    ): SimulatedPositionResult? {
        if (stops.isEmpty()) return null

        val validStops = stops.filter { it.latitude != null && it.longitude != null }
        if (validStops.isEmpty()) return null

        val timeline = LongArray(validStops.size)
        var lastTime = snapshotTimeMillis

        for (i in validStops.indices) {
            val stop = validStops[i]
            val actual = EtaParser.parseActualArrivalMillis(stop.actualArrivalTime, snapshotTimeMillis)
            val eta = EtaParser.parseEtaToArrivalMillis(stop.etaStatus, snapshotTimeMillis)

            val resolved =
                when {
                    actual != null -> {
                        actual
                    }

                    eta != null -> {
                        eta
                    }

                    i == 0 -> {
                        snapshotTimeMillis
                    }

                    else -> {
                        val prevLoc = LatLng(validStops[i - 1].latitude!!, validStops[i - 1].longitude!!)
                        val currLoc = LatLng(stop.latitude!!, stop.longitude!!)
                        val duration = EtaParser.estimateDurationBetweenStopsMillis(prevLoc, currLoc)
                        lastTime + duration
                    }
                }

            val monotonic =
                if (i > 0 && resolved <= timeline[i - 1]) {
                    val prevLoc = LatLng(validStops[i - 1].latitude!!, validStops[i - 1].longitude!!)
                    val currLoc = LatLng(stop.latitude!!, stop.longitude!!)
                    timeline[i - 1] + EtaParser.estimateDurationBetweenStopsMillis(prevLoc, currLoc)
                } else {
                    resolved
                }

            timeline[i] = monotonic
            lastTime = monotonic
        }

        if (currentTimeMillis <= timeline.first()) {
            val firstStop = validStops.first()
            val pos = lastKnownPosition ?: LatLng(firstStop.latitude!!, firstStop.longitude!!)
            val heading = lastKnownHeading ?: 0f
            return SimulatedPositionResult(
                position = pos,
                heading = heading,
                currentStopIndex = 0,
                nextStopName = firstStop.stationName,
                previousStopName = null,
                isCompleted = false,
                progressFraction = 0f,
            )
        }

        if (currentTimeMillis >= timeline.last()) {
            val lastStop = validStops.last()
            val pos = LatLng(lastStop.latitude!!, lastStop.longitude!!)
            val heading =
                if (validStops.size >= 2) {
                    val prev = validStops[validStops.size - 2]
                    computeBearing(LatLng(prev.latitude!!, prev.longitude!!), pos)
                } else {
                    0f
                }
            val elapsedSinceEnd = currentTimeMillis - timeline.last()
            val isExpired = elapsedSinceEnd > 30 * 60 * 1000L
            return SimulatedPositionResult(
                position = pos,
                heading = heading,
                currentStopIndex = validStops.lastIndex,
                nextStopName = null,
                previousStopName = lastStop.stationName,
                isCompleted = true,
                progressFraction = 1f,
                isExpired = isExpired,
                elapsedSinceEndMillis = elapsedSinceEnd,
            )
        }

        var segIndex = 0
        while (segIndex < timeline.size - 1 && currentTimeMillis >= timeline[segIndex + 1]) {
            segIndex++
        }

        val startTime = timeline[segIndex]
        val endTime = timeline[segIndex + 1]
        val duration = (endTime - startTime).coerceAtLeast(1L)
        val elapsed = (currentTimeMillis - startTime).coerceIn(0L, duration)
        val alpha = (elapsed.toDouble() / duration.toDouble()).toFloat()

        val p1 = LatLng(validStops[segIndex].latitude!!, validStops[segIndex].longitude!!)
        val p2 = LatLng(validStops[segIndex + 1].latitude!!, validStops[segIndex + 1].longitude!!)

        val (interpolatedPos, bearing) = interpolateAlongPath(p1, p2, waypoints, alpha)

        return SimulatedPositionResult(
            position = interpolatedPos,
            heading = bearing,
            currentStopIndex = segIndex,
            nextStopName = validStops[segIndex + 1].stationName,
            previousStopName = validStops[segIndex].stationName,
            isCompleted = false,
            progressFraction = alpha,
        )
    }

    private fun interpolateAlongPath(
        from: LatLng,
        to: LatLng,
        waypoints: List<LatLng>,
        fraction: Float,
    ): Pair<LatLng, Float> {
        if (waypoints.size < 2) {
            val lat = from.latitude + fraction * (to.latitude - from.latitude)
            val lon = from.longitude + fraction * (to.longitude - from.longitude)
            val heading = computeBearing(from, to)
            return Pair(LatLng(lat, lon), heading)
        }

        val startIndex = findClosestWaypointIndex(from, waypoints)
        val endIndex = findClosestWaypointIndex(to, waypoints)

        val subList =
            if (startIndex <= endIndex) {
                waypoints.subList(startIndex, endIndex + 1)
            } else {
                waypoints.subList(endIndex, startIndex + 1).reversed()
            }

        if (subList.size < 2 || RouteGeometrySanitizer.hasDiscontinuity(subList)) {
            val lat = from.latitude + fraction * (to.latitude - from.latitude)
            val lon = from.longitude + fraction * (to.longitude - from.longitude)
            val heading = computeBearing(from, to)
            return Pair(LatLng(lat, lon), heading)
        }

        var totalDist = 0.0
        val dists = DoubleArray(subList.size - 1)
        for (i in 0 until subList.size - 1) {
            val d = EtaParser.distanceMeters(subList[i], subList[i + 1])
            dists[i] = d
            totalDist += d
        }

        if (totalDist <= 0.0) {
            return Pair(from, computeBearing(from, to))
        }

        val targetDist = fraction.toDouble() * totalDist
        var accum = 0.0

        for (i in dists.indices) {
            val segmentDist = dists[i]
            if (accum + segmentDist >= targetDist || i == dists.lastIndex) {
                val segFraction =
                    if (segmentDist > 0.0) {
                        ((targetDist - accum) / segmentDist).coerceIn(0.0, 1.0)
                    } else {
                        0.0
                    }
                val a = subList[i]
                val b = subList[i + 1]
                val lat = a.latitude + segFraction * (b.latitude - a.latitude)
                val lon = a.longitude + segFraction * (b.longitude - a.longitude)
                val bearing = computeBearing(a, b)
                return Pair(LatLng(lat, lon), bearing)
            }
            accum += segmentDist
        }

        return Pair(subList.last(), computeBearing(subList[subList.size - 2], subList.last()))
    }

    private fun findClosestWaypointIndex(
        target: LatLng,
        waypoints: List<LatLng>,
    ): Int {
        var closest = 0
        var minDist = Double.MAX_VALUE
        for (i in waypoints.indices) {
            val d = EtaParser.distanceMeters(target, waypoints[i])
            if (d < minDist) {
                minDist = d
                closest = i
            }
        }
        return closest
    }

    fun computeBearing(
        from: LatLng,
        to: LatLng,
    ): Float {
        val lat1 = Math.toRadians(from.latitude)
        val lon1 = Math.toRadians(from.longitude)
        val lat2 = Math.toRadians(to.latitude)
        val lon2 = Math.toRadians(to.longitude)

        val dLon = lon2 - lon1
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        val bearing = Math.toDegrees(atan2(y, x))
        return ((bearing + 360.0) % 360.0).toFloat()
    }
}
