package com.kkgosu.reasoned

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kkgosu.reasoned.fragments.tablet.TabletNotebook
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Run on an offline, unconfigured debug tablet emulator. No account or external material needed. */
@RunWith(AndroidJUnit4::class)
class TabletJourneyTest {
    private val app get() = ApplicationProvider.getApplicationContext<ReasonedApplication>()
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation

    private fun await(step: String, ready: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (!ready()) {
            assertTrue("Timed out: $step", SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(40)
        }
    }

    private fun View.visibleViews(): Sequence<View> = sequence {
        if (isShown) {
            yield(this@visibleViews)
            if (this@visibleViews is ViewGroup) {
                for (index in 0 until childCount) yieldAll(getChildAt(index).visibleViews())
            }
        }
    }

    private fun ActivityScenario<MainActivity>.onScreen(step: String, check: Sequence<View>.() -> Boolean) {
        await(step) {
            var found = false
            onActivity { activity ->
                val root = activity.window.decorView
                found = root.hasWindowFocus() && root.visibleViews().check()
            }
            found
        }
    }

    private fun Sequence<View>.action(description: String) =
        firstOrNull {
            it.isEnabled && it.isClickable && it.isLaidOut && it.contentDescription?.toString() == description
        }

    private fun ActivityScenario<MainActivity>.click(description: String, viaMenu: Boolean = false) {
        var menuOpened = false
        onScreen(description) {
            val control = action(description)
            if (control != null) return@onScreen control.performClick()
            if (viaMenu && !menuOpened) menuOpened = action("打开菜单")?.performClick() == true
            false
        }
    }

    private fun ActivityScenario<MainActivity>.expect(label: String) = onScreen(label) {
        filterIsInstance<TextView>().any { it.text.contains(label) && it.getGlobalVisibleRect(Rect()) }
    }

    private fun ActivityScenario<MainActivity>.write(text: String) = onScreen("Enter draft") {
        val input = filterIsInstance<EditText>().singleOrNull { it.isEnabled } ?: return@onScreen false
        input.setText(text)
        true
    }

    private fun ActivityScenario<MainActivity>.expectDraft(text: String) {
        var switched = false
        onScreen("Restore draft: $text") {
            val editor = filterIsInstance<EditText>().singleOrNull()
            if (editor != null) return@onScreen editor.text.toString() == text
            // A narrow tablet may show the material and the conversation on separate tabs.
            if (!switched) switched = action("讲解")?.performClick() == true
            false
        }
    }

    private fun dialogAction(title: String, action: String) = await("$title / $action") {
        val root = automation.rootInActiveWindow ?: return@await false
        if (root.findAccessibilityNodeInfosByText(title).isEmpty()) return@await false
        var button = root.findAccessibilityNodeInfosByText(action).firstOrNull { it.text?.toString() == action }
        while (button != null && !button.isClickable) button = button.parent
        button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun rotate(rotation: Int, orientation: Int) {
        assertTrue(automation.setRotation(rotation))
        await("Tablet rotated") { app.resources.configuration.orientation == orientation }
        automation.waitForIdle(300, 5000)
    }

    @Test
    fun unsentQuestionsAndPageSurviveRotationAndHintPractice() {
        val config = app.resources.configuration
        assumeTrue(config.smallestScreenWidthDp >= 600 && app.packageName.endsWith(".debug"))
        val displays = requireNotNull(app.getSystemService(DisplayManager::class.java))
        val display = requireNotNull(displays.getDisplay(Display.DEFAULT_DISPLAY))
        val initialRotation = display.rotation
        val automatic = Settings.System.getInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) != 0
        val landscape = if (config.orientation == Configuration.ORIENTATION_LANDSCAPE) initialRotation
            else (initialRotation + 1) % 4
        val portrait = if (config.orientation == Configuration.ORIENTATION_PORTRAIT) initialRotation
            else (initialRotation + 1) % 4
        val homeDraft = "怎样画受力图？"
        val bookDraft = "如果把正方向反过来呢？"
        try {
            rotate(landscape, Configuration.ORIENTATION_LANDSCAPE)
            assertTrue(app.getSharedPreferences("tablet.study", Context.MODE_PRIVATE).edit().clear().commit())
            ActivityScenario.launch(MainActivity::class.java).use { ui ->
                ui.expect("未配置")
                ui.write(homeDraft)
                ui.click("发送")
                dialogAction("连接模型后发送", "继续编辑")
                ui.expectDraft(homeDraft)

                ui.click("学教材", viaMenu = true)
                ui.click("下一页")
                ui.expect("如何选择正方向")
                ui.expectDraft("")
                ui.write(bookDraft)
                rotate(portrait, Configuration.ORIENTATION_PORTRAIT)
                ui.expect("如何选择正方向")
                ui.expectDraft(bookDraft)

                rotate(landscape, Configuration.ORIENTATION_LANDSCAPE)
                ui.click("拍题提示", viaMenu = true)
                ui.expect("练习题 · 示例")
                ui.click("查看一级提示")
                ui.click("查看二级提示")
                ui.expect("二级提示 · 作投影")
                ui.click("学教材", viaMenu = true)
                ui.expect("如何选择正方向")
                ui.expectDraft(bookDraft)
            }
        } finally {
            automation.setRotation(initialRotation)
            if (automatic) automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        }
    }

    @Test
    fun openCourseFromPersonalGraphAndReturnToTabletWithoutStartingARequest() {
        assumeTrue(app.resources.configuration.smallestScreenWidthDp >= 600 && app.packageName.endsWith(".debug"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use { ui ->
            ui.click("知识图谱", viaMenu = true)
            ui.click("我的知识图谱")
            ui.expect("新建课程")
            ui.onScreen("Open existing course flow") {
                firstOrNull { it.id == R.id.home_new_session && it.isLaidOut }?.performClick() == true
            }
            ui.expect("你想学什么？")
            ui.recreate()
            ui.expect("你想学什么？")
            ui.onActivity { activity ->
                activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    .hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
            }
            instrumentation.uiAutomation.waitForIdle(500, 4000)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            // The toolbar and the graph action both say 新建课程. Wait for the graph itself.
            ui.expect("搜索知识点")
            instrumentation.uiAutomation.waitForIdle(400, 4000)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            await("Return to the tablet graph after the restored course") {
                automation.rootInActiveWindow?.findAccessibilityNodeInfosByText("我的知识图谱")
                    ?.any { it.isVisibleToUser } == true
            }
            instrumentation.uiAutomation.waitForIdle(450, 4000)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            await("Return to the tablet home screen") {
                automation.rootInActiveWindow?.findAccessibilityNodeInfosByText("今天想学什么")
                    ?.any { it.isVisibleToUser } == true
            }
            instrumentation.uiAutomation.waitForIdle(450, 4000)
            // Exit through system Back after the restored workspace reaches its root.
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            await("Leave the tablet home screen") {
                automation.rootInActiveWindow?.packageName?.toString() != app.packageName
            }
        }
    }

    @Test
    fun unconfiguredApiCanBeOpenedAndLeftWithoutLosingDraftOrChangingBilling() {
        assumeTrue(app.resources.configuration.smallestScreenWidthDp >= 600 && app.packageName.endsWith(".debug"))
        val before = app.providerPreferences.all
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use { ui ->
            ui.write("这段话还没发送")
            ui.click("发送")
            dialogAction("连接模型后发送", "去连接")
            ui.click("配置 API")
            ui.expect("先保存兼容接口")
            ui.onScreen("API setup is ready") {
                filterIsInstance<EditText>().any { it.id == R.id.runtime_custom_url && it.isEnabled }
            }
            instrumentation.uiAutomation.waitForIdle(400, 4000)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            ui.expect("配置 API")
            ui.click("返回")
            ui.expectDraft("这段话还没发送")
            ui.expect("未配置")
            assertTrue(before == app.providerPreferences.all)
        }
    }

    @Test
    fun localMaterialsKeepIndependentDraftsWhenSwitchingToSamplePractice() {
        assumeTrue(app.resources.configuration.smallestScreenWidthDp >= 650 && app.packageName.endsWith(".debug"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dir = File(app.cacheDir, "m0-photo").apply { mkdirs() }
        val pdf = File.createTempFile("test-tablet-", ".pdf", dir)
        val photo = File.createTempFile("test-tablet-", ".jpg", dir)
        val files = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_OPEN_DOCUMENT) return null
                assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
                val file = when (intent.type) {
                    "application/pdf" -> pdf
                    "image/*" -> photo
                    else -> error("Unexpected material")
                }
                val uri = FileProvider.getUriForFile(app, app.packageName + ".probe", file)
                return Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
            }
        }
        val notebook = TabletNotebook(app)
        notebook.clear()
        instrumentation.addMonitor(files)
        try {
            val doc = PdfDocument()
            try {
                for (n in 1..2) {
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(400, 600, n).create())
                    page.canvas.drawColor(if (n == 1) Color.RED else Color.BLUE)
                    doc.finishPage(page)
                }
                pdf.outputStream().use { doc.writeTo(it) }
            } finally {
                doc.close()
            }
            val picture = Bitmap.createBitmap(128, 96, Bitmap.Config.ARGB_8888)
            picture.eraseColor(Color.GREEN)
            photo.outputStream().use { assertTrue(picture.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            picture.recycle()
            ActivityScenario.launch(MainActivity::class.java).use { ui ->
                ui.click("添加材料")
                await("Choose a local PDF from the attachment menu") {
                    val root = automation.rootInActiveWindow ?: return@await false
                    if (root.findAccessibilityNodeInfosByText("从相册选择").none { it.isVisibleToUser }) return@await false
                    root.findAccessibilityNodeInfosByText("打开 PDF").firstOrNull {
                        it.isVisibleToUser && it.isClickable
                    }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
                dialogAction("使用新教材", "使用教材")
                ui.expect("我的教材 · 第 1 页")
                ui.write("第一页的问题")
                ui.click("下一页")
                ui.expect("我的教材 · 第 2 页")
                ui.expectDraft("")
                ui.write("第二页的问题")
                ui.click("拍题提示", viaMenu = true)
                ui.click("从相册选择")
                dialogAction("使用新题图", "使用题图")
                ui.expect("我的题图")
                ui.onScreen("The selected photo is visible") {
                    action("放大当前材料")?.getGlobalVisibleRect(Rect()) == true
                }
                ui.write("自己的解题过程")
                ui.click("学习首页", viaMenu = true)
                ui.click("试读教材")
                ui.click("练一道同类题")
                ui.expect("练习题 · 示例")
                ui.expectDraft("")
                ui.click("查看一级提示")
                ui.click("查看二级提示")
                ui.click("查看三级提示")
                ui.click("重新练习")
                ui.expect("先自己检查")
                ui.click("拍题提示", viaMenu = true)
                ui.expect("我的题图")
                ui.expectDraft("自己的解题过程")
                ui.click("查看一级提示")
                dialogAction("连接模型后发送", "继续编辑")
                ui.expect("0 / 3")
                ui.click("学教材", viaMenu = true)
                ui.expect("我的教材 · 第 2 页")
                ui.expectDraft("第二页的问题")
                ui.click("上一页")
                ui.expect("我的教材 · 第 1 页")
                ui.expectDraft("第一页的问题")
            }
        } finally {
            instrumentation.removeMonitor(files)
            notebook.clear()
            // Instrumentation can kill the process before the last asynchronous cleanup finishes.
            assertTrue(notebook.prefs.edit().commit())
            pdf.delete()
            photo.delete()
        }
    }
}
