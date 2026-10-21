package com.jarvis.assistant.ui.settings

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

object RuntimeCenterViews {
    val ink = Color.rgb(30, 41, 35)
    val muted = Color.rgb(103, 116, 108)
    val lime = Color.rgb(183, 239, 80)
    fun dp(c: Context, value: Int) = (value * c.resources.displayMetrics.density).toInt()
    fun column(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(c, 24), dp(c, 20), dp(c, 24), dp(c, 20)); setBackgroundColor(Color.WHITE) }
    fun text(c: Context, value: String, size: Float = 14f, bold: Boolean = false) = TextView(c).apply {
        text = value; textSize = size; setTextColor(if (bold) ink else muted)
        if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
        setPadding(0, dp(c, 8), 0, dp(c, 8))
    }
    fun button(c: Context, label: String, primary: Boolean = true, action: () -> Unit) = text(c, label, 15f, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(c, 48)
        background = GradientDrawable().apply { setColor(if (primary) lime else Color.rgb(245, 248, 243)); cornerRadius = dp(c, 18).toFloat() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, 10) }
        isClickable = true; isFocusable = true; setOnClickListener { action() }
    }
}
