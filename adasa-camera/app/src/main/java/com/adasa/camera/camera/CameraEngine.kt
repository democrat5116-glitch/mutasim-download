package com.adasa.camera.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.MediaActionSound
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.adasa.camera.ai.PortraitSegmenter
import com.adasa.camera.ai.SceneDetector
import com.adasa.camera.ai.SceneInfo
import com.adasa.camera.filters.FilterEngine
import com.adasa.camera.filters.PhotoFilter
import com.adasa.camera.processing.BitmapOps
import com.adasa.camera.processing.BurstMerger
import com.adasa.camera.processing.Enhance
import com.adasa.camera.processing.LiveBuffer
import com.adasa.camera.processing.MediaSaver
import com.adasa.camera.processing.MotionPhoto
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class CaptureMode(val label: String) {
    NIGHT("ليلي"), PORTRAIT("بورتريه"), PHOTO("صورة"), PRO("احترافي"), VIDEO("فيديو"),
}

enum class FlashSetting { OFF, AUTO, ON }

enum class AspectSetting(val label: String, val portraitRatio: Float, val cameraX: Int) {
    R4_3("4:3", 3f / 4f, AspectRatio.RATIO_4_3),
    R16_9("16:9", 9f / 16f, AspectRatio.RATIO_16_9),
}

enum class WbPreset(val label: String, val awb: Int) {
    AUTO("تلقائي", CameraMetadata.CONTROL_AWB_MODE_AUTO),
    DAYLIGHT("شمس", CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT),
    CLOUDY("غيوم", CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
    SHADE("ظل", CameraMetadata.CONTROL_AWB_MODE_SHADE),
    TUNGSTEN("مصباح", CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT),
    FLUORESCENT("فلورسنت", CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT),
}

data class ProSettings(
    val iso: Int? = null,
    val shutterNs: Long? = null,
    val focus: Float? = null,
    val wb: WbPreset = WbPreset.AUTO,
    val ev: Int = 0,
)

private suspend fun <T> ListenableFuture<T>.awaitFuture(): T = suspendCancellableCoroutine { cont ->
    addListener({
        try { cont.resume(get()) } catch (t: Throwable) { cont.resumeWithException(t.cause ?: t) }
    }, Runnable::run)
}

@SuppressLint("UnsafeOptInUsageError")
@OptIn(ExperimentalCamera2Interop::class)
class CameraEngine(private val context: Context) {
    // ---------- user-facing state ----------
    var mode by mutableStateOf(CaptureMode.PHOTO); private set
    var lensFacing by mutableIntStateOf(CameraSelector.LENS_FACING_BACK); private set
    var flash by mutableStateOf(FlashSetting.OFF)
    var aspect by mutableStateOf(AspectSetting.R4_3); private set
    var filter by mutableStateOf(PhotoFilter.NONE)
    var filterAmount by mutableFloatStateOf(1f)
    var liveEnabled by mutableStateOf(true); private set
    var hdrEnabled by mutableStateOf(false); private set
    var superZoomEnabled by mutableStateOf(true)
    var aiSceneEnabled by mutableStateOf(true)
    var rawEnabled by mutableStateOf(false); private set
    var pro by mutableStateOf(ProSettings()); private set

    // ---------- capabilities ----------
    var zoom by mutableFloatStateOf(1f); private set
    var minZoom by mutableFloatStateOf(1f); private set
    var maxHwZoom by mutableFloatStateOf(1f); private set
    val maxZoom: Float get() = max(15f, min(maxHwZoom, 30f))
    val previewScale: Float get() = max(1f, zoom / max(maxHwZoom, 1f))
    var nightExt by mutableStateOf(false); private set
    var bokehExt by mutableStateOf(false); private set
    var hdrExt by mutableStateOf(false); private set
    var rawSupported by mutableStateOf(false); private set
    var isoRange by mutableStateOf<Range<Int>?>(null); private set
    var exposureRange by mutableStateOf<Range<Long>?>(null); private set
    var minFocusDistance by mutableFloatStateOf(0f); private set
    var evRange by mutableStateOf(Range(0, 0)); private set
    var evStep by mutableFloatStateOf(0f); private set
    var hasFlash by mutableStateOf(false); private set

