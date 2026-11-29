package com.adasa.camera.processing

import android.graphics.Bitmap
import android.graphics.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Runs [block] for horizontal bands of rows in parallel. */
internal suspend fun parallelRows(h: Int, block: (y0: Int, y1: Int) -> Unit) = coroutineScope {
    val bands = max(1, min(h, Runtime.getRuntime().availableProcessors() * 2))
    (0 until bands).map { b ->
        async(Dispatchers.Default) { block(h * b / bands, h * (b + 1) / bands) }
    }.awaitAll()
    Unit
}

object BitmapOps {
    fun rotate(src: Bitmap, degrees: Int, mirror: Boolean = false): Bitmap {
        if (degrees % 360 == 0 && !mirror) return src
        val m = Matrix().apply {
            postRotate(degrees.toFloat())
            if (mirror) postScale(-1f, 1f)
        }
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out !== src) src.recycle()
        return out
    }

    /** Limits pixel count (memory safety for 50MP+ sensors in burst modes). */
    fun capPixels(src: Bitmap, maxPixels: Int): Bitmap {
        val px = src.width.toLong() * src.height
        if (px <= maxPixels) return src
        val s = sqrt(maxPixels.toDouble() / px)
        val out = Bitmap.createScaledBitmap(src, (src.width * s).roundToInt(), (src.height * s).roundToInt(), true)
        src.recycle()
        return out
    }

    fun mutable(src: Bitmap): Bitmap =
        if (src.isMutable && src.config == Bitmap.Config.ARGB_8888) src
        else src.copy(Bitmap.Config.ARGB_8888, true).also { src.recycle() }

    /** Centre crop by [factor] (>1) and scale back to the original size. */
    fun digitalZoom(src: Bitmap, factor: Float): Bitmap {
        if (factor <= 1.001f) return src
        val cw = (src.width / factor).roundToInt().coerceAtLeast(16)
        val ch = (src.height / factor).roundToInt().coerceAtLeast(16)
        val crop = Bitmap.createBitmap(src, (src.width - cw) / 2, (src.height - ch) / 2, cw, ch)
        // Two-step upscale gives smoother edges than one big bilinear jump.
        val mid = Bitmap.createScaledBitmap(crop, (cw * 1.6f).roundToInt(), (ch * 1.6f).roundToInt(), true)
        val out = Bitmap.createScaledBitmap(mid, src.width, src.height, true)
        if (crop !== src) crop.recycle()
        mid.recycle()
        src.recycle()
        return out
    }

    /** Centre crop to an aspect ratio (w/h). */
    fun cropToAspect(src: Bitmap, aspect: Float): Bitmap {
        val cur = src.width.toFloat() / src.height
        if (abs(cur - aspect) < 0.01f) return src
        return if (cur > aspect) {
            val nw = (src.height * aspect).roundToInt()
            Bitmap.createBitmap(src, (src.width - nw) / 2, 0, nw, src.height)
        } else {
            val nh = (src.width / aspect).roundToInt()
            Bitmap.createBitmap(src, 0, (src.height - nh) / 2, src.width, nh)
        }.also { if (it !== src) src.recycle() }
    }
}

/**
 * Multi-frame merge: aligns each burst frame to the reference (global translation, coarse-to-fine)
 * and averages it in, rejecting pixels that moved (ghost suppression). Averaging N frames cuts
 * sensor noise by about sqrt(N) – the core of night mode and of clean high-zoom shots.
 */
class BurstMerger(reference: Bitmap, private val ghostThreshold: Int = 30) {
    val width = reference.width
    val height = reference.height
    private val ref = IntArray(width * height).also { reference.getPixels(it, 0, width, 0, 0, width, height) }
    private val refLuma = IntArray(width * height).also { lumaInto(ref, it) }
    private val sumR = ShortArray(width * height)
    private val sumG = ShortArray(width * height)
    private val sumB = ShortArray(width * height)
    private val count = ByteArray(width * height)
    private val ref8 = downsample(refLuma, width, height, 8)
    private val ref2 = downsample(refLuma, width, height, 2)
    var framesMerged = 0
        private set

    init {
        for (i in ref.indices) {
            val p = ref[i]
            sumR[i] = ((p shr 16) and 0xff).toShort()
            sumG[i] = ((p shr 8) and 0xff).toShort()
            sumB[i] = (p and 0xff).toShort()
            count[i] = 1
        }
        framesMerged = 1
    }

