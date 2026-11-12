package vasuki.nammabmtc.data.repository

import android.util.LruCache
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    private val waypointsCache = LruCache<Int, List<LatLng>>(60)

    suspend fun getRouteWaypoints(routeId: Int): Result<List<LatLng>> = withContext(Dispatchers.IO) {
        runCatching {
            val cached = waypointsCache.get(routeId)
            if (cached != null) return@runCatching cached

            val response = api.getRouteWaypoints(mapOf("routeid" to routeId))
            val points = response.data.orEmpty().mapNotNull { item ->
                val lat = item.latitude?.toDoubleOrNull()
                val lon = item.longitude?.toDoubleOrNull()
                if (lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0) {
                    LatLng(lat, lon)
                } else null
            }
            if (points.isNotEmpty()) {
                waypointsCache.put(routeId, points)
            }
            points
        }
    }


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

            var attempt = 0
            var routes: List<List<RouteLegItem>> = emptyList()
            while (true) {
                routes = api.planTrip(request).data?.transferRoutes.orEmpty()
                if (routes.isNotEmpty() || attempt >= PLAN_EMPTY_RETRIES) break
                delay(PLAN_EMPTY_BACKOFF_MS * (attempt + 1))
                attempt++
            }
            routes
        }
    }

    companion object {
        private const val PLAN_EMPTY_RETRIES = 2
        private const val PLAN_EMPTY_BACKOFF_MS = 800L
    }
}
