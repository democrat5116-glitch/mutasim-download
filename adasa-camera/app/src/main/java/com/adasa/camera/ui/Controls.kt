package com.adasa.camera.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adasa.camera.filters.LiveFilterShader
import com.adasa.camera.filters.PhotoFilter
import com.adasa.camera.glass.Backdrop
import com.adasa.camera.glass.GlassStyle
import com.adasa.camera.glass.GlassStyles
import com.adasa.camera.glass.liquidGlass
import kotlin.math.max

val Accent = Color(0xFFFFD60A)
val TextPrimary = Color.White
val TextSecondary = Color.White.copy(alpha = 0.7f)

/** Press-to-squish like iOS 26 glass controls. */
@Composable
fun Modifier.pressScale(interaction: MutableInteractionSource): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.88f else 1f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "press")
    return this.scale(s)
}

@Composable
fun GlassIconButton(
    backdrop: Backdrop?,
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    size: Dp = 44.dp,
    iconRotation: Float = 0f,
    tint: Color = if (active) Accent else TextPrimary,
    style: GlassStyle = if (active) GlassStyles.Selected else GlassStyles.Regular,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .pressScale(interaction)
            .size(size)
            .liquidGlass(backdrop, null, style)
            .clip(CircleShape)
            .clickable(interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(size * 0.5f).androidRotate(iconRotation))
    }
}

