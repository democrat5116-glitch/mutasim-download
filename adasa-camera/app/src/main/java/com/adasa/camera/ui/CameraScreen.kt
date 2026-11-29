package com.adasa.camera.ui

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FlashAuto
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.HdrOff
import androidx.compose.material.icons.outlined.HdrOn
import androidx.compose.material.icons.outlined.MotionPhotosOff
import androidx.compose.material.icons.outlined.MotionPhotosOn
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Timer10
import androidx.compose.material.icons.outlined.Timer3
import androidx.compose.material.icons.outlined.TimerOff
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.adasa.camera.camera.AspectSetting
import com.adasa.camera.camera.CameraEngine
import com.adasa.camera.camera.CaptureMode
import com.adasa.camera.camera.FlashSetting
import com.adasa.camera.camera.WbPreset
import com.adasa.camera.filters.LiveFilterShader
import com.adasa.camera.filters.PhotoFilter
import com.adasa.camera.glass.Backdrop
import com.adasa.camera.glass.GlassStyles
import com.adasa.camera.glass.backdropSource
import com.adasa.camera.glass.liquidGlass
import com.adasa.camera.glass.rememberBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

class UiPrefs {
    var grid by mutableStateOf(true)
    var level by mutableStateOf(true)
    var timer by mutableIntStateOf(0)
    var showFilters by mutableStateOf(false)
    var showSettings by mutableStateOf(false)
}

