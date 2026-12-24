package vasuki.nammabmtc.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import vasuki.nammabmtc.data.model.PresetItem

class PresetsRepository(
    context: Context,
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("bmtc_presets", Context.MODE_PRIVATE)
    private val gson = Gson()

    private val initialPresets: List<PresetItem> =
        runCatching {
            val raw = prefs.getString(KEY_PRESETS, null)
            if (raw.isNullOrEmpty()) {
                emptyList<PresetItem>()
            } else {
                gson.fromJson<List<PresetItem>>(raw, PRESET_LIST_TYPE)
            }
        }.getOrDefault(emptyList())

    private val _presets = MutableStateFlow(initialPresets)
    val presets: StateFlow<List<PresetItem>> = _presets.asStateFlow()

    fun upsert(item: PresetItem) {
        val updated =
            if (_presets.value.any { it.id == item.id }) {
                _presets.value.map { if (it.id == item.id) item else it }
            } else {
                listOf(item) + _presets.value
            }
        persist(updated.sortedByDescending { it.createdAt })
    }

    fun remove(id: String): PresetItem? {
        val target = _presets.value.firstOrNull { it.id == id } ?: return null
        persist(_presets.value.filterNot { it.id == id })
        return target
    }

    fun restore(item: PresetItem) {
        if (_presets.value.any { it.id == item.id }) return
        persist((_presets.value + item).sortedByDescending { it.createdAt })
    }

    fun setPinned(
        id: String,
        value: Boolean,
    ) {
        updateItem(id) { it.copy(pinned = value) }
    }

    fun setCollapsed(
        id: String,
        value: Boolean,
    ) {
        updateItem(id) { it.copy(collapsed = value) }
    }

    private fun updateItem(
        id: String,
        transform: (PresetItem) -> PresetItem,
    ) {
        persist(_presets.value.map { if (it.id == id) transform(it) else it })
    }

    private fun persist(list: List<PresetItem>) {
        _presets.value = list
        prefs.edit().putString(KEY_PRESETS, gson.toJson(list)).apply()
    }

    companion object {
        private const val KEY_PRESETS = "presets_v2_json"
        private val PRESET_LIST_TYPE = object : TypeToken<List<PresetItem>>() {}.type
    }
}