    private class Pyr(val data: IntArray, val w: Int, val h: Int)

    private fun lumaInto(px: IntArray, out: IntArray) {
        for (i in px.indices) {
            val p = px[i]
            out[i] = (((p shr 16) and 0xff) * 54 + ((p shr 8) and 0xff) * 183 + (p and 0xff) * 19) shr 8
        }
    }

    private fun downsample(l: IntArray, w: Int, h: Int, f: Int): Pyr {
        val dw = w / f
        val dh = h / f
        val out = IntArray(dw * dh)
        for (y in 0 until dh) for (x in 0 until dw) {
            var s = 0
            val by = y * f
            val bx = x * f
            for (j in 0 until f) {
                val row = (by + j) * w + bx
                for (i in 0 until f) s += l[row + i]
            }
            out[y * dw + x] = s / (f * f)
        }
        return Pyr(out, dw, dh)
    }

    /** Mean absolute difference for shift (dx,dy): frame(x+dx,y+dy) vs ref(x,y). */
    private fun sad(a: Pyr, b: Pyr, dx: Int, dy: Int, step: Int): Float {
        val x0 = max(0, -dx) + a.w / 10
        val x1 = min(a.w, a.w - dx) - a.w / 10
        val y0 = max(0, -dy) + a.h / 10
        val y1 = min(a.h, a.h - dy) - a.h / 10
        if (x1 <= x0 || y1 <= y0) return Float.MAX_VALUE
        var s = 0L
        var n = 0
        var y = y0
        while (y < y1) {
            val ra = y * a.w
            val rb = (y + dy) * b.w + dx
            var x = x0
            while (x < x1) {
                s += abs(a.data[ra + x] - b.data[rb + x]); n++; x += step
            }
            y += step
        }
        return if (n == 0) Float.MAX_VALUE else s.toFloat() / n
    }

    private fun search(a: Pyr, b: Pyr, cx: Int, cy: Int, range: Int, step: Int): Triple<Int, Int, Float> {
        var best = Float.MAX_VALUE
        var bx = cx
        var by = cy
        for (dy in cy - range..cy + range) for (dx in cx - range..cx + range) {
            val s = sad(a, b, dx, dy, step)
            if (s < best) { best = s; bx = dx; by = dy }
        }
        return Triple(bx, by, best)
    }

    /** Returns false if the frame could not be aligned (too much motion) and was skipped. */
    suspend fun add(frameIn: Bitmap): Boolean {
        val frame = if (frameIn.width != width || frameIn.height != height)
            Bitmap.createScaledBitmap(frameIn, width, height, true) else frameIn
        val px = IntArray(width * height)
        frame.getPixels(px, 0, width, 0, 0, width, height)
        if (frame !== frameIn) frame.recycle()
        val luma = IntArray(width * height)
        lumaInto(px, luma)
        val f8 = downsample(luma, width, height, 8)
        val (dx8, dy8, s8) = search(ref8, f8, 0, 0, 10, 2)
        if (s8 > 40f) return false
        val f2 = downsample(luma, width, height, 2)
        val (dx2, dy2, _) = search(ref2, f2, dx8 * 4, dy8 * 4, 3, 3)
        val dx = dx2 * 2
        val dy = dy2 * 2
        val th = ghostThreshold
        parallelRows(height) { y0, y1 ->
            for (y in y0 until y1) {
                val sy = y + dy
                if (sy < 0 || sy >= height) continue
                val row = y * width
                val srow = sy * width
                for (x in 0 until width) {
                    val sx = x + dx
                    if (sx < 0 || sx >= width) continue
                    val i = row + x
                    val j = srow + sx
                    if (abs(luma[j] - refLuma[i]) > th) continue
                    val p = px[j]
                    sumR[i] = (sumR[i] + ((p shr 16) and 0xff)).toShort()
                    sumG[i] = (sumG[i] + ((p shr 8) and 0xff)).toShort()
                    sumB[i] = (sumB[i] + (p and 0xff)).toShort()
                    count[i] = (count[i] + 1).toByte()
                }
            }
        }
        framesMerged++
        return true
    }

