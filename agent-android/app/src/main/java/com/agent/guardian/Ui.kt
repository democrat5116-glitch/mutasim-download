package com.agent.guardian

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/** Agent's look: deep navy, teal accent, rounded cards. Built in code — no XML layouts. */
object Ui {
    val BG = Color.parseColor("#0E1522")
    val CARD = Color.parseColor("#17223A")
    val LINE = Color.parseColor("#26334F")
    val TEXT = Color.parseColor("#EAF0FA")
    val MUTED = Color.parseColor("#8E9BB5")
    val ACCENT = Color.parseColor("#3DD6C4")
    val DANGER = Color.parseColor("#FF6B6B")
    val WARN = Color.parseColor("#F5B84B")

    fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun rounded(color: Int, radius: Float, stroke: Int? = null, strokeW: Int = 0) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            if (stroke != null) setStroke(strokeW, stroke)
        }

    fun Context.column(padding: Int = 0) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
    }

    fun Context.card() = column(16).apply {
        background = rounded(CARD, dp(18).toFloat(), LINE, dp(1))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
    }

    fun Context.text(s: CharSequence, size: Float = 15f, color: Int = TEXT, bold: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            textDirection = View.TEXT_DIRECTION_RTL
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 1.2f)
        }

    fun Context.title(s: String) = text(s, 24f, TEXT, true).apply {
        setPadding(0, dp(8), 0, dp(4))
    }

    fun Context.section(s: String) = text(s, 13f, ACCENT, true).apply {
        setPadding(dp(4), dp(18), dp(4), dp(8))
    }

    fun Context.button(label: String, color: Int = ACCENT, filled: Boolean = true, onClick: () -> Unit) =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 16f
            stateListAnimator = null
            setTextColor(if (filled) BG else color)
            typeface = Typeface.DEFAULT_BOLD
            val shape = rounded(if (filled) color else Color.TRANSPARENT, dp(14).toFloat(), color, dp(if (filled) 0 else 2))
            background = RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), shape, null)
            minHeight = dp(52)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
            setOnClickListener { onClick() }
        }

    /** A row with a title, optional hint, and a switch. */
    fun Context.toggleRow(
        titleText: String, hint: String, checked: Boolean, enabled: Boolean = true,
        onChange: (Boolean) -> Unit,
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val texts = column().apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        texts.addView(text(titleText, 16f))
        if (hint.isNotEmpty()) texts.addView(text(hint, 12.5f, MUTED))
        val sw = Switch(this).apply {
            isChecked = checked
            isEnabled = enabled
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(ACCENT, Color.parseColor("#C9D2E3"))
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.argb(110, 61, 214, 196), LINE)
            )
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        row.addView(texts)
        row.addView(sw)
        row.setOnClickListener { if (sw.isEnabled) sw.toggle() }
        return row
    }

    fun Context.divider() = View(this).apply {
        setBackgroundColor(LINE)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1))
    }

    fun Context.pinField(hint: String) = EditText(this).apply {
        this.hint = hint
        setHintTextColor(MUTED)
        setTextColor(TEXT)
        textSize = 24f
        gravity = Gravity.CENTER
        letterSpacing = 0.4f
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        background = rounded(CARD, dp(14).toFloat(), LINE, dp(1))
        setPadding(dp(12), dp(14), dp(12), dp(14))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
    }
}
