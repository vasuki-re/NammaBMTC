package vasuki.nammabmtc.data.cache

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import vasuki.nammabmtc.data.api.v2.V2PairedRoute
import vasuki.nammabmtc.data.api.v2.V2RouteSearchItem
import vasuki.nammabmtc.data.api.v2.V2StopItem
import vasuki.nammabmtc.data.api.v2.ZophopApiClient
import vasuki.nammabmtc.data.api.v2.ZophopApiService
import java.io.File
import java.util.Locale

class V2CatalogCache(
    context: Context,
    private val api: ZophopApiService = ZophopApiClient.service,
) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val directory =
        File(appContext.filesDir, DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    private val routesFile = File(directory, "routes.json")
    private val stopsFile = File(directory, "stops.json")
    private val gson = Gson()
    private val routesMutex = Mutex()
    private val stopsMutex = Mutex()

    @Volatile
    private var pairedRoutes: List<V2PairedRoute>? = null

    @Volatile
    private var rawRoutesById: Map<String, V2RouteSearchItem>? = null

    @Volatile
    private var stops: List<V2StopItem>? = null

    suspend fun searchRoutes(query: String): List<V2PairedRoute> {
        val clean = normalizeKey(query)
        if (clean.isEmpty()) return emptyList()
        val catalog = ensureRoutesLoaded()
        return catalog
            .filter { normalizeKey(it.routeName).contains(clean) }
            .sortedWith(
                compareBy<V2PairedRoute>(
                    { !normalizeKey(it.routeName).equals(clean, ignoreCase = true) },
                    { !normalizeKey(it.routeName).startsWith(clean, ignoreCase = true) },
                    { it.routeName.length },
                    { it.routeName },
                ),
            ).take(40)
    }

    suspend fun findRoutePairByName(routeName: String): V2PairedRoute? {
        val clean = normalizeKey(routeName)
        if (clean.isEmpty()) return null
        return ensureRoutesLoaded().firstOrNull { normalizeKey(it.routeName) == clean }
    }

    suspend fun findRoutePairById(routeId: String): V2PairedRoute? {
        ensureRoutesLoaded()
        val item = rawRoutesById?.get(routeId) ?: return null
        val name = item.routeName ?: return null
        val pair = findRoutePairByName(name)
        return when {
            pair == null -> {
                V2PairedRoute(routeName = name, primary = item)
            }

            pair.primary.routeId == routeId -> {
                pair
            }

            pair.reverse?.routeId == routeId -> {
                V2PairedRoute(
                    routeName = pair.routeName,
                    primary = pair.reverse,
                    reverse = pair.primary,
                    alternateIds = pair.reverseAlternateIds,
                    reverseAlternateIds = pair.alternateIds,
                )
            }

            routeId in pair.alternateIds -> {
                val otherAlts =
                    (listOfNotNull(pair.primary.routeId) + pair.alternateIds)
                        .filter { it != routeId }
                        .distinct()
                V2PairedRoute(
                    routeName = pair.routeName,
                    primary = item,
                    reverse = pair.reverse,
                    alternateIds = otherAlts,
                    reverseAlternateIds = pair.reverseAlternateIds,
                )
            }

            routeId in pair.reverseAlternateIds -> {
                val otherAlts =
                    (listOfNotNull(pair.reverse?.routeId) + pair.reverseAlternateIds)
                        .filter { it != routeId }
                        .distinct()
                V2PairedRoute(
                    routeName = pair.routeName,
                    primary = item,
                    reverse = pair.primary,
                    alternateIds = otherAlts,
                    reverseAlternateIds = pair.alternateIds,
                )
            }

            else -> {
                V2PairedRoute(
                    routeName = name,
                    primary = item,
                    reverse = pair.primary,
                    reverseAlternateIds = pair.alternateIds,
                )
            }
        }
    }

    suspend fun searchStops(query: String): List<V2StopItem> {
        val raw = query.trim().lowercase(Locale.ROOT)
        if (raw.length < 2) return emptyList()
        val list = ensureStopsLoaded()
        return list
            .filter { !it.stopName.isNullOrBlank() && it.stopLat != null && it.stopLon != null }
            .filter { it.stopName!!.lowercase(Locale.ROOT).contains(raw) }
            .sortedWith(
                compareBy<V2StopItem>(
                    { !it.stopName!!.equals(raw, ignoreCase = true) },
                    { !it.stopName!!.startsWith(raw, ignoreCase = true) },
                    {
                        val lower = it.stopName!!.lowercase(Locale.ROOT)
                        !(lower.contains("bus station") || lower.contains("bus stand") || lower.contains("ttmc"))
                    },
                    { it.stopName!!.length },
                ),
            ).take(20)
    }

    private suspend fun ensureRoutesLoaded(): List<V2PairedRoute> =
        routesMutex.withLock {
            val current = pairedRoutes
            val fresh = isFresh(KEY_ROUTES_FETCHED_AT)
            if (current != null && fresh) return current

            val disk = if (current == null) readList<V2RouteSearchItem>(routesFile, ROUTE_LIST_TYPE) else null
            if (disk != null && fresh) {
                return indexRoutes(disk)
            }

            val fetched =
                try {
                    withContext(Dispatchers.IO) {
                        api
                            .getRoutes(ZophopApiClient.currentDayName())
                            .filter {
                                it.agencyName.equals("BMTC", ignoreCase = true) && !it.routeId.isNullOrBlank() &&
                                    !it.routeName.isNullOrBlank()
                            }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }

            if (!fetched.isNullOrEmpty()) {
                if (writeList(routesFile, fetched)) {
                    prefs.edit().putLong(KEY_ROUTES_FETCHED_AT, System.currentTimeMillis()).apply()
                }
                return indexRoutes(fetched)
            }

            if (current != null) return current
            if (disk != null) return indexRoutes(disk)
            return emptyList()
        }

    private suspend fun ensureStopsLoaded(): List<V2StopItem> =
        stopsMutex.withLock {
            val current = stops
            val fresh = isFresh(KEY_STOPS_FETCHED_AT)
            if (current != null && fresh) return current

            val disk = if (current == null) readList<V2StopItem>(stopsFile, STOP_LIST_TYPE) else null
            if (disk != null && fresh) {
                return indexStops(disk)
            }

            val fetched =
                try {
                    withContext(Dispatchers.IO) {
                        api
                            .getStops()
                            .filter {
                                !it.stopId.isNullOrBlank() &&
                                    !it.stopName.isNullOrBlank() &&
                                    it.stopLat != null &&
                                    it.stopLon != null &&
                                    (it.stationType.isNullOrBlank() || it.stationType.equals("BUS", ignoreCase = true))
                            }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }

            if (!fetched.isNullOrEmpty()) {
                if (writeList(stopsFile, fetched)) {
                    prefs.edit().putLong(KEY_STOPS_FETCHED_AT, System.currentTimeMillis()).apply()
                }
                return indexStops(fetched)
            }

            if (current != null) return current
            if (disk != null) return indexStops(disk)
            return emptyList()
        }

    private fun indexRoutes(items: List<V2RouteSearchItem>): List<V2PairedRoute> {
        val byId = HashMap<String, V2RouteSearchItem>(items.size)
        val byName = LinkedHashMap<String, MutableList<V2RouteSearchItem>>()
        for (item in items) {
            val id = item.routeId
            val name = item.routeName
            if (id != null && name != null) {
                byId[id] = item
                byName.getOrPut(name) { mutableListOf() }.add(item)
            }
        }
        val pairs =
            byName.map { (name, group) ->
                val sorted = group.sortedBy { routePreferenceRank(name, it) }
                val primary = sorted.first()
                val pFirst = normalizeKey(primary.firstStopName.orEmpty())
                val pLast = normalizeKey(primary.lastStopName.orEmpty())
                val isCircular = pFirst.isNotEmpty() && pFirst == pLast
                val primaryAlternates =
                    sorted
                        .drop(1)
                        .filter { candidate ->
                            val cFirst = normalizeKey(candidate.firstStopName.orEmpty())
                            val cLast = normalizeKey(candidate.lastStopName.orEmpty())
                            pFirst.isNotEmpty() && pLast.isNotEmpty() && cFirst == pFirst && cLast == pLast
                        }.mapNotNull { it.routeId }
                        .distinct()
                val reverseCandidates =
                    if (isCircular) {
                        emptyList()
                    } else {
                        sorted.drop(1).filter { candidate ->
                            val cFirst = normalizeKey(candidate.firstStopName.orEmpty())
                            val cLast = normalizeKey(candidate.lastStopName.orEmpty())
                            pFirst.isNotEmpty() && pLast.isNotEmpty() && cFirst == pLast && cLast == pFirst
                        }
                    }
                val reverse = reverseCandidates.firstOrNull()
                val reverseAlternates = reverseCandidates.drop(1).mapNotNull { it.routeId }.distinct()
                V2PairedRoute(
                    routeName = name,
                    primary = primary,
                    reverse = reverse,
                    alternateIds = primaryAlternates,
                    reverseAlternateIds = reverseAlternates,
                )
            }
        rawRoutesById = byId
        pairedRoutes = pairs
        return pairs
    }

    private fun indexStops(items: List<V2StopItem>): List<V2StopItem> {
        stops = items
        return items
    }

    private fun isFresh(key: String): Boolean {
        val fetchedAt = prefs.getLong(key, 0L)
        return fetchedAt > 0L && System.currentTimeMillis() - fetchedAt < CACHE_TTL_MS
    }

    private suspend fun <T> readList(
        file: File,
        type: java.lang.reflect.Type,
    ): List<T>? =
        withContext(Dispatchers.IO) {
            if (!file.exists()) return@withContext null
            runCatching {
                gson.fromJson<List<T>>(file.readText(), type)
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        }

    private suspend fun <T> writeList(
        file: File,
        list: List<T>,
    ): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = gson.toJson(list)
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(json)
                if (!tmp.renameTo(file) && (!file.delete() || !tmp.renameTo(file))) {
                    file.writeText(json)
                    tmp.delete()
                }
            }.isSuccess
        }

    private fun routePreferenceRank(
        routeName: String,
        item: V2RouteSearchItem,
    ): Int {
        val upperName = routeName.trim().uppercase(Locale.ROOT)
        val spf =
            item.specialFeatures
                ?.firstOrNull()
                ?.trim()
                ?.lowercase(Locale.ROOT)
                .orEmpty()
        return when {
            upperName.startsWith("KIA-") -> {
                if (spf.contains("vayu vajra")) {
                    0
                } else if (spf.contains("ac")) {
                    1
                } else {
                    2
                }
            }

            upperName.startsWith("V-") -> {
                if (spf == "vajra") {
                    0
                } else if (spf.contains("vajra")) {
                    1
                } else {
                    2
                }
            }

            spf == "ordinary" -> {
                0
            }

            spf.contains("ordinary") && !spf.contains("express") -> {
                1
            }

            spf.contains("ordinary") -> {
                2
            }

            spf.isEmpty() -> {
                3
            }

            else -> {
                4
            }
        }
    }

    private fun normalizeKey(value: String): String = value.trim().uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    companion object {
        private const val PREFS_NAME = "bmtc_v2_catalog"
        private const val DIR_NAME = "v2_catalog"
        private const val KEY_ROUTES_FETCHED_AT = "routes_fetched_at"
        private const val KEY_STOPS_FETCHED_AT = "stops_fetched_at"
        private const val CACHE_TTL_MS = 24 * 60 * 60 * 1000L
        private val ROUTE_LIST_TYPE = object : TypeToken<List<V2RouteSearchItem>>() {}.type
        private val STOP_LIST_TYPE = object : TypeToken<List<V2StopItem>>() {}.type
    }
}
