package com.example.xvideodownloader

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import androidx.core.view.descendants
import com.google.android.material.tabs.TabLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeTest {
    @Test @Config(qualifiers = "en-rUS-w390dp-h844dp")
    fun englishHome() = checkHome("Paste", "Clear", "Settings")

    @Test @Config(qualifiers = "zh-rTW-w320dp-h568dp-night")
    fun compactNightHome() = checkHome("貼上", "清空", "設定")

    @Test @Config(qualifiers = "zh-rCN-w360dp-h740dp")
    fun simplifiedHome() = checkHome("粘贴", "清空", "设置")

    private fun checkHome(paste: String, clear: String, settings: String) {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val root = activity.window.decorView as ViewGroup
            fun click(name: String) = root.descendants.first { it.contentDescription == name }.performClick()
            assertEquals(Color.BLACK, activity.getColor(R.color.launcher_background))
            val field = root.descendants.filterIsInstance<EditText>().first { it.isShown }
            val parent = field.parent as ViewGroup
            val cat = parent.getChildAt(0) as ImageView
            assertTrue(cat.height > 0 && cat.bottom > field.top && cat.bottom <= field.top + field.height / 4)
            assertTrue(kotlin.math.abs(field.left + field.right - cat.left - cat.right) <= 1)
            val url = "https://b23.tv/ehJB4R7"
            activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("url", url))
            click(paste)
            assertEquals(url, field.text.toString())
            click(clear)
            assertTrue(field.text.isEmpty())
            val tabs = root.descendants.filterIsInstance<TabLayout>().first()
            assertEquals(2, tabs.tabCount)
            tabs.getTabAt(1)!!.select()
            assertEquals(1, tabs.selectedTabPosition)
            tabs.getTabAt(0)!!.select()
            assertTrue(click(settings))
        }
    }
}
