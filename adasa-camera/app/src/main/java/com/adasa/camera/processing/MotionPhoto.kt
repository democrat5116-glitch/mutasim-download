package com.adasa.camera.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import com.adasa.camera.filters.FilterEngine
import com.adasa.camera.filters.PhotoFilter
import kotlinx.coroutines.CompletableDeferred
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

/**
 * Live Photo: keeps the last 1.5 s of low-res frames in a ring buffer; on shutter it grabs them plus
 * the next 1.5 s, encodes an H.264 clip and embeds it in the JPEG using the Motion Photo format
 * (recognised by Google Photos and other galleries).
 */
class LiveBuffer(private val preNs: Long = 1_500_000_000L, private val postNs: Long = 1_500_000_000L, fps: Int = 15) {
    class Frame(val tNs: Long, val jpeg: ByteArray)
    class Clip(val frames: List<Frame>, val shutterNs: Long)

    private val minGap = 1_000_000_000L / fps
    private val frames = ArrayDeque<Frame>()
    private var lastNs = 0L
    private val waiting = mutableListOf<Pair<Long, CompletableDeferred<Clip>>>()

    fun wants(nowNs: Long): Boolean = nowNs - lastNs >= minGap

    @Synchronized
    fun offer(nowNs: Long, frame: Bitmap) {
        lastNs = nowNs
        val bytes = ByteArrayOutputStream(80_000).use { frame.compress(Bitmap.CompressFormat.JPEG, 82, it); it.toByteArray() }
        frames.addLast(Frame(nowNs, bytes))
        val keepFrom = nowNs - preNs - postNs - 500_000_000L
        while (frames.isNotEmpty() && frames.first().tNs < keepFrom) frames.removeFirst()
        val done = waiting.filter { nowNs >= it.first + postNs }
        for ((shutter, d) in done) {
            d.complete(Clip(frames.filter { it.tNs in (shutter - preNs)..(shutter + postNs) }, shutter))
        }
        waiting.removeAll(done)
    }

    @Synchronized
    fun capture(shutterNs: Long = System.nanoTime()): CompletableDeferred<Clip> =
        CompletableDeferred<Clip>().also { waiting += shutterNs to it }

    @Synchronized
    fun clear() { frames.clear(); waiting.forEach { it.second.cancel() }; waiting.clear() }
}

object MotionPhoto {
    private const val TIMEOUT_US = 10_000L

    /** Encodes [clip] to an MP4 file. Returns the presentation timestamp of the still (µs). */
    fun encode(clip: LiveBuffer.Clip, out: File, filter: PhotoFilter, amount: Float, width: Int = 720): Long {
        require(clip.frames.size >= 2) { "clip too short" }
        val first = BitmapFactory.decodeByteArray(clip.frames[0].jpeg, 0, clip.frames[0].jpeg.size)
        val w = width
        val h = ((width * first.height.toFloat() / first.width) / 16f).roundToInt() * 16
        first.recycle()

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 5_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 15)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var muxing = false
        val info = MediaCodec.BufferInfo()
        val t0 = clip.frames[0].tNs

        fun drain(endOfStream: Boolean) {
            while (true) {
                val idx = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    idx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat); muxer.start(); muxing = true
                    }
                    idx >= 0 -> {
                        val buf = codec.getOutputBuffer(idx)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && muxing) {
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                        }
                        codec.releaseOutputBuffer(idx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        val argb = IntArray(w * h)
        try {
            for (f in clip.frames) {
                var bmp = BitmapFactory.decodeByteArray(f.jpeg, 0, f.jpeg.size)
                    ?.copy(Bitmap.Config.ARGB_8888, true) ?: continue
                if (bmp.width != w || bmp.height != h) {
                    val s = Bitmap.createScaledBitmap(bmp, w, h, true); bmp.recycle(); bmp = s
                }
                bmp = FilterEngine.applyBlocking(bmp, filter, amount)
                bmp.getPixels(argb, 0, w, 0, 0, w, h)
                bmp.recycle()
                var inIdx: Int
                do {
                    inIdx = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx < 0) drain(false)
                } while (inIdx < 0)
                val image = codec.getInputImage(inIdx)!!
                writeYuv(argb, w, h, image)
                codec.queueInputBuffer(inIdx, 0, w * h * 3 / 2, (f.tNs - t0) / 1000, 0)
                drain(false)
            }
            var eos: Int
            do { eos = codec.dequeueInputBuffer(TIMEOUT_US); if (eos < 0) drain(false) } while (eos < 0)
            codec.queueInputBuffer(eos, 0, 0, (clip.frames.last().tNs - t0) / 1000 + 66_000, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
        } finally {
            codec.stop(); codec.release()
            if (muxing) muxer.stop()
            muxer.release()
        }
        return ((clip.shutterNs - t0) / 1000).coerceAtLeast(0)
    }

