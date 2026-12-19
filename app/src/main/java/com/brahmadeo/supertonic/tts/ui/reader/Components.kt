package com.brahmadeo.supertonic.tts.ui.reader

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brahmadeo.supertonic.tts.data.DocumentEntity
import com.brahmadeo.supertonic.tts.data.SourceType
import com.brahmadeo.supertonic.tts.engine.ModelDownloadManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

// ---------------------------------------------------------------- formatting

fun formatClock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatMinutes(ms: Long): String {
    val mins = Math.round(ms / 60_000.0)
    return if (mins < 60) "$mins min${if (mins == 1L) "" else "s"}"
    else "${mins / 60} h ${mins % 60} min"
}

fun documentStatusLine(doc: DocumentEntity): String = when {
    doc.isFinished -> formatMinutes(doc.totalEstimatedDurationMs)
    doc.progressMs <= 0 -> formatMinutes(doc.totalEstimatedDurationMs)
    else -> "${(doc.progressFraction * 100).toInt()}% · ${formatMinutes(doc.remainingMs)} left"
}

fun documentSourceLine(doc: DocumentEntity): String = when (doc.sourceType) {
    SourceType.WEB -> doc.authorOrDomain ?: "Web page"
    SourceType.PDF -> buildString {
        append(doc.authorOrDomain ?: "PDF")
        if (doc.pageCount > 0) append(" · ${doc.pageCount} pages")
    }
    SourceType.PASTE -> "Pasted text"
}

// ---------------------------------------------------------------- seeded gradients

private val Palette = listOf(
    listOf(Color(0xFF9BD3D8), Color(0xFF5C9EA8)),
    listOf(Color(0xFF3C5A9A), Color(0xFF1C2448)),
    listOf(Color(0xFFE6896B), Color(0xFF8A3B4A)),
    listOf(Color(0xFF6BBF8A), Color(0xFF1F5B4A)),
    listOf(Color(0xFFB89BE0), Color(0xFF4F3B7A)),
    listOf(Color(0xFFE8C26E), Color(0xFF8A5A22)),
    listOf(Color(0xFF7FB3E8), Color(0xFF2C4A7A)),
    listOf(Color(0xFFD982B5), Color(0xFF6A2B57))
)

fun seededColors(seed: String): List<Color> = Palette[abs(seed.hashCode()) % Palette.size]

// ---------------------------------------------------------------- covers

@Composable
private fun rememberFileBitmap(path: String?): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, path) {
        value = if (path != null && path.startsWith("/")) withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
        } else null
    }
    return image
}

@Composable
fun DocumentCover(
    title: String,
    sourceType: SourceType,
    cover: String?,
    modifier: Modifier = Modifier,
    pageCount: Int = 0,
    compact: Boolean = false
) {
    val seed = cover ?: title
    val colors = seededColors(seed)
    val favicon = rememberFileBitmap(cover)
    Box(
        modifier
            .clip(RoundedCornerShape(if (compact) 8.dp else 12.dp))
            .background(Brush.linearGradient(colors, start = Offset.Zero, end = Offset(400f, 600f))),
        contentAlignment = Alignment.Center
    ) {
        when {
            favicon != null -> Box(
                Modifier.size(if (compact) 26.dp else 44.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.9f)),
                contentAlignment = Alignment.Center
            ) {
                Image(favicon, null, Modifier.size(if (compact) 20.dp else 34.dp), contentScale = ContentScale.Fit)
            }
            sourceType == SourceType.PDF -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("PDF", color = Color.White, fontWeight = FontWeight.Black, fontSize = if (compact) 13.sp else 22.sp)
                if (pageCount > 0 && !compact) {
                    Text(
                        "$pageCount p",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.25f)).padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            sourceType == SourceType.WEB -> Text(
                monogram(cover ?: title),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = if (compact) 16.sp else 28.sp
            )
            else -> if (compact) Icon(Icons.AutoMirrored.Rounded.Article, null, tint = Color.White, modifier = Modifier.size(22.dp))
            else Text(
                title.trim().take(60),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
            )
        }
    }
}

@Composable
fun DocumentCover(doc: DocumentEntity, modifier: Modifier = Modifier, compact: Boolean = false) =
    DocumentCover(doc.title, doc.sourceType, doc.coverSeedOrFaviconPath, modifier, doc.pageCount, compact)

fun monogram(s: String): String {
    val clean = s.removePrefix("www.").trim()
    return clean.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•"
}

// ---------------------------------------------------------------- voice avatar

