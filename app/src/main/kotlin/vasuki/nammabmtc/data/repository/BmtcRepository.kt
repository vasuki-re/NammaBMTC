package vasuki.nammabmtc.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vasuki.nammabmtc.data.api.ApiClient
import vasuki.nammabmtc.data.api.BmtcApiService
import vasuki.nammabmtc.data.model.ActiveBusItem
import vasuki.nammabmtc.data.model.RouteDetailsResponse
import vasuki.nammabmtc.data.model.RouteLegItem
import vasuki.nammabmtc.data.model.RouteSearchItem
import vasuki.nammabmtc.data.model.StopSearchItem
import vasuki.nammabmtc.data.model.VehicleItem
import vasuki.nammabmtc.data.model.VehicleTripDetailsResponse

class BmtcRepository(
    private val api: BmtcApiService = ApiClient.service
) {

    suspend fun searchVehicle(regNo: String): Result<List<VehicleItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val response = api.searchVehicle(mapOf("vehicleRegNo" to regNo.trim().uppercase()))
            response.data.orEmpty()
        }
    }

    suspend fun getVehicleTripDetails(vehicleId: Int): Result<VehicleTripDetailsResponse> = withContext(Dispatchers.IO) {
        runCatching {
            api.getVehicleTripDetails(mapOf("vehicleId" to vehicleId))
        }
    }

    suspend fun searchRoute(query: String): Result<List<RouteSearchItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val response = api.searchRoute(mapOf("routetext" to query.trim().uppercase()))
            response.data.orEmpty()
        }
    }

    suspend fun getRouteDetails(routeParentId: Int): Result<RouteDetailsResponse> = withContext(Dispatchers.IO) {
        runCatching {
            api.getRouteDetails(
                mapOf(
                    "routeid" to routeParentId,
                    "servicetypeid" to 0
                )
            )
        }
    }

    suspend fun searchStops(query: String): Result<List<StopSearchItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val response = api.searchStops(mapOf("stationName" to query.trim()))
            response.data.orEmpty()
        }
    }

    suspend fun planTrip(fromStop: StopSearchItem, toStop: StopSearchItem): Result<List<List<RouteLegItem>>> = withContext(Dispatchers.IO) {
        runCatching {
            val fromId = fromStop.routeId ?: 0
            val toId = toStop.routeId ?: 0
            val fromLat = fromStop.centerLat ?: 0.0
            val fromLon = fromStop.centerLon ?: 0.0
            val toLat = toStop.centerLat ?: 0.0
            val toLon = toStop.centerLon ?: 0.0

            val request = mapOf(
                "fromStationId" to fromId,
                "toStationId" to toId,
                "fromLatitude" to fromLat,
                "fromLongitude" to fromLon,
                "toLatitude" to toLat,
                "toLongitude" to toLon,
                "lan" to "en"
            )

            val response = api.planTrip(request)
            response.data?.transferRoutes.orEmpty()
        }
    }
}
