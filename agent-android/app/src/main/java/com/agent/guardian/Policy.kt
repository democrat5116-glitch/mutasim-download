package com.agent.guardian

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import android.provider.Telephony
import android.telecom.TelecomManager
import java.util.Calendar

/** Everything that talks to DevicePolicyManager lives here. */
object Policy {

    data class Restriction(val key: String, val title: String, val hint: String)

    val RESTRICTIONS = listOf(
        Restriction(UserManager.DISALLOW_FACTORY_RESET, "منع ضبط المصنع", "حتى ما ينمسح Agent من الإعدادات"),
        Restriction(UserManager.DISALLOW_SAFE_BOOT, "منع الوضع الآمن", "الوضع الآمن يعطّل القيود مؤقتاً"),
        Restriction(UserManager.DISALLOW_CONFIG_DATE_TIME, "منع تغيير الوقت والتاريخ", "ضروري حتى ما ينكسر وقت النوم"),
        Restriction(UserManager.DISALLOW_INSTALL_APPS, "منع تثبيت تطبيقات", "حتى من متجر بلاي"),
        Restriction(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, "منع ملفات APK", "تثبيت من خارج المتجر"),
        Restriction(UserManager.DISALLOW_UNINSTALL_APPS, "منع حذف التطبيقات", ""),
        Restriction(UserManager.DISALLOW_ADD_USER, "منع إضافة مستخدمين", "المستخدم الجديد يكون بلا قيود"),
        Restriction(UserManager.DISALLOW_MODIFY_ACCOUNTS, "منع إضافة أو حذف حسابات", "حسابات Google وغيرها"),
        Restriction(UserManager.DISALLOW_CONFIG_VPN, "منع VPN", "يمنع الالتفاف على الفلترة"),
        Restriction(UserManager.DISALLOW_USB_FILE_TRANSFER, "منع نقل الملفات بالكيبل", ""),
        Restriction(UserManager.DISALLOW_DEBUGGING_FEATURES, "منع خيارات المطوّر",
            "انتبه: يوكف adb، فك المنع قبل ما تشيل Agent بالكمبيوتر"),
    )

    fun dpm(c: Context): DevicePolicyManager = c.getSystemService(DevicePolicyManager::class.java)
    private fun admin(c: Context) = AgentAdminReceiver.component(c)

    fun isOwner(c: Context) = dpm(c).isDeviceOwnerApp(c.packageName)

    /** Called once the app becomes Device Owner: make the management visible to the child. */
    fun onBecameOwner(c: Context) {
        if (!isOwner(c)) return
        val d = dpm(c)
        val a = admin(c)
        d.setShortSupportMessage(a, "هذا الإعداد مقفول من ولي الأمر (Agent).")
        d.setLongSupportMessage(a, "هذا الجهاز تديره عائلتك بتطبيق Agent للرقابة الأبوية. للتغيير اسأل ولي الأمر.")
        d.setDeviceOwnerLockScreenInfo(a, "جهاز تديره العائلة — Agent")
        // Sensible defaults so Agent can't be wiped or bypassed right away (first time only,
        // so a parent who turns one off later doesn't see it come back).
        val p = Prefs(c)
        if (!p.ownerInitDone) {
            listOf(
                UserManager.DISALLOW_FACTORY_RESET,
                UserManager.DISALLOW_SAFE_BOOT,
                UserManager.DISALLOW_ADD_USER,
            ).forEach { d.addUserRestriction(a, it) }
            p.ownerInitDone = true
        }
        applyApps(c)
        scheduleNextBedtimeCheck(c)
    }

    // ---------- Restrictions ----------

    fun hasRestriction(c: Context, key: String): Boolean =
        isOwner(c) && dpm(c).getUserRestrictions(admin(c)).getBoolean(key)

    fun setRestriction(c: Context, key: String, on: Boolean) {
        if (!isOwner(c)) return
        if (on) dpm(c).addUserRestriction(admin(c), key) else dpm(c).clearUserRestriction(admin(c), key)
    }

    fun lockNow(c: Context) {
        if (isOwner(c)) dpm(c).lockNow()
    }

    // ---------- Apps ----------

    data class AppEntry(val pkg: String, val label: String)