/** Abstract blurred-orb avatar deterministically seeded from the voice id. */
@Composable
fun VoiceAvatar(seed: String, size: Dp, modifier: Modifier = Modifier, selected: Boolean = false) {
    val colors = seededColors(seed + "voice")
    val accent = seededColors(seed.reversed())[0]
    Box(
        modifier
            .size(size)
            .then(if (selected) Modifier.border(2.dp, RC.White, CircleShape) else Modifier)
            .padding(if (selected) 3.dp else 0.dp)
            .clip(CircleShape)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.radialGradient(listOf(colors[0], colors[1]), center = Offset(this.size.width * 0.35f, this.size.height * 0.3f), radius = this.size.width))
            val h = abs(seed.hashCode())
            drawCircle(
                Brush.radialGradient(
                    listOf(accent.copy(alpha = 0.85f), Color.Transparent),
                    center = Offset(this.size.width * (0.3f + (h % 40) / 100f), this.size.height * (0.55f + (h % 30) / 100f)),
                    radius = this.size.width * 0.45f
                ),
                radius = this.size.width * 0.45f,
                center = Offset(this.size.width * (0.3f + (h % 40) / 100f), this.size.height * (0.55f + (h % 30) / 100f))
            )
        }
    }
}

// ---------------------------------------------------------------- small widgets

@Composable
fun CircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    background: Color = RC.CardHigh,
    tint: Color = RC.TextPrimary,
    onClick: () -> Unit
) {
    Box(
        modifier.size(size).clip(CircleShape).background(background).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(size * 0.46f))
    }
}

@Composable
fun FilterPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    Row(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) RC.White else RC.Card)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (icon != null) Icon(icon, null, tint = if (selected) RC.Background else RC.TextPrimary, modifier = Modifier.size(18.dp))
        Text(label, color = if (selected) RC.Background else RC.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun ActionPill(
    label: String,
    icon: ImageVector?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier
            .height(60.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(RC.Card)
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (icon != null) Icon(icon, null, tint = RC.TextPrimary, modifier = Modifier.size(24.dp))
        Text(label, color = RC.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun PrimaryButton(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    Row(
        modifier
            .height(52.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (enabled) RC.White else RC.CardHigh)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (enabled) RC.Background else RC.TextMuted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, color = if (enabled) RC.Background else RC.TextMuted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun ProgressRing(fraction: Float, modifier: Modifier = Modifier, size: Dp = 22.dp, done: Boolean = false) {
    Canvas(modifier.size(size)) {
        val stroke = 2.2.dp.toPx()
        val color = if (done) RC.Check else RC.TextPrimary
        drawCircle(color.copy(alpha = if (done) 1f else 0.9f), style = Stroke(stroke), radius = this.size.minDimension / 2 - stroke / 2)
        if (!done && fraction > 0f) {
            drawArc(
                RC.Check, -90f, 360f * fraction.coerceIn(0f, 1f), false,
                style = Stroke(stroke, cap = StrokeCap.Round),
                topLeft = Offset(stroke / 2, stroke / 2),
                size = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke)
            )
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, muted: Boolean = false) {
    Text(
        text,
        modifier = modifier,
        color = if (muted) RC.TextMuted else RC.TextPrimary,
        fontSize = if (muted) 22.sp else 24.sp,
        fontWeight = if (muted) FontWeight.Medium else FontWeight.SemiBold
    )
}

@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, color = RC.TextPrimary, fontSize = 40.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp)
}

// ---------------------------------------------------------------- model setup

@Composable
fun ModelSetupCard(
    manager: ModelDownloadManager,
    modifier: Modifier = Modifier,
    language: String? = null,
    message: String = "Download the on-device Supertonic voice model to start listening. Everything runs offline afterwards."
) {
    val state by manager.state.collectAsState()
    val version = state.version ?: manager.recommendedVersion(language)
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(RC.Card)
            .padding(PaddingValues(20.dp))
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Download, null, tint = RC.TextPrimary)
            Spacer(Modifier.width(10.dp))
            Text("Set up your voice model", color = RC.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        Text(message, color = RC.TextMuted, fontSize = 14.sp)
        Spacer(Modifier.height(4.dp))
        Text(manager.describe(version), color = RC.TextMuted, fontSize = 13.sp)
        Spacer(Modifier.height(14.dp))
        when {
            state.running -> {
                LinearProgressIndicator(
                    progress = { state.progress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                    color = RC.Green,
                    trackColor = RC.GreenTrack,
                    drawStopIndicator = {}
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val mb = if (state.totalBytes > 0) " · ${state.downloadedBytes / 1_048_576} / ${state.totalBytes / 1_048_576} MB" else ""
                    Text(state.status + mb, color = RC.TextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = manager::cancel) { Text("Cancel", color = RC.TextPrimary) }
                }
            }
            else -> {
                state.error?.let {
                    Text("Download failed: $it", color = RC.Danger, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                }
                PrimaryButton(if (state.error != null) "Retry download" else "Download model", icon = Icons.Rounded.Download) {
                    manager.download(version)
                }
            }
        }
    }
}
