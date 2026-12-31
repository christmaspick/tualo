package com.example.xvideodownloader

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageButton
import androidx.appcompat.widget.TooltipCompat

internal fun Context.settingsHeader(title: String, back: () -> Unit): LinearLayout {
    fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val palette = Palette.current(this)
    return LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(if (dark) Color.rgb(36,36,40) else Color.rgb(240,238,242))
        setPadding(dp(6), dp(6), dp(12), dp(6))
        addView(AppCompatImageButton(context).apply {
            setImageResource(R.drawable.ic_back)
            contentDescription = tr("Back", "返回", "返回")
            TooltipCompat.setTooltipText(this, contentDescription)
            imageTintList = ColorStateList.valueOf(if (dark) palette.night else palette.light)
            setPadding(dp(11), dp(11), dp(11), dp(11))
            val mask = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.WHITE)
            }
            background = RippleDrawable(ColorStateList.valueOf(if (dark) 0x40ffffff else 0x20000000), null, mask)
            setOnClickListener {
                animate().cancel()
                scaleX = .91f
                scaleY = .91f
                animate().scaleX(1f).scaleY(1f).setDuration(155).start()
                back()
            }
        }, LinearLayout.LayoutParams(dp(48), dp(52)))
        addView(TextView(context).apply {
            text = title
            textSize = 22f
            setTextColor(if (dark) Color.WHITE else Color.rgb(29,29,33))
            setPadding(dp(10), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }
}
