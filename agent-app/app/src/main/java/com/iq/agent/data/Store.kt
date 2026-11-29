package com.iq.agent.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.iq.agent.ai.Provider
import com.iq.agent.ai.Providers
import com.iq.agent.ai.Skill
import com.iq.agent.ai.Skills
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String,
    val text: String,
    val provider: String? = null,
    val time: Long = System.currentTimeMillis(),
    val error: Boolean = false,
)

data class Project(val file: File, val title: String, val modified: Long)

class Store(private val context: Context) {
    private val prefs = context.getSharedPreferences("agent", Context.MODE_PRIVATE)
    private val chatFile = File(context.filesDir, "chat.json")
    val projectsDir = File(context.filesDir, "projects").apply { mkdirs() }

    var userName: String
        get() = prefs.getString("name", "") ?: ""
        set(v) = prefs.edit().putString("name", v.trim()).apply()

    var geminiKey: String
        get() = prefs.getString("gemini", "") ?: ""
        set(v) = prefs.edit().putString("gemini", v.trim()).apply()
    var groqKey: String
        get() = prefs.getString("groq", "") ?: ""
        set(v) = prefs.edit().putString("groq", v.trim()).apply()
    var openRouterKey: String
        get() = prefs.getString("openrouter", "") ?: ""
        set(v) = prefs.edit().putString("openrouter", v.trim()).apply()

    var speakReplies: Boolean
        get() = prefs.getBoolean("speak", false)
        set(v) = prefs.edit().putBoolean("speak", v).apply()

    var onboarded: Boolean
        get() = prefs.getBoolean("onboarded", false)
        set(v) = prefs.edit().putBoolean("onboarded", v).apply()

    private val providerCache = mutableMapOf<String, Provider>()

    /** Enabled providers in priority order (models are cached per key). */
    fun providers(): List<Provider> = buildList {
        fun cached(id: String, key: String, make: (String) -> Provider): Provider =
            providerCache.getOrPut("$id:$key") { make(key) }
        if (geminiKey.isNotBlank()) add(cached("gemini", geminiKey, Providers::gemini))
        if (groqKey.isNotBlank()) add(cached("groq", groqKey, Providers::groq))
        if (openRouterKey.isNotBlank()) add(cached("openrouter", openRouterKey, Providers::openRouter))
        add(providerCache.getOrPut("pollinations") { Providers.pollinations() })
    }

    // ---------------- memories
    fun memories(): List<String> = runCatching {
        val a = JSONArray(prefs.getString("memories", "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    fun addMemory(fact: String) {
        val list = memories().toMutableList()
        if (list.none { it.equals(fact, true) }) list += fact
        prefs.edit().putString("memories", JSONArray(list.takeLast(60)).toString()).apply()
    }

    fun setMemories(list: List<String>) = prefs.edit().putString("memories", JSONArray(list).toString()).apply()

    // ---------------- skills
    fun disabledSkills(): Set<String> = prefs.getStringSet("skills_off", emptySet()) ?: emptySet()
    fun setSkillEnabled(id: String, on: Boolean) {
        val s = disabledSkills().toMutableSet()
        if (on) s.remove(id) else s.add(id)
        prefs.edit().putStringSet("skills_off", s).apply()
    }

    fun customSkills(): List<Skill> = runCatching {
        val a = JSONArray(prefs.getString("custom_skills", "[]"))
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Skill(o.getString("id"), o.optString("emoji", "🧩"), o.getString("name"), o.optString("desc"), o.getString("ins"), custom = true)
        }
    }.getOrDefault(emptyList())

    fun saveCustomSkill(s: Skill) {
        val list = customSkills().filter { it.id != s.id } + s
        prefs.edit().putString("custom_skills", JSONArray(list.map {
            JSONObject().put("id", it.id).put("emoji", it.emoji).put("name", it.name).put("desc", it.description).put("ins", it.instructions)
        }).toString()).apply()
    }

    fun deleteCustomSkill(id: String) {
        val list = customSkills().filter { it.id != id }
        prefs.edit().putString("custom_skills", JSONArray(list.map {
            JSONObject().put("id", it.id).put("emoji", it.emoji).put("name", it.name).put("desc", it.description).put("ins", it.instructions)
        }).toString()).apply()
    }

    fun allSkills(): List<Skill> = Skills.builtIn + customSkills()
    fun enabledSkills(): List<Skill> = disabledSkills().let { off -> allSkills().filter { it.id !in off } }

    // ---------------- chat
    fun loadChat(): List<ChatMessage> = runCatching {
        val a = JSONArray(chatFile.readText())
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            ChatMessage(o.getString("id"), o.getString("role"), o.getString("text"), o.optString("provider").ifBlank { null }, o.optLong("time"), o.optBoolean("error"))
        }
    }.getOrDefault(emptyList())

    fun saveChat(list: List<ChatMessage>) {
        val a = JSONArray()
        list.takeLast(300).forEach {
            a.put(JSONObject().put("id", it.id).put("role", it.role).put("text", it.text).put("provider", it.provider ?: "").put("time", it.time).put("error", it.error))
        }
        runCatching { chatFile.writeText(a.toString()) }
    }

    // ---------------- projects (generated sites / games / ads)
    fun saveProject(html: String, titleHint: String?): Project {
        val title = Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotBlank() } ?: titleHint ?: "مشروع"
        val existing = projectsDir.listFiles()?.firstOrNull { it.readText().hashCode() == html.hashCode() }
        val f = existing ?: File(projectsDir, SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + "_" +
            title.replace(Regex("[^\\p{L}\\p{N}]+"), "_").take(40) + ".html").also { it.writeText(html) }
        return Project(f, title, f.lastModified())
    }

    fun projects(): List<Project> = (projectsDir.listFiles() ?: emptyArray())
        .filter { it.extension == "html" }
        .map { f ->
            val t = Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE).find(f.readText().take(4000))?.groupValues?.get(1)
            Project(f, t?.takeIf { it.isNotBlank() } ?: f.nameWithoutExtension.substringAfter('_').replace('_', ' '), f.lastModified())
        }
        .sortedByDescending { it.modified }

    fun saveImageToGallery(bmp: Bitmap, prefix: String = "AGENT"): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, prefix + "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".png")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Agent")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        context.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return uri
    }

    // ---------------- voice print
    var voicePrint: FloatArray?
        get() = prefs.getString("voiceprint", null)?.split(",")?.mapNotNull { it.toFloatOrNull() }?.toFloatArray()?.takeIf { it.isNotEmpty() }
        set(v) = prefs.edit().putString("voiceprint", v?.joinToString(",")).apply()
    var voiceThreshold: Float
        get() = prefs.getFloat("voice_thr", 0.9f)
        set(v) = prefs.edit().putFloat("voice_thr", v).apply()
}
