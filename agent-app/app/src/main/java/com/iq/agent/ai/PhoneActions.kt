package com.iq.agent.ai

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings

object PhoneActions {
    /** Human description shown on the confirm chip. */
    fun describe(a: Segment.Action): String {
        val x = a.args
        return when (a.kind) {
            "open_app" -> "📲 افتح ${x.getOrNull(0)}"
            "alarm" -> "⏰ منبه ${x.getOrNull(0)} ${x.getOrNull(1).orEmpty()}"
            "timer" -> "⏱ مؤقت ${(x.getOrNull(0)?.toIntOrNull() ?: 0).let { if (it >= 60) "${it / 60} دقيقة" else "$it ثانية" }}"
            "call" -> "📞 اتصل بـ ${x.getOrNull(0)}"
            "sms" -> "✉️ رسالة إلى ${x.getOrNull(0)}"
            "whatsapp" -> "🟢 واتساب ${x.getOrNull(0)}"
            "url" -> "🔗 افتح الرابط"
            "search" -> "🔎 ابحث: ${x.getOrNull(0)}"
            "torch" -> if (x.getOrNull(0)?.lowercase() == "off") "🔦 طفّي الكشاف" else "🔦 شغّل الكشاف"
            "volume" -> "🔊 الصوت ${x.getOrNull(0)}٪"
            "settings" -> "⚙️ إعدادات ${x.getOrNull(0)}"
            else -> "⚡ ${a.kind}"
        }
    }

    /** Executes after the user confirmed. Returns a short status line. */
    fun run(context: Context, a: Segment.Action): String {
        val x = a.args
        fun start(i: Intent): String = try {
            context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); "تم ✅"
        } catch (_: ActivityNotFoundException) { "ما لكيت تطبيق يسويها 🤷" } catch (e: SecurityException) { "ماكو صلاحية: ${e.message}" }

        return when (a.kind) {
            "open_app" -> openApp(context, x.getOrNull(0).orEmpty())
            "alarm" -> {
                val (h, m) = (x.getOrNull(0) ?: "").split(":").map { it.trim().toIntOrNull() ?: 0 }.let { (it.getOrElse(0) { 7 }) to (it.getOrElse(1) { 0 }) }
                start(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h.coerceIn(0, 23))
                    .putExtra(AlarmClock.EXTRA_MINUTES, m.coerceIn(0, 59)).putExtra(AlarmClock.EXTRA_MESSAGE, x.getOrNull(1) ?: "إيجنت")
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false))
            }
            "timer" -> start(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, x.getOrNull(0)?.toIntOrNull() ?: 60)
                .putExtra(AlarmClock.EXTRA_MESSAGE, x.getOrNull(1) ?: "إيجنت").putExtra(AlarmClock.EXTRA_SKIP_UI, false))
            "call" -> start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + clean(x.getOrNull(0)))))
            "sms" -> start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + clean(x.getOrNull(0)))).putExtra("sms_body", x.getOrNull(1).orEmpty()))
            "whatsapp" -> start(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${clean(x.getOrNull(0)).removePrefix("+")}?text=" + Uri.encode(x.getOrNull(1).orEmpty()))))
            "url" -> start(Intent(Intent.ACTION_VIEW, Uri.parse(x.getOrNull(0)?.let { if (it.startsWith("http")) it else "https://$it" } ?: "https://google.com")))
            "search" -> start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(x.getOrNull(0).orEmpty()))))
            "torch" -> torch(context, x.getOrNull(0)?.lowercase() != "off")
            "volume" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val v = ((x.getOrNull(0)?.filter { it.isDigit() }?.toIntOrNull() ?: 50).coerceIn(0, 100) * max / 100f).toInt()
                runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, v, AudioManager.FLAG_SHOW_UI); "تم ✅" }.getOrElse { "ما كدرت أغيّر الصوت" }
            }
            "settings" -> start(
                Intent(
                    when (x.getOrNull(0)?.lowercase()) {
                        "wifi" -> Settings.ACTION_WIFI_SETTINGS
                        "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                        "display" -> Settings.ACTION_DISPLAY_SETTINGS
                        "sound" -> Settings.ACTION_SOUND_SETTINGS
                        "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                        "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                        "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                        else -> Settings.ACTION_SETTINGS
                    },
                ),
            )
            else -> "هذا الأمر بعده ما مدعوم 😅"
        }
    }

    private fun clean(n: String?): String = n.orEmpty().filter { it.isDigit() || it == '+' }

    private fun openApp(context: Context, name: String): String {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
        val q = name.trim().lowercase()
        val aliases = mapOf(
            "يوتيوب" to "youtube", "واتساب" to "whatsapp", "واتس" to "whatsapp", "انستا" to "instagram", "انستغرام" to "instagram",
            "تيك توك" to "tiktok", "فيسبوك" to "facebook", "تلكرام" to "telegram", "تليجرام" to "telegram", "سناب" to "snapchat",
            "الكاميرا" to "camera", "كاميرا" to "camera", "الاعدادات" to "settings", "الإعدادات" to "settings", "خرائط" to "maps",
            "كروم" to "chrome", "متجر" to "play store", "الحاسبة" to "calculator", "حاسبة" to "calculator", "المعرض" to "gallery",
        )
        val target = aliases[q] ?: q
        val match = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == target }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(target) }
            ?: apps.firstOrNull { it.activityInfo.packageName.lowercase().contains(target.replace(" ", "")) }
            ?: return "ما لكيت تطبيق اسمه «$name» 🤔"
        val i = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return "ما ينفتح 😕"
        context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "فتحت ${match.loadLabel(pm)} ✅"
    }

    private fun torch(context: Context, on: Boolean): String = runCatching {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        cm.setTorchMode(id, on)
        if (on) "الكشاف شغّال 🔦" else "طفيت الكشاف"
    }.getOrElse { "ما كدرت أشغّل الكشاف" }
}
