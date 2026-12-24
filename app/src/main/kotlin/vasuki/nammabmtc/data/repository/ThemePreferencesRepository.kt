package vasuki.nammabmtc.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import vasuki.nammabmtc.ui.theme.ThemeMode

class ThemePreferencesRepository(
    context: Context,
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("bmtc_theme_prefs", Context.MODE_PRIVATE)

    private val initialThemeMode: ThemeMode =
        runCatching {
            val saved = prefs.getString("theme_mode", ThemeMode.System.name).orEmpty()
            ThemeMode.valueOf(saved)
        }.getOrDefault(ThemeMode.System)

    private val initialDynamicColor: Boolean =
        prefs.getBoolean(
            "dynamic_color",
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
        )
    private val initialCheckUpdates: Boolean = prefs.getBoolean("check_updates", true)
    private val initialStalkerEnabled: Boolean = prefs.getBoolean("stalker_enabled", false)
    private val initialStalkerDisclaimerAccepted: Boolean = prefs.getBoolean("stalker_disclaimer_accepted", false)

    private val _themeMode = MutableStateFlow(initialThemeMode)
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _dynamicColor = MutableStateFlow(initialDynamicColor)
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    private val _checkUpdates = MutableStateFlow(initialCheckUpdates)
    val checkUpdates: StateFlow<Boolean> = _checkUpdates.asStateFlow()

    private val _stalkerEnabled = MutableStateFlow(initialStalkerEnabled)
    val stalkerEnabled: StateFlow<Boolean> = _stalkerEnabled.asStateFlow()

    private val _stalkerDisclaimerAccepted = MutableStateFlow(initialStalkerDisclaimerAccepted)
    val stalkerDisclaimerAccepted: StateFlow<Boolean> = _stalkerDisclaimerAccepted.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString("theme_mode", mode.name).apply()
    }

    fun setDynamicColor(enabled: Boolean) {
        _dynamicColor.value = enabled
        prefs.edit().putBoolean("dynamic_color", enabled).apply()
    }

    fun setCheckUpdates(enabled: Boolean) {
        _checkUpdates.value = enabled
        prefs.edit().putBoolean("check_updates", enabled).apply()
    }

    fun setStalkerEnabled(enabled: Boolean) {
        _stalkerEnabled.value = enabled
        prefs.edit().putBoolean("stalker_enabled", enabled).apply()
    }

    fun markStalkerDisclaimerAccepted() {
        _stalkerDisclaimerAccepted.value = true
        prefs.edit().putBoolean("stalker_disclaimer_accepted", true).apply()
    }
}
