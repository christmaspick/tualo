package com.example.xvideodownloader

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

internal enum class LauncherIcon(val image: Int, private val en: String, private val zh: String, private val tw: String) {
    A(R.mipmap.ic_launcher, "Sunny", "晴日", "晴日"),
    B(R.mipmap.ic_launcher_b, "Nightlight", "夜灯", "夜燈"),
    C(R.mipmap.ic_launcher_c, "Classic", "经典", "經典"),
    D(R.mipmap.ic_launcher_d, "Mint", "薄荷", "薄荷"),
    E(R.mipmap.ic_launcher_e, "Lavender", "雾紫", "霧紫"),
    F(R.mipmap.ic_launcher_f, "Peach", "杏桃", "杏桃");

    val title get() = "$name · " + tr(en, zh, tw)
    private fun component(context: Context) = ComponentName(context, context.packageName + ".Launcher" + name)

    private fun enabled(context: Context) = when (context.packageManager.getComponentEnabledSetting(component(context))) {
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> this == A
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        else -> false
    }

    fun select(context: Context) {
        val pm = context.packageManager
        // On older Android, enable the replacement before disabling the previous launcher.
        val changes = (listOf(this) + (entries - this)).filter { it.enabled(context) != (it == this) }.map {
            it.component(context) to if (it == this) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        if (changes.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33) {
            pm.setComponentEnabledSettings(changes.map { (component, state) ->
                PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            })
        } else {
            changes.forEach { (component, state) ->
                pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
        }
    }

    companion object {
        fun current(context: Context) = entries.firstOrNull { it.enabled(context) } ?: A
    }
}
