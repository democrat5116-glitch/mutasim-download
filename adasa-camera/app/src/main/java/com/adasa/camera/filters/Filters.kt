package com.adasa.camera.filters

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Photo looks. The same maths runs live on the GPU (AGSL) and on the saved full-res photo (CPU). */
enum class PhotoFilter(val id: Int, val label: String, val special: Boolean = false) {
    NONE(0, "طبيعي"),
    VIVID(1, "حيوي"),
    CINEMA(2, "سينمائي"),
    GOLDEN(3, "ذهبي"),
    COOL(4, "بارد"),
    NOIR(5, "نوار"),
    FILM(6, "فيلم"),
    THERMAL(7, "حراري", special = true),
    NIGHT_VISION(8, "رؤية ليلية", special = true),
}

private const val FILTER_AGSL = """
uniform shader content;
uniform float2 size;
uniform int mode;
uniform float amount;

float hash(float2 p) { return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453); }
float luma(float3 c) { return dot(c, float3(0.2126, 0.7152, 0.0722)); }
float3 sat(float3 c, float s) { float l = luma(c); return mix(float3(l), c, s); }
float3 contrast(float3 c, float k) { return (c - 0.5) * k + 0.5; }
float vign(float2 uv, float k) { float2 q = uv - 0.5; return 1.0 - k * dot(q, q) * 2.0; }
float3 iron(float t) {
    float3 c0 = float3(0.0, 0.0, 0.0);
    float3 c1 = float3(0.20, 0.0, 0.45);
    float3 c2 = float3(0.80, 0.05, 0.40);
    float3 c3 = float3(1.0, 0.45, 0.0);
    float3 c4 = float3(1.0, 0.88, 0.15);
    float3 c5 = float3(1.0, 1.0, 1.0);
    if (t < 0.2) return mix(c0, c1, t / 0.2);
    if (t < 0.45) return mix(c1, c2, (t - 0.2) / 0.25);
    if (t < 0.7) return mix(c2, c3, (t - 0.45) / 0.25);
    if (t < 0.9) return mix(c3, c4, (t - 0.7) / 0.2);
    return mix(c4, c5, (t - 0.9) / 0.1);
}

half4 main(float2 coord) {
    half4 src = content.eval(coord);
    float3 c = float3(src.rgb);
    float2 uv = coord / size;
    float3 o = c;
    if (mode == 1) {
        o = sat(contrast(c, 1.08), 1.35);
    } else if (mode == 2) {
        float l = luma(c);
        o = contrast(c, 1.12) + float3(-0.03, 0.02, 0.06) * (1.0 - l) + float3(0.06, 0.02, -0.04) * l;
        o = sat(o, 0.9);
    } else if (mode == 3) {
        o = sat(c * float3(1.08, 1.02, 0.88) + 0.03, 1.1);
    } else if (mode == 4) {
        o = contrast(c * float3(0.92, 1.0, 1.1), 1.05);
    } else if (mode == 5) {
        float l = clamp((luma(c) - 0.5) * 1.35 + 0.5, 0.0, 1.0) * vign(uv, 0.6);
        o = float3(l);
    } else if (mode == 6) {
        o = sat(c, 0.85) * 0.9 + 0.06 + float3(0.0, 0.015, 0.0) * (1.0 - luma(c));
        o += (hash(coord) - 0.5) * 0.06;
    } else if (mode == 7) {
        float l = clamp((luma(c) - 0.08) * 1.25, 0.0, 1.0);
        o = iron(l);
    } else if (mode == 8) {
        float l = clamp(pow(max(luma(c), 0.0), 0.55) * 1.25, 0.0, 1.0);
        o = float3(0.12, 1.0, 0.28) * l + float3(0.0, 0.04, 0.0);
        o += (hash(coord) - 0.5) * 0.10;
        o *= 0.93 + 0.07 * sin(uv.y * 2513.0);
        o *= vign(uv, 0.75);
    }
    o = mix(c, o, amount);
    return half4(half3(clamp(o, 0.0, 1.0)), src.a);
}
"""

