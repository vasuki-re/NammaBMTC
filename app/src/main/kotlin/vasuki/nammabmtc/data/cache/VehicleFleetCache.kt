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
import vasuki.nammabmtc.data.api.ApiClient
import vasuki.nammabmtc.data.model.VehicleItem
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Local copy of the BMTC fleet, mirroring the official app's track-my-bus flow:
 * download ListVehicles(AllVehicle) once per day, then filter locally instead of
 * depending on a per-search server query.
 */
object VehicleFleetCache {
    private const val PREFS_NAME = "bmtc_vehicle_fleet"
    private const val KEY_FETCHED_AT = "fetched_at"
    private const val FILE_NAME = "vehicle_fleet.json"
    private const val CACHE_TTL_MS = 24 * 60 * 60 * 1000L
    private const val REFRESH_ON_MISS_MS = 6 * 60 * 60 * 1000L

    private val gson = Gson()
    private val mutex = Mutex()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var fleet: List<VehicleItem>? = null

    @Volatile
    private var fetchedAt: Long = 0L

    fun init(context: Context) {
        appContext = context.applicationContext
        fetchedAt = prefs()?.getLong(KEY_FETCHED_AT, 0L) ?: 0L
    }

    /** Background warm-up; never surfaces errors to the UI. */
    suspend fun prefetch() {
        try {
            ensureLoaded(forceRefresh = !isFresh())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Silent by design: prefetch must not affect the search flow.
        }
    }

    /**
     * Returns matching vehicles, or null when no fleet is available at all
     * (the caller should then fall back to a direct server query).
     */
    suspend fun find(query: String): List<VehicleItem>? {
        val vehicles = try {
            ensureLoaded()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }

        val matches = filter(vehicles, query)
        if (matches.isNotEmpty()) return matches
        if (System.currentTimeMillis() - fetchedAt < REFRESH_ON_MISS_MS) return emptyList()

        return try {
            filter(ensureLoaded(forceRefresh = true), query)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep serving the fleet we already have when the refresh fails.
            filter(fleet.orEmpty(), query)
        }
    }

    fun normalize(value: String): String =
        value.uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun filter(vehicles: List<VehicleItem>, query: String): List<VehicleItem> {
        val key = normalize(query)
        if (key.isEmpty()) return emptyList()
        return vehicles.filter { normalize(it.vehicleRegNo.orEmpty()).contains(key) }
    }

    private suspend fun ensureLoaded(forceRefresh: Boolean = false): List<VehicleItem> =
        mutex.withLock {
            if (!forceRefresh) {
                fleet?.let { return it }
                val disk = loadFromDisk()
                if (disk != null) {
                    fleet = disk
                    return disk
                }
            }
            fetchAndStore()
        }

    private suspend fun fetchAndStore(): List<VehicleItem> = withContext(Dispatchers.IO) {
        val response = ApiClient.service.searchVehicle(
            mapOf("vehicleRegNo" to "AllVehicle", "lan" to "en")
        )
        val success = response.isSuccess
        val code = response.responseCode
        if (success == false || (code != null && code != 200)) {
            throw IOException(response.message ?: "BMTC fleet unavailable")
        }
        val items = response.data.orEmpty()
        if (items.isEmpty()) throw IOException("BMTC fleet response was empty")

        fleet = items
        fetchedAt = System.currentTimeMillis()
        prefs()?.edit()?.putLong(KEY_FETCHED_AT, fetchedAt)?.apply()
        writeToDisk(items)
        items
    }

    private suspend fun loadFromDisk(): List<VehicleItem>? = withContext(Dispatchers.IO) {
        val file = fleetFile() ?: return@withContext null
        if (!file.exists()) return@withContext null
        try {
            val type = object : TypeToken<List<VehicleItem>>() {}.type
            gson.fromJson<List<VehicleItem>>(file.readText(), type)
        } catch (_: Exception) {
            null
        }?.takeIf { it.isNotEmpty() }
    }

    private suspend fun writeToDisk(items: List<VehicleItem>) = withContext(Dispatchers.IO) {
        val target = fleetFile() ?: return@withContext
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(gson.toJson(items))
        if (!temp.renameTo(target)) {
            target.delete()
            if (!temp.renameTo(target)) temp.delete()
        }
    }

    private fun isFresh(): Boolean =
        System.currentTimeMillis() - fetchedAt < CACHE_TTL_MS

    private fun prefs(): SharedPreferences? =
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun fleetFile(): File? =
        appContext?.let { File(it.filesDir, FILE_NAME) }
}
