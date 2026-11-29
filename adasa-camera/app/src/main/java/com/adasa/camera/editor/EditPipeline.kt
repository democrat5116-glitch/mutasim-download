package com.adasa.camera.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.adasa.camera.ai.PortraitSegmenter
import com.adasa.camera.filters.FilterEngine
import com.adasa.camera.filters.PhotoFilter
import com.adasa.camera.processing.Enhance
import com.adasa.camera.processing.parallelRows
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.tasks.await
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class CropAspect(val label: String, val ratio: Float?) {
    ORIGINAL("الأصلي", null), SQUARE("1:1", 1f), R4_5("4:5", 4f / 5f), R3_4("3:4", 3f / 4f),
    R16_9("16:9", 16f / 9f), R9_16("9:16", 9f / 16f),
}

/** All values are -1..1 (0 = untouched) except sharpen 0..1. */
data class EditParams(
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val fade: Float = 0f,
    val vignette: Float = 0f,
    val sharpen: Float = 0f,
    val filter: PhotoFilter = PhotoFilter.NONE,
    val filterAmount: Float = 1f,
    val quarterTurns: Int = 0,
    val flip: Boolean = false,
    val aspect: CropAspect = CropAspect.ORIGINAL,
) {
    val tonal: Boolean
        get() = exposure != 0f || contrast != 0f || highlights != 0f || shadows != 0f || saturation != 0f ||
            warmth != 0f || tint != 0f || fade != 0f || vignette != 0f
}

object EditPipeline {

    fun geometry(src: Bitmap, p: EditParams): Bitmap {
        var out = src
        if (p.quarterTurns % 4 != 0 || p.flip) {
            val m = Matrix().apply {
                if (p.flip) postScale(-1f, 1f)
                postRotate(90f * (p.quarterTurns % 4))
            }
            out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        }
        val r = p.aspect.ratio
            ?: return if (out === src || !out.isMutable) out.copy(Bitmap.Config.ARGB_8888, true).also { if (out !== src) out.recycle() } else out
        val cur = out.width.toFloat() / out.height
        val cropped = if (cur > r) {
            val nw = (out.height * r).roundToInt()
            Bitmap.createBitmap(out, (out.width - nw) / 2, 0, nw, out.height)
        } else {
            val nh = (out.width / r).roundToInt()
            Bitmap.createBitmap(out, 0, (out.height - nh) / 2, out.width, nh)
        }
        val mutable = cropped.copy(Bitmap.Config.ARGB_8888, true)
        if (cropped !== src) cropped.recycle()
        if (out !== src && out !== cropped) out.recycle()
        return mutable
    }

    /** Full pipeline: geometry → tone/colour → filter → sharpen. Never modifies [src]. */
    suspend fun render(src: Bitmap, p: EditParams): Bitmap {
        val bmp = geometry(src, p)
        if (p.tonal || p.filter != PhotoFilter.NONE) {
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            val gain = 2f.pow(p.exposure * 1.5f)
            val k = 1f + p.contrast * (if (p.contrast > 0) 0.6f else 0.5f)
            val sat = 1f + p.saturation
            val warmR = p.warmth * 0.08f
            val warmB = -p.warmth * 0.09f
            val tintG = -p.tint * 0.06f
            val fadeMul = 1f - p.fade.coerceAtLeast(0f) * 0.22f
            val fadeAdd = p.fade.coerceAtLeast(0f) * 0.10f
            parallelRows(h) { y0, y1 ->
                val o = FloatArray(3)
                for (y in y0 until y1) {
                    val v = y.toFloat() / h - 0.5f
                    for (x in 0 until w) {
                        val i = y * w + x
                        val c = px[i]
                        var r = ((c shr 16) and 0xff) / 255f
                        var g = ((c shr 8) and 0xff) / 255f
                        var b = (c and 0xff) / 255f
                        if (p.tonal) {
                            r *= gain; g *= gain; b *= gain
                            val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
                            val lc = l.coerceIn(0f, 1f)
                            val d = p.shadows * 0.30f * (1f - lc) * (1f - lc) + p.highlights * 0.30f * lc * lc
                            r += d; g += d; b += d
                            r = (r - 0.5f) * k + 0.5f; g = (g - 0.5f) * k + 0.5f; b = (b - 0.5f) * k + 0.5f
                            r += warmR; b += warmB; g += tintG
                            val l2 = 0.2126f * r + 0.7152f * g + 0.0722f * b
                            r = l2 + (r - l2) * sat; g = l2 + (g - l2) * sat; b = l2 + (b - l2) * sat
                            r = r * fadeMul + fadeAdd; g = g * fadeMul + fadeAdd; b = b * fadeMul + fadeAdd
                            if (p.vignette != 0f) {
                                val u = x.toFloat() / w - 0.5f
                                val vig = 1f - p.vignette * 0.75f * (u * u + v * v) * 2f
                                r *= vig; g *= vig; b *= vig
                            }
                        }
                        val a = c and -0x1000000
                        if (p.filter != PhotoFilter.NONE) {
                            val packed = a or (to8(r) shl 16) or (to8(g) shl 8) or to8(b)
                            FilterEngine.pixel(p.filter, p.filterAmount, packed, x, y, w, h, o)
                            r = o[0]; g = o[1]; b = o[2]
                        }
                        px[i] = a or (to8(r) shl 16) or (to8(g) shl 8) or to8(b)
                    }
                }
            }
            bmp.setPixels(px, 0, w, 0, 0, w, h)
        }
        return if (p.sharpen > 0.01f) Enhance.sharpen(bmp, p.sharpen * 1.3f, 1, 2) else bmp
    }