@Composable
fun CameraScreen(engine: CameraEngine, onOpenGallery: () -> Unit) {
    val glass = rememberBackdrop()
    val raw = rememberBackdrop()
    val prefs = remember { UiPrefs() }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current

    // Device orientation → photo rotation + upright icons.
    var iconAngle by remember { mutableFloatStateOf(0f) }
    val animatedAngle by animateFloatAsState(iconAngle, tween(300), label = "rot")
    DisposableEffect(Unit) {
        val l = object : OrientationEventListener(context) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                val (rot, ang) = when (o) {
                    in 45 until 135 -> Surface.ROTATION_270 to -90f
                    in 135 until 225 -> Surface.ROTATION_180 to 180f
                    in 225 until 315 -> Surface.ROTATION_90 to 90f
                    else -> Surface.ROTATION_0 to 0f
                }
                engine.setRotation(rot)
                // Choose the equivalent angle closest to the current one (no 270° spins).
                var a = ang
                while (a - iconAngle > 180f) a -= 360f
                while (a - iconAngle < -180f) a += 360f
                iconAngle = a
            }
        }
        l.enable()
        onDispose { l.disable() }
    }
    val roll = rememberRoll(prefs.level)

    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusStamp by remember { mutableLongStateOf(0L) }
    var countdown by remember { mutableIntStateOf(0) }
    val flashAlpha = remember { Animatable(0f) }

    LaunchedEffect(focusStamp) {
        if (focusStamp != 0L) { delay(1800); focusPoint = null }
    }
    LaunchedEffect(engine.message) {
        if (engine.message != null) { delay(2600); engine.message = null }
    }

    fun shoot() {
        if (engine.mode == CaptureMode.VIDEO) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            engine.toggleRecording()
            return
        }
        if (engine.processing != null || countdown > 0) return
        scope.launch {
            if (prefs.timer > 0) {
                for (i in prefs.timer downTo 1) { countdown = i; delay(1000) }
                countdown = 0
            }
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            launch { flashAlpha.snapTo(0.85f); flashAlpha.animateTo(0f, tween(260)) }
            engine.takePhoto()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.statusBarsPadding().height(if (engine.aspect == AspectSetting.R4_3) 52.dp else 0.dp))
            // ------------------------------------------------ viewfinder
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(engine.aspect.portraitRatio)
                    .clip(RoundedCornerShape(if (engine.aspect == AspectSetting.R4_3) 0.dp else 0.dp))
                    .clipToBounds(),
            ) {
                val wPx = constraints.maxWidth.toFloat()
                val hPx = constraints.maxHeight.toFloat()
                CameraPreview(
                    engine, glass, raw,
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, _, zoomChange, _ ->
                                if (zoomChange != 1f) engine.setZoomRatio(engine.zoom * zoomChange)
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { p ->
                                    engine.focusAt(p.x, p.y, wPx, hPx)
                                    focusPoint = p
                                    focusStamp = SystemClock.uptimeMillis()
                                },
                                onDoubleTap = { engine.flipCamera() },
                            )
                        },
                )
                if (prefs.grid) GridOverlay(Modifier.fillMaxSize())
                if (prefs.level && engine.lensFacing == androidx.camera.core.CameraSelector.LENS_FACING_BACK && abs(roll) < 30f) {
                    LevelIndicator(roll, Modifier.fillMaxSize())
                }
                focusPoint?.let { p ->
                    val d = LocalDensity.current
                    FocusRing(Modifier.offset { IntOffset((p.x - with(d) { 36.dp.toPx() }).roundToInt(), (p.y - with(d) { 36.dp.toPx() }).roundToInt()) })
                }
                // Top: AI scene / night chip.
                Column(
                    Modifier.align(Alignment.TopCenter).padding(top = if (engine.aspect == AspectSetting.R16_9) 64.dp else 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SceneChip(engine, glass)
                    if (engine.mode == CaptureMode.NIGHT) {
                        GlassTextButton(glass, if (engine.nightUsesAi) "🌙 ليلي بالذكاء الاصطناعي · 6 لقطات" else "🌙 ليلي (معالج الهاتف)", active = true) {}
                    }
                    if (engine.mode == CaptureMode.PORTRAIT) {
                        GlassTextButton(glass, if (engine.portraitUsesAi) "✨ بورتريه AI – عزل الشخص" else "✨ بورتريه (معالج الهاتف)", active = true) {}
                    }
                    if (engine.isRecording) RecordingTimer(engine, glass)
                }
                if (engine.mode == CaptureMode.PRO) {
                    GlassPanel(glass, Modifier.align(Alignment.TopStart).padding(12.dp).padding(top = if (engine.aspect == AspectSetting.R16_9) 52.dp else 0.dp).size(120.dp, 64.dp), corner = 14.dp, style = GlassStyles.Dark) {
                        HistogramView(engine.histogram, Modifier.fillMaxSize())
                    }
                }
                // Bottom of the viewfinder: zoom, filters, pro.
                Column(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AnimatedVisibility(
                        prefs.showFilters && engine.mode != CaptureMode.VIDEO,
                        enter = fadeIn() + slideInVertically { it / 3 }, exit = fadeOut() + slideOutVertically { it / 3 },
                    ) {
                        FilterStrip(
                            raw, glass, engine.filter, engine.filterAmount,
                            Modifier.padding(bottom = 10.dp).swallowTaps(),
                            onAmount = { engine.filterAmount = it },
                            onSelect = { engine.filter = it },
                        )
                    }
                    AnimatedVisibility(engine.mode == CaptureMode.PRO && !prefs.showFilters, enter = fadeIn(), exit = fadeOut()) {
                        ProPanel(engine, glass, Modifier.padding(bottom = 10.dp).swallowTaps())
                    }
                    ZoomPills(glass, zoomStops(engine), engine.zoom, Modifier.swallowTaps()) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        engine.setZoomRatio(it)
                    }
                    if (engine.zoom >= 4f && engine.superZoomEnabled && engine.mode != CaptureMode.PRO && engine.mode != CaptureMode.VIDEO) {
                        Text(
                            if (engine.previewScale > 1.01f) "زوم فائق AI · ما بعد حد العدسة" else "زوم فائق AI · دمج لقطات",
                            color = Accent, fontSize = 10.5.sp, modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                // Countdown + capture flash.
                if (countdown > 0) {
                    Text("$countdown", color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.Thin, modifier = Modifier.align(Alignment.Center))
                }
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = flashAlpha.value }.background(Color.Black))
            }

            // ------------------------------------------------ bottom controls
            Column(
                Modifier.fillMaxWidth().weight(1f).navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                ModeSelector(
                    glass, CaptureMode.entries.toList(), engine.mode, { it.label },
                    Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    engine.switchMode(it)
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Thumbnail(engine, Modifier.graphicsLayer { rotationZ = animatedAngle }, onOpenGallery)
                    ShutterButton(
                        video = engine.mode == CaptureMode.VIDEO,
                        recording = engine.isRecording,
                        busy = engine.processing != null,
                        progress = engine.processingProgress,
                    ) { shoot() }
                    GlassIconButton(null, Icons.Outlined.Cameraswitch, "تبديل الكاميرا", size = 52.dp, iconRotation = animatedAngle, style = GlassStyles.Dark) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        engine.flipCamera()
                    }
                }
            }
        }

        // ------------------------------------------------ top bar (over everything)
        TopBar(engine, prefs, glass, animatedAngle, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 6.dp))

        // Processing card
        AnimatedVisibility(
            engine.processing != null,
            modifier = Modifier.align(Alignment.Center),
            enter = fadeIn() + scaleIn(initialScale = 0.9f), exit = fadeOut() + scaleOut(targetScale = 0.9f),
        ) {
            GlassPanel(glass, Modifier.widthIn(max = 300.dp), corner = 22.dp, style = GlassStyles.Dark) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = Accent, strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(engine.processing ?: "", color = Color.White, fontSize = 14.sp)
                }
            }
        }
        // Toast
        AnimatedVisibility(
            engine.message != null,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp),
            enter = fadeIn() + slideInVertically(), exit = fadeOut() + slideOutVertically(),
        ) {
            GlassPanel(glass, corner = 20.dp, style = GlassStyles.Dark) {
                Text(engine.message ?: "", color = Color.White, fontSize = 13.sp)
            }
        }
        AnimatedVisibility(prefs.showSettings, enter = fadeIn(), exit = fadeOut()) {
            SettingsSheet(engine, prefs, glass) { prefs.showSettings = false }
        }
    }
}

