package com.example.xvideodownloader

import android.content.Context
import android.graphics.Color

internal enum class Palette(
    val light: Int, val night: Int, private val en: String, private val zh: String, private val tw: String,
) {
    INK(Color.rgb(48,51,59), Color.rgb(230,232,239), "Graphite", "石墨灰", "石墨灰"),
    BLUE(Color.rgb(41,78,235), Color.rgb(140,167,255), "Blue", "经典蓝", "經典藍"),
    JADE(Color.rgb(27,113,96), Color.rgb(128,213,190), "Jade", "松石绿", "松石綠"),
    PLUM(Color.rgb(112,79,146), Color.rgb(205,174,241), "Iris", "鸢尾紫", "鳶尾紫"),
    ROSE(Color.rgb(165,70,97), Color.rgb(249,159,184), "Rose", "玫瑰粉", "玫瑰粉");

    val title get() = tr(en, zh, tw)
    companion object {
        fun current(context: Context): Palette {
            val key = context.getSharedPreferences("appearance", Context.MODE_PRIVATE).getString("palette", null)
            return entries.firstOrNull { it.name == key } ?: INK
        }
    }
}