@Composable
fun GlassTextButton(
    backdrop: Backdrop?,
    text: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    height: Dp = 34.dp,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .pressScale(interaction)
            .height(height)
            .liquidGlass(backdrop, null, if (active) GlassStyles.Selected else GlassStyles.Regular)
            .clip(CircleShape)
            .clickable(interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (active) Accent else TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun GlassCapsule(
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassStyles.Regular,
    padding: PaddingValues = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier.liquidGlass(backdrop, null, style).padding(padding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

@Composable
fun GlassPanel(
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    corner: Dp = 26.dp,
    style: GlassStyle = GlassStyles.Regular,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.liquidGlass(backdrop, corner, style).padding(14.dp), content = content)
}

fun Modifier.androidRotate(deg: Float): Modifier =
    if (deg == 0f) this else this.graphicsLayer { rotationZ = deg }

/** Sliding liquid-glass mode selector. */
@Composable
fun <T> ModeSelector(
    backdrop: Backdrop?,
    items: List<T>,
    selected: T,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    onSelect: (T) -> Unit,
) {
    val bounds = remember { mutableStateMapOf<Int, Rect>() }
    val density = LocalDensity.current
    val sel = items.indexOf(selected)
    val target = bounds[sel]
    val left by animateDpAsState(with(density) { (target?.left ?: 0f).toDp() }, spring(0.72f, Spring.StiffnessMediumLow), label = "l")
    val width by animateDpAsState(with(density) { (target?.width ?: 0f).toDp() }, spring(0.72f, Spring.StiffnessMediumLow), label = "w")
    Box(modifier.liquidGlass(backdrop, null, GlassStyles.Regular).padding(4.dp)) {
        if (target != null) {
            Box(
                Modifier
                    .offset(x = left)
                    .width(width)
                    .height(32.dp)
                    .liquidGlass(backdrop, null, GlassStyles.Selected),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, item ->
                val interaction = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .onGloballyPositioned { bounds[i] = it.boundsInParent() }
                        .height(32.dp)
                        .clip(CircleShape)
                        .clickable(interaction, indication = null) { onSelect(item) }
                        .padding(horizontal = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(item),
                        color = if (i == sel) Accent else TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = if (i == sel) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

fun formatZoom(z: Float): String = when {
    z < 1f -> String.format(java.util.Locale.US, ".%d", (z * 10).toInt())
    z < 10f && z % 1f > 0.05f -> String.format(java.util.Locale.US, "%.1f", z)
    else -> z.toInt().toString()
}

@Composable
fun ZoomPills(
    backdrop: Backdrop?,
    stops: List<Float>,
    zoom: Float,
    modifier: Modifier = Modifier,
    onZoom: (Float) -> Unit,
) {
    // Active stop = highest stop <= zoom (iOS style), shows exact value.
    val active = stops.lastOrNull { zoom >= it - 0.01f } ?: stops.first()
    GlassCapsule(backdrop, modifier, padding = PaddingValues(4.dp)) {
        stops.forEach { s ->
            val isActive = s == active
            val interaction = remember { MutableInteractionSource() }
            val sz by animateDpAsState(if (isActive) 40.dp else 32.dp, spring(0.6f), label = "z")
            Box(
                Modifier
                    .pressScale(interaction)
                    .size(sz)
                    .then(if (isActive) Modifier.liquidGlass(backdrop, null, GlassStyles.Selected) else Modifier)
                    .clip(CircleShape)
                    .clickable(interaction, indication = null) { onZoom(s) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (isActive) formatZoom(zoom) + "×" else formatZoom(s),
                    color = if (isActive) Accent else TextPrimary,
                    fontSize = if (isActive) 12.sp else 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun ShutterButton(
    video: Boolean,
    recording: Boolean,
    busy: Boolean,
    progress: Float,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val inner by animateFloatAsState(if (pressed) 0.82f else 1f, spring(0.5f, 600f), label = "s")
    val corner by animateDpAsState(if (recording) 8.dp else 30.dp, spring(0.7f), label = "c")
    val innerSize by animateDpAsState(if (recording) 30.dp else 62.dp, spring(0.7f), label = "is")
    Box(
        modifier
            .size(80.dp)
            .clip(CircleShape)
            .clickable(interaction, indication = null, enabled = !busy || video, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Color.White, radius = size.minDimension / 2 - 2.dp.toPx(), style = Stroke(4.dp.toPx()))
            if (busy && !video) {
                drawArc(
                    Accent, -90f, 360f * progress.coerceIn(0.03f, 1f), false,
                    topLeft = Offset(2.dp.toPx(), 2.dp.toPx()),
                    size = androidx.compose.ui.geometry.Size(size.width - 4.dp.toPx(), size.height - 4.dp.toPx()),
                    style = Stroke(4.dp.toPx()),
                )
            }
        }
        Box(
            Modifier
                .scale(inner)
                .size(innerSize)
                .clip(RoundedCornerShape(corner))
                .background(if (video) Color(0xFFFF3B30) else if (busy) Color.White.copy(alpha = 0.5f) else Color.White),
        )
    }
}

/** Filter carousel with live per-filter previews of the camera (rendered from the raw backdrop). */
@Composable
fun FilterStrip(
    rawBackdrop: Backdrop,
    glass: Backdrop?,
    selected: PhotoFilter,
    amount: Float,
    modifier: Modifier = Modifier,
    onAmount: (Float) -> Unit,
    onSelect: (PhotoFilter) -> Unit,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (selected != PhotoFilter.NONE) {
            GlassCapsule(glass, Modifier.padding(bottom = 8.dp).width(240.dp), padding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)) {
                Text("الشدة", color = TextSecondary, fontSize = 11.sp)
                Slider(
                    value = amount, onValueChange = onAmount, modifier = Modifier.weight(1f).height(32.dp),
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Accent, inactiveTrackColor = Color.White.copy(alpha = 0.25f)),
                )
                Text("${(amount * 100).toInt()}", color = TextPrimary, fontSize = 11.sp, modifier = Modifier.width(26.dp), textAlign = TextAlign.End)
            }
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) {
            items(PhotoFilter.entries.toList()) { f ->
                FilterThumb(rawBackdrop, glass, f, f == selected) { onSelect(f) }
            }
        }
    }
}

@Composable
private fun FilterThumb(raw: Backdrop, glass: Backdrop?, filter: PhotoFilter, selected: Boolean, onClick: () -> Unit) {
    val shader = remember { LiveFilterShader() }
    val layer = rememberGraphicsLayer()
    val interaction = remember { MutableInteractionSource() }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .pressScale(interaction)
                .size(58.dp, 74.dp)
                .liquidGlass(glass, 16.dp, if (selected) GlassStyles.Selected else GlassStyles.Clear)
                .padding(3.dp)
                .clip(RoundedCornerShape(13.dp))
                .drawBehind {
                    @Suppress("UNUSED_VARIABLE") val t = raw.tick
                    val src = raw.layer.size
                    if (!raw.hasContent || src.width == 0) return@drawBehind
                    val s = max(size.width / src.width, size.height / src.height)
                    layer.renderEffect = shader.effect(filter, 1f, size.width, size.height)?.asComposeRenderEffect()
                    layer.record {
                        translate((size.width - src.width * s) / 2, (size.height - src.height * s) / 2) {
                            scale(s, s, pivot = Offset.Zero) { drawLayer(raw.layer) }
                        }
                    }
                    drawLayer(layer)
                }
                .then(if (selected) Modifier.border(2.dp, Accent, RoundedCornerShape(13.dp)) else Modifier)
                .clickable(interaction, indication = null, onClick = onClick),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            filter.label, fontSize = 10.5.sp, color = if (selected) Accent else TextPrimary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
fun HistogramView(data: FloatArray, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val n = data.size
        val bw = size.width / n
        for (i in 0 until n) {
            val h = data[i] * size.height
            drawRect(Color.White.copy(alpha = 0.75f), topLeft = Offset(i * bw, size.height - h), size = androidx.compose.ui.geometry.Size(bw + 0.5f, h))
        }
    }
}

@Composable
fun GridOverlay(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val c = Color.White.copy(alpha = 0.35f)
        val sw = 0.8.dp.toPx()
        for (i in 1..2) {
            drawLine(c, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), sw)
            drawLine(c, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), sw)
        }
    }
}

@Composable
fun LevelIndicator(rollDeg: Float, modifier: Modifier = Modifier) {
    val level = kotlin.math.abs(rollDeg) < 1.2f
    val color = if (level) Accent else Color.White
    Canvas(modifier) {
        val cx = size.width / 2
        val cy = size.height / 2
        val len = size.width * 0.18f
        drawLine(color.copy(alpha = 0.6f), Offset(cx - len * 1.6f, cy), Offset(cx - len * 1.1f, cy), 1.5.dp.toPx())
        drawLine(color.copy(alpha = 0.6f), Offset(cx + len * 1.1f, cy), Offset(cx + len * 1.6f, cy), 1.5.dp.toPx())
        val rad = Math.toRadians(-rollDeg.toDouble())
        val dx = (kotlin.math.cos(rad) * len).toFloat()
        val dy = (kotlin.math.sin(rad) * len).toFloat()
        drawLine(color, Offset(cx - dx, cy - dy), Offset(cx + dx, cy + dy), if (level) 2.5.dp.toPx() else 1.5.dp.toPx())
    }
}

@Composable
fun FocusRing(modifier: Modifier = Modifier) {
    Canvas(modifier.size(72.dp)) {
        drawRect(Accent, style = Stroke(1.5.dp.toPx()))
        val m = size.width / 2
        val t = 6.dp.toPx()
        drawLine(Accent, Offset(m, 0f), Offset(m, t), 1.5.dp.toPx())
        drawLine(Accent, Offset(m, size.height - t), Offset(m, size.height), 1.5.dp.toPx())
        drawLine(Accent, Offset(0f, m), Offset(t, m), 1.5.dp.toPx())
        drawLine(Accent, Offset(size.width - t, m), Offset(size.width, m), 1.5.dp.toPx())
    }
}

/** Consumes taps so touches on panels don't reach the preview's tap-to-focus. */
fun Modifier.swallowTaps(): Modifier = this.pointerInput(Unit) { detectTapGestures { } }
