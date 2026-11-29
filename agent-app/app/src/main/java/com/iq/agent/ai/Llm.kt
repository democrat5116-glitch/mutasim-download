package com.iq.agent.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class LlmMessage(val role: String, val content: String)

class LlmException(val code: Int, message: String) : IOException(message)

/** Every free provider we use speaks the OpenAI chat-completions dialect. */
data class Provider(
    val id: String,
    val label: String,
    val baseUrl: String,
    val key: String?,
    var model: String,
    /** Picks a model from the provider's /models list when [model] is blank. */
    val pickModel: ((List<String>) -> String?)? = null,
)

object Providers {
    fun gemini(key: String) = Provider(
        "gemini", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", key, "",
    ) { ids ->
        val clean = ids.map { it.removePrefix("models/") }
            .filter { "gemini" in it && "flash" in it && listOf("lite", "image", "tts", "audio", "live", "embedding", "thinking").none { b -> b in it } }
        clean.filter { "preview" !in it && "exp" !in it }.maxByOrNull { versionOf(it) }
            ?: clean.maxByOrNull { versionOf(it) }
    }

    fun groq(key: String) = Provider("groq", "Groq", "https://api.groq.com/openai/v1", key, "") { ids ->
        listOf("llama-3.3-70b-versatile", "openai/gpt-oss-120b", "moonshotai/kimi-k2-instruct")
            .firstOrNull { it in ids }
            ?: ids.firstOrNull { "70b" in it || "120b" in it }
            ?: ids.firstOrNull { "whisper" !in it && "guard" !in it && "tts" !in it }
    }

    fun openRouter(key: String) = Provider("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", key, "") { ids ->
        val free = ids.filter { it.endsWith(":free") }
        listOf("gemma", "nemotron-3-ultra", "deepseek", "llama", "qwen", "mistral")
            .firstNotNullOfOrNull { pref -> free.firstOrNull { pref in it } } ?: free.firstOrNull()
    }

    /** No key needed – the always-available fallback. */
    fun pollinations() = Provider("pollinations", "Pollinations", "https://text.pollinations.ai/openai", null, "openai")

    private fun versionOf(id: String): Double =
        Regex("(\\d+(?:\\.\\d+)?)").find(id)?.value?.toDoubleOrNull() ?: 0.0
}

object LlmClient {
    private fun open(url: String, key: String?, method: String = "GET"): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 90_000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
            setRequestProperty("User-Agent", "IraqiAgent/1.0 (Android)")
            if (key != null) setRequestProperty("Authorization", "Bearer $key")
            if (url.contains("openrouter.ai")) {
                setRequestProperty("HTTP-Referer", "https://github.com/")
                setRequestProperty("X-Title", "Iraqi Agent")
            }
        }

    private fun chatUrl(p: Provider) =
        if (p.baseUrl.endsWith("/openai") && p.id == "pollinations") p.baseUrl else "${p.baseUrl}/chat/completions"

    suspend fun resolveModel(p: Provider): String = withContext(Dispatchers.IO) {
        if (p.model.isNotBlank() || p.pickModel == null) return@withContext p.model
        val c = open("${p.baseUrl}/models", p.key)
        try {
            if (c.responseCode !in 200..299) throw LlmException(c.responseCode, readError(c))
            val body = c.inputStream.bufferedReader().readText()
            val arr = JSONObject(body).optJSONArray("data") ?: JSONArray()
            val ids = (0 until arr.length()).map { arr.getJSONObject(it).optString("id") }
            p.pickModel.invoke(ids)?.also { p.model = it } ?: throw LlmException(404, "no usable model")
        } finally {
            c.disconnect()
        }
    }

    private fun readError(c: HttpURLConnection): String =
        runCatching { c.errorStream?.bufferedReader()?.readText()?.take(300) }.getOrNull() ?: "HTTP ${c.responseCode}"

    /** Streams the reply; [onDelta] receives the accumulated text so far. Returns the full text. */
    suspend fun chat(
        p: Provider,
        messages: List<LlmMessage>,
        temperature: Double = 0.85,
        onDelta: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val model = resolveModel(p)
        val body = JSONObject().apply {
            put("model", model)
            put("stream", true)
            put("temperature", temperature)
            put("messages", JSONArray().apply {
                messages.forEach { m -> put(JSONObject().put("role", m.role).put("content", m.content)) }
            })
        }
        val c = open(chatUrl(p), p.key, "POST")
        c.doOutput = true
        try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) throw LlmException(code, readError(c))
            val type = c.contentType ?: ""
            val sb = StringBuilder()
            if ("event-stream" in type) {
                c.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data == "[DONE]") break
                        val delta = runCatching {
                            JSONObject(data).getJSONArray("choices").getJSONObject(0)
                                .optJSONObject("delta")?.optString("content", "") ?: ""
                        }.getOrDefault("")
                        if (delta.isNotEmpty() && delta != "null") {
                            sb.append(delta)
                            onDelta(sb.toString())
                        }
                    }
                }
            } else {
                val text = c.inputStream.bufferedReader().readText()
                val content = runCatching {
                    JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
                }.getOrElse { text }
                sb.append(content)
                onDelta(sb.toString())
            }
            currentCoroutineContext().ensureActive()
            if (sb.isBlank()) throw LlmException(204, "empty reply")
            sb.toString()
        } finally {
            c.disconnect()
        }
    }
}

/** Tries each enabled provider in order; moves on when one is rate-limited, down or misbehaving. */
class LlmRouter(private val providers: () -> List<Provider>) {
    data class Result(val text: String, val provider: Provider)

    /** Free tiers throttle bursts (402/429/503): wait and retry a couple of times before moving on. */
    private suspend fun <T> withBusyRetry(p: Provider, block: suspend () -> T): T {
        var wait = 6_000L
        repeat(2) {
            try {
                return block()
            } catch (e: LlmException) {
                if (e.code !in setOf(402, 429, 503)) throw e
                onBusy?.invoke(p)
                kotlinx.coroutines.delay(wait)
                wait *= 2
            }
        }
        return block()
    }

    var onBusy: ((Provider) -> Unit)? = null

    suspend fun chat(messages: List<LlmMessage>, onDelta: (String, Provider) -> Unit): Result {
        val errors = mutableListOf<String>()
        for (p in providers()) {
            try {
                val text = withBusyRetry(p) { LlmClient.chat(p, messages) { onDelta(it, p) } }
                return Result(text, p)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                errors += "${p.label}: ${e.message?.take(120)}"
                if (e is LlmException && (e.code == 400 || e.code == 404) && p.pickModel != null) p.model = "" // re-pick next time
            }
        }
        throw IOException("كل الخدمات فشلت:\n" + errors.joinToString("\n"))
    }
}
