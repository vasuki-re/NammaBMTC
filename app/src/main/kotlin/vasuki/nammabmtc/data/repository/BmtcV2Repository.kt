package vasuki.nammabmtc.data.repository

import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vasuki.nammabmtc.data.api.v2.CrtsLiveClient
import vasuki.nammabmtc.data.api.v2.V2EtaPayload
import vasuki.nammabmtc.data.api.v2.V2FareEntry
import vasuki.nammabmtc.data.api.v2.V2Itinerary
import vasuki.nammabmtc.data.api.v2.V2LiveBusPayload
import vasuki.nammabmtc.data.api.v2.V2PairedRoute
import vasuki.nammabmtc.data.api.v2.V2RouteDetailsBundle
import vasuki.nammabmtc.data.api.v2.V2RouteDetailsOldResponse
import vasuki.nammabmtc.data.api.v2.V2RouteSearchItem
import vasuki.nammabmtc.data.api.v2.V2StopItem
import vasuki.nammabmtc.data.api.v2.V2TripPlannerRequest
import vasuki.nammabmtc.data.api.v2.V2VehicleLocationResponse
import vasuki.nammabmtc.data.api.v2.ZophopApiClient
import vasuki.nammabmtc.data.api.v2.ZophopApiService
import vasuki.nammabmtc.data.cache.V2CatalogCache
import vasuki.nammabmtc.data.model.ActiveBusItem
import vasuki.nammabmtc.data.model.RouteDetailsResponse
import vasuki.nammabmtc.data.model.RouteDirectionData
import vasuki.nammabmtc.data.model.RouteLegItem
import vasuki.nammabmtc.data.model.RouteSearchItem
import vasuki.nammabmtc.data.model.RouteStopDetail
import vasuki.nammabmtc.data.model.StopSearchItem
import vasuki.nammabmtc.domain.PolylineDecoder
import vasuki.nammabmtc.domain.RouteGeometrySanitizer
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StopEtaResult(
    val upcoming: List<V2EtaPayload>,
    val hasPassedOnly: Boolean,
)

