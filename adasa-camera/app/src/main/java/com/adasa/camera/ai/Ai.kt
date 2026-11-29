package com.adasa.camera.ai

import android.graphics.Bitmap
import com.adasa.camera.filters.PhotoFilter
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.tasks.await
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

enum class SceneKind(val label: String, val emoji: String, val suggestion: PhotoFilter?, val suggestPortrait: Boolean = false, val suggestNight: Boolean = false) {
    FOOD("طعام", "🍽", PhotoFilter.VIVID),
    SUNSET("غروب", "🌅", PhotoFilter.GOLDEN),
    LANDSCAPE("منظر طبيعي", "🏞", PhotoFilter.CINEMA),
    PLANTS("نباتات وزهور", "🌿", PhotoFilter.VIVID),
    PERSON("شخص", "🙂", null, suggestPortrait = true),
    PET("حيوان أليف", "🐾", PhotoFilter.VIVID),
    CITY("مدينة ومباني", "🏙", PhotoFilter.COOL),
    DOCUMENT("نص ومستندات", "📄", PhotoFilter.NOIR),
    DARK("إضاءة منخفضة", "🌙", null, suggestNight = true),
}

data class SceneInfo(val kind: SceneKind, val confidence: Float)

/** On-device scene understanding (ML Kit image labelling, ~400 classes, no internet). */
class SceneDetector {
    private val labeler = ImageLabeling.getClient(
        ImageLabelerOptions.Builder().setConfidenceThreshold(0.55f).build(),
    )
    private val busy = AtomicBoolean(false)

    private val map: List<Pair<SceneKind, Set<String>>> = listOf(
        SceneKind.SUNSET to setOf("Sunset", "Dusk"),
        SceneKind.FOOD to setOf("Food", "Fruit", "Dessert", "Cuisine", "Baked goods", "Pizza", "Cake", "Bread", "Vegetable", "Meal", "Coffee", "Cookie", "Juice", "Sushi", "Pasta", "Hot dog", "Sandwich"),
        SceneKind.PET to setOf("Dog", "Cat", "Pet", "Bird", "Horse", "Rabbit"),
        SceneKind.PERSON to setOf("Selfie", "Smile", "Beard", "Hair", "Eyelash", "Ear", "Moustache", "Person"),
        SceneKind.PLANTS to setOf("Flower", "Plant", "Petal", "Garden", "Tree", "Leaf", "Grass", "Forest"),
        SceneKind.LANDSCAPE to setOf("Sky", "Cloud", "Beach", "Lake", "Mountain", "Sea", "Desert", "River", "Waterfall", "Snow", "Rainbow", "Field"),
        SceneKind.CITY to setOf("Building", "Skyscraper", "Car", "Bridge", "Tower", "Road", "Vehicle", "Bus", "Train", "Monument"),
        SceneKind.DOCUMENT to setOf("Paper", "Poster", "Menu", "Receipt", "Text"),
    )

    /** Non-blocking: returns immediately if a previous frame is still being analysed. */
    fun analyze(frame: Bitmap, rotation: Int, meanLuma: Float, onResult: (SceneInfo?) -> Unit) {
        if (meanLuma < 0.11f) { onResult(SceneInfo(SceneKind.DARK, 1f)); return }
        if (!busy.compareAndSet(false, true)) return
        val small = scaleTo(frame, 320)
        labeler.process(InputImage.fromBitmap(small, rotation))
            .addOnSuccessListener { labels ->
                var best: SceneInfo? = null
                for (l in labels) {
                    val kind = map.firstOrNull { l.text in it.second }?.first ?: continue
                    if (best == null || l.confidence > best.confidence) best = SceneInfo(kind, l.confidence)
                }
                onResult(best)
            }
            .addOnCompleteListener { busy.set(false); if (small !== frame) small.recycle() }
    }

    fun close() = labeler.close()
}

private fun scaleTo(src: Bitmap, longSide: Int): Bitmap {
    val s = longSide.toFloat() / max(src.width, src.height)
    if (s >= 1f) return src
    return Bitmap.createScaledBitmap(src, (src.width * s).roundToInt(), (src.height * s).roundToInt(), true)
}

/** AI subject segmentation for portrait mode when the phone has no native bokeh extension. */
object PortraitSegmenter {
    private val segmenter by lazy {
        Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build(),
        )
    }

    class Mask(val data: FloatArray, val width: Int, val height: Int)

    suspend fun segment(photo: Bitmap): Mask? {
        val small = scaleTo(photo, 1024)
        return try {
            val m = segmenter.process(InputImage.fromBitmap(small, 0)).await()
            val buf = m.buffer.order(ByteOrder.nativeOrder())
            buf.rewind()
            val fb = buf.asFloatBuffer()
            val arr = FloatArray(m.width * m.height)
            fb.get(arr)
            var coverage = 0f
            for (v in arr) coverage += v
            if (coverage / arr.size < 0.02f) null else Mask(arr, m.width, m.height)
        } catch (t: Throwable) {
            null
        } finally {
            if (small !== photo) small.recycle()
        }
    }
}
