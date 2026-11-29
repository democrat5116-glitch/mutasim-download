package com.iq.agent.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.iq.agent.ai.LlmMessage
import com.iq.agent.ai.LlmRouter
import com.iq.agent.ai.Persona
import com.iq.agent.ai.ReplyParser
import com.iq.agent.ai.Segment
import com.iq.agent.data.ChatMessage
import com.iq.agent.data.Store
import com.iq.agent.voice.Speech
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class AgentController(context: Context) {
    val app: Context = context.applicationContext
    val store = Store(app)
    val speech = Speech(app)
    private val router = LlmRouter { store.providers() }.also { r -> r.onBusy = { p -> toast = "${p.label} زحمة، ثواني وأرجع 🙏" } }
    private val scope = MainScope()

    val messages = mutableStateListOf<ChatMessage>().apply { addAll(store.loadChat()) }
    var streaming by mutableStateOf<String?>(null); private set
    var streamingProvider by mutableStateOf<String?>(null); private set
    var thinking by mutableStateOf(false); private set
    var listening by mutableStateOf(false); private set
    var micLevel by mutableFloatStateOf(0f); private set
    var partialSpeech by mutableStateOf("")
    var recognisedByVoice by mutableStateOf(false)
    var toast by mutableStateOf<String?>(null)
    private var job: Job? = null

    fun send(text: String) {
        val t = text.trim()
        if (t.isEmpty() || thinking) return
        messages += ChatMessage(role = "user", text = t)
        persist()
        respond()
    }

    fun regenerate() {
        if (thinking) return
        if (messages.lastOrNull()?.role == "assistant") messages.removeAt(messages.lastIndex)
        respond()
    }

    private fun respond() {
        thinking = true
        streaming = ""
        job = scope.launch {
            try {
                val system = Persona.systemPrompt(store.userName, store.memories(), store.enabledSkills(), recognisedByVoice)
                val history = messages.filter { !it.error }.takeLast(16).map { LlmMessage(it.role, it.text) }
                val result = router.chat(listOf(LlmMessage("system", system)) + history) { partial, p ->
                    streaming = partial
                    streamingProvider = p.label
                }
                val reply = result.text.trim()
                ReplyParser.parse(reply).filterIsInstance<Segment.Memory>().forEach { store.addMemory(it.fact) }
                messages += ChatMessage(role = "assistant", text = reply, provider = result.provider.label + (result.provider.model.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""))
                if (store.speakReplies) speech.speak(ReplyParser.speakable(reply))
            } catch (e: kotlinx.coroutines.CancellationException) {
                streaming?.takeIf { it.isNotBlank() }?.let { messages += ChatMessage(role = "assistant", text = "$it\n\n_(وكفته)_", provider = streamingProvider) }
            } catch (e: Exception) {
                messages += ChatMessage(role = "assistant", text = "عمي صار خلل بالاتصال 😅\n${e.message}", error = true)
            } finally {
                thinking = false
                streaming = null
                persist()
            }
        }
    }

    fun stop() { job?.cancel() }

    fun newChat() {
        stop()
        messages.clear()
        persist()
    }

    fun startListening() {
        if (listening) { speech.stopListening(); return }
        if (!speech.available) { toast = "خدمة التعرّف على الكلام مو متوفرة بجهازك (تحتاج تطبيق Google)"; return }
        listening = true
        partialSpeech = ""
        speech.listen(
            onPartial = { partialSpeech = it },
            onLevel = { micLevel = it },
            onFinal = { text ->
                listening = false
                micLevel = 0f
                partialSpeech = ""
                if (!text.isNullOrBlank()) send(text) else toast = "ما سمعتك زين، عيدها 🙏"
            },
        )
    }

    private fun persist() = store.saveChat(messages.toList())

    fun release() {
        speech.release()
        scope.cancel()
    }
}
