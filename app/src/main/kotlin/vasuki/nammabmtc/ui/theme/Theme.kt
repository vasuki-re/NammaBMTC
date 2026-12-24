package vasuki.nammabmtc.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

enum class ThemeMode {
    System,
    Light,
    Dark,
}

private val DarkColorScheme =
    darkColorScheme(
        primary = Zinc50,
        onPrimary = Zinc950,
        primaryContainer = Zinc800,
        onPrimaryContainer = Zinc50,
        secondary = Zinc400,
        onSecondary = Zinc950,
        secondaryContainer = Zinc900,
        onSecondaryContainer = Zinc200,
        background = Zinc950,
        onBackground = Zinc50,
        surface = Color(0xFF131316),
        onSurface = Zinc50,
        surfaceVariant = Color(0xFF1C1C21),
        onSurfaceVariant = Zinc400,
        outline = Zinc800,
        outlineVariant = Color(0xFF222227),
        error = Red600,
        onError = Color.White,
    )

private val LightColorScheme =
    lightColorScheme(
        primary = Zinc950,
        onPrimary = Zinc50,
        primaryContainer = Zinc100,
        onPrimaryContainer = Zinc900,
        secondary = Zinc600,
        onSecondary = Color.White,
        secondaryContainer = Zinc100,
        onSecondaryContainer = Zinc800,
        background = Zinc50,
        onBackground = Zinc950,
        surface = Color.White,
        onSurface = Zinc950,
        surfaceVariant = Zinc100,
        onSurfaceVariant = Zinc600,
        outline = Zinc200,
        outlineVariant = Zinc300,
        error = Red600,
        onError = Color.White,
    )

@Composable
fun NammaBmtcTheme(
    themeMode: ThemeMode = ThemeMode.System,
    useDynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val darkTheme =
        when (themeMode) {
            ThemeMode.System -> isSystemInDarkTheme()
            ThemeMode.Light -> false
            ThemeMode.Dark -> true
        }

    val colorScheme =
        when {
            useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                val context = LocalContext.current
                val dynamic = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                dynamic.copy(
                    surfaceTint = Color.Transparent,
                    outline =
                        if (darkTheme) {
                            dynamic.outlineVariant.copy(alpha = 0.50f)
                        } else {
                            dynamic.outlineVariant.copy(alpha = 0.65f)
                        },
                    outlineVariant =
                        if (darkTheme) {
                            dynamic.outlineVariant.copy(alpha = 0.30f)
                        } else {
                            dynamic.outlineVariant.copy(alpha = 0.35f)
                        },
                )
            }

            darkTheme -> {
                DarkColorScheme
            }

            else -> {
                LightColorScheme
            }
        }
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content,
    )
}
