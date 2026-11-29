package com.adasa.camera.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adasa.camera.editor.CropAspect
import com.adasa.camera.editor.EditParams
import com.adasa.camera.editor.EditPipeline
import com.adasa.camera.filters.PhotoFilter
import com.adasa.camera.glass.GlassStyles
import com.adasa.camera.glass.backdropSource
import com.adasa.camera.glass.liquidGlass
import com.adasa.camera.glass.rememberBackdrop
import com.adasa.camera.processing.Enhance
import com.adasa.camera.processing.MediaSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class EditTab(val label: String) { AI("✨ ذكاء"), ADJUST("تعديل"), FILTERS("فلاتر"), CROP("قص") }

private class Adjust(val label: String, val get: (EditParams) -> Float, val set: (EditParams, Float) -> EditParams, val min: Float = -1f)

private val ADJUSTS = listOf(
    Adjust("التعريض", { it.exposure }, { p, v -> p.copy(exposure = v) }),
    Adjust("التباين", { it.contrast }, { p, v -> p.copy(contrast = v) }),
    Adjust("الإضاءات", { it.highlights }, { p, v -> p.copy(highlights = v) }),
    Adjust("الظلال", { it.shadows }, { p, v -> p.copy(shadows = v) }),
    Adjust("التشبّع", { it.saturation }, { p, v -> p.copy(saturation = v) }),
    Adjust("الدفء", { it.warmth }, { p, v -> p.copy(warmth = v) }),
    Adjust("الصبغة", { it.tint }, { p, v -> p.copy(tint = v) }),
    Adjust("البهتان", { it.fade }, { p, v -> p.copy(fade = v) }, min = 0f),
    Adjust("التظليل", { it.vignette }, { p, v -> p.copy(vignette = v) }),
    Adjust("الحدّة", { it.sharpen }, { p, v -> p.copy(sharpen = v) }, min = 0f),
)

private class Snapshot(val base: Bitmap, val preview: Bitmap, val params: EditParams)

