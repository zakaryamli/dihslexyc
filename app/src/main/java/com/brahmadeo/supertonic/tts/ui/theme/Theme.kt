@file:Suppress("DEPRECATION")
package com.brahmadeo.supertonic.tts.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val OledBlackScheme = darkColorScheme(
    primary = Cyan400,
    onPrimary = Black,
    primaryContainer = Cyan800,
    onPrimaryContainer = Cyan200,
    secondary = Grey400,
    onSecondary = Black,
    secondaryContainer = Grey900,
    onSecondaryContainer = Grey200,
    tertiary = Cyan700,
    onTertiary = Black,
    tertiaryContainer = Cyan900,
    onTertiaryContainer = Cyan200,
    background = Black,
    onBackground = Grey100,
    surface = Black,
    onSurface = Grey100,
    surfaceVariant = Black,
    onSurfaceVariant = Grey400,
    surfaceTint = Color.Transparent,
    outline = Grey700,
    outlineVariant = Grey850,
    error = Red700,
    onError = Color.White,
    errorContainer = Red900,
    onErrorContainer = Red200,
    inverseSurface = Grey200,
    inverseOnSurface = Grey900,
    inversePrimary = Cyan800,
    surfaceDim = Black,
    surfaceBright = Black,
    surfaceContainerLowest = Black,
    surfaceContainerLow = Black,
    surfaceContainer = Black,
    surfaceContainerHigh = Black,
    surfaceContainerHighest = Black,
    scrim = Black,
)

@Composable
fun SupertonicTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    @Suppress("UNUSED_PARAMETER") voiceFile: String? = null,
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            window?.let {
                it.statusBarColor = android.graphics.Color.BLACK
                it.navigationBarColor = android.graphics.Color.BLACK
                val controller = WindowCompat.getInsetsController(it, view)
                controller.isAppearanceLightStatusBars = false
                controller.isAppearanceLightNavigationBars = false
            }
        }
    }

    MaterialTheme(
        colorScheme = OledBlackScheme,
        shapes = ExpressiveShapes,
        typography = Typography,
        content = content
    )
}
