package vasuki.nammabmtc.domain

import com.google.android.gms.maps.model.LatLng
import vasuki.nammabmtc.data.util.EtaParser
import kotlin.math.abs

object RouteGeometrySanitizer {
    private const val MIN_LAT = 11.0
    private const val MAX_LAT = 15.5
    private const val MIN_LON = 75.0
    private const val MAX_LON = 80.0
    private const val SEGMENT_GAP_THRESHOLD_METERS = 1500.0
    private const val ANOMALY_GAP_THRESHOLD_METERS = 750.0
    private const val ANOMALY_LENGTH_RATIO = 1.20
    private const val ANOMALY_OFF_CORRIDOR_METERS = 1000.0
    private const val STOP_COVERAGE_TOLERANCE_METERS = 350.0
    private const val MIN_STOP_COVERAGE_RATIO = 0.85
    private const val MIN_CLEANER_LENGTH_IMPROVEMENT = 0.90
    private const val MIN_CONSECUTIVE_DISTANCE_METERS = 2.0
    private const val OVERLAP_TOLERANCE_METERS = 180.0
    private const val OVERLAP_RATIO_THRESHOLD = 0.75
    private const val LAT_LON_PREFILTER_DEG = 0.002
    private const val MAX_SAMPLE_POINTS = 60

    fun isValidPoint(point: LatLng): Boolean =
        point.latitude.isFinite() &&
            point.longitude.isFinite() &&
            point.latitude in MIN_LAT..MAX_LAT &&
            point.longitude in MIN_LON..MAX_LON

    fun sanitizeWaypoints(raw: List<LatLng>): List<LatLng> {
        val segments = sanitizeSegments(raw)
        if (segments.isEmpty()) return emptyList()
        if (segments.size == 1) return segments.first()
        return segments.flatten()
    }

    fun sanitizeSegments(raw: List<LatLng>): List<List<LatLng>> {
        val split = splitDiscontinuousSegments(raw)
        return deduplicateSegments(split)
    }

    fun splitDiscontinuousSegments(
        points: List<LatLng>,
        gapThresholdMeters: Double = SEGMENT_GAP_THRESHOLD_METERS,
    ): List<List<LatLng>> {
        val segments = mutableListOf<List<LatLng>>()
        var current = mutableListOf<LatLng>()

        for (point in points.filter(::isValidPoint)) {
            val distance = current.lastOrNull()?.let { EtaParser.distanceMeters(it, point) }
            when {
                distance == null -> {
                    current.add(point)
                }

                distance > gapThresholdMeters -> {
                    if (current.size >= 2) segments.add(current)
                    current = mutableListOf(point)
                }

                distance >= MIN_CONSECUTIVE_DISTANCE_METERS -> {
                    current.add(point)
                }
            }
        }
        if (current.size >= 2) {
            segments.add(current)
        }
        return segments
    }

    fun deduplicateSegments(segments: List<List<LatLng>>): List<List<LatLng>> {
        if (segments.size <= 1) return segments

        val lengths = segments.map { pathLengthMeters(it) }
        val rankedIndices =
            segments.indices.sortedWith(
                compareByDescending<Int> { lengths[it] }
                    .thenByDescending { segments[it].size },
            )

        val kept = mutableListOf<Int>()
        for (candidateIdx in rankedIndices) {
            val candidate = segments[candidateIdx]
            val coveredByExisting =
                kept.any { keptIdx ->
                    coverageFraction(candidate, segments[keptIdx], OVERLAP_TOLERANCE_METERS) >= OVERLAP_RATIO_THRESHOLD
                }
            if (!coveredByExisting) {
                kept.add(candidateIdx)
            }
        }
        return kept.sorted().map { segments[it] }
    }

    fun hasDiscontinuity(
        points: List<LatLng>,
        gapThresholdMeters: Double = SEGMENT_GAP_THRESHOLD_METERS,
    ): Boolean {
        for (i in 0 until points.size - 1) {
            if (EtaParser.distanceMeters(points[i], points[i + 1]) > gapThresholdMeters) {
                return true
            }
        }
        return false
    }

