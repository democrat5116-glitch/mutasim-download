package com.iq.agent.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.iq.agent.ai.LlmClient
import com.iq.agent.ai.LlmMessage
import com.iq.agent.ai.Skill
import com.iq.agent.glass.Backdrop
import com.iq.agent.glass.GlassStyles
import com.iq.agent.glass.backdropSource
import com.iq.agent.glass.liquidGlass
import com.iq.agent.glass.rememberBackdrop
import com.iq.agent.voice.VoiceId
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

// ------------------------------------------------------------------ shared scaffold

@Composable
fun GlassScaffold(title: String, onBack: () -> Unit, actions: @Composable (Backdrop) -> Unit = {}, content: @Composable BoxScope.(Backdrop) -> Unit) {
    val glass = rememberBackdrop()
    BackHandler(onBack = onBack)
    Box(Modifier.fillMaxSize()) {
        AuroraBackground(Modifier.fillMaxSize().backdropSource(glass))
        Column(Modifier.fillMaxSize().imePadding()) {
            Row(Modifier.statusBarsPadding().padding(14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                GlassIconButton(glass, Icons.Outlined.ArrowBack, "رجوع", onClick = onBack)
                Spacer(Modifier.width(10.dp))
                GlassPanel(glass, corner = 20.dp, padding = 10.dp) { Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.weight(1f))
                actions(glass)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { content(glass) }
        }
    }
}

@Composable
fun GlassField(glass: Backdrop, value: String, onChange: (String) -> Unit, hint: String, singleLine: Boolean = true, password: Boolean = false) {
    Box(Modifier.fillMaxWidth().liquidGlass(glass, 16.dp, GlassStyles.Dark).padding(horizontal = 14.dp, vertical = 12.dp)) {
        if (value.isEmpty()) Text(hint, color = Color.White.copy(alpha = 0.4f), fontSize = 14.sp)
        BasicTextField(
            value, onChange, singleLine = singleLine, textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
            cursorBrush = SolidColor(Accent), modifier = Modifier.fillMaxWidth().then(if (!singleLine) Modifier.heightIn(min = 90.dp) else Modifier),
            visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        )
    }
}

// ------------------------------------------------------------------ live preview of a generated site / game / ad

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PreviewScreen(html: String, agent: AgentController, onBack: () -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    GlassScaffold("المعاينة", onBack, actions = { glass ->
        GlassIconButton(glass, Icons.Outlined.Refresh, "إعادة") { reload++ }
        Spacer(Modifier.width(6.dp))
        GlassIconButton(glass, Icons.Outlined.Image, "حفظ كصورة") {
            val w = web ?: return@GlassIconButton
            val bmp = Bitmap.createBitmap(w.width.coerceAtLeast(1), w.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            w.draw(Canvas(bmp))
            agent.store.saveImageToGallery(bmp, "AGENT_AD")
            agent.toast = "انحفظت صورة بالمعرض 🖼️"
        }
        Spacer(Modifier.width(6.dp))
        GlassIconButton(glass, Icons.Outlined.Share, "مشاركة") {
            val p = agent.store.saveProject(html, null)
            shareFile(agent, p.file, "text/html")
        }
    }) {
        Box(Modifier.fillMaxSize().padding(horizontal = 8.dp).padding(bottom = 8.dp).navigationBarsPadding().clip(RoundedCornerShape(22.dp)).background(Color.White)) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        webViewClient = WebViewClient()
                        webChromeClient = WebChromeClient()
                        web = this
                    }
                },
                update = { v ->
                    @Suppress("UNUSED_VARIABLE") val r = reload
                    v.loadDataWithBaseURL("https://agent.local/", html, "text/html", "utf-8", null)
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

fun shareFile(agent: AgentController, file: File, mime: String) {
    val uri: Uri = FileProvider.getUriForFile(agent.app, agent.app.packageName + ".files", file)
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    agent.app.startActivity(Intent.createChooser(send, "مشاركة").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

// ------------------------------------------------------------------ projects

@Composable
fun ProjectsScreen(agent: AgentController, onBack: () -> Unit, onOpen: (String) -> Unit) {
    var version by remember { mutableIntStateOf(0) }
    val projects = remember(version) { agent.store.projects() }
    GlassScaffold("مشاريعي 📁", onBack) { glass ->
        if (projects.isEmpty()) {
            Text("ماكو مشاريع بعد – اطلب من إيجنت يسويلك موقع أو لعبة أو إعلان 🚀", color = TextDim, modifier = Modifier.align(Alignment.Center).padding(32.dp))
        }
        LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(projects, key = { it.file.name }) { p ->
                GlassPanel(glass, Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { onOpen(p.file.readText()) }, corner = 20.dp, style = GlassStyles.Dark) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("🚀", fontSize = 26.sp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                            Text(android.text.format.DateFormat.format("yyyy/MM/dd  HH:mm", p.modified).toString(), color = TextDim, fontSize = 11.sp)
                        }
                        GlassIconButton(null, Icons.Outlined.Share, "مشاركة", size = 38.dp, style = GlassStyles.Clear) { shareFile(agent, p.file, "text/html") }
                        GlassIconButton(null, Icons.Outlined.Delete, "حذف", size = 38.dp, style = GlassStyles.Clear, tint = Color(0xFFFF6B6B)) { p.file.delete(); version++ }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ skills

@Composable
fun SkillsScreen(agent: AgentController, onBack: () -> Unit) {
    var version by remember { mutableIntStateOf(0) }
    val skills = remember(version) { agent.store.allSkills() }
    val off = remember(version) { agent.store.disabledSkills() }
    var adding by remember { mutableStateOf(false) }
    GlassScaffold("السكيلات 🧩", onBack, actions = { glass -> GlassTextButton(glass, "+ سكيل جديد", active = true) { adding = true } }) { glass ->
        LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("كل سكيل يعلّم إيجنت خبرة جديدة. طفّي اللي ما تحتاجه حتى يصير أسرع وأدق.", color = TextDim, fontSize = 12.5.sp, modifier = Modifier.padding(bottom = 4.dp))
            }
            if (adding) item { NewSkillCard(glass, onCancel = { adding = false }) { agent.store.saveCustomSkill(it); adding = false; version++ } }
            items(skills, key = { it.id }) { s ->
                GlassPanel(glass, Modifier.fillMaxWidth(), corner = 20.dp, style = GlassStyles.Dark) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.emoji, fontSize = 26.sp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.name + if (s.custom) "  · خاص بيك" else "", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(s.description, color = TextDim, fontSize = 11.5.sp)
                        }
                        if (s.custom) GlassIconButton(null, Icons.Outlined.Delete, "حذف", size = 34.dp, style = GlassStyles.Clear, tint = Color(0xFFFF6B6B)) {
                            agent.store.deleteCustomSkill(s.id); version++
                        }
                        Switch(
                            s.id !in off, { agent.store.setSkillEnabled(s.id, it); version++ },
                            colors = SwitchDefaults.colors(checkedTrackColor = Accent, checkedThumbColor = Color.Black, uncheckedTrackColor = Color.White.copy(alpha = 0.15f)),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NewSkillCard(glass: Backdrop, onCancel: () -> Unit, onSave: (Skill) -> Unit) {
    var emoji by remember { mutableStateOf("🧩") }
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var ins by remember { mutableStateOf("") }
    GlassPanel(glass, Modifier.fillMaxWidth(), corner = 22.dp, style = GlassStyles.Selected) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("سكيل جديد", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.width(70.dp)) { GlassField(glass, emoji, { emoji = it.take(4) }, "🧩") }
                Box(Modifier.weight(1f)) { GlassField(glass, name, { name = it }, "اسم السكيل (مثلاً: مصمم شعارات)") }
            }
            GlassField(glass, desc, { desc = it }, "وصف قصير")
            GlassField(glass, ins, { ins = it }, "التعليمات: شنو لازم إيجنت يسوي وشلون… (كل ما تكون مفصّلة أحسن)", singleLine = false)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassTextButton(glass, "حفظ", active = true) {
                    if (name.isNotBlank() && ins.isNotBlank()) onSave(Skill("c_" + UUID.randomUUID(), emoji.ifBlank { "🧩" }, name, desc, ins, custom = true))
                }
                GlassTextButton(glass, "إلغاء", onClick = onCancel)
            }
        }
    }
}

// ------------------------------------------------------------------ settings

@Composable
fun SettingsScreen(agent: AgentController, onBack: () -> Unit) {
    val s = agent.store
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(s.userName) }
    var gemini by remember { mutableStateOf(s.geminiKey) }
    var groq by remember { mutableStateOf(s.groqKey) }
    var openrouter by remember { mutableStateOf(s.openRouterKey) }
    var speak by remember { mutableStateOf(s.speakReplies) }
    var test by remember { mutableStateOf<String?>(null) }
    var memVersion by remember { mutableIntStateOf(0) }
    val memories = remember(memVersion) { s.memories() }
    fun saveAll() { s.userName = name; s.geminiKey = gemini; s.groqKey = groq; s.openRouterKey = openrouter }

    GlassScaffold("الإعدادات ⚙️", { saveAll(); onBack() }) { glass ->
        LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Section(glass, "👤 أنت") {
                    GlassField(glass, name, { name = it }, "اسمك (حتى إيجنت يناديك بيه)")
                }
            }
            item { VoiceSection(glass, agent) }
            item {
                Section(glass, "🧠 مخ إيجنت (كلها مجانية)") {
                    Text(
                        "إيجنت يشتغل هسة على Pollinations بدون مفتاح. ضيف مفاتيح مجانية حتى يصير أقوى وأسرع – إذا وحدة خلص حدها ينتقل للي بعدها تلقائياً.",
                        color = TextDim, fontSize = 12.sp,
                    )
                    KeyRow(glass, agent, "Google Gemini (الأقوى)", gemini, { gemini = it }, "https://aistudio.google.com/apikey")
                    KeyRow(glass, agent, "Groq (الأسرع)", groq, { groq = it }, "https://console.groq.com/keys")
                    KeyRow(glass, agent, "OpenRouter (موديلات :free)", openrouter, { openrouter = it }, "https://openrouter.ai/keys")
                    Text("⚠️ الخطط المجانية ممكن تستخدم المحادثات لتحسين موديلاتها – لا تكتب أسرار.", color = Color(0xFFFFD27A), fontSize = 11.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlassTextButton(glass, "🧪 اختبر الاتصال", active = true) {
                            saveAll()
                            test = "يختبر…"
                            scope.launch {
                                val lines = mutableListOf<String>()
                                for (p in s.providers()) {
                                    lines += try {
                                        kotlinx.coroutines.withTimeout(40_000) { LlmClient.chat(p, listOf(LlmMessage("user", "رد بكلمة وحدة: هلا"))) {} }
                                        "✅ ${p.label} (${p.model})"
                                    } catch (e: Exception) { "❌ ${p.label}: ${e.message?.take(80)}" }
                                    test = lines.joinToString("\n")
                                }
                            }
                        }
                    }
                    test?.let { Text(it, color = Color.White, fontSize = 12.sp) }
                }
            }
            item {
                Section(glass, "🔊 الصوت") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("إيجنت يقرا ردوده بصوت", color = Color.White, fontSize = 14.sp)
                            Text("يستخدم محرك الصوت العربي بجهازك", color = TextDim, fontSize = 11.sp)
                        }
                        Switch(speak, { speak = it; s.speakReplies = it }, colors = SwitchDefaults.colors(checkedTrackColor = Accent, checkedThumbColor = Color.Black))
                    }
                }
            }
            item {
                Section(glass, "💾 ذاكرة إيجنت عنك") {
                    if (memories.isEmpty()) Text("بعده ما يعرف شي عنك – احجيله عن نفسك 😄", color = TextDim, fontSize = 12.sp)
                    memories.forEachIndexed { i, m ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("• $m", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text("✕", color = Color(0xFFFF6B6B), modifier = Modifier.clickable { s.setMemories(memories.filterIndexed { j, _ -> j != i }); memVersion++ }.padding(8.dp))
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(40.dp)) }
        }
    }
}

@Composable
private fun Section(glass: Backdrop, title: String, content: @Composable () -> Unit) {
    GlassPanel(glass, Modifier.fillMaxWidth(), corner = 22.dp, style = GlassStyles.Dark, padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            content()
        }
    }
}

@Composable
private fun KeyRow(glass: Backdrop, agent: AgentController, label: String, value: String, onChange: (String) -> Unit, link: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("جيب مفتاح مجاني ↗", color = Accent, fontSize = 11.5.sp, modifier = Modifier.clickable {
                agent.app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
        }
        GlassField(glass, value, onChange, "الصق المفتاح هنا", password = true)
    }
}

@Composable
private fun VoiceSection(glass: Backdrop, agent: AgentController) {
    val s = agent.store
    val scope = rememberCoroutineScope()
    var samples by remember { mutableStateOf(listOf<FloatArray>()) }
    var status by remember { mutableStateOf(if (s.voicePrint != null) "✅ بصمة صوتك محفوظة" else "بعده ما سجّلت صوتك") }
    var recording by remember { mutableStateOf(false) }
    Section(glass, "🎙️ بصمة الصوت") {
        Text("سجّل صوتك 3 مرات (كل مرة 3 ثواني، احجي جملة طبيعية). بعدها إيجنت يتعرّف عليك من نبرة صوتك ويرحّب بيك. ملاحظة: هذا للتعارف والمزاح، مو قفل أمان.", color = TextDim, fontSize = 12.sp)
        Text(status, color = Color.White, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassTextButton(glass, if (recording) "🔴 يسجّل…" else "🎙️ تسجيل ${samples.size + 1}/3", active = true) {
                if (recording) return@GlassTextButton
                recording = true
                scope.launch {
                    val pcm = runCatching { VoiceId.record(3f) }.getOrNull()
                    recording = false
                    val emb = pcm?.let { VoiceId.embed(it) }
                    if (emb == null) { status = "ما سمعت كلام كافي – احجي أعلى شوية 🙏"; return@launch }
                    samples = samples + emb
                    if (samples.size >= 3) {
                        val (print, thr) = VoiceId.enroll(samples)
                        s.voicePrint = print; s.voiceThreshold = thr
                        samples = emptyList()
                        status = "✅ حفظت بصمة صوتك! جرّب «تحقق»"
                    } else status = "تمام ✅ باقي ${3 - samples.size}"
                }
            }
            if (s.voicePrint != null) GlassTextButton(glass, "🔍 تحقق") {
                if (recording) return@GlassTextButton
                recording = true
                scope.launch {
                    val emb = runCatching { VoiceId.record(3f) }.getOrNull()?.let { VoiceId.embed(it) }
                    recording = false
                    val p = s.voicePrint
                    status = if (emb == null || p == null) "ما سمعت زين 🙏" else {
                        val sim = VoiceId.similarity(emb, p)
                        if (sim >= s.voiceThreshold) { agent.recognisedByVoice = true; "😍 هذا انت! (تشابه ${(sim * 100).toInt()}٪)" }
                        else "🤨 منو هذا؟ مو صوتك (تشابه ${(sim * 100).toInt()}٪)"
                    }
                }
            }
        }
    }
}
