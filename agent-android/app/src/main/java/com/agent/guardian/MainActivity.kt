package com.agent.guardian

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.agent.guardian.Ui.button
import com.agent.guardian.Ui.card
import com.agent.guardian.Ui.column
import com.agent.guardian.Ui.divider
import com.agent.guardian.Ui.dp
import com.agent.guardian.Ui.pinField
import com.agent.guardian.Ui.section
import com.agent.guardian.Ui.text
import com.agent.guardian.Ui.title
import com.agent.guardian.Ui.toggleRow

/**
 * Single-activity app. Every screen is built in code and swapped in place.
 * The parent PIN is asked again whenever the app goes to the background.
 */
class MainActivity : Activity() {

    private enum class Screen { SETUP_PIN, ENTER_PIN, HOME, APPS, BEDTIME, CHANGE_PIN }

    private lateinit var prefs: Prefs
    private var screen = Screen.ENTER_PIN
    private var unlocked = false
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) // no screenshots of the parent panel
        prefs = Prefs(this)
    }

    override fun onResume() {
        super.onResume()
        Policy.onBecameOwner(this) // idempotent; covers adb provisioning where onEnabled ran too early
        Policy.applyApps(this)
        show(if (!prefs.hasPin) Screen.SETUP_PIN else if (!unlocked) Screen.ENTER_PIN else screen)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) unlocked = false
    }

    @Deprecated("Simple back handling across all API levels")
    override fun onBackPressed() {
        when (screen) {
            Screen.APPS, Screen.BEDTIME, Screen.CHANGE_PIN -> show(Screen.HOME)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ---------------------------------------------------------------- frame

    private fun show(s: Screen) {
        screen = s
        val body = column(20)
        when (s) {
            Screen.SETUP_PIN -> setupPin(body)
            Screen.ENTER_PIN -> enterPin(body)
            Screen.HOME -> home(body)
            Screen.APPS -> apps(body)
            Screen.BEDTIME -> bedtime(body)
            Screen.CHANGE_PIN -> changePin(body)
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            isFillViewport = true
            addView(body)
        })
    }

    private fun header(body: LinearLayout, titleText: String, sub: String? = null, back: Boolean = false) {
        if (back) body.addView(text("‹ رجوع", 15f, Ui.ACCENT, true).apply {
            setPadding(0, dp(4), 0, dp(8))
            setOnClickListener { show(Screen.HOME) }
        })
        body.addView(title(titleText))
        if (sub != null) body.addView(text(sub, 14f, Ui.MUTED).apply { setPadding(0, 0, 0, dp(10)) })
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun focus(e: EditText) {
        e.requestFocus()
        e.postDelayed({
            getSystemService(InputMethodManager::class.java).showSoftInput(e, InputMethodManager.SHOW_IMPLICIT)
        }, 200)
    }

    // ---------------------------------------------------------------- PIN

    private fun brand(body: LinearLayout) {
        body.gravity = Gravity.CENTER_HORIZONTAL
        body.addView(View(this).apply {
            background = getDrawable(R.drawable.ic_launcher_fg)
            layoutParams = LinearLayout.LayoutParams(dp(120), dp(120)).apply { topMargin = dp(40) }
        })
        body.addView(text("Agent", 34f, Ui.TEXT, true).apply { gravity = Gravity.CENTER })
        body.addView(text("رقابة أبوية — لوحة ولي الأمر", 14f, Ui.MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(24))
        })
    }

    private fun setupPin(body: LinearLayout) {
        brand(body)
        body.addView(text("اختار رمز سري لولي الأمر (٤–٨ أرقام). هذا الرمز يفتح اللوحة، فلا تخلي الطفل يشوفه.", 15f, Ui.TEXT)
            .apply { gravity = Gravity.CENTER })
        val p1 = pinField("الرمز")
        val p2 = pinField("أعد الرمز")
        body.addView(p1); body.addView(p2)
        body.addView(button("حفظ الرمز") {
            val a = p1.text.toString()
            when {
                a.length !in 4..8 -> toast("الرمز لازم يكون من ٤ إلى ٨ أرقام")
                a != p2.text.toString() -> toast("الرمزين مو متطابقين")
                else -> { prefs.setPin(a); unlocked = true; show(Screen.HOME) }
            }
        })
        focus(p1)
    }

    private fun enterPin(body: LinearLayout) {
        brand(body)
        val pin = pinField("رمز ولي الأمر")
        val status = text("", 13f, Ui.DANGER).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }
        body.addView(pin)
        body.addView(status)

        fun refreshLockout() {
            val ms = prefs.lockoutRemaining()
            pin.isEnabled = ms == 0L
            if (ms > 0) {
                status.text = "محاولات خاطئة كثيرة. انتظر ${(ms + 999) / 1000} ثانية"
                main.postDelayed({ if (screen == Screen.ENTER_PIN) refreshLockout() }, 1000)
            } else if (status.text.startsWith("محاولات")) status.text = ""
        }

        body.addView(button("فتح") {
            if (prefs.lockoutRemaining() > 0) return@button
            if (prefs.checkPin(pin.text.toString())) {
                unlocked = true; show(Screen.HOME)
            } else {
                pin.setText(""); status.text = "الرمز غلط"; refreshLockout()
            }
        })
        refreshLockout()
        focus(pin)
    }

    private fun changePin(body: LinearLayout) {
        header(body, "تغيير الرمز", back = true)
        val old = pinField("الرمز الحالي")
        val p1 = pinField("الرمز الجديد")
        val p2 = pinField("أعد الرمز الجديد")
        listOf(old, p1, p2).forEach(body::addView)
        body.addView(button("حفظ") {
            val n = p1.text.toString()
            when {
                prefs.lockoutRemaining() > 0 -> toast("انتظر شوية وجرب مرة ثانية")
                !prefs.checkPin(old.text.toString()) -> toast("الرمز الحالي غلط")
                n.length !in 4..8 -> toast("الرمز لازم يكون من ٤ إلى ٨ أرقام")
                n != p2.text.toString() -> toast("الرمزين مو متطابقين")
                else -> { prefs.setPin(n); toast("تم تغيير الرمز"); show(Screen.HOME) }
            }
        })
    }

    // ---------------------------------------------------------------- home

    private fun home(body: LinearLayout) {
        val owner = Policy.isOwner(this)
        header(body, "Agent", if (owner) "الجهاز تحت إدارتك ✓" else "التطبيق بعده مو مفعّل كمالك للجهاز")

        if (!owner) {
            setupCard(body)
            body.addView(button("تغيير الرمز", Ui.ACCENT, filled = false) { show(Screen.CHANGE_PIN) })
            return
        }

        // Full lock: the big switch
        val lockCard = card().apply {
            if (prefs.fullLock) background = Ui.rounded(Ui.CARD, dp(18).toFloat(), Ui.DANGER, dp(2))
        }
        lockCard.addView(toggleRow(
            "قفل كامل",
            if (prefs.fullLock) "مفعّل — كل التطبيقات واكفة إلا الاتصال والرسائل" else "يوكف كل التطبيقات مرة وحدة إلا الاتصال والرسائل",
            prefs.fullLock,
        ) { on ->
            prefs.fullLock = on
            Policy.applyApps(this)
            if (on) Policy.lockNow(this) else show(Screen.HOME)
        })
        body.addView(lockCard)

        // Quick actions
        val actions = card()
        actions.addView(text("إجراءات سريعة", 17f, Ui.TEXT, true))
        actions.addView(button("قفل الشاشة هسه") { Policy.lockNow(this) })
        actions.addView(button("التطبيقات المحظورة (${prefs.blocked.size})", Ui.ACCENT, filled = false) { show(Screen.APPS) })
        val bedLabel = if (prefs.bedtimeOn) "وقت النوم: ${hm(prefs.bedStart)} ← ${hm(prefs.bedEnd)}" else "وقت النوم: مطفي"
        actions.addView(button(bedLabel, Ui.ACCENT, filled = false) { show(Screen.BEDTIME) })
        body.addView(actions)

        // Restrictions
        body.addView(section("القيود"))
        val rc = card()
        Policy.RESTRICTIONS.forEachIndexed { i, r ->
            if (i > 0) rc.addView(divider())
            rc.addView(toggleRow(r.title, r.hint, Policy.hasRestriction(this, r.key)) { on ->
                Policy.setRestriction(this, r.key, on)
            })
        }
        body.addView(rc)

        body.addView(section("الإعدادات"))
        body.addView(button("تغيير الرمز", Ui.ACCENT, filled = false) { show(Screen.CHANGE_PIN) })
        body.addView(button("إزالة Agent من الجهاز", Ui.DANGER, filled = false) { confirmRelease() })
        body.addView(text("الطفل يشوف رسالة «الجهاز تديره العائلة» على شاشة القفل. Agent ما يقرأ رسائل ولا يسجل مكالمات.",
            12.5f, Ui.MUTED).apply { setPadding(dp(4), dp(16), dp(4), dp(24)) })
    }

    private fun setupCard(body: LinearLayout) {
        val c = card()
        c.addView(text("تفعيل وضع «مالك الجهاز»", 17f, Ui.TEXT, true))
        c.addView(text(
            "١. احذف كل الحسابات من الجهاز (الإعدادات ← الحسابات)، أو سوّي ضبط مصنع وتخطّى إضافة حساب Google.\n" +
            "٢. فعّل خيارات المطوّر: الإعدادات ← حول الهاتف ← اضغط «رقم الإصدار» ٧ مرات.\n" +
            "٣. فعّل «تصحيح USB» ووصّل الجهاز بالكمبيوتر.\n" +
            "٤. شغّل هذا الأمر بالكمبيوتر:",
            14f, Ui.MUTED).apply { setPadding(0, dp(8), 0, dp(8)) })
        c.addView(text(Policy.ADB_COMMAND, 13f, Ui.ACCENT).apply {
            textDirection = View.TEXT_DIRECTION_LTR
            typeface = android.graphics.Typeface.MONOSPACE
            background = Ui.rounded(Ui.BG, dp(10).toFloat())
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextIsSelectable(true)
        })
        c.addView(button("نسخ الأمر", Ui.ACCENT, filled = false) {
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("adb", Policy.ADB_COMMAND))
            toast("انّسخ")
        })
        c.addView(text("٥. ارجع افتح Agent — راح تشوف «الجهاز تحت إدارتك ✓». بعدها رجّع الحسابات إذا تريد.",
            14f, Ui.MUTED).apply { setPadding(0, dp(10), 0, 0) })
        body.addView(c)
    }

    private fun confirmRelease() {
        AlertDialog.Builder(this)
            .setTitle("إزالة Agent؟")
            .setMessage("راح تنشال كل القيود وترجع التطبيقات المحظورة، وبعدها تكدر تحذف Agent عادي.")
            .setPositiveButton("إزالة") { _, _ ->
                Policy.releaseDevice(this)
                toast("انشال Agent من إدارة الجهاز")
                show(Screen.HOME)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ---------------------------------------------------------------- apps

    private fun apps(body: LinearLayout) {
        header(body, "التطبيقات", "التطبيق المحظور يبقى مثبّت بس ما ينفتح، ويطلع للطفل إنه موقوف من ولي الأمر.", back = true)
        val list = card()
        val blocked = prefs.blocked.toMutableSet()
        val refused = Policy.notSuspendable(this)
        val entries = Policy.launchableApps(this)
        if (entries.isEmpty()) list.addView(text("ما لكيت تطبيقات.", 14f, Ui.MUTED))
        entries.forEachIndexed { i, app ->
            if (i > 0) list.addView(divider())
            val hint = if (app.pkg in refused) "أندرويد ما يسمح يوقف هذا التطبيق" else ""
            list.addView(toggleRow(app.label, hint, app.pkg in blocked) { on ->
                if (on) blocked += app.pkg else blocked -= app.pkg
                prefs.blocked = blocked.toSet()
                Policy.applyApps(this)
            })
        }
        body.addView(list)
    }

    // ---------------------------------------------------------------- bedtime

    private fun bedtime(body: LinearLayout) {
        header(body, "وقت النوم", "خلال هذا الوقت كل التطبيقات توكف، إلا الاتصال والرسائل حتى يكدر يتصل بيك.", back = true)
        val c = card()
        c.addView(toggleRow("تفعيل وقت النوم", "يتكرر كل يوم", prefs.bedtimeOn) { on ->
            prefs.bedtimeOn = on
            Policy.applyApps(this)
            Policy.scheduleNextBedtimeCheck(this)
        })
        c.addView(divider())
        c.addView(button("يبدأ: ${hm(prefs.bedStart)}", Ui.ACCENT, filled = false) {
            pickTime(prefs.bedStart) { prefs.bedStart = it; afterBedtimeEdit() }
        })
        c.addView(button("ينتهي: ${hm(prefs.bedEnd)}", Ui.ACCENT, filled = false) {
            pickTime(prefs.bedEnd) { prefs.bedEnd = it; afterBedtimeEdit() }
        })
        body.addView(c)
        if (!Policy.hasRestriction(this, android.os.UserManager.DISALLOW_CONFIG_DATE_TIME)) {
            body.addView(text("نصيحة: فعّل «منع تغيير الوقت والتاريخ» من القيود، حتى ما يتلاعب بالساعة.",
                13f, Ui.WARN).apply { setPadding(dp(4), dp(4), dp(4), 0) })
        }
    }

    private fun afterBedtimeEdit() {
        Policy.applyApps(this)
        Policy.scheduleNextBedtimeCheck(this)
        show(Screen.BEDTIME)
    }

    private fun pickTime(current: Int, onPick: (Int) -> Unit) {
        TimePickerDialog(this, { _, h, m -> onPick(h * 60 + m) }, current / 60, current % 60, false).show()
    }

    private fun hm(mins: Int): String {
        val h = mins / 60
        val m = mins % 60
        val suffix = if (h < 12) "ص" else "م"
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "%d:%02d %s".format(h12, m, suffix)
    }
}
