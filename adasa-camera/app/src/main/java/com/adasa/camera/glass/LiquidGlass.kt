package com.adasa.camera.glass

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * A live "backdrop": whatever is drawn inside [backdropSource] is recorded into a GPU layer every
 * frame so glass surfaces placed anywhere above it can blur + refract it (iOS 26 Liquid Glass look).
 */
class Backdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
    internal var tick by mutableLongStateOf(0L)
    internal var hasContent by mutableStateOf(false)
}

@Composable
fun rememberBackdrop(animated: Boolean = true): Backdrop {
    val layer = rememberGraphicsLayer()
    val backdrop = remember(layer) { Backdrop(layer) }
    if (animated) {
        // Camera frames arrive outside of Compose, so re-record every vsync.
        LaunchedEffect(backdrop) {
            while (true) withFrameNanos { backdrop.tick = it }
        }
    }
    return backdrop
}

/** Records this node's content so [liquidGlass] surfaces can sample it. */
fun Modifier.backdropSource(backdrop: Backdrop): Modifier = this
    .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
    .drawWithContent {
        @Suppress("UNUSED_VARIABLE") val t = backdrop.tick
        val layer = backdrop.layer
        layer.record { this@drawWithContent.drawContent() }
        backdrop.hasContent = true
        drawLayer(layer)
    }

data class GlassStyle(
    val blur: Dp = 14.dp,
    /** Width of the refracting rim. */
    val bevel: Dp = 16.dp,
    /** Max pixel displacement at the rim (as Dp). */
    val refraction: Dp = 10.dp,
    val dispersion: Float = 0.18f,
    val saturation: Float = 1.45f,
    val tint: Color = Color.White.copy(alpha = 0.08f),
    val rim: Float = 0.55f,
    val dark: Boolean = false,
)

object GlassStyles {
    val Regular = GlassStyle()
    val Clear = GlassStyle(blur = 3.dp, tint = Color.White.copy(alpha = 0.03f), refraction = 14.dp, saturation = 1.25f)
    val Dark = GlassStyle(blur = 22.dp, tint = Color.Black.copy(alpha = 0.32f), dark = true, rim = 0.35f)
    val Selected = GlassStyle(blur = 10.dp, tint = Color.White.copy(alpha = 0.22f), rim = 0.75f)
}

private const val GLASS_AGSL = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float bevel;
uniform float strength;
uniform float dispersion;
uniform float saturation;

float sdRoundRect(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

half4 sampleAt(float2 c) {
    return content.eval(clamp(c, float2(0.5), size - 0.5));
}

half4 main(float2 coord) {
    float2 hs = size * 0.5;
    float2 p = coord - hs;
    float d = sdRoundRect(p, hs, radius);
    float e = 1.0;
    float2 grad = float2(
        sdRoundRect(p + float2(e, 0.0), hs, radius) - sdRoundRect(p - float2(e, 0.0), hs, radius),
        sdRoundRect(p + float2(0.0, e), hs, radius) - sdRoundRect(p - float2(0.0, e), hs, radius));
    float2 n = grad / max(length(grad), 0.0001);
    // 0 in the flat centre, 1 at the very edge; circular lens profile.
    float t = clamp(1.0 + d / bevel, 0.0, 1.0);
    float lens = 1.0 - sqrt(max(1.0 - t * t, 0.0));
    float2 disp = -n * strength * lens;
    half3 col = half3(0.0);
    if (dispersion > 0.0) {
        col.r = sampleAt(coord + disp * (1.0 + dispersion)).r;
        col.g = sampleAt(coord + disp).g;
        col.b = sampleAt(coord + disp * (1.0 - dispersion)).b;
    } else {
        col = sampleAt(coord + disp).rgb;
    }
    half l = dot(col, half3(0.2126, 0.7152, 0.0722));
    col = mix(half3(l), col, half(saturation));
    // Soft inner light along the rim, brighter on the top-left facing edge.
    float facing = clamp(dot(n, normalize(float2(-0.6, -0.8))), 0.0, 1.0);
    col += half3(lens * (0.10 + 0.22 * facing));
    return half4(clamp(col, 0.0, 1.0), 1.0);
}
"""

private class GlassRenderer {
    private val shader: RuntimeShader? =
        if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(GLASS_AGSL) }.getOrNull() else null

    fun effect(size: Size, radiusPx: Float, blurPx: Float, style: GlassStyle, density: Float): RenderEffect? {
        if (Build.VERSION.SDK_INT < 31) return null
        val blur = if (blurPx > 0.5f) RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP) else null
        if (Build.VERSION.SDK_INT < 33 || shader == null) return blur
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("radius", radiusPx)
        shader.setFloatUniform("bevel", style.bevel.value * density)
        shader.setFloatUniform("strength", style.refraction.value * density)
        shader.setFloatUniform("dispersion", style.dispersion)
        shader.setFloatUniform("saturation", style.saturation)
        val refract = RenderEffect.createRuntimeShaderEffect(shader, "content")
        return if (blur != null) RenderEffect.createChainEffect(refract, blur) else refract
    }
}

/**
 * Liquid Glass surface. [cornerRadius] = null gives a capsule / circle.
 * Content of the element is drawn on top of the glass.
 */
fun Modifier.liquidGlass(
    backdrop: Backdrop?,
    cornerRadius: Dp? = null,
    style: GlassStyle = GlassStyles.Regular,
): Modifier = composed {
    val elementLayer = rememberGraphicsLayer()
    val renderer = remember { GlassRenderer() }
    var position by remember { mutableStateOf(Offset.Zero) }
    this
        .onGloballyPositioned { position = it.positionInRoot() }
        .drawBehind {
            val r = (cornerRadius?.toPx() ?: (min(size.width, size.height) / 2f))
                .coerceAtMost(min(size.width, size.height) / 2f)
            val path = Path().apply {
                addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r)))
            }
            val lowEnd = Build.VERSION.SDK_INT < 31
            if (backdrop != null && backdrop.hasContent) {
                @Suppress("UNUSED_VARIABLE") val t = backdrop.tick
                val offset = position - backdrop.origin
                elementLayer.renderEffect = renderer
                    .effect(size, r, style.blur.toPx(), style, density)
                    ?.asComposeRenderEffect()
                elementLayer.record {
                    translate(-offset.x, -offset.y) { drawLayer(backdrop.layer) }
                }
                clipPath(path) { drawLayer(elementLayer) }
            }
            // Tint – stronger on devices without real-time blur so text stays readable.
            val tint = if (lowEnd) style.tint.copy(alpha = (style.tint.alpha + 0.30f).coerceAtMost(0.6f)) else style.tint
            drawPath(path, tint)
            // Specular rim: bright top-left, faint middle, soft bottom-right bounce.
            val rimAlpha = style.rim
            drawPath(
                path,
                brush = Brush.linearGradient(
                    0f to Color.White.copy(alpha = rimAlpha),
                    0.35f to Color.White.copy(alpha = rimAlpha * 0.12f),
                    0.65f to Color.White.copy(alpha = rimAlpha * 0.05f),
                    1f to Color.White.copy(alpha = rimAlpha * 0.45f),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                ),
                style = Stroke(width = 1.2.dp.toPx()),
            )
            // Top sheen.
            drawPath(
                path,
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (style.dark) 0.06f else 0.12f),
                    0.45f to Color.Transparent,
                    startY = 0f,
                    endY = size.height,
                ),
            )
        }
}