@Composable
fun EditorScreen(uri: Uri, onClose: () -> Unit, onSaved: (Uri?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val glass = rememberBackdrop()

    var base by remember { mutableStateOf<Bitmap?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var params by remember { mutableStateOf(EditParams()) }
    var rendered by remember { mutableStateOf<Bitmap?>(null) }
    var checker by remember { mutableStateOf<Bitmap?>(null) }
    var thumbs by remember { mutableStateOf<Map<PhotoFilter, Bitmap>>(emptyMap()) }
    var tab by remember { mutableStateOf(EditTab.AI) }
    var adjust by remember { mutableStateOf(ADJUSTS.first()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var showOriginal by remember { mutableStateOf(false) }
    val history = remember { mutableStateListOf<Snapshot>() }

    BackHandler(onBack = onClose)

    LaunchedEffect(uri) {
        busy = "جاري الفتح…"
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    d.isMutableRequired = true
                    val px = info.size.width.toLong() * info.size.height
                    if (px > 12_000_000L) {
                        val f = kotlin.math.sqrt(12_000_000.0 / px)
                        d.setTargetSize((info.size.width * f).toInt(), (info.size.height * f).toInt())
                    }
                }
            }.getOrNull()
        }
        if (loaded == null) { busy = null; toast = "تعذّر فتح الصورة"; return@LaunchedEffect }
        val bm = if (loaded.config != Bitmap.Config.ARGB_8888) loaded.copy(Bitmap.Config.ARGB_8888, true) else loaded
        base = bm
        preview = withContext(Dispatchers.Default) { EditPipeline.scaledCopy(bm, 1440) }
        busy = null
    }
    // Live re-render of the preview (conflated so fast slider drags stay smooth).
    LaunchedEffect(Unit) {
        snapshotFlow { preview to params }.conflate().collect { (pv, pr) ->
            if (pv != null) {
                rendered = withContext(Dispatchers.Default) { runCatching { EditPipeline.render(pv, pr) }.getOrNull() }
            }
        }
    }
    LaunchedEffect(preview) {
        val pv = preview ?: return@LaunchedEffect
        thumbs = withContext(Dispatchers.Default) {
            val small = EditPipeline.scaledCopy(pv, 180)
            PhotoFilter.entries.associateWith { f -> EditPipeline.render(small, EditParams(filter = f)) }
        }
    }
    LaunchedEffect(rendered?.hasAlpha()) {
        val r = rendered ?: return@LaunchedEffect
        checker = if (r.hasAlpha()) withContext(Dispatchers.Default) { EditPipeline.checkerboard(r.width, r.height) } else null
    }
    LaunchedEffect(toast) { if (toast != null) { kotlinx.coroutines.delay(2600); toast = null } }

    fun pushHistory() {
        val b = base ?: return
        val pv = preview ?: return
        history += Snapshot(b, pv, params)
        while (history.size > 3) history.removeAt(0)
    }

    /** Runs an AI tool that replaces the working image. */
    fun runAi(label: String, op: suspend (Bitmap) -> Bitmap?) {
        val b = base ?: return
        if (busy != null) return
        scope.launch {
            busy = label
            try {
                val out = withContext(Dispatchers.Default) { op(b) }
                if (out != null) {
                    pushHistory()
                    base = out
                    preview = withContext(Dispatchers.Default) { EditPipeline.scaledCopy(out, 1440) }
                }
            } catch (t: Throwable) {
                toast = "صار خطأ: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                busy = null
            }
        }
    }

    suspend fun maskOrToast(b: Bitmap): EditPipeline.Mask? {
        val (mask, anyObject) = EditPipeline.subjectMask(b)
        if (mask == null) toast = "ما لكيت شي واضح أفصله عن الخلفية"
        else if (!anyObject) toast = "استخدمت نموذج الأشخاص – نموذج «أي شي» يتنزل تلقائياً عبر خدمات Google"
        return mask
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize()) {
            // ---------------- image
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .backdropSource(glass)
                    .pointerInput(Unit) {
                        detectTapGestures(onPress = { showOriginal = true; tryAwaitRelease(); showOriginal = false })
                    },
                contentAlignment = Alignment.Center,
            ) {
                val shown = if (showOriginal) preview else rendered ?: preview
                checker?.takeIf { !showOriginal }?.let {
                    Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(top = 96.dp, bottom = 8.dp))
                }
                shown?.let {
                    Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(top = 96.dp, bottom = 8.dp))
                }
                if (showOriginal) {
                    GlassTextButton(glass, "الأصل", Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp), active = true) {}
                }
            }
            // ---------------- tools
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                    when (tab) {
                        EditTab.AI -> AiTools(glass) { tool ->
                            when (tool) {
                                0 -> base?.let { b -> params = EditPipeline.autoEnhance(b, params); toast = "✨ تم التحسين التلقائي – عدّل براحتك" }
                                1 -> runAi("فصل الخلفية وتمويهها…") { b -> maskOrToast(b)?.let { EditPipeline.blurBackground(b, it) } }
                                2 -> runAi("إزالة الخلفية…") { b -> maskOrToast(b)?.let { EditPipeline.cutout(b, it, null) } }
                                3 -> runAi("خلفية بيضاء للمنتجات…") { b -> maskOrToast(b)?.let { EditPipeline.cutout(b, it, 0xFFFFFFFF.toInt()) } }
                                4 -> runAi("تفتيح ليلي ذكي…") { b -> Enhance.nightTone(b.copy(Bitmap.Config.ARGB_8888, true)) }
                                5 -> runAi("حدّة فائقة…") { b -> Enhance.sharpen(b.copy(Bitmap.Config.ARGB_8888, true), 0.9f, 1, 2) }
                            }
                        }
                        EditTab.ADJUST -> AdjustTools(glass, params, adjust, { adjust = it }) { params = it }
                        EditTab.FILTERS -> FilterTools(glass, params, thumbs) { params = it }
                        EditTab.CROP -> CropTools(glass, params) { params = it }
                    }
                }
                ModeSelector(glass, EditTab.entries.toList(), tab, { it.label }) { tab = it }
            }
        }

        // ---------------- top bar
        Row(
            Modifier.statusBarsPadding().padding(14.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(glass, Icons.Outlined.ArrowBack, "رجوع", onClick = onClose)
            Spacer(Modifier.width(8.dp))
            if (history.isNotEmpty()) {
                GlassIconButton(glass, Icons.Outlined.Undo, "تراجع") {
                    val s = history.removeAt(history.lastIndex)
                    base = s.base; preview = s.preview; params = s.params
                }
            }
            Spacer(Modifier.weight(1f))
            GlassTextButton(glass, "إعادة ضبط") { params = EditParams() }
            Spacer(Modifier.width(8.dp))
            GlassIconButton(glass, Icons.Outlined.Check, "حفظ", active = true) {
                val b = base ?: return@GlassIconButton
                if (busy != null) return@GlassIconButton
                scope.launch {
                    busy = "حفظ بأعلى دقة…"
                    try {
                        val uriOut = withContext(Dispatchers.Default) {
                            val out = EditPipeline.render(b, params)
                            val r = if (out.hasAlpha()) MediaSaver.savePng(context, out, "ADASA_EDIT") else MediaSaver.saveBitmap(context, out, "ADASA_EDIT")
                            out.recycle()
                            r
                        }
                        onSaved(uriOut)
                    } catch (t: Throwable) {
                        toast = "فشل الحفظ: ${t.message}"
                    } finally {
                        busy = null
                    }
                }
            }
        }

        AnimatedVisibility(busy != null, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) {
            GlassPanel(glass, Modifier.widthIn(max = 300.dp), corner = 22.dp, style = GlassStyles.Dark) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = Accent, strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(busy ?: "", color = Color.White, fontSize = 14.sp)
                }
            }
        }
        AnimatedVisibility(toast != null, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 70.dp), enter = fadeIn(), exit = fadeOut()) {
            GlassPanel(glass, Modifier.padding(horizontal = 20.dp), corner = 20.dp, style = GlassStyles.Dark) {
                Text(toast ?: "", color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun AiTools(glass: com.adasa.camera.glass.Backdrop, onTool: (Int) -> Unit) {
    val tools = listOf(
        Triple("🪄", "تحسين تلقائي", "يحلل الصورة ويضبطها"),
        Triple("📸", "تمويه الخلفية", "بورتريه بعد التصوير"),
        Triple("✂️", "إزالة الخلفية", "أي شي · PNG شفاف"),
        Triple("🛍", "خلفية بيضاء", "صور منتجات"),
        Triple("🌙", "تفتيح ليلي", "للصور المظلمة"),
        Triple("🔍", "حدّة فائقة", "تفاصيل أوضح"),
    )
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        tools.forEachIndexed { i, (emoji, title, sub) ->
            Column(
                Modifier
                    .size(112.dp, 118.dp)
                    .liquidGlass(glass, 22.dp, GlassStyles.Dark)
                    .clip(RoundedCornerShape(22.dp))
                    .clickable { onTool(i) }
                    .padding(12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(emoji, fontSize = 28.sp)
                Column {
                    Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(sub, color = TextSecondary, fontSize = 10.5.sp, maxLines = 2)
                }
            }
        }
    }
}

@Composable
private fun AdjustTools(
    glass: com.adasa.camera.glass.Backdrop,
    params: EditParams,
    selected: Adjust,
    onSelect: (Adjust) -> Unit,
    onChange: (EditParams) -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val v = selected.get(params)
        GlassCapsule(glass, Modifier.padding(horizontal = 16.dp).fillMaxWidth(), style = GlassStyles.Dark, padding = PaddingValues(horizontal = 16.dp, vertical = 2.dp)) {
            Text(selected.label, color = Color.White, fontSize = 12.sp, modifier = Modifier.width(60.dp))
            Slider(
                v, { onChange(selected.set(params, (if (kotlin.math.abs(it) < 0.03f) 0f else it))) },
                valueRange = selected.min..1f, modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Accent, inactiveTrackColor = Color.White.copy(alpha = 0.2f)),
            )
            Text("${(v * 100).roundToInt()}", color = if (v != 0f) Accent else Color.White, fontSize = 12.sp, modifier = Modifier.width(34.dp), textAlign = TextAlign.End)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ADJUSTS.forEach { a ->
                val changed = a.get(params) != 0f
                GlassTextButton(glass, if (changed) "${a.label} •" else a.label, active = a === selected) { onSelect(a) }
            }
        }
    }
}

@Composable
private fun FilterTools(glass: com.adasa.camera.glass.Backdrop, params: EditParams, thumbs: Map<PhotoFilter, Bitmap>, onChange: (EditParams) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (params.filter != PhotoFilter.NONE) {
            GlassCapsule(glass, Modifier.width(260.dp).padding(bottom = 8.dp), style = GlassStyles.Dark, padding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)) {
                Text("الشدة", color = TextSecondary, fontSize = 11.sp)
                Slider(
                    params.filterAmount, { onChange(params.copy(filterAmount = it)) }, modifier = Modifier.weight(1f).height(32.dp),
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Accent, inactiveTrackColor = Color.White.copy(alpha = 0.2f)),
                )
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PhotoFilter.entries.forEach { f ->
                val sel = params.filter == f
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onChange(params.copy(filter = f)) }) {
                    Box(
                        Modifier.size(62.dp, 76.dp).clip(RoundedCornerShape(14.dp))
                            .then(if (sel) Modifier.border(2.dp, Accent, RoundedCornerShape(14.dp)) else Modifier)
                            .background(Color.White.copy(alpha = 0.08f)),
                    ) {
                        thumbs[f]?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(f.label, color = if (sel) Accent else Color.White, fontSize = 10.5.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun CropTools(glass: com.adasa.camera.glass.Backdrop, params: EditParams, onChange: (EditParams) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            GlassIconButton(glass, Icons.Outlined.RotateRight, "تدوير", size = 50.dp) { onChange(params.copy(quarterTurns = (params.quarterTurns + 1) % 4)) }
            GlassIconButton(glass, Icons.Outlined.Flip, "قلب", size = 50.dp, active = params.flip) { onChange(params.copy(flip = !params.flip)) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CropAspect.entries.forEach { a ->
                GlassTextButton(glass, a.label, active = params.aspect == a) { onChange(params.copy(aspect = a)) }
            }
        }
    }
}
