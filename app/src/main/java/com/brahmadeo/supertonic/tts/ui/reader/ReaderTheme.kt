package com.brahmadeo.supertonic.tts.ui.reader

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Colors extracted from the reference screenshots (OLED-friendly dark palette). */
object RC {
    val Background = Color(0xFF0E0F0F)
    val PureBlack = Color(0xFF000000)
    val Card = Color(0xFF1B1C1E)
    val CardHigh = Color(0xFF222325)
    val Sheet = Color(0xFF161718)
    val NavActive = Color(0xFF2C2D30)
    val TextPrimary = Color(0xFFF5F5F5)
    val TextMuted = Color(0xFF8E9093)
    val TextPast = Color(0xFF5E6063)
    val TextUpcoming = Color(0xFFF2F2F2)
    val Inactive = Color(0xFFA9AAAD)
    val ChunkPill = Color(0xFF1A2D33)
    val WordPill = Color(0xFF1F5461)
    val Green = Color(0xFF2EA05F)
    val GreenTrack = Color(0xFF173524)
    val Check = Color(0xFF34C759)
    val Danger = Color(0xFFEF4444)
    val Warning = Color(0xFFF5A524)
    val TrackBase = Color(0xFF333538)
    val TrackBuffered = Color(0xFF6E7175)
    val White = Color(0xFFFFFFFF)
}

/** Tabular digits so timers don't jitter. */
val Tnum = TextStyle(fontFeatureSettings = "tnum")

val LocalPureBlack = staticCompositionLocalOf { false }

fun screenBackground(pureBlack: Boolean) = if (pureBlack) RC.PureBlack else RC.Background

@Composable
fun ReaderTheme(pureBlack: Boolean, content: @Composable () -> Unit) {
    val bg = screenBackground(pureBlack)
    val scheme = darkColorScheme(
        primary = RC.White,
        onPrimary = RC.Background,
        primaryContainer = RC.CardHigh,
        onPrimaryContainer = RC.TextPrimary,
        secondary = RC.TextMuted,
        onSecondary = RC.Background,
        secondaryContainer = RC.CardHigh,
        onSecondaryContainer = RC.TextPrimary,
        tertiary = RC.WordPill,
        background = bg,
        onBackground = RC.TextPrimary,
        surface = bg,
        onSurface = RC.TextPrimary,
        surfaceVariant = RC.Card,
        onSurfaceVariant = RC.TextMuted,
        surfaceContainerLowest = bg,
        surfaceContainerLow = RC.Sheet,
        surfaceContainer = RC.Card,
        surfaceContainerHigh = RC.CardHigh,
        surfaceContainerHighest = RC.CardHigh,
        surfaceTint = Color.Transparent,
        outline = RC.TrackBase,
        outlineVariant = RC.CardHigh,
        error = RC.Danger,
        onError = RC.White,
        inverseSurface = RC.TextPrimary,
        inverseOnSurface = RC.Background
    )
    val base = Typography()
    val typography = base.copy(
        headlineLarge = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
        labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Default)
    )
    CompositionLocalProvider(LocalPureBlack provides pureBlack) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