    /** All apps that show up in the launcher, except Agent itself. */
    fun launchableApps(c: Context): List<AppEntry> {
        val pm = c.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != c.packageName }
            .map { pkg ->
                val label = runCatching {
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                }.getOrDefault(pkg)
                AppEntry(pkg, label)
            }
            .sortedBy { it.label.lowercase() }
    }

    /** Apps that stay usable during bedtime: phone and SMS, so the child can always call home. */
    private fun bedtimeAllowed(c: Context): Set<String> {
        val keep = mutableSetOf(c.packageName)
        runCatching { c.getSystemService(TelecomManager::class.java).defaultDialerPackage }
            .getOrNull()?.let { keep += it }
        runCatching { Telephony.Sms.getDefaultSmsPackage(c) }.getOrNull()?.let { keep += it }
        return keep
    }

    fun isBedtimeNow(p: Prefs, now: Calendar = Calendar.getInstance()): Boolean {
        if (!p.bedtimeOn) return false
        val m = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val s = p.bedStart
        val e = p.bedEnd
        return if (s == e) false else if (s < e) m in s until e else (m >= s || m < e)
    }

    /**
     * Brings the device in line with the saved rules:
     * suspended = blocked apps ∪ (all launchable apps during full lock or bedtime, minus phone/SMS).
     * Suspended apps stay installed; Android shows "paused by your parent" when opened.
     */
    fun applyApps(c: Context) {
        if (!isOwner(c)) return
        val p = Prefs(c)
        val target = p.blocked.toMutableSet()
        if (p.fullLock || isBedtimeNow(p)) {
            target += launchableApps(c).map { it.pkg }
            target -= bedtimeAllowed(c)
        }
        target -= c.packageName

        val d = dpm(c)
        val a = admin(c)
        val toRelease = (p.suspendedByAgent - target).filter { installed(c, it) }
        if (toRelease.isNotEmpty()) d.setPackagesSuspended(a, toRelease.toTypedArray(), false)

        val toSuspend = target.filter { installed(c, it) }
        val failed = if (toSuspend.isEmpty()) emptyArray()
        else d.setPackagesSuspended(a, toSuspend.toTypedArray(), true)
        p.suspendedByAgent = toSuspend.toSet() - failed.toSet()
    }

    /** Apps Android refuses to suspend (launcher, dialer, system-critical) after the last apply. */
    fun notSuspendable(c: Context): Set<String> {
        val p = Prefs(c)
        return p.blocked.filter { installed(c, it) } .toSet() - p.suspendedByAgent
    }

    private fun installed(c: Context, pkg: String) = try {
        c.packageManager.getApplicationInfo(pkg, 0); true
    } catch (_: PackageManager.NameNotFoundException) { false }

    // ---------- Bedtime scheduling ----------

    fun scheduleNextBedtimeCheck(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            c, 1, Intent(c, ScheduleReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
        val p = Prefs(c)
        if (!p.bedtimeOn || !isOwner(c)) return

        val now = Calendar.getInstance()
        val next = listOf(p.bedStart, p.bedEnd).minOf { mins ->
            (now.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, mins / 60)
                set(Calendar.MINUTE, mins % 60)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (!after(now)) add(Calendar.DAY_OF_YEAR, 1)
            }.timeInMillis
        }
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
    }

    // ---------- Removal ----------

    /** Undo everything and give up Device Owner, so Agent can be uninstalled normally. */
    fun releaseDevice(c: Context) {
        if (!isOwner(c)) return
        val d = dpm(c)
        val a = admin(c)
        val p = Prefs(c)
        val suspended = p.suspendedByAgent.filter { installed(c, it) }
        if (suspended.isNotEmpty()) d.setPackagesSuspended(a, suspended.toTypedArray(), false)
        p.suspendedByAgent = emptySet()
        RESTRICTIONS.forEach { d.clearUserRestriction(a, it.key) }
        d.setDeviceOwnerLockScreenInfo(a, null)
        d.setShortSupportMessage(a, null)
        d.setLongSupportMessage(a, null)
        p.bedtimeOn = false
        p.fullLock = false
        p.ownerInitDone = false
        scheduleNextBedtimeCheck(c)
        @Suppress("DEPRECATION")
        d.clearDeviceOwnerApp(c.packageName)
    }

    const val ADB_COMMAND = "adb shell dpm set-device-owner com.agent.guardian/.AgentAdminReceiver"
}