/** Live GPU preview effect. One shader instance per consumer (uniforms are mutable state). */
class LiveFilterShader {
    private val shader: RuntimeShader? =
        if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(FILTER_AGSL) }.getOrNull() else null

    fun effect(filter: PhotoFilter, amount: Float, w: Float, h: Float): RenderEffect? {
        if (filter == PhotoFilter.NONE || w <= 0f || h <= 0f) return null
        if (Build.VERSION.SDK_INT >= 33 && shader != null) {
            shader.setFloatUniform("size", w, h)
            shader.setIntUniform("mode", filter.id)
            shader.setFloatUniform("amount", amount)
            return RenderEffect.createRuntimeShaderEffect(shader, "content")
        }
        if (Build.VERSION.SDK_INT >= 31) {
            return RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(approxMatrix(filter, amount)))
        }
        return null
    }

    /** Linear approximations for Android 12 (no runtime shaders). */
    private fun approxMatrix(filter: PhotoFilter, amount: Float): ColorMatrix {
        val m = ColorMatrix()
        when (filter) {
            PhotoFilter.VIVID -> m.setSaturation(1.35f)
            PhotoFilter.CINEMA -> m.set(floatArrayOf(1.1f, 0f, 0f, 0f, 4f, 0f, 1.05f, 0f, 0f, 2f, 0f, 0f, 1.05f, 0f, 10f, 0f, 0f, 0f, 1f, 0f))
            PhotoFilter.GOLDEN -> m.set(floatArrayOf(1.08f, 0f, 0f, 0f, 8f, 0f, 1.02f, 0f, 0f, 8f, 0f, 0f, 0.88f, 0f, 8f, 0f, 0f, 0f, 1f, 0f))
            PhotoFilter.COOL -> m.set(floatArrayOf(0.92f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1.1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
            PhotoFilter.NOIR, PhotoFilter.FILM -> m.setSaturation(if (filter == PhotoFilter.NOIR) 0f else 0.85f)
            PhotoFilter.THERMAL -> m.set(floatArrayOf(0.6f, 1.2f, 0.2f, 0f, 0f, 0.1f, 0.5f, 0.1f, 0f, 0f, 0.4f, 0.1f, 0.1f, 0f, 30f, 0f, 0f, 0f, 1f, 0f))
            PhotoFilter.NIGHT_VISION -> m.set(floatArrayOf(0.03f, 0.1f, 0.01f, 0f, 0f, 0.35f, 1.1f, 0.12f, 0f, 20f, 0.06f, 0.2f, 0.03f, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
            PhotoFilter.NONE -> {}
        }
        if (amount < 1f) {
            val id = ColorMatrix()
            val a = m.array
            val b = id.array
            for (i in a.indices) a[i] = b[i] + (a[i] - b[i]) * amount
            m.set(a)
        }
        return m
    }
}

/** CPU implementation used on the captured photo / Live Photo frames. Mirrors FILTER_AGSL. */
object FilterEngine {
    suspend fun apply(bitmap: Bitmap, filter: PhotoFilter, amount: Float): Bitmap {
        if (filter == PhotoFilter.NONE || amount <= 0f) return bitmap
        val out = if (bitmap.isMutable) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val w = out.width
        val h = out.height
        val px = IntArray(w * h)
        out.getPixels(px, 0, w, 0, 0, w, h)
        val bands = max(1, Runtime.getRuntime().availableProcessors())
        coroutineScope {
            (0 until bands).map { b ->
                async(Dispatchers.Default) {
                    val y0 = h * b / bands
                    val y1 = h * (b + 1) / bands
                    val o = FloatArray(3)
                    for (y in y0 until y1) {
                        val row = y * w
                        for (x in 0 until w) {
                            val p = px[row + x]
                            pixel(filter, amount, p, x, y, w, h, o)
                            px[row + x] = (p and -0x1000000) or
                                (to8(o[0]) shl 16) or (to8(o[1]) shl 8) or to8(o[2])
                        }
                    }
                }
            }.awaitAll()
        }
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    fun applyBlocking(bitmap: Bitmap, filter: PhotoFilter, amount: Float): Bitmap =
        kotlinx.coroutines.runBlocking { apply(bitmap, filter, amount) }

    private fun to8(v: Float): Int = (min(1f, max(0f, v)) * 255f + 0.5f).toInt()

    private fun luma(r: Float, g: Float, b: Float) = 0.2126f * r + 0.7152f * g + 0.0722f * b

    private fun hash(x: Float, y: Float): Float {
        val s = sin(x * 12.9898f + y * 78.233f) * 43758.5453f
        return s - kotlin.math.floor(s)
    }

    private fun vign(u: Float, v: Float, k: Float): Float {
        val qx = u - 0.5f
        val qy = v - 0.5f
        return 1f - k * (qx * qx + qy * qy) * 2f
    }

    private val IRON = arrayOf(
        floatArrayOf(0f, 0f, 0f), floatArrayOf(0.20f, 0f, 0.45f), floatArrayOf(0.80f, 0.05f, 0.40f),
        floatArrayOf(1f, 0.45f, 0f), floatArrayOf(1f, 0.88f, 0.15f), floatArrayOf(1f, 1f, 1f),
    )
    private val IRON_STOPS = floatArrayOf(0f, 0.2f, 0.45f, 0.7f, 0.9f, 1f)

    private fun iron(t: Float, o: FloatArray) {
        var i = 0
        while (i < 4 && t >= IRON_STOPS[i + 1]) i++
        val f = ((t - IRON_STOPS[i]) / (IRON_STOPS[i + 1] - IRON_STOPS[i])).coerceIn(0f, 1f)
        val a = IRON[i]
        val b = IRON[i + 1]
        o[0] = a[0] + (b[0] - a[0]) * f
        o[1] = a[1] + (b[1] - a[1]) * f
        o[2] = a[2] + (b[2] - a[2]) * f
    }

    fun pixel(filter: PhotoFilter, amount: Float, p: Int, x: Int, y: Int, w: Int, h: Int, o: FloatArray) {
        val r = ((p shr 16) and 0xff) / 255f
        val g = ((p shr 8) and 0xff) / 255f
        val b = (p and 0xff) / 255f
        var or_ = r
        var og = g
        var ob = b
        val u = x.toFloat() / w
        val v = y.toFloat() / h
        when (filter) {
            PhotoFilter.NONE -> {}
            PhotoFilter.VIVID -> {
                val cr = (r - 0.5f) * 1.08f + 0.5f
                val cg = (g - 0.5f) * 1.08f + 0.5f
                val cb = (b - 0.5f) * 1.08f + 0.5f
                val l = luma(cr, cg, cb)
                or_ = l + (cr - l) * 1.35f; og = l + (cg - l) * 1.35f; ob = l + (cb - l) * 1.35f
            }
            PhotoFilter.CINEMA -> {
                val l = luma(r, g, b)
                val cr = (r - 0.5f) * 1.12f + 0.5f - 0.03f * (1 - l) + 0.06f * l
                val cg = (g - 0.5f) * 1.12f + 0.5f + 0.02f * (1 - l) + 0.02f * l
                val cb = (b - 0.5f) * 1.12f + 0.5f + 0.06f * (1 - l) - 0.04f * l
                val l2 = luma(cr, cg, cb)
                or_ = l2 + (cr - l2) * 0.9f; og = l2 + (cg - l2) * 0.9f; ob = l2 + (cb - l2) * 0.9f
            }
            PhotoFilter.GOLDEN -> {
                val cr = r * 1.08f + 0.03f
                val cg = g * 1.02f + 0.03f
                val cb = b * 0.88f + 0.03f
                val l = luma(cr, cg, cb)
                or_ = l + (cr - l) * 1.1f; og = l + (cg - l) * 1.1f; ob = l + (cb - l) * 1.1f
            }
            PhotoFilter.COOL -> {
                or_ = (r * 0.92f - 0.5f) * 1.05f + 0.5f
                og = (g - 0.5f) * 1.05f + 0.5f
                ob = (b * 1.1f - 0.5f) * 1.05f + 0.5f
            }
            PhotoFilter.NOIR -> {
                val l = ((luma(r, g, b) - 0.5f) * 1.35f + 0.5f).coerceIn(0f, 1f) * vign(u, v, 0.6f)
                or_ = l; og = l; ob = l
            }
            PhotoFilter.FILM -> {
                val l = luma(r, g, b)
                val n = (hash(x.toFloat(), y.toFloat()) - 0.5f) * 0.06f
                or_ = (l + (r - l) * 0.85f) * 0.9f + 0.06f + n
                og = (l + (g - l) * 0.85f) * 0.9f + 0.06f + 0.015f * (1 - l) + n
                ob = (l + (b - l) * 0.85f) * 0.9f + 0.06f + n
            }
            PhotoFilter.THERMAL -> {
                val l = ((luma(r, g, b) - 0.08f) * 1.25f).coerceIn(0f, 1f)
                iron(l, o)
                or_ = o[0]; og = o[1]; ob = o[2]
            }
            PhotoFilter.NIGHT_VISION -> {
                val l = (max(luma(r, g, b), 0f).pow(0.55f) * 1.25f).coerceIn(0f, 1f)
                val n = (hash(x.toFloat(), y.toFloat()) - 0.5f) * 0.10f
                val scan = (0.93f + 0.07f * sin(v * 2513f)) * vign(u, v, 0.75f)
                or_ = (0.12f * l + n) * scan
                og = (1.0f * l + 0.04f + n) * scan
                ob = (0.28f * l + n) * scan
            }
        }
        o[0] = r + (or_ - r) * amount
        o[1] = g + (og - g) * amount
        o[2] = b + (ob - b) * amount
    }
}
