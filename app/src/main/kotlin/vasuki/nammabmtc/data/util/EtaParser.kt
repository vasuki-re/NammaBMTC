package vasuki.nammabmtc.data.util

import com.google.android.gms.maps.model.LatLng
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object EtaParser {
    private val relativeMinutesRegex = Regex("""(\d+)\s*(?:min|mins|minute|minutes)""", RegexOption.IGNORE_CASE)

    fun parseEtaToArrivalMillis(
        etaString: String?,
        baseTimeMillis: Long,
    ): Long? {
        if (etaString.isNullOrBlank() || etaString.equals("N/A", ignoreCase = true)) return null

        val relativeMatch = relativeMinutesRegex.find(etaString)
        if (relativeMatch != null) {
            val minutes = relativeMatch.groupValues[1].toLongOrNull() ?: return null
            return baseTimeMillis + (minutes * 60 * 1000L)
        }

        val parsedTime =
            runCatching {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(etaString)?.time
            }.getOrNull()
                ?: run {
                    val patterns = arrayOf("HH:mm:ss", "HH:mm")
                    var parsed: Date? = null
                    for (pattern in patterns) {
                        parsed =
                            runCatching {
                                SimpleDateFormat(pattern, Locale.US).parse(etaString.trim())
                            }.getOrNull()
                        if (parsed != null) break
                    }
                    if (parsed != null) {
                        val cal = Calendar.getInstance().apply { timeInMillis = baseTimeMillis }
                        val timeCal = Calendar.getInstance().apply { time = parsed }
                        cal.set(Calendar.HOUR_OF_DAY, timeCal.get(Calendar.HOUR_OF_DAY))
                        cal.set(Calendar.MINUTE, timeCal.get(Calendar.MINUTE))
                        cal.set(Calendar.SECOND, timeCal.get(Calendar.SECOND))
                        cal.set(Calendar.MILLISECOND, 0)
                        if (cal.timeInMillis < baseTimeMillis - 12 * 3600 * 1000L) {
                            cal.add(Calendar.DAY_OF_YEAR, 1)
                        }
                        cal.timeInMillis
                    } else {
                        null
                    }
                }

        return parsedTime
    }

    fun parseActualArrivalMillis(
        actualArrivalTime: String?,
        baseTimeMillis: Long,
    ): Long? {
        if (actualArrivalTime.isNullOrBlank() || actualArrivalTime.equals("N/A", ignoreCase = true)) return null
        return parseEtaToArrivalMillis(actualArrivalTime, baseTimeMillis)
    }

    fun parseRefreshTimestampMillis(refreshOn: String?): Long? {
        if (refreshOn.isNullOrBlank()) return null
        val trimmed = refreshOn.trim()
        val patterns = arrayOf("dd-MM-yyyy HH:mm:ss", "yyyy-MM-dd HH:mm:ss")
        for (pattern in patterns) {
            val parsed =
                runCatching {
                    SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(trimmed)?.time
                }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    fun distanceMeters(
        p1: LatLng,
        p2: LatLng,
    ): Double {
        val earthRadius = 6371000.0
        val dLat = Math.toRadians(p2.latitude - p1.latitude)
        val dLon = Math.toRadians(p2.longitude - p1.longitude)
        val lat1 = Math.toRadians(p1.latitude)
        val lat2 = Math.toRadians(p2.latitude)

        val a =
            sin(dLat / 2) * sin(dLat / 2) +
                cos(lat1) * cos(lat2) *
                sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return earthRadius * c
    }

    fun estimateDurationBetweenStopsMillis(
        from: LatLng,
        to: LatLng,
        avgSpeedMetersPerSec: Double = 4.167,
    ): Long {
        val distance = distanceMeters(from, to)
        val seconds = (distance / avgSpeedMetersPerSec).coerceAtLeast(60.0)
        return (seconds * 1000L).toLong()
    }
}
