package com.iq.agent.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.iq.agent.R
import com.iq.agent.ai.ImageGen
import com.iq.agent.ai.PhoneActions
import com.iq.agent.ai.ReplyParser
import com.iq.agent.ai.Segment
import com.iq.agent.data.ChatMessage
import com.iq.agent.glass.Backdrop
import com.iq.agent.glass.GlassStyles
import com.iq.agent.glass.backdropSource
import com.iq.agent.glass.liquidGlass
import com.iq.agent.glass.rememberBackdrop
import kotlinx.coroutines.launch

private val SUGGESTIONS = listOf(
    "🌐 سويلي موقع لمطعم مشاوي ببغداد",
    "🎨 ارسملي أسد بستايل سايبربنك",
    "📣 صمملي إعلان لمحل عطور",
    "🎮 سويلي لعبة سيارات تنلعب باللمس",
    "🔦 شغّل الكشاف",
    "⏰ صحيني الساعة 7 الصبح",
)

@Composable
fun ChatScreen(
    agent: AgentController,
    onOpenProjects: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenSettings: () -> Unit,
    onPreview: (String) -> Unit,
) {
    val glass = rememberBackdrop()
    val list = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    val count = agent.messages.size + (if (agent.streaming != null) 1 else 0)

    LaunchedEffect(count, agent.streaming?.length?.div(200)) {
        if (count > 0) list.animateScrollToItem(count - 1)
    }
    LaunchedEffect(agent.toast) { if (agent.toast != null) { kotlinx.coroutines.delay(2800); agent.toast = null } }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground(Modifier.fillMaxSize().backdropSource(glass), energy = if (agent.thinking || agent.listening) 1f else 0f)

        Column(Modifier.fillMaxSize().imePadding()) {
            // ---------- top bar
            Row(
                Modifier.statusBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassPanel(glass, corner = 22.dp, padding = 6.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.ic_agent_logo), null, Modifier.size(32.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.padding(end = 8.dp)) {
                            Text("إيجنت", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Black)
                            Text(
                                when {
                                    agent.listening -> "يسمعك… 🎙️"
                                    agent.thinking -> "يفكّر" + (agent.streamingProvider?.let { " · $it" } ?: "…")
                                    agent.recognisedByVoice && agent.store.userName.isNotBlank() -> "هلا ${agent.store.userName} 💚"
                                    else -> "مساعدك العراقي"
                                },
                                color = TextDim, fontSize = 10.5.sp,
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                GlassIconButton(glass, Icons.Outlined.FolderOpen, "مشاريعي", onClick = onOpenProjects)
                Spacer(Modifier.width(6.dp))
                GlassIconButton(glass, Icons.Outlined.Extension, "السكيلات", onClick = onOpenSkills)
                Spacer(Modifier.width(6.dp))
                GlassIconButton(glass, Icons.Outlined.Settings, "الإعدادات", onClick = onOpenSettings)
            }

            // ---------- messages
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (agent.messages.isEmpty() && agent.streaming == null) {
                    EmptyState(glass, agent.store.userName) { agent.send(it.drop(2).trim()) }
                } else {
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(agent.messages, key = { it.id }) { m -> MessageBubble(m, glass, agent, onPreview) }
                        agent.streaming?.let { s ->
                            item(key = "streaming") {
                                MessageBubble(ChatMessage(id = "s", role = "assistant", text = s, provider = agent.streamingProvider), glass, agent, onPreview, live = true)
                            }
                        }
                    }
                }
            }

            // ---------- input bar
            InputBar(glass, agent, input, { input = it }) {
                agent.send(input); input = ""
            }
        }

        AnimatedVisibility(agent.listening, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            ListeningOverlay(glass, agent)
        }
        AnimatedVisibility(agent.toast != null, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 70.dp), enter = fadeIn(), exit = fadeOut()) {
            GlassPanel(glass, Modifier.padding(horizontal = 24.dp), corner = 20.dp, style = GlassStyles.Dark) {
                Text(agent.toast ?: "", color = Color.White, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun EmptyState(glass: Backdrop, name: String, onPick: (String) -> Unit) {
    val pulse by rememberInfiniteTransition(label = "p").animateFloat(0.94f, 1.06f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "s")
    Column(
        Modifier.fillMaxSize().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(painterResource(R.drawable.ic_agent_logo), null, Modifier.size(120.dp).scale(pulse))
        Spacer(Modifier.height(14.dp))
        Text(if (name.isBlank()) "هلا والله! 👋" else "هلا بيك يا $name 👋", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black)
        Text("شتريد نسوي اليوم؟ مواقع، صور، إعلانات، ألعاب… أو بس سولف وياي 😄", color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp, bottom = 20.dp))
        SUGGESTIONS.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                row.forEach { s ->
                    GlassPanel(glass, Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).clickable { onPick(s) }, corner = 18.dp, padding = 12.dp) {
                        Text(s, color = Color.White, fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(m: ChatMessage, glass: Backdrop, agent: AgentController, onPreview: (String) -> Unit, live: Boolean = false) {
    val mine = m.role == "user"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        if (mine) {
            Box(
                Modifier.widthIn(max = 300.dp)
                    .liquidGlass(glass, 22.dp, GlassStyles.Selected)
                    .background(Brush.linearGradient(listOf(Accent2.copy(alpha = 0.35f), Accent.copy(alpha = 0.18f))), RoundedCornerShape(22.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) { Text(m.text, color = Color.White, fontSize = 15.sp) }
        } else {
            Column(
                Modifier.widthIn(max = 340.dp).liquidGlass(glass, 22.dp, GlassStyles.Dark).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val segments = remember(m.text) { ReplyParser.parse(m.text) }
                if (segments.isEmpty() && live) TypingDots()
                segments.forEach { seg ->
                    when (seg) {
                        is Segment.Text -> Text(richText(seg.text), color = if (m.error) Color(0xFFFF8A80) else Color.White, fontSize = 15.sp, lineHeight = 22.sp)
                        is Segment.Code -> if (seg.lang == "html" || seg.code.trimStart().startsWith("<!DOCTYPE", true) || seg.code.trimStart().startsWith("<html", true))
                            ProjectCard(seg, agent, onPreview) else CodeCard(seg)
                        is Segment.Image -> GeneratedImage(seg, agent, live)
                        is Segment.Action -> if (!live) ActionChip(seg, agent)
                        is Segment.Memory -> Text("🧠 حفظتها: ${seg.fact}", color = Accent, fontSize = 11.5.sp)
                    }
                }
                if (!live && m.provider != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(m.provider, color = Color.White.copy(alpha = 0.35f), fontSize = 9.5.sp, modifier = Modifier.weight(1f))
                        if (agent.messages.lastOrNull()?.id == m.id) {
                            Icon(Icons.Outlined.Refresh, "إعادة", tint = TextDim, modifier = Modifier.size(18.dp).clickable { agent.regenerate() })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TypingDots() {
    val t by rememberInfiniteTransition(label = "d").animateFloat(0f, 3f, infiniteRepeatable(tween(900)), label = "t")
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(3) { i ->
            Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White.copy(alpha = if (t.toInt() == i) 0.95f else 0.35f)))
        }
    }
}

@Composable
private fun ProjectCard(seg: Segment.Code, agent: AgentController, onPreview: (String) -> Unit) {
    val title = remember(seg.code) { Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE).find(seg.code)?.groupValues?.get(1) ?: "مشروع جديد" }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF1B2A4A), Color(0xFF2A1748))))
            .border(1.dp, Accent.copy(alpha = 0.4f), RoundedCornerShape(18.dp)).padding(14.dp),
    ) {
        Text("🚀 $title", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text(if (seg.complete) "${seg.code.lines().size} سطر · جاهز للتشغيل" else "يكتب الكود… ${seg.code.lines().size} سطر", color = TextDim, fontSize = 11.5.sp)
        if (seg.complete) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.clip(CircleShape).background(Accent).clickable {
                        agent.store.saveProject(seg.code, title)
                        onPreview(seg.code)
                    }.padding(horizontal = 18.dp, vertical = 8.dp),
                ) { Text("▶ تشغيل", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                Box(
                    Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable {
                        agent.store.saveProject(seg.code, title); agent.toast = "انحفظ بمشاريعي 📁"
                    }.padding(horizontal = 16.dp, vertical = 8.dp),
                ) { Text("حفظ", color = Color.White, fontSize = 13.sp) }
                Box(
                    Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable {
                        copy(agent.app, seg.code); agent.toast = "انسخ الكود 📋"
                    }.padding(horizontal = 16.dp, vertical = 8.dp),
                ) { Text("نسخ", color = Color.White, fontSize = 13.sp) }
            }
        }
    }
}

@Composable
private fun CodeCard(seg: Segment.Code) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.45f))) {
        Row(Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.06f)).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(seg.lang.ifBlank { "code" }, color = TextDim, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Icon(Icons.Outlined.ContentCopy, "نسخ", tint = TextDim, modifier = Modifier.size(16.dp).clickable { copy(context, seg.code) })
        }
        Text(
            seg.code, color = Color(0xFFE6EDF3), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp,
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(12.dp),
            softWrap = false,
        )
    }
}

