package com.joyous.remap

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

internal const val HUB_MUTED = 0xffaaaaaa.toInt()

internal fun Context.hubPrefs() = getSharedPreferences("hub", Context.MODE_PRIVATE)

internal fun Context.hubDp(dp: Int) = (dp * resources.displayMetrics.density).roundToInt()

internal fun Context.hubText(es: String, en: String): String =
    if ((Lang.get(this).ifEmpty { resources.configuration.locales[0].language }) == "es") es else en

internal fun Context.hubSurface(radius: Int = 20, color: Int = 0xff101010.toInt()) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = hubDp(radius).toFloat()
        setStroke(hubDp(1), 0xff383838.toInt())
    }

internal fun Context.hubLabel(value: CharSequence, size: Float, color: Int = Color.WHITE, bold: Boolean = false) =
    TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        typeface = Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
        gravity = Gravity.CENTER_VERTICAL
    }

internal fun Context.hubCard() = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(hubDp(14), hubDp(10), hubDp(14), hubDp(10))
    background = hubSurface()
}

internal fun Context.hubButton(value: String, action: () -> Unit) = Button(this).apply {
    text = value
    textSize = 12f
    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    isAllCaps = false
    stateListAnimator = null
    minHeight = hubDp(44)
    minimumHeight = hubDp(44)
    minWidth = 0
    minimumWidth = 0
    setPadding(hubDp(8), hubDp(4), hubDp(8), hubDp(4))
    setTextColor(ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(0xff777777.toInt(), Color.WHITE)
    ))
    background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), hubSurface(14), null)
    setOnClickListener { action() }
}
