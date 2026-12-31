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
    fun contentSettingsUsesFixedHeaderAndBackNavigation() {
        for (useArrow in listOf(true, false)) {
            Robolectric.buildActivity(AccountsActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                val root = activity.window.decorView as ViewGroup
                val back = root.descendants.single { it.contentDescription == "Back" }
                assertTrue(back is android.widget.ImageButton)
                val header = back.parent as ViewGroup
                assertTrue(header.descendants.filterIsInstance<android.widget.TextView>().any { it.text == "Content" })
                assertTrue((header.parent as ViewGroup).getChildAt(1) is android.widget.ScrollView)
                if (useArrow) back.performClick() else activity.onBackPressedDispatcher.onBackPressed()
                assertTrue(activity.isFinishing)
            }
        }
    }

    @Test
    fun launcherIconsSwitchBackToSunny() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        assertEquals(LauncherIcon.A, LauncherIcon.current(app))
        for (icon in LauncherIcon.entries + LauncherIcon.A) {
            assertNotNull(app.getDrawable(icon.image))
            icon.select(app)
            assertEquals(icon, LauncherIcon.current(app))
            val enabled = LauncherIcon.entries.filter {
                val component = android.content.ComponentName(app, app.packageName + ".Launcher" + it.name)
                when (app.packageManager.getComponentEnabledSetting(component)) {
                    0 -> it == LauncherIcon.A
                    1 -> true
                    else -> false
                }
            }
            assertEquals(listOf(icon), enabled)
        }
    }

    @Test @Config(qualifiers = "en-rUS-w390dp-h844dp")
    fun englishHome() = checkHome("Paste", "Clear", "Settings")

    @Test @Config(qualifiers = "zh-rTW-w320dp-h568dp-night")
    fun compactNightHome() = checkHome("貼上", "清空", "設定")

    @Test @Config(qualifiers = "zh-rCN-w360dp-h740dp")
    fun simplifiedHome() = checkHome("粘贴", "清空", "设置")

    @Test
    fun batchIntervalDefaultsToOneAndRespectsSavedValues() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("download_history", 0)
        for (saved in listOf(null, 0, 5, 3600)) {
            if (saved == null) prefs.edit().remove("interval").apply()
            else prefs.edit().putInt("interval", saved).apply()
            Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
                val root = controller.get().window.decorView as ViewGroup
                val delay = root.descendants.filterIsInstance<EditText>().single { it.hint == "0–3600" }
                assertEquals((saved ?: 1).toString(), delay.text.toString())
            }
        }
    }

    @Test @Config(qualifiers = "en-rUS-w390dp-h844dp")
    fun leftDrawerAndBack() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val root = activity.window.decorView as ViewGroup
            val drawer = root.descendants.filterIsInstance<androidx.drawerlayout.widget.DrawerLayout>().single()
            val left = android.view.Gravity.LEFT
            assertFalse(drawer.isDrawerVisible(left))
            root.descendants.first { it.contentDescription == "Settings" }.performClick()
            val clock = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            // Robolectric does not draw the frames that drive ViewDragHelper.
            fun settle() {
                repeat(45) {
                    clock.idleFor(16, java.util.concurrent.TimeUnit.MILLISECONDS)
                    drawer.computeScroll()
                }
                clock.idle()
            }
            settle()
            assertTrue(drawer.isDrawerOpen(left))
            fun rows(parent: ViewGroup) = parent.descendants.filterIsInstance<android.widget.TextView>()
                .associateBy { it.text.toString() }
            val menu = rows(drawer.getChildAt(1) as ViewGroup)
            assertEquals(setOf("Settings","General","Download folders","Content","Theme","About"), menu.keys)
            assertFalse(menu.keys.any { it in listOf("Format","Language","App icon") })
            for ((name, expected) in mapOf("General" to listOf("Language","Notifications","App permissions"),
                "Theme" to listOf("Accent color","Display mode","App icon"))) {
                (menu.getValue(name).parent.parent as android.view.View).performClick()
                val page = org.robolectric.shadows.ShadowDialog.getLatestDialog()
                val entries = rows(page.window!!.decorView as ViewGroup)
                assertTrue(entries.keys.toString(), entries.keys.containsAll(expected))
                for (key in expected.filter { name == "Theme" || it == "Language" }) {
                    (entries.getValue(key).parent.parent as android.view.View).performClick()
                    val child = org.robolectric.shadows.ShadowDialog.getLatestDialog()
                    assertNotSame(page, child)
                    assertEquals(-1, child.window!!.attributes.width)
                    assertEquals(-1, child.window!!.attributes.height)
                    val content = child.window!!.decorView as ViewGroup
                    assertTrue(rows(content).containsKey(key))
                    val options = content.descendants.filterIsInstance<android.widget.RadioButton>().toList()
                    assertEquals(mapOf("Language" to 4, "Accent color" to 5, "Display mode" to 3, "App icon" to 6)[key], options.size)
                    assertEquals(1, options.count { it.isChecked })
                    content.descendants.first { it.contentDescription == "Back" }.performClick()
                    assertFalse(child.isShowing)
                    assertTrue(page.isShowing)
                }
                page.dismiss()
            }
            assertTrue(root.descendants.any { it.contentDescription == "Download options" })
            assertEquals(0, drawer.getChildAt(1).left)
            assertTrue(drawer.getChildAt(1).width < drawer.width)
            activity.onBackPressedDispatcher.onBackPressed()
            settle()
            assertFalse(drawer.isDrawerVisible(left))
            assertFalse(activity.isFinishing)
        }
    }

    @Test
    fun widgetStartsServiceWithoutOpeningHome() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val link = "https://b23.tv/ehJB4R7"
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("url", link))
        Robolectric.buildActivity(WidgetDownloadActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.onWindowFocusChanged(true)
            assertTrue(activity.isFinishing)
            val shadow = org.robolectric.Shadows.shadowOf(app)
            val task = shadow.nextStartedService
            assertEquals(DownloadService::class.java.name, task.component?.className)
            assertEquals(listOf(link), task.getStringArrayListExtra("urls"))
            assertEquals(1, task.getIntExtra("interval", -1))
            assertNull(shadow.nextStartedActivity)
            activity.onWindowFocusChanged(true)
            assertNull(shadow.nextStartedService)
        }
    }

    @Test
    fun widgetRatesAndStates() {
        assertEquals("3.2 MB/s", widgetSpeed(3355443, 1000))
        assertEquals("50 KB/s", widgetSpeed(25600, 500))
        assertEquals("", widgetSpeed(0, 1000))
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        for (phase in listOf(Phase.ACTIVE, Phase.SUCCESS, Phase.FAILURE, Phase.PAUSED)) {
            val tile = drawTile(app, Tile(phase, 68, "3.2 MB/s", 2, 3))
            assertEquals(240, tile.width)
        }
    }

    @Test
    fun catTapThresholdAndReset() {
        val taps = CatTaps()
        repeat(14) { assertEquals(Mood.LOVE, taps.tap(it * 180L)) }
        assertEquals(Mood.ANGRY, taps.tap(14 * 180L))
        assertEquals(Mood.LOVE, taps.tap(14 * 180L + 401))
    }

    @Test
    fun themeDefaultsAndSavedChoice() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("appearance", 0)
        assertEquals(Palette.INK, Palette.current(app))
        for (choice in Palette.entries) {
            prefs.edit().putString("palette", choice.name).apply()
            assertEquals(choice, Palette.current(app))
        }
        prefs.edit().putString("palette", "unknown").apply()
        assertEquals(Palette.INK, Palette.current(app))
    }

    private fun checkHome(paste: String, clear: String, settings: String) {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val root = activity.window.decorView as ViewGroup
            fun click(name: String) = root.descendants.first { it.contentDescription == name }.performClick()
            assertEquals(Color.WHITE, activity.getColor(R.color.launcher_background))
            assertEquals(Color.rgb(41, 78, 235), activity.getColor(R.color.launcher_background_c))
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