@Composable
private fun CameraPreview(engine: CameraEngine, glass: Backdrop, raw: Backdrop, modifier: Modifier) {
    val owner = LocalLifecycleOwner.current
    val shader = remember { LiveFilterShader() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    AndroidView(
        factory = { ctx ->
            PreviewView(ctx).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }.also { engine.attach(owner, it) }
        },
        modifier = modifier
            .onSizeChanged { size = it }
            .backdropSource(glass)
            .graphicsLayer {
                val s = engine.previewScale
                scaleX = s
                scaleY = s
                renderEffect = shader.effect(engine.filter, engine.filterAmount, size.width.toFloat(), size.height.toFloat())
                    ?.asComposeRenderEffect()
            }
            .backdropSource(raw),
    )
}

private fun zoomStops(engine: CameraEngine): List<Float> {
    val stops = mutableListOf<Float>()
    if (engine.minZoom < 0.95f) stops += (engine.minZoom * 10).roundToInt() / 10f
    stops += 1f
    if (engine.lensFacing == androidx.camera.core.CameraSelector.LENS_FACING_FRONT) {
        stops += 2f
        return stops
    }
    stops += listOf(2f, 5f, 10f, 15f).filter { it <= engine.maxZoom }
    return stops
}

@Composable
private fun TopBar(engine: CameraEngine, prefs: UiPrefs, glass: Backdrop, angle: Float, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val flashIcon = when (engine.flash) {
            FlashSetting.OFF -> Icons.Outlined.FlashOff
            FlashSetting.AUTO -> Icons.Outlined.FlashAuto
            FlashSetting.ON -> Icons.Outlined.FlashOn
        }
        GlassIconButton(glass, flashIcon, "فلاش", active = engine.flash == FlashSetting.ON, iconRotation = angle) { engine.cycleFlash() }

        GlassCapsule(glass) {
            if (engine.mode == CaptureMode.PHOTO) {
                GlassIconButton(null, if (engine.liveEnabled) Icons.Outlined.MotionPhotosOn else Icons.Outlined.MotionPhotosOff, "Live",
                    active = engine.liveEnabled, size = 36.dp, iconRotation = angle, style = GlassStyles.Clear) { engine.updateLive(!engine.liveEnabled) }
                if (engine.hdrExt) {
                    GlassIconButton(null, if (engine.hdrEnabled) Icons.Outlined.HdrOn else Icons.Outlined.HdrOff, "HDR",
                        active = engine.hdrEnabled, size = 36.dp, iconRotation = angle, style = GlassStyles.Clear) { engine.updateHdr(!engine.hdrEnabled) }
                }
            }
            if (engine.mode != CaptureMode.VIDEO) {
                val timerIcon = when (prefs.timer) { 3 -> Icons.Outlined.Timer3; 10 -> Icons.Outlined.Timer10; else -> Icons.Outlined.TimerOff }
                GlassIconButton(null, timerIcon, "مؤقت", active = prefs.timer > 0, size = 36.dp, iconRotation = angle, style = GlassStyles.Clear) {
                    prefs.timer = when (prefs.timer) { 0 -> 3; 3 -> 10; else -> 0 }
                }
                GlassIconButton(null, Icons.Outlined.AutoAwesome, "فلاتر", active = prefs.showFilters || engine.filter != PhotoFilter.NONE,
                    size = 36.dp, iconRotation = angle, style = GlassStyles.Clear) { prefs.showFilters = !prefs.showFilters }
            }
            Text(
                engine.aspect.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                    engine.updateAspect(if (engine.aspect == AspectSetting.R4_3) AspectSetting.R16_9 else AspectSetting.R4_3)
                }.padding(horizontal = 8.dp, vertical = 8.dp).graphicsLayer { rotationZ = angle },
            )
        }
        GlassIconButton(glass, Icons.Outlined.Tune, "الإعدادات", active = prefs.showSettings, iconRotation = angle) { prefs.showSettings = !prefs.showSettings }
    }
}