@Composable
private fun GeneratedImage(seg: Segment.Image, agent: AgentController, live: Boolean) {
    val url = remember(seg) { ImageGen.url(seg.prompt, seg.width, seg.height, seg.seed) }
    val scope = rememberCoroutineScope()
    val bmp by produceState<Bitmap?>(null, url, live) {
        if (!live) value = RemoteImages.load(url, agent.app.cacheDir)
    }
    Column {
        Box(
            Modifier.fillMaxWidth().aspectRatio(seg.width.toFloat() / seg.height).clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center,
        ) {
            val b = bmp
            if (b != null) Image(b.asImageBitmap(), seg.prompt, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                Text("🎨 يرسم…", color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
        bmp?.let { b ->
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable {
                    scope.launch { agent.store.saveImageToGallery(b); agent.toast = "انحفظت بالمعرض (Pictures/Agent) 🖼️" }
                }.padding(horizontal = 14.dp, vertical = 7.dp)) { Text("⬇ حفظ", color = Color.White, fontSize = 12.5.sp) }
                Box(Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable {
                    val uri = agent.store.saveImageToGallery(b)
                    if (uri != null) agent.app.startActivity(
                        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "مشاركة")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.padding(horizontal = 14.dp, vertical = 7.dp)) { Text("↗ مشاركة", color = Color.White, fontSize = 12.5.sp) }
            }
        }
    }
}

@Composable
private fun ActionChip(seg: Segment.Action, agent: AgentController) {
    var status by remember(seg) { mutableStateOf<String?>(null) }
    Row(
        Modifier.clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Accent.copy(alpha = 0.35f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(PhoneActions.describe(seg), color = Color.White, fontSize = 13.5.sp, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(10.dp))
        if (status == null) {
            Box(Modifier.clip(CircleShape).background(Accent).clickable { status = PhoneActions.run(agent.app, seg) }.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Text("نفّذ", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
        } else {
            Text(status!!, color = Accent, fontSize = 12.sp)
        }
    }
}

@Composable
private fun InputBar(glass: Backdrop, agent: AgentController, text: String, onText: (String) -> Unit, onSend: () -> Unit) {
    Row(
        Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth()
            .liquidGlass(glass, 28.dp, GlassStyles.Regular).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        GlassIconButton(null, Icons.Outlined.AutoAwesome, "محادثة جديدة", size = 42.dp, style = GlassStyles.Clear) { agent.newChat() }
        Box(Modifier.weight(1f).heightIn(min = 42.dp).padding(horizontal = 8.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) Text("اكتب لإيجنت أو اضغط المايك…", color = Color.White.copy(alpha = 0.45f), fontSize = 15.sp)
            BasicTextField(
                text, onText, textStyle = TextStyle(color = Color.White, fontSize = 15.sp), cursorBrush = SolidColor(Accent),
                maxLines = 6, modifier = Modifier.fillMaxWidth(),
            )
        }
        when {
            agent.thinking -> GlassIconButton(null, Icons.Outlined.Stop, "إيقاف", size = 42.dp, active = true) { agent.stop() }
            text.isNotBlank() -> Box(
                Modifier.size(42.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Accent, Accent2))).clickable(onClick = onSend),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.ArrowUpward, "إرسال", tint = Color.Black) }
            else -> GlassIconButton(null, Icons.Outlined.Mic, "تكلم", size = 42.dp, active = agent.listening) { agent.startListening() }
        }
    }
}

@Composable
private fun ListeningOverlay(glass: Backdrop, agent: AgentController) {
    val pulse by rememberInfiniteTransition(label = "l").animateFloat(1f, 1.12f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "s")
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).clickable { agent.startListening() }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(150.dp).scale(pulse * (1f + agent.micLevel * 0.35f)).liquidGlass(glass, null, GlassStyles.Clear)
                    .background(Brush.radialGradient(listOf(Accent.copy(alpha = 0.55f), Accent2.copy(alpha = 0.25f), Color.Transparent)), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Mic, null, tint = Color.White, modifier = Modifier.size(54.dp)) }
            Spacer(Modifier.height(24.dp))
            Text(agent.partialSpeech.ifBlank { "احجي… أنا أسمعك 👂" }, color = Color.White, fontSize = 18.sp, modifier = Modifier.padding(horizontal = 32.dp))
            Text("اضغط بأي مكان حتى توكف", color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

private fun copy(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("code", text))
}