    suspend fun result(): Bitmap {
        val out = IntArray(width * height)
        parallelRows(height) { y0, y1 ->
            for (i in y0 * width until y1 * width) {
                val c = count[i].toInt()
                val half = c / 2
                out[i] = -0x1000000 or
                    (((sumR[i] + half) / c) shl 16) or
                    (((sumG[i] + half) / c) shl 8) or
                    ((sumB[i] + half) / c)
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { setPixels(out, 0, width, 0, 0, width, height) }
    }
}

object Enhance {
    /**
     * Luma-only unsharp mask with a noise threshold: crisp edges without colour halos or
     * amplified grain.
     */
    suspend fun sharpen(src: Bitmap, amount: Float, radius: Int = 1, threshold: Int = 3): Bitmap {
        val bmp = BitmapOps.mutable(src)
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val l = IntArray(w * h)
        for (i in px.indices) {
            val p = px[i]
            l[i] = (((p shr 16) and 0xff) * 54 + ((p shr 8) and 0xff) * 183 + (p and 0xff) * 19) shr 8
        }
        val tmp = IntArray(w * h)
        val blur = IntArray(w * h)
        val d = 2 * radius + 1
        parallelRows(h) { y0, y1 ->
            for (y in y0 until y1) {
                val row = y * w
                for (x in 0 until w) {
                    var s = 0
                    for (k in -radius..radius) s += l[row + (x + k).coerceIn(0, w - 1)]
                    tmp[row + x] = s / d
                }
            }
        }
        parallelRows(h) { y0, y1 ->
            for (y in y0 until y1) for (x in 0 until w) {
                var s = 0
                for (k in -radius..radius) s += tmp[(y + k).coerceIn(0, h - 1) * w + x]
                blur[y * w + x] = s / d
            }
        }
        val amt = (amount * 256).toInt()
        parallelRows(h) { y0, y1 ->
            for (i in y0 * w until y1 * w) {
                val detail = l[i] - blur[i]
                if (abs(detail) <= threshold) continue
                val add = (detail * amt) shr 8
                val p = px[i]
                val r = (((p shr 16) and 0xff) + add).coerceIn(0, 255)
                val g = (((p shr 8) and 0xff) + add).coerceIn(0, 255)
                val b = ((p and 0xff) + add).coerceIn(0, 255)
                px[i] = (p and -0x1000000) or (r shl 16) or (g shl 8) or b
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        return bmp
    }

    /** Night tone mapping: auto gain to a target brightness, highlight roll-off, gentle saturation. */
    suspend fun nightTone(src: Bitmap, strength: Float = 1f): Bitmap {
        val bmp = BitmapOps.mutable(src)
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val hist = IntArray(256)
        var i = 0
        while (i < px.size) {
            val p = px[i]
            hist[(((p shr 16) and 0xff) * 54 + ((p shr 8) and 0xff) * 183 + (p and 0xff) * 19) shr 8]++
            i += 7
        }
        val total = hist.sum().toFloat()
        var acc = 0f
        var mean = 0f
        var p99 = 255
        for (v in 0..255) { mean += v * hist[v] }
        mean /= total * 255f
        for (v in 0..255) { acc += hist[v]; if (acc / total >= 0.995f) { p99 = v; break } }
        val gain = (0.42f / max(mean, 0.01f)).coerceIn(1f, 6f) * strength + (1f - strength)
        val white = max(p99 / 255f * gain, 1f)
        val w2 = white * white
        parallelRows(h) { y0, y1 ->
            for (k in y0 * w until y1 * w) {
                val p = px[k]
                val r = ((p shr 16) and 0xff) / 255f
                val g = ((p shr 8) and 0xff) / 255f
                val b = (p and 0xff) / 255f
                val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
                if (l <= 0.0005f) continue
                val x = l * gain
                val tone = x * (1f + x / w2) / (1f + x)
                val ratio = tone / l
                var nr = r * ratio
                var ng = g * ratio
                var nb = b * ratio
                val nl = 0.2126f * nr + 0.7152f * ng + 0.0722f * nb
                nr = nl + (nr - nl) * 1.12f
                ng = nl + (ng - nl) * 1.12f
                nb = nl + (nb - nl) * 1.12f
                px[k] = (p and -0x1000000) or
                    ((nr.coerceIn(0f, 1f) * 255f).toInt() shl 16) or
                    ((ng.coerceIn(0f, 1f) * 255f).toInt() shl 8) or
                    (nb.coerceIn(0f, 1f) * 255f).toInt()
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        return bmp
    }

    /** Fast background blur for portrait mode: downscale → 3× box blur → upscale. */
    fun blurredCopy(src: Bitmap, strength: Int): Bitmap {
        val f = 8
        val small = Bitmap.createScaledBitmap(src, max(1, src.width / f), max(1, src.height / f), true)
        val w = small.width
        val h = small.height
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        repeat(3) { boxBlur(px, w, h, strength) }
        small.setPixels(px, 0, w, 0, 0, w, h)
        val out = Bitmap.createScaledBitmap(small, src.width, src.height, true)
        small.recycle()
        return out
    }

    private fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(px.size)
        val d = 2 * r + 1
        for (y in 0 until h) for (x in 0 until w) {
            var sr = 0; var sg = 0; var sb = 0
            for (k in -r..r) {
                val p = px[y * w + (x + k).coerceIn(0, w - 1)]
                sr += (p shr 16) and 0xff; sg += (p shr 8) and 0xff; sb += p and 0xff
            }
            tmp[y * w + x] = -0x1000000 or ((sr / d) shl 16) or ((sg / d) shl 8) or (sb / d)
        }
        for (y in 0 until h) for (x in 0 until w) {
            var sr = 0; var sg = 0; var sb = 0
            for (k in -r..r) {
                val p = tmp[(y + k).coerceIn(0, h - 1) * w + x]
                sr += (p shr 16) and 0xff; sg += (p shr 8) and 0xff; sb += p and 0xff
            }
            px[y * w + x] = -0x1000000 or ((sr / d) shl 16) or ((sg / d) shl 8) or (sb / d)
        }
    }

    /**
     * Composites sharp subject over blurred background using a soft [mask] (0..1, maskW×maskH,
     * any resolution – bilinearly sampled).
     */
    suspend fun portraitComposite(src: Bitmap, mask: FloatArray, maskW: Int, maskH: Int, blurStrength: Int = 6): Bitmap {
        val bmp = BitmapOps.mutable(src)
        val bg = blurredCopy(bmp, blurStrength)
        val w = bmp.width
        val h = bmp.height
        val fg = IntArray(w * h)
        val bp = IntArray(w * h)
        bmp.getPixels(fg, 0, w, 0, 0, w, h)
        bg.getPixels(bp, 0, w, 0, 0, w, h)
        bg.recycle()
        val sx = (maskW - 1).toFloat() / max(1, w - 1)
        val sy = (maskH - 1).toFloat() / max(1, h - 1)
        parallelRows(h) { y0, y1 ->
            for (y in y0 until y1) {
                val my = y * sy
                val my0 = my.toInt().coerceIn(0, maskH - 1)
                val my1 = min(my0 + 1, maskH - 1)
                val fy = my - my0
                for (x in 0 until w) {
                    val mx = x * sx
                    val mx0 = mx.toInt().coerceIn(0, maskW - 1)
                    val mx1 = min(mx0 + 1, maskW - 1)
                    val fx = mx - mx0
                    val a = mask[my0 * maskW + mx0] * (1 - fx) + mask[my0 * maskW + mx1] * fx
                    val b = mask[my1 * maskW + mx0] * (1 - fx) + mask[my1 * maskW + mx1] * fx
                    var m = a * (1 - fy) + b * fy
                    m = ((m - 0.25f) / 0.5f).coerceIn(0f, 1f)
                    m = m * m * (3 - 2 * m)
                    val i = y * w + x
                    val p = fg[i]
                    val q = bp[i]
                    val r = (((p shr 16) and 0xff) * m + ((q shr 16) and 0xff) * (1 - m)).toInt()
                    val g = (((p shr 8) and 0xff) * m + ((q shr 8) and 0xff) * (1 - m)).toInt()
                    val bl = ((p and 0xff) * m + (q and 0xff) * (1 - m)).toInt()
                    fg[i] = -0x1000000 or (r shl 16) or (g shl 8) or bl
                }
            }
        }
        bmp.setPixels(fg, 0, w, 0, 0, w, h)
        return bmp
    }
}