    fun hasGeometryAnomaly(
        points: List<LatLng>,
        stops: List<LatLng>,
    ): Boolean {
        if (points.size < 2) return true
        if (hasDiscontinuity(points, ANOMALY_GAP_THRESHOLD_METERS)) return true
        if (stops.size < 2) return false
        val stopChainLength = pathLengthMeters(stops)
        if (stopChainLength < 500.0) return false
        val polyLength = pathLengthMeters(points)
        if (polyLength > stopChainLength * ANOMALY_LENGTH_RATIO) return true
        val sampleStep = maxOf(1, points.size / MAX_SAMPLE_POINTS)
        var i = 0
        var lastVisited = -1
        while (i < points.size) {
            lastVisited = i
            val pt = points[i]
            val minStopDist = stops.minOfOrNull { EtaParser.distanceMeters(pt, it) } ?: Double.MAX_VALUE
            if (minStopDist > ANOMALY_OFF_CORRIDOR_METERS) return true
            i += sampleStep
        }
        if (lastVisited != points.lastIndex) {
            val lastDist = stops.minOfOrNull { EtaParser.distanceMeters(points.last(), it) } ?: Double.MAX_VALUE
            if (lastDist > ANOMALY_OFF_CORRIDOR_METERS) return true
        }
        return false
    }

    fun isCleanerGeometry(
        candidate: List<LatLng>,
        current: List<LatLng>,
        stops: List<LatLng>,
    ): Boolean {
        val validCandidate = candidate.filter { isValidPoint(it) }
        if (validCandidate.size < 2) return false
        val validCurrent = current.filter { isValidPoint(it) }
        if (validCurrent.size < 2) return true

        val candidateGaps = countLargeGaps(validCandidate, ANOMALY_GAP_THRESHOLD_METERS)
        val currentGaps = countLargeGaps(validCurrent, ANOMALY_GAP_THRESHOLD_METERS)
        val candidateLength = pathLengthMeters(validCandidate)
        val currentLength = pathLengthMeters(validCurrent)

        if (stops.size >= 2) {
            val stopChainLength = pathLengthMeters(stops)
            if (candidateLength < stopChainLength * MIN_CLEANER_LENGTH_IMPROVEMENT) return false
            val coveredStops =
                stops.count { stop ->
                    isPointNearPath(stop, validCandidate, STOP_COVERAGE_TOLERANCE_METERS)
                }
            if (coveredStops.toDouble() / stops.size.toDouble() < MIN_STOP_COVERAGE_RATIO) return false
        }

        if (candidateGaps < currentGaps && candidateLength <= currentLength * 1.05) return true
        if (candidateGaps <= currentGaps && candidateLength < currentLength * MIN_CLEANER_LENGTH_IMPROVEMENT) return true
        return false
    }

    private fun countLargeGaps(
        points: List<LatLng>,
        thresholdMeters: Double,
    ): Int {
        var count = 0
        for (i in 0 until points.size - 1) {
            if (EtaParser.distanceMeters(points[i], points[i + 1]) > thresholdMeters) {
                count++
            }
        }
        return count
    }

    private fun pathLengthMeters(points: List<LatLng>): Double {
        var total = 0.0
        for (i in 0 until points.size - 1) {
            total += EtaParser.distanceMeters(points[i], points[i + 1])
        }
        return total
    }

    private fun coverageFraction(
        candidate: List<LatLng>,
        reference: List<LatLng>,
        toleranceMeters: Double,
    ): Double {
        if (candidate.isEmpty() || reference.isEmpty()) return 0.0
        val step = maxOf(1, candidate.size / MAX_SAMPLE_POINTS)
        var sampled = 0
        var matched = 0
        var i = 0
        while (i < candidate.size) {
            sampled++
            if (isPointNearPath(candidate[i], reference, toleranceMeters)) {
                matched++
            }
            i += step
        }
        if (i - step != candidate.lastIndex && candidate.size > 1) {
            sampled++
            if (isPointNearPath(candidate.last(), reference, toleranceMeters)) {
                matched++
            }
        }
        return if (sampled == 0) 0.0 else matched.toDouble() / sampled.toDouble()
    }

    private fun isPointNearPath(
        target: LatLng,
        path: List<LatLng>,
        toleranceMeters: Double,
    ): Boolean {
        val prefilterDeg = maxOf(LAT_LON_PREFILTER_DEG, toleranceMeters / 100_000.0)
        for (pt in path) {
            if (abs(pt.latitude - target.latitude) > prefilterDeg ||
                abs(pt.longitude - target.longitude) > prefilterDeg
            ) {
                continue
            }
            if (EtaParser.distanceMeters(target, pt) <= toleranceMeters) {
                return true
            }
        }
        return false
    }
}
