package vasuki.nammabmtc.data.repository

import android.content.Context
import android.content.SharedPreferences

class RecentSearchesRepository(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("bmtc_recent_searches", Context.MODE_PRIVATE)

    companion object {
        private const val MAX_RECENTS = 5
    }

    fun getRecentVehicles(): List<String> {
        return loadList("recent_vehicles").take(MAX_RECENTS)
    }

    fun addRecentVehicle(vehicleNo: String) {
        val trimmed = vehicleNo.trim().uppercase()
        if (trimmed.isEmpty()) return
        val current = getRecentVehicles().toMutableList()
        current.remove(trimmed)
        current.add(0, trimmed)
        saveList("recent_vehicles", current.take(MAX_RECENTS))
    }

    fun getRecentRoutes(): List<String> {
        return loadList("recent_routes").take(MAX_RECENTS)
    }

    fun addRecentRoute(routeNo: String) {
        val trimmed = routeNo.trim().uppercase()
        if (trimmed.isEmpty()) return
        val current = getRecentRoutes().toMutableList()
        current.remove(trimmed)
        current.add(0, trimmed)
        saveList("recent_routes", current.take(MAX_RECENTS))
    }

    fun getRecentJourneys(): List<Pair<String, String>> {
        val raw = loadList("recent_journeys").take(MAX_RECENTS)
        return raw.mapNotNull { item ->
            val parts = item.split("|#|")
            if (parts.size == 2) Pair(parts[0], parts[1]) else null
        }
    }

    fun addRecentJourney(origin: String, destination: String) {
        val o = origin.trim()
        val d = destination.trim()
        if (o.isEmpty() || d.isEmpty()) return
        val key = "$o|#|$d"
        val current = loadList("recent_journeys").toMutableList()
        current.remove(key)
        current.add(0, key)
        saveList("recent_journeys", current.take(MAX_RECENTS))
    }

    private fun loadList(key: String): List<String> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        val items = raw.split(",;;,").filter { it.isNotEmpty() }
        if (items.size > MAX_RECENTS) {
            val clamped = items.take(MAX_RECENTS)
            saveList(key, clamped)
            return clamped
        }
        return items
    }

    private fun saveList(key: String, list: List<String>) {
        val serialized = list.take(MAX_RECENTS).joinToString(",;;,")
        prefs.edit().putString(key, serialized).apply()
    }
}