    private fun writeYuv(argb: IntArray, w: Int, h: Int, image: android.media.Image) {
        val planes = image.planes
        val yP = planes[0]; val uP = planes[1]; val vP = planes[2]
        val yBuf = yP.buffer; val uBuf = uP.buffer; val vBuf = vP.buffer
        val yRow = yP.rowStride; val yPix = yP.pixelStride
        val uRow = uP.rowStride; val uPix = uP.pixelStride
        val vRow = vP.rowStride; val vPix = vP.pixelStride
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val p = argb[row + x]
                val r = (p shr 16) and 0xff; val g = (p shr 8) and 0xff; val b = p and 0xff
                yBuf.put(y * yRow + x * yPix, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte())
                if (y and 1 == 0 && x and 1 == 0) {
                    val cy = y / 2; val cx = x / 2
                    uBuf.put(cy * uRow + cx * uPix, (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte())
                    vBuf.put(cy * vRow + cx * vPix, (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte())
                }
            }
        }
    }

    /** Inserts Motion Photo XMP (new + legacy MicroVideo tags) into a JPEG. */
    fun withMotionXmp(jpeg: ByteArray, videoLength: Long, presentationUs: Long): ByteArray {
        val xmp = """<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adasa"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description rdf:about="" xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" xmlns:Container="http://ns.google.com/photos/1.0/container/" xmlns:Item="http://ns.google.com/photos/1.0/container/item/" GCamera:MotionPhoto="1" GCamera:MotionPhotoVersion="1" GCamera:MotionPhotoPresentationTimestampUs="$presentationUs" GCamera:MicroVideo="1" GCamera:MicroVideoVersion="1" GCamera:MicroVideoOffset="$videoLength" GCamera:MicroVideoPresentationTimestampUs="$presentationUs"><Container:Directory><rdf:Seq><rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0" Item:Padding="0"/></rdf:li><rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$videoLength" Item:Padding="0"/></rdf:li></rdf:Seq></Container:Directory></rdf:Description></rdf:RDF></x:xmpmeta>"""
        val header = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.ISO_8859_1)
        val body = xmp.toByteArray(Charsets.UTF_8)
        val segLen = 2 + header.size + body.size
        // Insert after SOI and an optional JFIF APP0 segment.
        var at = 2
        if (jpeg.size > 6 && (jpeg[2].toInt() and 0xff) == 0xFF && (jpeg[3].toInt() and 0xff) == 0xE0) {
            at = 4 + (((jpeg[4].toInt() and 0xff) shl 8) or (jpeg[5].toInt() and 0xff))
        }
        val out = ByteArrayOutputStream(jpeg.size + segLen + 2)
        out.write(jpeg, 0, at)
        out.write(0xFF); out.write(0xE1)
        out.write((segLen shr 8) and 0xff); out.write(segLen and 0xff)
        out.write(header); out.write(body)
        out.write(jpeg, at, jpeg.size - at)
        return out.toByteArray()
    }

    /** Extracts the embedded clip of a Motion Photo to a cache file (for in-app playback). */
    fun extractVideo(context: Context, uri: Uri): File? {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val head = String(bytes, 0, minOf(bytes.size, 65_536), Charsets.ISO_8859_1)
        val len = Regex("MicroVideoOffset=\"(\\d+)\"").find(head)?.groupValues?.get(1)?.toLongOrNull()
            ?: Regex("Semantic=\"MotionPhoto\" Item:Length=\"(\\d+)\"").find(head)?.groupValues?.get(1)?.toLongOrNull()
            ?: return null
        if (len <= 0 || len >= bytes.size) return null
        val f = File(context.cacheDir, "live_${uri.lastPathSegment}.mp4")
        f.outputStream().use { it.write(bytes, (bytes.size - len).toInt(), len.toInt()) }
        return f
    }
}
