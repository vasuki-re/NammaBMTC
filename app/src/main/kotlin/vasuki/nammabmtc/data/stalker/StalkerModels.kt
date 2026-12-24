package vasuki.nammabmtc.data.stalker

import vasuki.nammabmtc.data.model.RouteStopDetail
import vasuki.nammabmtc.data.model.RouteStopItem

enum class StalkerMode {
    VEHICLE,
    ROUTE,
}

sealed interface StalkerTarget {
    val mode: StalkerMode
    val targetStationId: Int?
    val targetStationName: String
    val targetLat: Double?
    val targetLon: Double?
    val alertOnEveryStop: Boolean

    data class Vehicle(
        val vehicleId: Int,
        val vehicleRegNo: String,
        val routeNo: String?,
        override val targetStationId: Int?,
        override val targetStationName: String,
        val targetStopIndex: Int?,
        override val targetLat: Double?,
        override val targetLon: Double?,
        override val alertOnEveryStop: Boolean,
    ) : StalkerTarget {
        override val mode: StalkerMode = StalkerMode.VEHICLE
    }

    data class Route(
        val routeNo: String,
        val routeParentId: Int,
        val direction: Int,
        val routeId: Int?,
        override val targetStationId: Int?,
        override val targetStationName: String,
        val targetStopIndex: Int,
        override val targetLat: Double?,
        override val targetLon: Double?,
        override val alertOnEveryStop: Boolean,
    ) : StalkerTarget {
        override val mode: StalkerMode = StalkerMode.ROUTE
    }
}

data class StalkerState(
    val isActive: Boolean = false,
    val target: StalkerTarget? = null,
    val trackedVehicleId: Int? = null,
    val trackedVehicleRegNo: String? = null,
    val currentStopName: String? = null,
    val nextStopName: String? = null,
    val etaMinutesToTarget: Int? = null,
    val etaClockTime: String? = null,
    val stopsRemaining: Int? = null,
    val statusText: String = "",
    val lastUpdatedMillis: Long? = null,
    val errorMessage: String? = null,
)

data class StalkerStopOption(
    val index: Int,
    val stationId: Int?,
    val stationName: String,
    val latitude: Double?,
    val longitude: Double?,
    val etaText: String?,
    val isPassed: Boolean,
) {
    companion object {
        fun fromRouteDetails(stops: List<RouteStopDetail>): List<StalkerStopOption> =
            stops.mapIndexed { index, stop ->
                StalkerStopOption(
                    index = index,
                    stationId = if (stop.v2StopId != null) null else stop.stationId,
                    stationName = stop.stationName.orEmpty().ifBlank { "Stop ${index + 1}" },
                    latitude = stop.centerLat,
                    longitude = stop.centerLong,
                    etaText = null,
                    isPassed = false,
                )
            }

        fun fromVehicleStops(
            stops: List<RouteStopItem>,
            currentStopIndex: Int,
        ): List<StalkerStopOption> =
            stops.mapIndexed { index, stop ->
                val markedPassed =
                    (
                        !stop.actualArrivalTime.isNullOrBlank() &&
                            !stop.actualArrivalTime.equals("N/A", ignoreCase = true)
                    ) ||
                        stop.stopStatus == 2 ||
                        stop.etaStatus.equals("Skipped", ignoreCase = true) ||
                        (stop.stopStatusDistance != null && stop.stopStatusDistance >= 990.0)
                val isPassed =
                    when {
                        currentStopIndex >= 0 -> index < currentStopIndex
                        else -> markedPassed
                    }
                val displayEta =
                    stop.etaStatus?.takeIf {
                        it.isNotBlank() && !it.equals("N/A", ignoreCase = true) && !it.equals("Skipped", ignoreCase = true)
                    }
                StalkerStopOption(
                    index = index,
                    stationId = stop.stationId,
                    stationName = stop.stationName.orEmpty().ifBlank { "Stop ${index + 1}" },
                    latitude = stop.latitude,
                    longitude = stop.longitude,
                    etaText = displayEta,
                    isPassed = isPassed,
                )
            }
    }
}