    // ---------- live readings ----------
    var curIso by mutableIntStateOf(0); private set
    var curExposureNs by mutableLongStateOf(0L); private set
    var histogram by mutableStateOf(FloatArray(64)); private set
    var meanLuma by mutableFloatStateOf(0.5f); private set
    var scene by mutableStateOf<SceneInfo?>(null); private set

    // ---------- session ----------
    var processing by mutableStateOf<String?>(null); private set
    var processingProgress by mutableFloatStateOf(0f); private set
    var lastThumb by mutableStateOf<Bitmap?>(null); private set
    var lastUri by mutableStateOf<Uri?>(null); private set
    var isRecording by mutableStateOf(false); private set
    var recordStartMs by mutableLongStateOf(0L); private set
    var message by mutableStateOf<String?>(null)
    var bound by mutableStateOf(false); private set

    private val main = Handler(Looper.getMainLooper())
    private val scope = kotlinx.coroutines.MainScope()
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val sound = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) }
    private val sceneDetector = SceneDetector()
    private val liveBuffer = LiveBuffer()

    private var provider: ProcessCameraProvider? = null
    private var extensions: ExtensionsManager? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var imageCapture: ImageCapture? = null
    private var analysis: ImageAnalysis? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var owner: LifecycleOwner? = null
    private var previewView: PreviewView? = null
    private var rotation = Surface.ROTATION_0
    private var activeExtension = ExtensionMode.NONE
    @Volatile private var analysisLive = false
    @Volatile private var lastSceneNs = 0L
    @Volatile private var lastHistNs = 0L
    private var lastReadMs = 0L

    val nightUsesAi: Boolean get() = mode == CaptureMode.NIGHT && activeExtension != ExtensionMode.NIGHT
    val portraitUsesAi: Boolean get() = mode == CaptureMode.PORTRAIT && activeExtension != ExtensionMode.BOKEH

    fun attach(owner: LifecycleOwner, view: PreviewView) {
        this.owner = owner
        this.previewView = view
        rebind()
    }

    fun switchMode(m: CaptureMode) { if (m != mode && !isRecording) { mode = m; scene = null; rebind() } }
    fun flipCamera() {
        if (isRecording) return
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        zoom = 1f
        rebind()
    }
    fun updateAspect(a: AspectSetting) { if (a != aspect) { aspect = a; rebind() } }
    fun updateLive(on: Boolean) { if (on != liveEnabled) { liveEnabled = on; analysisLive = on && mode == CaptureMode.PHOTO; if (!on) liveBuffer.clear() } }
    fun updateHdr(on: Boolean) { if (on != hdrEnabled) { hdrEnabled = on; rebind() } }
    fun updateRaw(on: Boolean) { if (on != rawEnabled) { rawEnabled = on; rebind() } }
    fun updatePro(p: ProSettings) { pro = p; applyPro() }

    fun setRotation(r: Int) {
        if (r == rotation) return
        rotation = r
        imageCapture?.targetRotation = r
        analysis?.targetRotation = r
        videoCapture?.targetRotation = r
    }

    fun setZoomRatio(z: Float) {
        zoom = z.coerceIn(minZoom, maxZoom)
        camera?.cameraControl?.setZoomRatio(min(zoom, maxHwZoom))
    }

    fun focusAt(x: Float, y: Float, w: Float, h: Float) {
        val view = previewView ?: return
        val cam = camera ?: return
        if (mode == CaptureMode.PRO && pro.focus != null) return
        val s = previewScale
        val ax = w / 2 + (x - w / 2) / s
        val ay = h / 2 + (y - h / 2) / s
        val point = view.meteringPointFactory.createPoint(ax, ay)
        val flags = if (mode == CaptureMode.PRO && (pro.iso != null || pro.shutterNs != null))
            FocusMeteringAction.FLAG_AF else FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        cam.cameraControl.startFocusAndMetering(
            FocusMeteringAction.Builder(point, flags).setAutoCancelDuration(4, TimeUnit.SECONDS).build(),
        )
    }

    fun setExposureIndex(i: Int) {
        updatePro(pro.copy(ev = i.coerceIn(evRange.lower, evRange.upper)))
    }

    // ---------------------------------------------------------------- binding
    private fun rebind() {
        val o = owner ?: return
        val view = previewView ?: return
        main.post { bindAsync(o, view) }
    }

    private var binding = false
    private var rebindQueued = false

    private fun bindAsync(owner: LifecycleOwner, view: PreviewView) {
        if (binding) { rebindQueued = true; return }
        binding = true
        scope.launch {
            try {
                bindNow(owner, view)
            } catch (t: Throwable) {
                Log.e(TAG, "bind failed", t)
                message = "تعذّر تشغيل الكاميرا"
            } finally {
                binding = false
                if (rebindQueued) { rebindQueued = false; bindAsync(owner, view) }
            }
        }
    }

    private fun resolution(aspectRatio: Int, highest: Boolean, target: Size? = null) = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy(aspectRatio, AspectRatioStrategy.FALLBACK_RULE_AUTO))
        .apply {
            when {
                highest -> setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                target != null -> setResolutionStrategy(
                    ResolutionStrategy(target, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                )
            }
        }
        .build()

    private suspend fun bindNow(owner: LifecycleOwner, view: PreviewView) {
        val provider = provider ?: ProcessCameraProvider.awaitInstance(context).also { provider = it }
        val ext = extensions ?: runCatching {
            ExtensionsManager.getInstanceAsync(context, provider).awaitFuture()
        }.getOrNull().also { extensions = it }

        val base = CameraSelector.Builder().requireLensFacing(lensFacing).build()
        if (!provider.hasCamera(base)) {
            lensFacing = CameraSelector.LENS_FACING_BACK
        }
        val baseSel = CameraSelector.Builder().requireLensFacing(lensFacing).build()
        nightExt = ext?.isExtensionAvailable(baseSel, ExtensionMode.NIGHT) == true
        bokehExt = ext?.isExtensionAvailable(baseSel, ExtensionMode.BOKEH) == true
        hdrExt = ext?.isExtensionAvailable(baseSel, ExtensionMode.HDR) == true

        activeExtension = when {
            mode == CaptureMode.NIGHT && nightExt -> ExtensionMode.NIGHT
            mode == CaptureMode.PORTRAIT && bokehExt -> ExtensionMode.BOKEH
            mode == CaptureMode.PHOTO && hdrEnabled && hdrExt -> ExtensionMode.HDR
            else -> ExtensionMode.NONE
        }
        val selector = if (activeExtension != ExtensionMode.NONE && ext != null)
            ext.getExtensionEnabledCameraSelector(baseSel, activeExtension) else baseSel
        val analysisAllowed = activeExtension == ExtensionMode.NONE ||
            ext?.isImageAnalysisSupported(baseSel, activeExtension) == true

        provider.unbindAll()
        camera = null
        bound = false

        val ar = aspect.cameraX
        val previewBuilder = Preview.Builder().setResolutionSelector(resolution(ar, false, Size(1920, 1440)))
        if (activeExtension == ExtensionMode.NONE) {
            Camera2Interop.Extender(previewBuilder).setSessionCaptureCallback(captureCallback)
        }
        val preview = previewBuilder.build().also { it.surfaceProvider = view.surfaceProvider }
        this.preview = preview

        val useCases = mutableListOf<UseCase>(preview)
        imageCapture = null; analysis = null; videoCapture = null

        if (mode == CaptureMode.VIDEO) {
            val recorder = Recorder.Builder().setQualitySelector(
                QualitySelector.fromOrderedList(
                    listOf(Quality.UHD, Quality.FHD, Quality.HD),
                    FallbackStrategy.lowerQualityOrHigherThan(Quality.HD),
                ),
            ).build()
            videoCapture = VideoCapture.withOutput(recorder).also { it.targetRotation = rotation; useCases += it }
        } else {
            val icBuilder = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setResolutionSelector(resolution(ar, true))
                .setJpegQuality(97)
                .setTargetRotation(rotation)
            if (mode == CaptureMode.PRO && rawEnabled) icBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW_JPEG)
            imageCapture = icBuilder.build().also { useCases += it }
            if (analysisAllowed) {
                analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolution(ar, false, if (ar == AspectRatio.RATIO_16_9) Size(1280, 720) else Size(1280, 960)))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setTargetRotation(rotation)
                    .build().also { it.setAnalyzer(analysisExecutor, ::analyze); useCases += it }
            }
        }

        val cam = try {
            provider.bindToLifecycle(owner, selector, *useCases.toTypedArray())
        } catch (t: Throwable) {
            Log.w(TAG, "full bind failed, retrying without extras", t)
            provider.unbindAll()
            analysis = null
            if (mode == CaptureMode.PRO && rawEnabled) {
                rawEnabled = false
                imageCapture = ImageCapture.Builder().setResolutionSelector(resolution(ar, true))
                    .setTargetRotation(rotation).build()
            }
            useCases.removeAll { it is ImageAnalysis || it is ImageCapture }
            imageCapture?.let { useCases += it }
            provider.bindToLifecycle(owner, selector, *useCases.toTypedArray())
        }
        camera = cam
        analysisLive = liveEnabled && mode == CaptureMode.PHOTO && analysis != null
        liveBuffer.clear()
        readCapabilities(cam)
        imageCapture?.flashMode = flashModeFor()
        setZoomRatio(if (zoom < minZoom || zoom > maxZoom) 1f else zoom)
        applyPro()
        bound = true
    }

    private fun readCapabilities(cam: Camera) {
        val info = cam.cameraInfo
        info.zoomState.value?.let { zs ->
            minZoom = zs.minZoomRatio
            maxHwZoom = max(1f, zs.maxZoomRatio)
        }
        hasFlash = info.hasFlashUnit()
        val es = info.exposureState
        evRange = if (es.isExposureCompensationSupported) es.exposureCompensationRange else Range(0, 0)
        evStep = es.exposureCompensationStep.toFloat()
        rawSupported = runCatching {
            ImageCapture.getImageCaptureCapabilities(info).supportedOutputFormats.contains(ImageCapture.OUTPUT_FORMAT_RAW_JPEG)
        }.getOrDefault(false)
        runCatching {
            val c2 = Camera2CameraInfo.from(info)
            val caps = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
            val manual = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
            isoRange = if (manual) c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) else null
            exposureRange = if (manual) c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) else null
            minFocusDistance = if (manual) c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f else 0f
        }
    }

    private fun flashModeFor(): Int = when {
        lensFacing == CameraSelector.LENS_FACING_FRONT || !hasFlash -> ImageCapture.FLASH_MODE_OFF
        flash == FlashSetting.ON -> ImageCapture.FLASH_MODE_ON
        flash == FlashSetting.AUTO -> ImageCapture.FLASH_MODE_AUTO
        else -> ImageCapture.FLASH_MODE_OFF
    }

    fun cycleFlash() {
        flash = FlashSetting.entries[(flash.ordinal + 1) % FlashSetting.entries.size]
        imageCapture?.flashMode = flashModeFor()
        if (mode == CaptureMode.VIDEO) camera?.cameraControl?.enableTorch(flash == FlashSetting.ON)
    }

    private fun applyPro() {
        val cam = camera ?: return
        if (activeExtension != ExtensionMode.NONE) return
        val c2 = Camera2CameraControl.from(cam.cameraControl)
        if (mode != CaptureMode.PRO) {
            c2.clearCaptureRequestOptions()
            if (evRange.upper > 0) cam.cameraControl.setExposureCompensationIndex(0)
            return
        }
        val p = pro
        val b = CaptureRequestOptions.Builder()
        if (p.iso != null || p.shutterNs != null) {
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, p.iso ?: curIso.takeIf { it > 0 } ?: 100)
            b.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, p.shutterNs ?: curExposureNs.takeIf { it > 0 } ?: 16_666_666L)
        }
        if (p.focus != null) {
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, p.focus)
        }
        b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, p.wb.awb)
        c2.setCaptureRequestOptions(b.build())
        if (evRange.upper > 0 && p.iso == null && p.shutterNs == null) cam.cameraControl.setExposureCompensationIndex(p.ev)
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            val now = SystemClock.uptimeMillis()
            if (now - lastReadMs < 250) return
            lastReadMs = now
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0
            val exp = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L
            main.post { curIso = iso; curExposureNs = exp }
        }
    }

    // ---------------------------------------------------------------- analysis
    private fun analyze(image: ImageProxy) {
        try {
            val now = System.nanoTime()
            val wantLive = analysisLive && liveBuffer.wants(now)
            val wantScene = aiSceneEnabled && mode != CaptureMode.PRO && mode != CaptureMode.VIDEO && now - lastSceneNs > 1_200_000_000L
            val wantHist = now - lastHistNs > (if (mode == CaptureMode.PRO) 120_000_000L else 400_000_000L)
            if (!wantLive && !wantScene && !wantHist) return
            val bmp = image.toBitmap()
            val rot = image.imageInfo.rotationDegrees
            if (wantHist) {
                lastHistNs = now
                val (hist, mean) = histogramOf(bmp)
                main.post { histogram = hist; meanLuma = mean }
            }
            if (wantLive) {
                val s = 720f / min(bmp.width, bmp.height)
                val m = android.graphics.Matrix().apply { postScale(s, s); postRotate(rot.toFloat()) }
                val frame = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                liveBuffer.offer(now, frame)
                if (frame !== bmp) frame.recycle()
            }
            if (wantScene) {
                lastSceneNs = now
                sceneDetector.analyze(bmp, rot, meanLuma) { s -> main.post { scene = s } }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "analyze", t)
        } finally {
            image.close()
        }
    }

    private fun histogramOf(bmp: Bitmap): Pair<FloatArray, Float> {
        val w = bmp.width
        val h = bmp.height
        val step = 6
        val row = IntArray(w)
        val bins = IntArray(64)
        var sum = 0L
        var n = 0
        var y = 0
        while (y < h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val p = row[x]
                val l = (((p shr 16) and 0xff) * 54 + ((p shr 8) and 0xff) * 183 + (p and 0xff) * 19) shr 8
                bins[l shr 2]++; sum += l; n++
                x += step
            }
            y += step
        }
        val peak = max(1, bins.max())
        return FloatArray(64) { bins[it].toFloat() / peak } to (sum.toFloat() / max(1, n) / 255f)
    }

    // ---------------------------------------------------------------- capture
    private suspend fun grab(ic: ImageCapture): Bitmap = suspendCancellableCoroutine { cont ->
        ic.takePicture(cameraExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    val rot = image.imageInfo.rotationDegrees
                    val bmp = image.toBitmap()
                    image.close()
                    cont.resume(BitmapOps.rotate(bmp, rot))
                } catch (t: Throwable) {
                    image.close()
                    cont.resumeWithException(t)
                }
            }

            override fun onError(exception: ImageCaptureException) = cont.resumeWithException(exception)
        })
    }

    private suspend fun captureToFile(ic: ImageCapture, prefix: String): Uri? = suspendCancellableCoroutine { cont ->
        val opts = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaSaver.imageValues(MediaSaver.newName(prefix) + ".jpg"),
        ).build()
        ic.takePicture(opts, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) = cont.resume(output.savedUri)
            override fun onError(exception: ImageCaptureException) = cont.resumeWithException(exception)
        })
    }

    private suspend fun captureRaw(ic: ImageCapture): Uri? = suspendCancellableCoroutine { cont ->
        val name = MediaSaver.newName("ADASA_RAW")
        val raw = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaSaver.imageValues("$name.dng", "image/x-adobe-dng"),
        ).build()
        val jpeg = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaSaver.imageValues("$name.jpg"),
        ).build()
        var done = 0
        var jpegUri: Uri? = null
        ic.takePicture(raw, jpeg, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                if (output.imageFormat == android.graphics.ImageFormat.JPEG) jpegUri = output.savedUri
                if (++done == 2 && cont.isActive) cont.resume(jpegUri)
            }
            override fun onError(exception: ImageCaptureException) { if (cont.isActive) cont.resumeWithException(exception) }
        })
    }

    private fun shutterFeedback() {
        runCatching { sound.play(MediaActionSound.SHUTTER_CLICK) }
    }

    /** Main shutter. Returns when the photo is saved. */
    suspend fun takePhoto() {
        val ic = imageCapture ?: return
        if (processing != null) return
        val currentMode = mode
        val extra = previewScale
        val burstNight = currentMode == CaptureMode.NIGHT && nightUsesAi
        val superZoom = superZoomEnabled && zoom >= 4f && activeExtension == ExtensionMode.NONE &&
            currentMode != CaptureMode.PRO
        val portraitAi = portraitUsesAi
        val clipDeferred = if (currentMode == CaptureMode.PHOTO && analysisLive) liveBuffer.capture() else null
        val needsProcessing = filter != PhotoFilter.NONE || burstNight || superZoom || portraitAi || extra > 1.001f || clipDeferred != null

        try {
            if (currentMode == CaptureMode.PRO && rawEnabled && rawSupported) {
                shutterFeedback()
                processing = "حفظ RAW + JPEG…"
                val uri = captureRaw(ic)
                finishSaved(uri, null)
                return
            }
            if (!needsProcessing) {
                shutterFeedback()
                processing = if (activeExtension == ExtensionMode.NIGHT) "الوضع الليلي… لا تحرك الجهاز" else null
                val uri = captureToFile(ic, "ADASA")
                finishSaved(uri, null)
                return
            }

            shutterFeedback()
            processingProgress = 0f
            var bmp: Bitmap
            if (burstNight || superZoom) {
                val n = if (burstNight) 6 else 4
                processing = if (burstNight) "الوضع الليلي… ثبّت الجهاز" else "زوم فائق: دمج اللقطات…"
                var restoreEv: Int? = null
                val cam = camera
                if (burstNight && cam != null && evRange.upper > 0) {
                    restoreEv = cam.cameraInfo.exposureState.exposureCompensationIndex
                    runCatching { cam.cameraControl.setExposureCompensationIndex((evRange.upper * 0.6f).roundToInt()).awaitFuture() }
                    delay(350)
                }
                try {
                    val first = BitmapOps.capPixels(grab(ic), 13_000_000)
                    val merger = withContext(Dispatchers.Default) { BurstMerger(first, if (burstNight) 40 else 26) }
                    first.recycle()
                    for (i in 1 until n) {
                        processingProgress = i / n.toFloat() * 0.7f
                        val f = BitmapOps.capPixels(grab(ic), 13_000_000)
                        withContext(Dispatchers.Default) { merger.add(f) }
                        f.recycle()
                    }
                    processing = "تحسين بالذكاء الاصطناعي…"
                    bmp = merger.result()
                } finally {
                    if (restoreEv != null) cam?.cameraControl?.setExposureCompensationIndex(restoreEv)
                }
            } else {
                processing = if (portraitAi) "بورتريه: فصل الخلفية بالذكاء الاصطناعي…" else "معالجة…"
                bmp = grab(ic)
            }
            processingProgress = 0.75f

            bmp = withContext(Dispatchers.Default) {
                var b = bmp
                if (extra > 1.001f) b = BitmapOps.digitalZoom(b, extra)
                if (burstNight) {
                    b = Enhance.nightTone(b)
                    b = Enhance.sharpen(b, 0.45f, 1, 4)
                }
                if (superZoom || extra > 1.001f) {
                    val amt = (0.5f + zoom / 15f * 0.6f).coerceAtMost(1.1f)
                    b = Enhance.sharpen(b, amt, if (zoom >= 8f) 2 else 1, 3)
                }
                b
            }
            if (portraitAi) {
                val mask = PortraitSegmenter.segment(bmp)
                if (mask != null) {
                    bmp = withContext(Dispatchers.Default) { Enhance.portraitComposite(bmp, mask.data, mask.width, mask.height) }
                } else {
                    message = "ما لكيت شخص بالصورة – انحفظت بدون تمويه"
                }
            }
            processingProgress = 0.85f
            val f = filter
            val amt = filterAmount
            bmp = withContext(Dispatchers.Default) { FilterEngine.apply(bmp, f, amt) }
            val jpeg = withContext(Dispatchers.Default) { MediaSaver.encodeJpeg(bmp, 95) }
            val thumb = Bitmap.createScaledBitmap(bmp, 240, (240f * bmp.height / bmp.width).roundToInt(), true)
            bmp.recycle()

            val uri = if (clipDeferred != null) {
                processing = "Live: ترميز الفيديو…"
                val clip = withTimeoutOrNull(4000) { clipDeferred.await() }
                withContext(Dispatchers.Default) {
                    if (clip != null && clip.frames.size >= 6) {
                        val file = File(context.cacheDir, "live_${System.nanoTime()}.mp4")
                        try {
                            val pts = MotionPhoto.encode(clip, file, f, amt)
                            val withXmp = MotionPhoto.withMotionXmp(jpeg, file.length(), pts)
                            MediaSaver.saveJpegBytes(context, withXmp, "MVIMG", trailer = file)
                        } catch (t: Throwable) {
                            Log.w(TAG, "live encode failed", t)
                            MediaSaver.saveJpegBytes(context, jpeg)
                        } finally {
                            file.delete()
                        }
                    } else MediaSaver.saveJpegBytes(context, jpeg)
                }
            } else withContext(Dispatchers.IO) { MediaSaver.saveJpegBytes(context, jpeg) }
            finishSaved(uri, thumb)
        } catch (t: Throwable) {
            Log.e(TAG, "capture failed", t)
            message = "فشل التصوير: ${t.message ?: t.javaClass.simpleName}"
        } finally {
            processing = null
            processingProgress = 0f
        }
    }

    private suspend fun finishSaved(uri: Uri?, thumb: Bitmap?) {
        lastUri = uri
        lastThumb = thumb ?: uri?.let { u ->
            withContext(Dispatchers.IO) { runCatching { context.contentResolver.loadThumbnail(u, android.util.Size(240, 320), null) }.getOrNull() }
        }
    }

    @SuppressLint("MissingPermission")
    fun toggleRecording() {
        val vc = videoCapture ?: return
        recording?.let { it.stop(); recording = null; return }
        val opts = MediaStoreOutputOptions.Builder(context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(MediaSaver.videoValues(MediaSaver.newName("ADASA_VID") + ".mp4"))
            .build()
        var pending = vc.output.prepareRecording(context, opts)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            pending = pending.withAudioEnabled()
        }
        shutterFeedback()
        recording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> { isRecording = true; recordStartMs = SystemClock.elapsedRealtime() }
                is VideoRecordEvent.Finalize -> {
                    isRecording = false
                    recording = null
                    if (event.hasError() && event.error != VideoRecordEvent.Finalize.ERROR_NONE) {
                        message = "مشكلة بحفظ الفيديو (${event.error})"
                    }
                    val uri = event.outputResults.outputUri
                    if (uri != Uri.EMPTY) scope.launch { finishSaved(uri, null) }
                }
            }
        }
    }

    fun release() {
        recording?.stop()
        provider?.unbindAll()
        sceneDetector.close()
        sound.release()
        cameraExecutor.shutdown()
        analysisExecutor.shutdown()
        scope.cancel()
    }

    companion object { private const val TAG = "AdasaCamera" }
}
