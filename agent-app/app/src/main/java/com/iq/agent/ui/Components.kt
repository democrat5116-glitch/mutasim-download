package com.iq.agent.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.iq.agent.glass.Backdrop
import com.iq.agent.glass.GlassStyle
import com.iq.agent.glass.GlassStyles
import com.iq.agent.glass.liquidGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.cos
import kotlin.math.sin

val Accent = Color(0xFF7CF3FF)
val Accent2 = Color(0xFFB98CFF)
val IraqRed = Color(0xFFCE1126)
val IraqGreen = Color(0xFF007A3D)
val TextDim = Color.White.copy(alpha = 0.68f)

@Composable
fun Modifier.pressScale(interaction: MutableInteractionSource): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.9f else 1f, spring(0.5f, 500f), label = "press")
    return this.scale(s)
}

@Composable
fun GlassIconButton(
    backdrop: Backdrop?,
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    active: Boolean = false,
    tint: Color = if (active) Accent else Color.White,
    style: GlassStyle = if (active) GlassStyles.Selected else GlassStyles.Regular,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier.pressScale(interaction).size(size).liquidGlass(backdrop, null, style).clip(CircleShape)
            .clickable(interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = tint, modifier = Modifier.size(size * 0.48f)) }
}

@Composable
fun GlassTextButton(
    backdrop: Backdrop?,
    text: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    height: Dp = 36.dp,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier.pressScale(interaction).height(height)
            .liquidGlass(backdrop, null, if (active) GlassStyles.Selected else GlassStyles.Regular)
            .clip(CircleShape).clickable(interaction, indication = null, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (active) Accent else Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

@Composable
fun GlassPanel(
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    corner: Dp = 24.dp,
    style: GlassStyle = GlassStyles.Regular,
    padding: Dp = 14.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.liquidGlass(backdrop, corner, style).padding(padding), content = content)
}

/** Slowly drifting aurora blobs – gives the glass something alive to refract. */
@Composable
fun AuroraBackground(modifier: Modifier = Modifier, energy: Float = 0f) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { t = (it - start) / 1_000_000_000f }
    }
    val boost by animateFloatAsState(energy, label = "energy")
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF07070F), Color(0xFF0D0A1F), Color(0xFF05050A))))
        val w = size.width; val h = size.height
        val blobs = listOf(
            Triple(Color(0xFF2E5BFF), 0.12f, 0.0f),
            Triple(Color(0xFF9B3DFF), 0.09f, 2.1f),
            Triple(Color(0xFF00D1C1), 0.15f, 4.2f),
            Triple(IraqRed, 0.07f, 1.0f),
            Triple(IraqGreen, 0.11f, 3.3f),
        )
        blobs.forEachIndexed { i, (c, speed, phase) ->
            val a = t * (speed + boost * 0.3f) + phase
            val cx = w * (0.5f + 0.38f * sin(a * 1.3f + i))
            val cy = h * (0.45f + 0.35f * cos(a * 0.9f + i * 1.7f))
            val r = w * (0.55f + 0.12f * sin(a * 2f) + boost * 0.25f)
            drawCircle(
                Brush.radialGradient(listOf(c.copy(alpha = 0.55f + boost * 0.2f), Color.Transparent), center = Offset(cx, cy), radius = r),
                radius = r, center = Offset(cx, cy),
            )
        }
    }
}

/** Minimal markdown: **bold**, `code`, headings, bullet points. */
fun richText(src: String): AnnotatedString = buildAnnotatedString {
    src.lines().forEachIndexed { li, raw ->
        if (li > 0) append('\n')
        var line = raw
        var heading = false
        if (line.startsWith("#")) { line = line.trimStart('#').trim(); heading = true }
        if (line.startsWith("- ") || line.startsWith("* ")) line = "• " + line.substring(2)
        val start = length
        var i = 0
        while (i < line.length) {
            when {
                line.startsWith("**", i) -> {
                    val end = line.indexOf("**", i + 2)
                    if (end > 0) { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(line.substring(i + 2, end)) }; i = end + 2 } else { append(line[i]); i++ }
                }
                line[i] == '`' -> {
                    val end = line.indexOf('`', i + 1)
                    if (end > 0) { withStyle(SpanStyle(color = Accent, fontWeight = FontWeight.Medium)) { append(line.substring(i + 1, end)) }; i = end + 1 } else { append(line[i]); i++ }
                }
                else -> { append(line[i]); i++ }
            }
        }
        if (heading) addStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp), start, length)
    }
}

/** Tiny remote image loader with memory + disk cache (generated images can take a few seconds). */
object RemoteImages {
    private val mem = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    suspend fun load(url: String, cacheDir: File): Bitmap? = withContext(Dispatchers.IO) {
        mem.get(url)?.let { return@withContext it }
        val f = File(cacheDir, "img_" + url.hashCode().toUInt().toString(16) + ".bin")
        if (f.exists()) BitmapFactory.decodeFile(f.absolutePath)?.let { mem.put(url, it); return@withContext it }
        repeat(3) { attempt ->
            try {
                val c = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000; readTimeout = 120_000
                    setRequestProperty("User-Agent", "IraqiAgent/1.0 (Android)")
                }
                try {
                    if (c.responseCode in 200..299) {
                        val bytes = c.inputStream.use { it.readBytes() }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let {
                            f.writeBytes(bytes); mem.put(url, it); return@withContext it
                        }
                    }
                } finally { c.disconnect() }
            } catch (_: Exception) {}
            kotlinx.coroutines.delay(1500L * (attempt + 1))
        }
        null
    }
}
