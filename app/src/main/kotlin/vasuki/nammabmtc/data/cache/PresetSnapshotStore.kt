package vasuki.nammabmtc.data.cache

import android.content.Context
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import vasuki.nammabmtc.data.model.ActiveBusItem
import vasuki.nammabmtc.data.model.CachedRouteSnapshot
import vasuki.nammabmtc.data.model.CachedVehicleSnapshot
import vasuki.nammabmtc.data.model.PresetSnapshot
import vasuki.nammabmtc.data.model.RouteDetailsResponse
import vasuki.nammabmtc.data.model.RouteDirectionData
import vasuki.nammabmtc.data.model.RouteStopDetail
import java.io.File
import java.util.Locale

class PresetSnapshotStore(
    context: Context,
) {
    private data class CachedEntry(
        val snapshot: PresetSnapshot,
        val lastModified: Long,
        val fileLength: Long,
    )

    private val directory =
        File(context.applicationContext.filesDir, "preset_snapshots").apply {
            if (!exists()) mkdirs()
        }
    private val gson = Gson()
    private val storeMutex = Mutex()
    private val memoryCache = mutableMapOf<String, CachedEntry>()
    private val _snapshotTimestamps = MutableStateFlow<Map<String, Long>>(emptyMap())
    val snapshotTimestamps: StateFlow<Map<String, Long>> = _snapshotTimestamps.asStateFlow()

    init {
        loadAllTimestamps()
    }

    private fun loadAllTimestamps() {
        val files = directory.listFiles() ?: return
        val map = mutableMapOf<String, Long>()
        for (file in files) {
            if (file.isFile && file.name.endsWith(".json")) {
                val id = file.name.removeSuffix(".json")
                runCatching {
                    val lastModified = file.lastModified()
                    val length = file.length()
                    val json = file.readText()
                    val parsed = gson.fromJson(json, PresetSnapshot::class.java)
                    if (parsed != null) {
                        memoryCache[id] = CachedEntry(parsed, lastModified, length)
                        map[id] = parsed.capturedAtMillis
                    } else {
                        map[id] = lastModified
                    }
                }.onFailure {
                    map[id] = file.lastModified()
                }
            }
        }
        _snapshotTimestamps.value = map
    }

    suspend fun saveSnapshot(snapshot: PresetSnapshot) =
        withContext(Dispatchers.IO) {
            storeMutex.withLock {
                val targetFile = File(directory, "${snapshot.presetId}.json")
                val tempFile = File(directory, "${snapshot.presetId}.tmp")
                val json = gson.toJson(snapshot)
                tempFile.writeText(json)
                if (!tempFile.renameTo(targetFile) && (!targetFile.delete() || !tempFile.renameTo(targetFile))) {
                    targetFile.writeText(json)
                    tempFile.delete()
                }
                memoryCache[snapshot.presetId] =
                    CachedEntry(
                        snapshot = snapshot,
                        lastModified = targetFile.lastModified(),
                        fileLength = targetFile.length(),
                    )
                val updated = _snapshotTimestamps.value.toMutableMap()
                updated[snapshot.presetId] = snapshot.capturedAtMillis
                _snapshotTimestamps.value = updated
            }
        }

    suspend fun getSnapshot(presetId: String): PresetSnapshot? =
        withContext(Dispatchers.IO) {
            storeMutex.withLock {
                getSnapshotLocked(presetId)
            }
        }

    private fun getSnapshotLocked(presetId: String): PresetSnapshot? {
        val file = File(directory, "$presetId.json")
        if (!file.exists()) {
            memoryCache.remove(presetId)
            return null
        }
        val lastModified = file.lastModified()
        val fileLength = file.length()
        val cached = memoryCache[presetId]
        if (cached != null && cached.lastModified == lastModified && cached.fileLength == fileLength) {
            return cached.snapshot
        }
        return runCatching {
            val json = file.readText()
            val parsed = gson.fromJson(json, PresetSnapshot::class.java)
            if (parsed != null) {
                memoryCache[presetId] = CachedEntry(parsed, file.lastModified(), file.length())
            }
            parsed
        }.getOrNull()
    }

    fun getSnapshotTimestamp(presetId: String): Long? = _snapshotTimestamps.value[presetId]

    suspend fun findVehicleSnapshot(regNo: String): Pair<PresetSnapshot, CachedVehicleSnapshot>? =
        withContext(Dispatchers.IO) {
            val clean =
                regNo
                    .trim()
                    .replace("-", "")
                    .replace(" ", "")
                    .lowercase()
            val allSnapshots = loadAllSnapshots()
            for (snapshot in allSnapshots) {
                val match =
                    snapshot.vehicles.firstOrNull {
                        val vClean =
                            it.regNo
                                .trim()
                                .replace("-", "")
                                .replace(" ", "")
                                .lowercase()
                        vClean == clean || (clean.length >= 3 && vClean.endsWith(clean))
                    }
                if (match != null) {
                    return@withContext Pair(snapshot, match)
                }
            }
            null
        }

    suspend fun findRouteSnapshot(routeParentId: Int): Pair<PresetSnapshot, CachedRouteSnapshot>? =
        withContext(Dispatchers.IO) {
            val allSnapshots = loadAllSnapshots()
            for (snapshot in allSnapshots) {
                val match = snapshot.routes.firstOrNull { it.routeParentId == routeParentId }
                if (match != null) {
                    return@withContext Pair(snapshot, match)
                }
            }
            for (snapshot in allSnapshots) {
                for (vehicle in snapshot.vehicles) {
                    val synthetic = extractSyntheticRoute(vehicle)
                    if (synthetic != null && synthetic.routeParentId == routeParentId) {
                        return@withContext Pair(snapshot, synthetic)
                    }
                }
            }
            null
        }

    suspend fun findRouteSnapshotByRouteNo(routeNo: String): Pair<PresetSnapshot, CachedRouteSnapshot>? =
        withContext(Dispatchers.IO) {
            val normQuery = normalizeRouteKey(routeNo)
            if (normQuery.isEmpty()) return@withContext null
            val allSnapshots = loadAllSnapshots()

            for (snapshot in allSnapshots) {
                val match =
                    snapshot.routes.firstOrNull {
                        normalizeRouteKey(it.routeNo) == normQuery
                    }
                if (match != null && hasStops(match)) {
                    return@withContext Pair(snapshot, match)
                }
            }

            for (snapshot in allSnapshots) {
                val match =
                    snapshot.routes.firstOrNull {
                        val rNorm = normalizeRouteKey(it.routeNo)
                        rNorm.contains(normQuery) || normQuery.contains(rNorm)
                    }
                if (match != null && hasStops(match)) {
                    return@withContext Pair(snapshot, match)
                }
            }

            for (snapshot in allSnapshots) {
                for (vehicle in snapshot.vehicles) {
                    val synthetic = extractSyntheticRoute(vehicle)
                    if (synthetic != null) {
                        val rNorm = normalizeRouteKey(synthetic.routeNo)
                        if ((rNorm == normQuery || rNorm.contains(normQuery) || normQuery.contains(rNorm)) && hasStops(synthetic)) {
                            return@withContext Pair(snapshot, synthetic)
                        }
                    }
                }
            }
            null
        }

    private fun normalizeRouteKey(input: String): String = input.trim().uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun hasStops(route: CachedRouteSnapshot): Boolean {
        val upStops =
            route.routeDetails.up
                ?.stops
                .orEmpty()
        val downStops =
            route.routeDetails.down
                ?.stops
                .orEmpty()
        return upStops.isNotEmpty() || downStops.isNotEmpty()
    }

    suspend fun findMatchingRouteSnapshots(query: String): List<Pair<PresetSnapshot, CachedRouteSnapshot>> =
        withContext(Dispatchers.IO) {
            val clean =
                query
                    .trim()
                    .replace("-", "")
                    .replace(" ", "")
                    .lowercase()
            val allSnapshots = loadAllSnapshots()
            val result = mutableListOf<Pair<PresetSnapshot, CachedRouteSnapshot>>()
            val seenRoutes = mutableSetOf<String>()

            for (snapshot in allSnapshots) {
                for (route in snapshot.routes) {
                    val rClean =
                        route.routeNo
                            .trim()
                            .replace("-", "")
                            .replace(" ", "")
                            .lowercase()
                    if ((clean.isEmpty() || rClean.contains(clean) || clean.contains(rClean)) && seenRoutes.add(rClean)) {
                        result.add(Pair(snapshot, route))
                    }
                }
            }
            for (snapshot in allSnapshots) {
                for (vehicle in snapshot.vehicles) {
                    val synthetic = extractSyntheticRoute(vehicle) ?: continue
                    val rClean =
                        synthetic.routeNo
                            .trim()
                            .replace("-", "")
                            .replace(" ", "")
                            .lowercase()
                    if ((clean.isEmpty() || rClean.contains(clean) || clean.contains(rClean)) && seenRoutes.add(rClean)) {
                        result.add(Pair(snapshot, synthetic))
                    }
                }
            }
            result
        }

    private suspend fun loadAllSnapshots(): List<PresetSnapshot> =
        storeMutex.withLock {
            val files = directory.listFiles() ?: return@withLock emptyList()
            val list = mutableListOf<PresetSnapshot>()
            for (file in files) {
                if (!file.isFile || !file.name.endsWith(".json")) continue
                val id = file.name.removeSuffix(".json")
                val snapshot = getSnapshotLocked(id)
                if (snapshot != null) list.add(snapshot)
            }
            list.sortedByDescending { it.capturedAtMillis }
        }

    private fun extractSyntheticRoute(vehicle: CachedVehicleSnapshot): CachedRouteSnapshot? {
        val routeStops = vehicle.tripDetails.routeDetails.orEmpty()
        if (routeStops.isEmpty()) return null

        val rNo =
            routeStops.firstOrNull()?.routeNo
                ?: vehicle.tripDetails.liveLocation
                    ?.firstOrNull()
                    ?.routeNo
                ?: return null
        val rId = routeStops.firstOrNull()?.routeId ?: vehicle.vehicleId

        val stops =
            routeStops.map { stop ->
                RouteStopDetail(
                    routeId = stop.routeId,
                    stationId = stop.stationId,
                    stationName = stop.stationName,
                    from = stop.sourceStation,
                    to = stop.destinationStation,
                    routeNo = stop.routeNo,
                    centerLat = stop.latitude,
                    centerLong = stop.longitude,
                )
            }

        val activeBuses =
            vehicle.tripDetails.liveLocation
                ?.mapNotNull { live ->
                    if (live.latitude != null && live.longitude != null) {
                        ActiveBusItem(
                            vehicleId = live.vehicleId,
                            vehicleNumber = live.vehicleNumber,
                            serviceType = live.serviceType,
                            centerLat = live.latitude,
                            centerLong = live.longitude,
                            heading = live.heading,
                            eta = null,
                            lastRefreshOn = live.lastRefreshOn,
                            lastReceivedDateTimeFlag = live.lastReceivedDateTimeFlag,
                        )
                    } else {
                        null
                    }
                }.orEmpty()

        val details =
            RouteDetailsResponse(
                up = RouteDirectionData(stops = stops, activeBuses = activeBuses),
                down = RouteDirectionData(stops = stops.reversed(), activeBuses = emptyList()),
                message = "Extracted from vehicle trip cache",
                isSuccess = true,
                responseCode = 200,
            )

        return CachedRouteSnapshot(
            routeNo = rNo,
            routeParentId = rId,
            routeDetails = details,
            waypoints = vehicle.waypoints,
        )
    }

    suspend fun deleteSnapshot(presetId: String) =
        withContext(Dispatchers.IO) {
            storeMutex.withLock {
                memoryCache.remove(presetId)
                val file = File(directory, "$presetId.json")
                if (file.exists()) file.delete()
                val updated = _snapshotTimestamps.value.toMutableMap()
                updated.remove(presetId)
                _snapshotTimestamps.value = updated
            }
        }
}