class BmtcV2Repository(
    val catalogCache: V2CatalogCache,
    private val api: ZophopApiService = ZophopApiClient.service,
    private val crtsClient: CrtsLiveClient = CrtsLiveClient(api),
) {
    private val gson = Gson()

    suspend fun searchRoutes(query: String): Result<List<RouteSearchItem>> =
        apiResult {
            val pairs = catalogCache.searchRoutes(query)
            pairs.map { pair ->
                RouteSearchItem(
                    routeNo = pair.routeName,
                    routeParentId = null,
                    v2RouteId = pair.primary.routeId,
                    v2ReverseRouteId = pair.reverse?.routeId,
                )
            }
        }

    suspend fun getRouteDetails(
        routeId: String,
        reverseRouteId: String? = null,
        routeNoHint: String? = null,
    ): Result<V2RouteDetailsBundle> =
        apiResult {
            val paired =
                catalogCache.findRoutePairById(routeId)
                    ?: V2PairedRoute(
                        routeName = routeNoHint.orEmpty(),
                        primary = V2RouteSearchItem(routeId = routeId, routeName = routeNoHint),
                        reverse = reverseRouteId?.let { V2RouteSearchItem(routeId = it, routeName = routeNoHint) },
                    )
            val upId = paired.primary.routeId ?: routeId
            val downId = reverseRouteId?.takeIf { it.isNotBlank() } ?: paired.reverse?.routeId
            val upAlts = paired.alternateIds.filter { it != upId }
            val downAlts = paired.reverseAlternateIds.filter { it != downId }
            val day = ZophopApiClient.currentDayName()
            val meta = ZophopApiClient.buildMetaJson()

            coroutineScope {
                val upDetailDeferred = async { api.getRouteDetails(upId, day, meta) }
                val downDetailDeferred: Deferred<V2RouteDetailsOldResponse?>? =
                    if (!downId.isNullOrBlank()) {
                        async<V2RouteDetailsOldResponse?> { runCatching { api.getRouteDetails(downId, day, meta) }.getOrNull() }
                    } else {
                        null
                    }
                val upBusesDeferred = async { fetchBusesWithAlternates(upId, upAlts) }
                val downBusesDeferred: Deferred<List<V2LiveBusPayload>>? =
                    if (!downId.isNullOrBlank()) {
                        async<List<V2LiveBusPayload>> { fetchBusesWithAlternates(downId, downAlts) }
                    } else {
                        null
                    }

                val upDetail = upDetailDeferred.await()
                val downDetail = downDetailDeferred?.await()
                val upBusesRaw = upBusesDeferred.await()
                val downBusesRaw = downBusesDeferred?.await().orEmpty()

                val upRoute = upDetail.route ?: throw IOException("Route details unavailable")
                val downRoute = downDetail?.route

                val upServiceType = upRoute.specialFeatures?.firstOrNull()
                val downServiceType = downRoute?.specialFeatures?.firstOrNull()

                val upStops = mapStops(upDetail, paired.routeName)
                val downStops = downDetail?.let { mapStops(it, paired.routeName) }.orEmpty()

                val upWaypoints =
                    PolylineDecoder
                        .decode(upRoute.polyline)
                        .filter { RouteGeometrySanitizer.isValidPoint(it) }
                val downWaypoints =
                    PolylineDecoder
                        .decode(downRoute?.polyline)
                        .filter { RouteGeometrySanitizer.isValidPoint(it) }

                val upDirection =
                    RouteDirectionData(
                        stops = upStops,
                        activeBuses = mapLiveBusesToActiveItems(upBusesRaw, upServiceType),
                    )
                val downDirection =
                    if (downStops.isNotEmpty() || downBusesRaw.isNotEmpty()) {
                        RouteDirectionData(
                            stops = downStops,
                            activeBuses = mapLiveBusesToActiveItems(downBusesRaw, downServiceType),
                        )
                    } else {
                        null
                    }

                V2RouteDetailsBundle(
                    routeDetails =
                        RouteDetailsResponse(
                            up = upDirection,
                            down = downDirection,
                            isSuccess = true,
                            responseCode = 200,
                        ),
                    upRouteId = upId,
                    downRouteId = downId,
                    upWaypoints = upWaypoints,
                    downWaypoints = downWaypoints,
                    upServiceType = upServiceType,
                    downServiceType = downServiceType,
                    upAlternateIds = upAlts,
                    downAlternateIds = downAlts,
                )
            }
        }

    suspend fun refreshLiveBuses(
        routeId: String,
        serviceType: String? = null,
        alternateIds: List<String> = emptyList(),
    ): Result<List<ActiveBusItem>> {
        val primary = crtsClient.fetchRouteBusesOnce(routeId)
        val primaryList = primary.getOrNull()
        if (!primaryList.isNullOrEmpty()) {
            return Result.success(mapLiveBusesToActiveItems(primaryList, serviceType))
        }
        if (alternateIds.isEmpty()) {
            return primary.map { mapLiveBusesToActiveItems(it, serviceType) }
        }
        val merged = fetchAlternates(alternateIds)
        if (merged.isNotEmpty()) {
            return Result.success(mapLiveBusesToActiveItems(merged, serviceType))
        }
        return primary.map { mapLiveBusesToActiveItems(it, serviceType) }
    }

    private suspend fun fetchBusesWithAlternates(
        primaryId: String,
        alternateIds: List<String>,
    ): List<V2LiveBusPayload> {
        val primary = crtsClient.fetchRouteBusesOnce(primaryId).getOrDefault(emptyList())
        if (primary.isNotEmpty() || alternateIds.isEmpty()) return primary
        return fetchAlternates(alternateIds)
    }

    private suspend fun fetchAlternates(alternateIds: List<String>): List<V2LiveBusPayload> =
        coroutineScope {
            val results =
                alternateIds
                    .map { altId ->
                        async { crtsClient.fetchRouteBusesOnce(altId).getOrDefault(emptyList()) }
                    }.map { it.await() }
            results.flatten().distinctBy { it.vehicleNumber?.uppercase(Locale.ROOT) ?: "${it.latitude},${it.longitude}" }
        }

    suspend fun fetchStopEtas(
        stopId: String,
        routeId: String,
        alternateIds: List<String> = emptyList(),
    ): Result<StopEtaResult> {
        val primary = crtsClient.fetchStopRouteEtasOnce(stopId, routeId)
        val primaryList = primary.getOrNull().orEmpty()
        val primaryUpcoming = primaryList.filter { (it.etaSeconds ?: -1) >= 0 }
        val primaryHasPassed = primaryList.any { (it.etaSeconds ?: -1) < 0 }

        if (primaryUpcoming.isNotEmpty() || alternateIds.isEmpty()) {
            if (primary.isFailure) {
                return Result.failure(primary.exceptionOrNull() ?: IOException("Failed to fetch stop ETA"))
            }
            return Result.success(
                StopEtaResult(
                    upcoming = sortAndDedupeEtas(primaryUpcoming),
                    hasPassedOnly = primaryUpcoming.isEmpty() && primaryHasPassed,
                ),
            )
        }

        val altResults =
            coroutineScope {
                alternateIds
                    .filter { it != routeId }
                    .distinct()
                    .map { altId -> async { crtsClient.fetchStopRouteEtasOnce(stopId, altId) } }
                    .map { it.await() }
            }
        val altLists = altResults.mapNotNull { it.getOrNull() }
        val combinedRaw = primaryList + altLists.flatten()
        val combinedUpcoming = combinedRaw.filter { (it.etaSeconds ?: -1) >= 0 }
        val hasPassed = combinedRaw.any { (it.etaSeconds ?: -1) < 0 }

        if (combinedUpcoming.isNotEmpty() || primary.isSuccess || altResults.any { it.isSuccess }) {
            return Result.success(
                StopEtaResult(
                    upcoming = sortAndDedupeEtas(combinedUpcoming),
                    hasPassedOnly = combinedUpcoming.isEmpty() && hasPassed,
                ),
            )
        }

        val failure =
            primary.exceptionOrNull()
                ?: altResults.firstNotNullOfOrNull { it.exceptionOrNull() }
                ?: IOException("Failed to fetch stop ETA")
        return Result.failure(failure)
    }

    private fun sortAndDedupeEtas(items: List<V2EtaPayload>): List<V2EtaPayload> =
        items
            .sortedBy { it.etaSeconds ?: Int.MAX_VALUE }
            .distinctBy { it.vehicleNumber?.uppercase(Locale.ROOT)?.takeIf { plate -> plate.isNotBlank() } ?: it }

    fun observeLiveBuses(
        routeId: String,
        serviceType: String? = null,
        alternateIds: List<String> = emptyList(),
    ): Flow<List<ActiveBusItem>> {
        val ids = (listOf(routeId) + alternateIds).filter { it.isNotBlank() }.distinct()
        if (ids.size <= 1) {
            return crtsClient.observeRouteBuses(routeId).map { buses ->
                mapLiveBusesToActiveItems(buses, serviceType)
            }
        }
        return channelFlow {
            val busesByRoute = LinkedHashMap<String, List<V2LiveBusPayload>>()
            val lock = Any()
            ids.forEach { id ->
                launch {
                    crtsClient.observeRouteBuses(id).collect { buses ->
                        val merged =
                            synchronized(lock) {
                                busesByRoute[id] = buses
                                busesByRoute.values
                                    .flatten()
                                    .distinctBy { it.vehicleNumber?.uppercase(Locale.ROOT)?.takeIf { plate -> plate.isNotBlank() } ?: it }
                            }
                        send(mapLiveBusesToActiveItems(merged, serviceType))
                    }
                }
            }
        }
    }

    suspend fun searchStops(query: String): Result<List<StopSearchItem>> =
        apiResult {
            val local = catalogCache.searchStops(query)
            local.map { stop ->
                StopSearchItem(
                    routeId = stop.shortId ?: stop.stopId.hashCode(),
                    routeName = stop.stopName,
                    centerLat = stop.stopLat,
                    centerLon = stop.stopLon,
                    routeTypeId = stop.stationType,
                    v2StopId = stop.stopId,
                )
            }
        }

    suspend fun planTrip(
        fromStop: StopSearchItem,
        toStop: StopSearchItem,
    ): Result<List<List<RouteLegItem>>> =
        apiResult {
            val fromLat = fromStop.centerLat ?: throw IOException("Missing origin coordinates")
            val fromLon = fromStop.centerLon ?: throw IOException("Missing origin coordinates")
            val toLat = toStop.centerLat ?: throw IOException("Missing destination coordinates")
            val toLon = toStop.centerLon ?: throw IOException("Missing destination coordinates")

            val fromStopId =
                fromStop.v2StopId ?: fromStop.routeName?.let {
                    catalogCache.searchStops(it).firstOrNull()?.stopId
                }
            val toStopId =
                toStop.v2StopId ?: toStop.routeName?.let {
                    catalogCache.searchStops(it).firstOrNull()?.stopId
                }

            val nowMillis = System.currentTimeMillis()
            val v6Routes =
                try {
                    val response =
                        api.planTrip(
                            V2TripPlannerRequest(
                                fromLat = fromLat,
                                fromLon = fromLon,
                                fromStopId = fromStopId,
                                startTimeMillis = nowMillis,
                                toLat = toLat,
                                toLon = toLon,
                                toStopId = toStopId,
                                transitMode = "bus",
                            ),
                        )
                    mapItineraries(response.payload?.itineraries.orEmpty())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }

            if (v6Routes.isNotEmpty()) {
                return@apiResult v6Routes
            }

            val transferResponse =
                api.planTripTransfer(
                    fromLat = fromLat,
                    fromLon = fromLon,
                    toLat = toLat,
                    toLon = toLon,
                    mode = "transit",
                    startTime = nowMillis / 1000L,
                    day = ZophopApiClient.currentDayName(),
                    startTimeMillis = nowMillis,
                    meta = ZophopApiClient.buildMetaJson(),
                )
            mapItineraries(transferResponse.payload?.itineraries.orEmpty())
        }

    private fun mapItineraries(itineraries: List<V2Itinerary>): List<List<RouteLegItem>> =
        itineraries.mapNotNull { itinerary ->
            val rawLegs = itinerary.legs.orEmpty()
            val hasUnsupportedTransitMode =
                rawLegs.any { leg ->
                    val mode = leg.mode
                    !mode.isNullOrBlank() &&
                        !mode.equals("BUS", ignoreCase = true) &&
                        !mode.equals("WALK", ignoreCase = true)
                }
            if (hasUnsupportedTransitMode) return@mapNotNull null

            val transitLegs =
                rawLegs.mapIndexedNotNull { rawIndex, leg ->
                    if (leg.mode.isNullOrBlank() || leg.mode.equals("BUS", ignoreCase = true)) {
                        rawIndex to leg
                    } else {
                        null
                    }
                }
            if (transitLegs.isEmpty()) return@mapNotNull null

            val totalDurationText = formatDurationSeconds(itinerary.travelTimeSeconds)
            val fareEntries = itinerary.fares.orEmpty()
            val legFareByRawIndex =
                buildMap<Int, Double> {
                    fareEntries.forEach { entry ->
                        val amount = resolveFareAmount(entry) ?: return@forEach
                        val indices = entry.legIndices.orEmpty()
                        if (indices.size == 1) {
                            put(indices.first(), amount)
                        }
                    }
                }
            val singleLegEntries = fareEntries.filter { it.legIndices?.size == 1 }
            val coveredFullEntry =
                fareEntries.firstOrNull { entry ->
                    val indices = entry.legIndices.orEmpty()
                    transitLegs.isNotEmpty() &&
                        indices.size >= transitLegs.size &&
                        transitLegs.all { (rawIndex, _) -> rawIndex in indices }
                }
            val totalFare =
                itinerary.totalFare?.takeIf { it > 0.0 }
                    ?: coveredFullEntry?.let(::resolveFareAmount)
                    ?: singleLegEntries
                        .mapNotNull(::resolveFareAmount)
                        .takeIf { it.isNotEmpty() }
                        ?.sum()
                        ?.takeIf { it > 0.0 }
                    ?: fareEntries.firstNotNullOfOrNull(::resolveFareAmount)
            val fareIncomplete = itinerary.inCompleteFare == true
            transitLegs.map { (rawIndex, leg) ->
                RouteLegItem(
                    approxFare = null,
                    busNo = null,
                    distance = leg.distance ?: itinerary.distance,
                    duration = formatDurationSeconds(leg.travelTimeSeconds),
                    etaFromStation = formatSecondsOfDay(leg.startTimeSeconds),
                    etaToStation = formatSecondsOfDay(leg.endTimeSeconds),
                    fromLatitude = leg.fromLat,
                    fromLongitude = leg.fromLon,
                    fromStationName = leg.startPlaceName,
                    toLatitude = leg.toLat,
                    toLongitude = leg.toLon,
                    toStationName = leg.endPlaceName,
                    routeNo = leg.routeName,
                    totalDuration = totalDurationText,
                    v2RouteId = leg.routeId,
                    frequencyMinutes = leg.frequencyMinutes?.takeIf { it > 0 },
                    v2TotalFare = totalFare,
                    v2LegFare = legFareByRawIndex[rawIndex],
                    isV2FareIncomplete = fareIncomplete,
                )
            }
        }

    suspend fun getVehicleLocation(regNo: String): Result<V2VehicleLocationResponse?> =
        apiResult {
            val clean = regNo.uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }
            if (clean.isEmpty()) return@apiResult null
            val body = api.getVehicleLocation(clean).use { it.string() }.trim()
            if (body.isEmpty() || body == "null") return@apiResult null
            runCatching { gson.fromJson(body, V2VehicleLocationResponse::class.java) }.getOrNull()
        }

    private fun mapStops(
        detail: V2RouteDetailsOldResponse,
        fallbackRouteName: String,
    ): List<RouteStopDetail> {
        val route = detail.route ?: return emptyList()
        val seq = route.stopSequenceWithDetails.orEmpty()
        val routeName = route.routeName ?: fallbackRouteName
        val fromName = route.firstStop?.stopName ?: seq.firstOrNull()?.stopName
        val toName = route.lastStop?.stopName ?: seq.lastOrNull()?.stopName
        return seq.map { stop: V2StopItem ->
            RouteStopDetail(
                routeId = null,
                stationId = null,
                stationName = stop.stopName,
                from = fromName,
                to = toName,
                routeNo = routeName,
                centerLat = stop.stopLat,
                centerLong = stop.stopLon,
                v2StopId = stop.stopId,
            )
        }
    }

    private fun mapLiveBusesToActiveItems(
        buses: List<V2LiveBusPayload>,
        serviceType: String?,
    ): List<ActiveBusItem> {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return buses.map { bus ->
            val refreshText = bus.timestampMillis?.let { formatter.format(Date(it)) }
            val etaText =
                bus.etaSeconds?.let { seconds ->
                    when {
                        seconds < 0 -> null
                        seconds < 60 -> "Arriving"
                        else -> "${(seconds + 30) / 60} min"
                    }
                }
            ActiveBusItem(
                vehicleId = null,
                vehicleNumber = bus.vehicleNumber,
                serviceType = serviceType,
                centerLat = bus.latitude,
                centerLong = bus.longitude,
                heading = bus.bearing,
                eta = etaText,
                lastRefreshOn = refreshText,
                lastReceivedDateTimeFlag = 0,
            )
        }
    }

    private fun resolveFareAmount(entry: V2FareEntry): Double? {
        val adult =
            entry.fareTuples
                ?.firstOrNull { it.fareType.equals("ADULT", ignoreCase = true) }
                ?.amount
        return adult?.takeIf { it > 0.0 } ?: entry.defaultFare?.takeIf { it > 0.0 }
    }

    private fun formatDurationSeconds(seconds: Int?): String? {
        if (seconds == null || seconds <= 0) return null
        val totalMinutes = (seconds + 30) / 60
        return if (totalMinutes < 60) {
            "$totalMinutes min"
        } else {
            val h = totalMinutes / 60
            val m = totalMinutes % 60
            if (m == 0) "${h}h" else "${h}h ${m}m"
        }
    }

    private fun formatSecondsOfDay(seconds: Int?): String? {
        if (seconds == null || seconds < 0) return null
        val h24 = (seconds / 3600) % 24
        val m = (seconds % 3600) / 60
        return String.format(Locale.US, "%02d:%02d", h24, m)
    }

    private suspend fun <T> apiResult(block: suspend () -> T): Result<T> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(block())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
}
