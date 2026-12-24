package vasuki.nammabmtc.data.repository

import android.util.LruCache
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import vasuki.nammabmtc.data.api.ApiClient
import vasuki.nammabmtc.data.api.BmtcApiException
import vasuki.nammabmtc.data.api.BmtcApiService
import vasuki.nammabmtc.data.api.BmtcV1HealthMonitor
import vasuki.nammabmtc.data.cache.VehicleFleetCache
import vasuki.nammabmtc.data.model.RouteDetailsResponse
import vasuki.nammabmtc.data.model.RouteLegItem
import vasuki.nammabmtc.data.model.RouteSearchItem
import vasuki.nammabmtc.data.model.StopSearchItem
import vasuki.nammabmtc.data.model.VehicleItem
import vasuki.nammabmtc.data.model.VehicleTripDetailsResponse
import vasuki.nammabmtc.domain.RouteGeometrySanitizer
import java.util.Locale
import kotlin.random.Random

class BmtcRepository(
    private val api: BmtcApiService = ApiClient.service,
    private val healthMonitor: BmtcV1HealthMonitor? = null,
) {
    private val waypointsCache = LruCache<Int, List<LatLng>>(60)

    suspend fun getRouteWaypoints(routeId: Int): Result<List<LatLng>> =
        apiResult {
            val cached = waypointsCache.get(routeId)
            if (cached != null) return@apiResult cached

            val points =
                retryEmpty(1, 350L) {
                    val response = api.getRouteWaypoints(mapOf("routeid" to routeId, "lan" to "en"))
                    if (response.responseCode != null && response.responseCode != 200) {
                        throw BmtcApiException("Route map is unavailable right now.")
                    }
                    val rawPoints =
                        response.data.orEmpty().mapNotNull { item ->
                            val lat = item.latitude?.toDoubleOrNull()
                            val lon = item.longitude?.toDoubleOrNull()
                            if (lat != null && lon != null) LatLng(lat, lon) else null
                        }
                    RouteGeometrySanitizer.sanitizeWaypoints(rawPoints)
                }
            if (points.isNotEmpty()) {
                waypointsCache.put(routeId, points)
            }
            points
        }

    suspend fun searchVehicle(regNo: String): Result<List<VehicleItem>> =
        apiResult {
            val localMatches = VehicleFleetCache.find(regNo)
            if (localMatches != null) return@apiResult localMatches

            val request =
                mapOf(
                    "vehicleRegNo" to normalizeVehicleRegNo(regNo),
                    "lan" to "en",
                )
            retryEmpty(SEARCH_EMPTY_RETRIES, SEARCH_EMPTY_BACKOFF_MS) {
                val response = api.searchVehicle(request)
                requireEnvelope(response.isSuccess, response.responseCode, response.message)
                response.data.orEmpty()
            }
        }

    suspend fun getVehicleTripDetails(vehicleId: Int): Result<VehicleTripDetailsResponse> =
        apiResult {
            val response =
                api.getVehicleTripDetails(
                    mapOf("vehicleId" to vehicleId, "lan" to "en"),
                )
            requireEnvelope(response.isSuccess, response.responseCode, response.message)
            response
        }

    suspend fun searchRoute(query: String): Result<List<RouteSearchItem>> =
        apiResult {
            val cleanQuery = query.trim().uppercase(Locale.ROOT)
            val request =
                mapOf(
                    "routetext" to cleanQuery,
                    "lan" to "en",
                )
            val initial =
                retryEmpty(SEARCH_EMPTY_RETRIES, SEARCH_EMPTY_BACKOFF_MS) {
                    val response = api.searchRoute(request)
                    requireEnvelope(response.isSuccess, response.responseCode, response.message)
                    response.data.orEmpty()
                }
            if (initial.isNotEmpty()) {
                return@apiResult initial
            }
            val baseToken =
                when {
                    cleanQuery.contains(" ") -> {
                        cleanQuery.substringBefore(" ").trim()
                    }

                    cleanQuery.count { it == '-' } > 1 -> {
                        val parts = cleanQuery.split("-")
                        "${parts[0]}-${parts[1]}"
                    }

                    else -> {
                        null
                    }
                }
            if (baseToken != null && baseToken.isNotEmpty() && baseToken != cleanQuery) {
                val baseRequest = mapOf("routetext" to baseToken, "lan" to "en")
                val fallback =
                    retryEmpty(1, SEARCH_EMPTY_BACKOFF_MS) {
                        val response = api.searchRoute(baseRequest)
                        requireEnvelope(response.isSuccess, response.responseCode, response.message)
                        response.data.orEmpty()
                    }
                if (fallback.isNotEmpty()) {
                    val queryClean = cleanQuery.filter { it.isLetterOrDigit() }
                    val exact =
                        fallback.filter { item ->
                            item.routeNo
                                .orEmpty()
                                .uppercase(Locale.ROOT)
                                .filter { it.isLetterOrDigit() } == queryClean
                        }
                    if (exact.isNotEmpty()) return@apiResult exact

                    val queryTokens =
                        cleanQuery.split(Regex("[\\s-]+")).map { it.filter { c -> c.isLetterOrDigit() } }.filter { it.isNotEmpty() }
                    val filtered =
                        fallback.filter { item ->
                            val rNo = item.routeNo.orEmpty().uppercase(Locale.ROOT)
                            val rClean = rNo.filter { it.isLetterOrDigit() }
                            if (rClean.contains(queryClean)) {
                                true
                            } else {
                                val rTokens =
                                    rNo.split(Regex("[\\s-]+")).map { it.filter { c -> c.isLetterOrDigit() } }.filter { it.isNotEmpty() }
                                queryTokens.isNotEmpty() && queryTokens.all { q -> rTokens.contains(q) }
                            }
                        }
                    if (filtered.isNotEmpty()) return@apiResult filtered
                    return@apiResult fallback
                }
            }
            initial
        }

    suspend fun getRouteDetails(routeParentId: Int): Result<RouteDetailsResponse> =
        apiResult {
            val response =
                api.getRouteDetails(
                    mapOf(
                        "routeid" to routeParentId,
                        "servicetypeid" to 0,
                        "lan" to "en",
                    ),
                )
            requireEnvelope(response.isSuccess, response.responseCode, response.message)
            response
        }

    suspend fun searchStops(query: String): Result<List<StopSearchItem>> =
        apiResult {
            val request = mapOf("stationName" to query.trim(), "lan" to "en")
            retryEmpty(STOP_EMPTY_RETRIES, STOP_EMPTY_BACKOFF_MS) {
                val response = api.searchStops(request)
                requireEnvelope(response.isSuccess, response.responseCode, response.message)
                response.data.orEmpty()
            }
        }

    suspend fun planTrip(
        fromStop: StopSearchItem,
        toStop: StopSearchItem,
    ): Result<List<List<RouteLegItem>>> =
        apiResult {
            val fromId = fromStop.routeId ?: 0
            val toId = toStop.routeId ?: 0
            val fromLat = fromStop.centerLat ?: 0.0
            val fromLon = fromStop.centerLon ?: 0.0
            val toLat = toStop.centerLat ?: 0.0
            val toLon = toStop.centerLon ?: 0.0

            if (fromId <= 0 || toId <= 0 || fromLat == 0.0 || toLat == 0.0) {
                throw BmtcApiException("Invalid stop selection. Please pick valid stops from suggestions.")
            }
            val request =
                mapOf(
                    "fromStationId" to fromId,
                    "toStationId" to toId,
                    "fromLatitude" to fromLat,
                    "fromLongitude" to fromLon,
                    "toLatitude" to toLat,
                    "toLongitude" to toLon,
                    "lan" to "en",
                )

            retryEmpty(PLAN_EMPTY_RETRIES, PLAN_EMPTY_BACKOFF_MS) {
                val response = api.planTrip(request)
                requireEnvelope(response.isSuccess, response.responseCode, response.message)
                response.data?.transferRoutes.orEmpty()
            }
        }

    private suspend fun <T> apiResult(block: suspend () -> T): Result<T> =
        withContext(Dispatchers.IO) {
            try {
                val value = block()
                healthMonitor?.recordSuccess()
                Result.success(value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                healthMonitor?.recordFailure(e)
                Result.failure(e)
            }
        }

    private suspend fun <T> retryEmpty(
        retries: Int,
        firstDelayMs: Long,
        block: suspend () -> List<T>,
    ): List<T> {
        var attempt = 0
        while (true) {
            val items = block()
            if (items.isNotEmpty() || attempt >= retries) return items
            delay(jitter(firstDelayMs * (1L shl attempt)))
            attempt++
        }
    }

    private fun requireEnvelope(
        isSuccess: Boolean?,
        responseCode: Int?,
        message: String?,
    ) {
        if (isSuccess == false || (responseCode != null && responseCode != 200)) {
            throw BmtcApiException(
                message?.trim()?.takeIf { it.isNotEmpty() } ?: "BMTC returned an unexpected response.",
            )
        }
    }

    private fun jitter(baseMs: Long): Long = (baseMs * (JITTER_MIN + Random.nextDouble() * JITTER_SPAN)).toLong().coerceAtLeast(1L)

    private fun normalizeVehicleRegNo(value: String): String = value.uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    companion object {
        private const val SEARCH_EMPTY_RETRIES = 2
        private const val SEARCH_EMPTY_BACKOFF_MS = 500L
        private const val STOP_EMPTY_RETRIES = 1
        private const val STOP_EMPTY_BACKOFF_MS = 400L
        private const val PLAN_EMPTY_RETRIES = 0
        private const val PLAN_EMPTY_BACKOFF_MS = 500L
        private const val JITTER_MIN = 0.8
        private const val JITTER_SPAN = 0.4
    }
}
