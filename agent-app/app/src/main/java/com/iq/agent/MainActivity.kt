package com.iq.agent

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.iq.agent.glass.backdropSource
import com.iq.agent.glass.rememberBackdrop
import com.iq.agent.ui.Accent
import com.iq.agent.ui.AgentController
import com.iq.agent.ui.AuroraBackground
import com.iq.agent.ui.ChatScreen
import com.iq.agent.ui.GlassField
import com.iq.agent.ui.GlassTextButton
import com.iq.agent.ui.PreviewScreen
import com.iq.agent.ui.ProjectsScreen
import com.iq.agent.ui.SettingsScreen
import com.iq.agent.ui.SkillsScreen
import com.iq.agent.ui.TextDim
import com.iq.agent.voice.VoiceId
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Color.Black)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { AgentApp() }
            }
        }
    }
}

private sealed interface Route {
    data object Chat : Route
    data object Projects : Route
    data object Skills : Route
    data object Settings : Route
    data class Preview(val html: String, val from: Route) : Route
}

@Composable
private fun AgentApp() {
    val context = LocalContext.current
    val agent = remember { AgentController(context) }
    DisposableEffect(agent) { onDispose { agent.release() } }
    var onboarded by remember { mutableStateOf(agent.store.onboarded) }
    var gateDone by remember { mutableStateOf(agent.store.voicePrint == null) }
    var route by remember { mutableStateOf<Route>(Route.Chat) }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    when {
        !onboarded -> Onboarding(agent) { mic.launch(Manifest.permission.RECORD_AUDIO); agent.store.onboarded = true; onboarded = true }
        !gateDone -> VoiceGate(agent) { gateDone = true }
        else -> when (val r = route) {
            Route.Chat -> ChatScreen(agent, { route = Route.Projects }, { route = Route.Skills }, { route = Route.Settings }) { route = Route.Preview(it, Route.Chat) }
            Route.Projects -> ProjectsScreen(agent, { route = Route.Chat }) { route = Route.Preview(it, Route.Projects) }
            Route.Skills -> SkillsScreen(agent) { route = Route.Chat }
            Route.Settings -> SettingsScreen(agent) { route = Route.Chat }
            is Route.Preview -> PreviewScreen(r.html, agent) { route = r.from }
        }
    }
}

@Composable
private fun Onboarding(agent: AgentController, onDone: () -> Unit) {
    val glass = rememberBackdrop()
    var name by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize()) {
        AuroraBackground(Modifier.fillMaxSize().backdropSource(glass), energy = 0.4f)
        Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Image(painterResource(R.drawable.ic_agent_logo), null, Modifier.size(140.dp))
            Spacer(Modifier.height(18.dp))
            Text("إيجنت", color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Black)
            Text("مساعدك الذكي العراقي 🇮🇶\nيبني، يرسم، يصمم، ويسولف وياك", color = TextDim, fontSize = 15.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(28.dp))
            GlassField(glass, name, { name = it }, "شنو اسمك؟ 😄")
            Spacer(Modifier.height(16.dp))
            GlassTextButton(glass, "يلا نبدي 🚀", active = true, height = 48.dp) {
                agent.store.userName = name
                onDone()
            }
        }
    }
}

@Composable
private fun VoiceGate(agent: AgentController, onDone: () -> Unit) {
    val glass = rememberBackdrop()
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf("اضغط وقول: «هلو إيجنت» 🎙️") }
    var busy by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        AuroraBackground(Modifier.fillMaxSize().backdropSource(glass), energy = if (busy) 1f else 0.2f)
        Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Image(painterResource(R.drawable.ic_agent_logo), null, Modifier.size(120.dp))
            Spacer(Modifier.height(20.dp))
            Text(state, color = Color.White, fontSize = 18.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            GlassTextButton(glass, if (busy) "🔴 أسمعك…" else "🎙️ تعرّف علي", active = true, height = 52.dp) {
                if (busy) return@GlassTextButton
                busy = true
                scope.launch {
                    val emb = runCatching { VoiceId.record(3f) }.getOrNull()?.let { VoiceId.embed(it) }
                    busy = false
                    val print = agent.store.voicePrint
                    if (emb == null || print == null) { state = "ما سمعتك زين، عيدها 🙏"; return@launch }
                    val ok = VoiceId.similarity(emb, print) >= agent.store.voiceThreshold
                    agent.recognisedByVoice = ok
                    val n = agent.store.userName.ifBlank { "حبيبي" }
                    state = if (ok) "هلا بيك يا $n 😍 عرفتك من صوتك!" else "منو انت عمي؟ 🤨 صوتك مو صوت $n… دخلتك كضيف"
                    kotlinx.coroutines.delay(1600)
                    onDone()
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("تخطي", color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(12.dp).clickable(onClick = onDone))
        }
    }
}