@Composable
private fun SceneChip(engine: CameraEngine, glass: Backdrop) {
    val s = engine.scene
    AnimatedVisibility(
        s != null && engine.aiSceneEnabled && engine.mode != CaptureMode.PRO && engine.mode != CaptureMode.VIDEO,
        enter = fadeIn() + scaleIn(initialScale = 0.85f), exit = fadeOut(),
    ) {
        val kind = s?.kind ?: return@AnimatedVisibility
        val action = when {
            kind.suggestNight && engine.mode != CaptureMode.NIGHT -> "· اضغط للوضع الليلي"
            kind.suggestPortrait && engine.mode != CaptureMode.PORTRAIT -> "· اضغط للبورتريه"
            kind.suggestion != null && engine.filter != kind.suggestion -> "· فلتر ${kind.suggestion.label}"
            else -> ""
        }
        GlassTextButton(glass, "${kind.emoji} ${kind.label} $action", Modifier.padding(bottom = 6.dp)) {
            when {
                kind.suggestNight -> engine.switchMode(CaptureMode.NIGHT)
                kind.suggestPortrait -> engine.switchMode(CaptureMode.PORTRAIT)
                kind.suggestion != null -> engine.filter = kind.suggestion
            }
        }
    }
}

@Composable
private fun RecordingTimer(engine: CameraEngine, glass: Backdrop) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); delay(250) } }
    val sec = ((now - engine.recordStartMs) / 1000).coerceAtLeast(0)
    Box(Modifier.liquidGlass(glass, 8.dp, GlassStyles.Dark).background(Color(0xFFFF3B30).copy(alpha = 0.85f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(String.format(java.util.Locale.US, "%02d:%02d", sec / 60, sec % 60), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Thumbnail(engine: CameraEngine, modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .pressScale(interaction)
            .size(52.dp)
            .liquidGlass(null, 14.dp, GlassStyles.Dark)
            .padding(3.dp)
            .clip(RoundedCornerShape(11.dp))
            .clickable(interaction, indication = null, onClick = onClick),
    ) {
        engine.lastThumb?.let {
            Image(it.asImageBitmap(), "آخر صورة", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

// ------------------------------------------------------------------ PRO

private enum class ProParam(val label: String) { ISO("ISO"), SHUTTER("S"), FOCUS("MF"), WB("WB"), EV("EV") }

private val ISO_STOPS = listOf(50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800)
private val SHUTTER_STOPS = listOf(
    125_000L, 250_000L, 500_000L, 1_000_000L, 2_000_000L, 4_000_000L, 8_000_000L, 16_666_666L, 33_333_333L,
    66_666_666L, 125_000_000L, 250_000_000L, 500_000_000L, 1_000_000_000L, 2_000_000_000L, 4_000_000_000L,
    8_000_000_000L, 15_000_000_000L, 30_000_000_000L,
)

fun formatShutter(ns: Long): String = when {
    ns <= 0L -> "—"
    ns >= 1_000_000_000L -> "${(ns / 1_000_000_000.0).let { if (it >= 10) it.roundToInt().toString() else String.format(java.util.Locale.US, "%.1f", it) }}\""
    else -> "1/${(1_000_000_000.0 / ns).roundToInt()}"
}

@Composable
private fun ProPanel(engine: CameraEngine, glass: Backdrop, modifier: Modifier) {
    var param by remember { mutableStateOf(ProParam.ISO) }
    val p = engine.pro
    val manualSensor = engine.isoRange != null && engine.exposureRange != null
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        GlassPanel(glass, Modifier.fillMaxWidth(), corner = 22.dp, style = GlassStyles.Dark) {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ProParam.entries.forEach { pp ->
                        val enabled = when (pp) {
                            ProParam.ISO, ProParam.SHUTTER -> manualSensor
                            ProParam.FOCUS -> engine.minFocusDistance > 0f
                            ProParam.EV -> engine.evRange.upper > 0
                            ProParam.WB -> true
                        }
                        val value = when (pp) {
                            ProParam.ISO -> if (p.iso == null) "A ${engine.curIso.takeIf { it > 0 } ?: ""}" else "${p.iso}"
                            ProParam.SHUTTER -> if (p.shutterNs == null) "A ${formatShutter(engine.curExposureNs)}" else formatShutter(p.shutterNs)
                            ProParam.FOCUS -> if (p.focus == null) "AF" else if (p.focus < 0.05f) "∞" else String.format(java.util.Locale.US, "%.1f", p.focus)
                            ProParam.WB -> p.wb.label
                            ProParam.EV -> if (p.ev == 0) "±0" else String.format(java.util.Locale.US, "%+.1f", p.ev * engine.evStep)
                        }
                        Column(
                            Modifier.clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = enabled) { param = pp }
                                .background(if (param == pp) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(pp.label, color = if (!enabled) Color.White.copy(alpha = 0.3f) else if (param == pp) Accent else TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text(value, color = if (!enabled) Color.White.copy(alpha = 0.3f) else Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                val sliderColors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Accent, inactiveTrackColor = Color.White.copy(alpha = 0.2f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val isAuto = when (param) {
                        ProParam.ISO -> p.iso == null
                        ProParam.SHUTTER -> p.shutterNs == null
                        ProParam.FOCUS -> p.focus == null
                        ProParam.WB -> p.wb == WbPreset.AUTO
                        ProParam.EV -> p.ev == 0
                    }
                    Text(
                        "A", color = if (isAuto) Color.Black else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.size(30.dp).clip(RoundedCornerShape(50)).background(if (isAuto) Accent else Color.White.copy(alpha = 0.15f))
                            .clickable {
                                engine.updatePro(
                                    when (param) {
                                        ProParam.ISO -> p.copy(iso = null)
                                        ProParam.SHUTTER -> p.copy(shutterNs = null)
                                        ProParam.FOCUS -> p.copy(focus = null)
                                        ProParam.WB -> p.copy(wb = WbPreset.AUTO)
                                        ProParam.EV -> p.copy(ev = 0)
                                    },
                                )
                            }.padding(top = 6.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Spacer(Modifier.width(8.dp))
                    when (param) {
                        ProParam.ISO -> {
                            val r = engine.isoRange
                            val stops = ISO_STOPS.filter { r == null || it in r.lower..r.upper }.ifEmpty { listOf(100) }
                            val cur = p.iso ?: engine.curIso
                            val idx = stops.indexOfFirst { it >= cur }.let { if (it < 0) stops.lastIndex else it }
                            Slider(idx.toFloat(), { engine.updatePro(p.copy(iso = stops[it.roundToInt().coerceIn(0, stops.lastIndex)])) },
                                valueRange = 0f..stops.lastIndex.toFloat().coerceAtLeast(1f), steps = (stops.size - 2).coerceAtLeast(0), colors = sliderColors)
                        }
                        ProParam.SHUTTER -> {
                            val r = engine.exposureRange
                            val stops = SHUTTER_STOPS.filter { r == null || it in r.lower..r.upper }.ifEmpty { listOf(16_666_666L) }
                            val cur = p.shutterNs ?: engine.curExposureNs
                            val idx = stops.indexOfFirst { it >= cur }.let { if (it < 0) stops.lastIndex else it }
                            Slider(idx.toFloat(), { engine.updatePro(p.copy(shutterNs = stops[it.roundToInt().coerceIn(0, stops.lastIndex)])) },
                                valueRange = 0f..stops.lastIndex.toFloat().coerceAtLeast(1f), steps = (stops.size - 2).coerceAtLeast(0), colors = sliderColors)
                        }
                        ProParam.FOCUS -> {
                            val max = engine.minFocusDistance.coerceAtLeast(0.1f)
                            // Perceptual scale: more resolution near infinity.
                            val v = p.focus ?: 0f
                            Slider(kotlin.math.sqrt(v / max), { engine.updatePro(p.copy(focus = it * it * max)) }, colors = sliderColors)
                        }
                        ProParam.EV -> {
                            val r = engine.evRange
                            Slider(p.ev.toFloat(), { engine.setExposureIndex(it.roundToInt()) },
                                valueRange = r.lower.toFloat()..r.upper.toFloat().coerceAtLeast(r.lower + 1f),
                                steps = (r.upper - r.lower - 1).coerceAtLeast(0), colors = sliderColors)
                        }
                        ProParam.WB -> {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                WbPreset.entries.forEach { wb ->
                                    Text(
                                        wb.label, color = if (p.wb == wb) Color.Black else Color.White, fontSize = 12.sp,
                                        modifier = Modifier.clip(RoundedCornerShape(50))
                                            .background(if (p.wb == wb) Accent else Color.White.copy(alpha = 0.12f))
                                            .clickable { engine.updatePro(p.copy(wb = wb)) }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (!manualSensor) {
                    Text("جهازك ما يدعم التحكم اليدوي بالحساس (ISO/الغالق) – متوفر: EV، توازن الأبيض", color = TextSecondary, fontSize = 10.sp)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ settings

@Composable
private fun SettingsSheet(engine: CameraEngine, prefs: UiPrefs, glass: Backdrop, onClose: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)).pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center,
    ) {
        GlassPanel(glass, Modifier.padding(20.dp).fillMaxWidth().swallowTaps(), corner = 30.dp, style = GlassStyles.Dark) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("الإعدادات", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    GlassIconButton(null, Icons.Outlined.Close, "إغلاق", size = 34.dp, style = GlassStyles.Clear, onClick = onClose)
                }
                Spacer(Modifier.height(6.dp))
                SettingRow("الشبكة", "خطوط ثلث الكادر", prefs.grid) { prefs.grid = it }
                SettingRow("ميزان الاستواء", "يتلوّن أصفر لما يكون الكادر مستوي", prefs.level) { prefs.level = it }
                SettingRow("التعرّف الذكي على المشهد", "ذكاء اصطناعي على الجهاز يقترح الوضع والفلتر", engine.aiSceneEnabled) { engine.aiSceneEnabled = it }
                SettingRow("زوم فائق AI", "دمج عدة لقطات وتحسين الحدّة من 4× فما فوق", engine.superZoomEnabled) { engine.superZoomEnabled = it }
                SettingRow("Live Photo", "يسجّل 1.5 ثانية قبل وبعد اللقطة", engine.liveEnabled) { engine.updateLive(it) }
                if (engine.hdrExt) SettingRow("HDR (معالج الهاتف)", "بوضع الصورة", engine.hdrEnabled) { engine.updateHdr(it) }
                if (engine.mode == CaptureMode.PRO) {
                    SettingRow(
                        "RAW (DNG)", if (engine.rawSupported) "يحفظ DNG + JPEG بالوضع الاحترافي" else "جهازك ما يدعم RAW",
                        engine.rawEnabled && engine.rawSupported, enabled = engine.rawSupported,
                    ) { engine.updateRaw(it) }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "أقصى زوم بصري/رقمي من العدسة: ${formatZoom(engine.maxHwZoom)}× · أقصى زوم بالتطبيق: ${formatZoom(engine.maxZoom)}×",
                    color = TextSecondary, fontSize = 11.sp,
                )
                Text(
                    "الحراري والرؤية الليلية فلاتر تحاكي الشكل – الموبايل ما بيه حسّاس حرارة حقيقي.",
                    color = TextSecondary, fontSize = 11.sp,
                )
            }
        }
    }
}

@Composable
private fun SettingRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Color.White else TextSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = TextSecondary, fontSize = 11.sp)
        }
        Switch(
            checked, onChange, enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF34C759), checkedThumbColor = Color.White, uncheckedTrackColor = Color.White.copy(alpha = 0.15f)),
        )
    }
}

/** Device roll angle (degrees) for the level indicator. */
@Composable
private fun rememberRoll(enabled: Boolean): Float {
    val context = LocalContext.current
    var roll by remember { mutableFloatStateOf(0f) }
    DisposableEffect(enabled) {
        if (!enabled) return@DisposableEffect onDispose { }
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val l = object : SensorEventListener {
            var smooth = 0f
            override fun onSensorChanged(e: SensorEvent) {
                val x = e.values[0]; val y = e.values[1]
                if (abs(y) < 2f && abs(x) < 2f) return // flat on a table
                val a = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
                // Nearest of portrait/landscape orientations.
                val ref = listOf(0f, 90f, -90f, 180f, -180f).minBy { abs(a - it) }
                smooth = smooth * 0.8f + (a - ref) * 0.2f
                roll = smooth
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        sm.registerListener(l, acc, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(l) }
    }
    return roll
}