    private fun to8(v: Float): Int = (min(1f, max(0f, v)) * 255f + 0.5f).toInt()

    /** "AI auto-enhance": analyses the histogram and proposes exposure/contrast/shadows/saturation. */
    fun autoEnhance(src: Bitmap, current: EditParams): EditParams {
        val w = src.width
        val h = src.height
        val step = max(1, (w * h / 120_000.0).pow(0.5).toInt())
        val hist = IntArray(256)
        var satSum = 0f
        var n = 0
        val row = IntArray(w)
        var y = 0
        while (y < h) {
            src.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val c = row[x]
                val r = (c shr 16) and 0xff; val g = (c shr 8) and 0xff; val b = c and 0xff
                hist[(r * 54 + g * 183 + b * 19) shr 8]++
                val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
                satSum += if (mx == 0) 0f else (mx - mn).toFloat() / mx
                n++
                x += step
            }
            y += step
        }
        fun pct(q: Float): Float {
            var acc = 0
            val target = (n * q).toInt()
            for (i in 0..255) { acc += hist[i]; if (acc >= target) return i / 255f }
            return 1f
        }
        val p2 = pct(0.02f)
        val p50 = pct(0.5f)
        val p98 = pct(0.98f)
        val avgSat = satSum / max(1, n)
        val exposure = (log2(0.46f / max(p50, 0.03f)) / 1.5f * 0.8f).coerceIn(-0.6f, 0.8f)
        val spread = p98 - p2
        val contrast = ((0.82f - spread) * 0.9f).coerceIn(-0.1f, 0.45f)
        val shadows = if (p2 < 0.04f) 0.35f else 0.12f
        val highlights = if (p98 > 0.97f) -0.35f else -0.1f
        val saturation = ((0.32f - avgSat) * 1.2f).coerceIn(0f, 0.35f) + 0.05f
        return current.copy(
            exposure = exposure, contrast = contrast, shadows = shadows, highlights = highlights,
            saturation = saturation, sharpen = max(current.sharpen, 0.25f),
        )
    }

    class Mask(val data: FloatArray, val width: Int, val height: Int)

    /**
     * Separates the main subject (any object: people, pets, products…) from the background.
     * Uses ML Kit Subject Segmentation (Google Play services model); falls back to the bundled
     * people-only selfie model when that is unavailable.
     */
    suspend fun subjectMask(photo: Bitmap): Pair<Mask?, Boolean> {
        val s = 1280f / max(photo.width, photo.height)
        val small = if (s < 1f) Bitmap.createScaledBitmap(photo, (photo.width * s).roundToInt(), (photo.height * s).roundToInt(), true) else photo
        try {
            val seg = SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build())
            try {
                val res = seg.process(InputImage.fromBitmap(small, 0)).await()
                val fb = res.foregroundConfidenceMask
                if (fb != null) {
                    fb.rewind()
                    val arr = FloatArray(small.width * small.height)
                    fb.get(arr)
                    if (arr.any { it > 0.5f }) return Mask(arr, small.width, small.height) to true
                }
            } finally {
                seg.close()
            }
        } catch (_: Throwable) {
            // model not downloaded yet / no Play services → fall back below
        } finally {
            if (small !== photo) small.recycle()
        }
        val m = PortraitSegmenter.segment(photo) ?: return null to false
        return Mask(m.data, m.width, m.height) to false
    }

    private fun sampleMask(mask: Mask, x: Int, y: Int, sx: Float, sy: Float): Float {
        val mx = x * sx
        val my = y * sy
        val x0 = mx.toInt().coerceIn(0, mask.width - 1)
        val y0 = my.toInt().coerceIn(0, mask.height - 1)
        val x1 = min(x0 + 1, mask.width - 1)
        val y1 = min(y0 + 1, mask.height - 1)
        val fx = mx - x0
        val fy = my - y0
        val a = mask.data[y0 * mask.width + x0] * (1 - fx) + mask.data[y0 * mask.width + x1] * fx
        val b = mask.data[y1 * mask.width + x0] * (1 - fx) + mask.data[y1 * mask.width + x1] * fx
        return a * (1 - fy) + b * fy
    }

    /** Cut-out: background becomes transparent ([bgColor] = null) or a solid colour. */
    suspend fun cutout(src: Bitmap, mask: Mask, bgColor: Int?): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val sx = (mask.width - 1).toFloat() / max(1, w - 1)
        val sy = (mask.height - 1).toFloat() / max(1, h - 1)
        val br = bgColor?.let { (it shr 16) and 0xff } ?: 0
        val bg = bgColor?.let { (it shr 8) and 0xff } ?: 0
        val bb = bgColor?.let { it and 0xff } ?: 0
        parallelRows(h) { y0, y1 ->
            for (y in y0 until y1) for (x in 0 until w) {
                var m = ((sampleMask(mask, x, y, sx, sy) - 0.3f) / 0.4f).coerceIn(0f, 1f)
                m = m * m * (3 - 2 * m)
                val i = y * w + x
                val c = px[i]
                px[i] = if (bgColor == null) {
                    ((m * ((c ushr 24) and 0xff)).toInt() shl 24) or (c and 0xffffff)
                } else {
                    val r = (((c shr 16) and 0xff) * m + br * (1 - m)).toInt()
                    val g = (((c shr 8) and 0xff) * m + bg * (1 - m)).toInt()
                    val b = ((c and 0xff) * m + bb * (1 - m)).toInt()
                    -0x1000000 or (r shl 16) or (g shl 8) or b
                }
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setHasAlpha(bgColor == null)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /** Background blur ("portrait after the shot") using the subject mask. */
    suspend fun blurBackground(src: Bitmap, mask: Mask): Bitmap {
        val copy = src.copy(Bitmap.Config.ARGB_8888, true)
        return Enhance.portraitComposite(copy, mask.data, mask.width, mask.height, blurStrength = 7)
    }

    fun scaledCopy(src: Bitmap, longSide: Int): Bitmap {
        val s = longSide.toFloat() / max(src.width, src.height)
        if (s >= 1f) return src.copy(Bitmap.Config.ARGB_8888, true)
        return Bitmap.createScaledBitmap(src, (src.width * s).roundToInt(), (src.height * s).roundToInt(), true)
    }

    /** Flattens a transparent image onto a checkerboard for display. */
    fun checkerboard(w: Int, h: Int, cell: Int = 24): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p1 = Paint().apply { color = 0xFF2A2A2E.toInt() }
        val p2 = Paint().apply { color = 0xFF3A3A40.toInt() }
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                c.drawRect(x.toFloat(), y.toFloat(), (x + cell).toFloat(), (y + cell).toFloat(), if (((x / cell) + (y / cell)) % 2 == 0) p1 else p2)
                x += cell
            }
            y += cell
        }
        return b
    }
}
