package vasuki.nammabmtc.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import vasuki.nammabmtc.ui.theme.ThemeMode

class ThemePreferencesRepository(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("bmtc_theme_prefs", Context.MODE_PRIVATE)

    private val initialThemeMode: ThemeMode = runCatching {
        val saved = prefs.getString("theme_mode", ThemeMode.System.name).orEmpty()
        ThemeMode.valueOf(saved)
    }.getOrDefault(ThemeMode.System)

    private val initialDynamicColor: Boolean = prefs.getBoolean(
        "dynamic_color",
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    )

    private val _themeMode = MutableStateFlow(initialThemeMode)
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _dynamicColor = MutableStateFlow(initialDynamicColor)
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString("theme_mode", mode.name).apply()
    }

    fun setDynamicColor(enabled: Boolean) {
        _dynamicColor.value = enabled
        prefs.edit().putBoolean("dynamic_color", enabled).apply()
    }
}
