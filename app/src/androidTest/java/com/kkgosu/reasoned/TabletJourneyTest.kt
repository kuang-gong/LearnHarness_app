package com.kkgosu.reasoned

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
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
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import com.kkgosu.reasoned.fragments.tablet.TabletNotebook
import com.kkgosu.reasoned.fragments.tablet.notes
import com.kkgosu.reasoned.fragments.tablet.index
import com.kkgosu.reasoned.fragments.tablet.Section
import com.kkgosu.reasoned.fragments.tablet.Skill
import com.kkgosu.reasoned.fragments.tablet.evidence
import com.kkgosu.reasoned.fragments.tablet.saveIndex
import com.kkgosu.reasoned.fragments.tablet.writeNote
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
            if (!switched) switched = (action("讲解") ?: action("提示"))?.performClick() == true
            false
        }
    }

    private fun editable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            editable(child)?.let { return it }
        }
        return null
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

    private fun ActivityScenario<MainActivity>.expectMaterial(label: String) {
        onScreen("Material: $label") {
            if (filterIsInstance<TextView>().any { it.text.contains(label) && it.getGlobalVisibleRect(Rect()) })
                return@onScreen true
            (action("教材") ?: action("题目"))?.takeUnless { it.isSelected }?.performClick()
            false
        }
    }

    private fun ActivityScenario<MainActivity>.choosePhoto() {
        click("拍题提示", viaMenu = true)
        dialogAction("选择题图", "从相册选择")
        dialogAction("使用新题图", "使用题图")
        expectMaterial("我的题图")
    }

    // Simulate previously received hints on the imported file. No account or model calls.
    private fun cacheHints(notebook: TabletNotebook) {
        assertTrue(notebook.file(Task.HINT)?.isFile == true)
        assertTrue(notebook.prefs.edit()
            .putString("photo.hint.1", "先找方向")
            .putString("photo.hint.2", "试着做投影")
            .putString("photo.hint.3", "再核对符号")
            .commit())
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
            withLocalMaterials { notebook ->
                ActivityScenario.launch(MainActivity::class.java).use { ui ->
                    ui.expect("未配置")
                    ui.onScreen("Fresh home has no synthetic history or resume card") {
                        action("打开 PDF") != null && action("拍一道题") != null &&
                            action("最近对话") == null && none {
                                it is TextView && (it.text.contains("示例") || it.text.contains("继续学习"))
                            }
                    }
                    ui.write(homeDraft)
                    ui.click("发送")
                    dialogAction("连接模型后发送", "继续编辑")
                    ui.expectDraft(homeDraft)
                    ui.click("拍一道题")
                    dialogAction("选择题图", "取消")
                    ui.expectDraft(homeDraft)
                    ui.click("打开 PDF")
                    dialogAction("使用新教材", "取消")
                    ui.expectDraft(homeDraft)
                    assertTrue(notebook.recent().isEmpty() && notebook.lastMaterial() == null)

                    ui.click("打开 PDF")
                    dialogAction("使用新教材", "使用教材")
                    ui.expectMaterial("我的教材 · 第 1 页")
                    ui.expectDraft(homeDraft)
                    ui.expectMaterial("我的教材 · 第 1 页")
                    ui.click("下一页")
                    ui.expectMaterial("我的教材 · 第 2 页")
                    ui.expectDraft("")
                    ui.write(bookDraft)
                    rotate(portrait, Configuration.ORIENTATION_PORTRAIT)
                    ui.expectMaterial("我的教材 · 第 2 页")
                    ui.expectDraft(bookDraft)

                    rotate(landscape, Configuration.ORIENTATION_LANDSCAPE)
                    ui.choosePhoto()
                    ui.expectDraft("")
                    cacheHints(notebook)
                    ui.click("查看一级提示")
                    ui.click("查看二级提示")
                    ui.expect("试着做投影")
                    ui.click("学教材", viaMenu = true)
                    ui.expectMaterial("我的教材 · 第 2 页")
                    ui.expectDraft(bookDraft)
                    ui.click("学习首页", viaMenu = true)
                    ui.expectDraft("")
                    ui.click("继续阅读")
                    ui.expectMaterial("我的教材 · 第 2 页")
                    ui.expectDraft(bookDraft)
                }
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
        TabletNotebook(app).clear()
        ActivityScenario.launch(MainActivity::class.java).use { ui ->
            ui.click("知识图谱", viaMenu = true)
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
            await("Return directly to the tablet home screen") {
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

    private fun withLocalMaterials(export: File? = null, run: (TabletNotebook) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dir = File(app.cacheDir, "m0-photo").apply { mkdirs() }
        val pdf = File.createTempFile("test-tablet-", ".pdf", dir)
        val photo = File.createTempFile("test-tablet-", ".jpg", dir)
        val files = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action == Intent.ACTION_CREATE_DOCUMENT && export != null) {
                    assertTrue(intent.type == "text/markdown" && intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
                    val uri = FileProvider.getUriForFile(app, app.packageName + ".probe", export)
                    return Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
                }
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
            run(notebook)
        } finally {
            instrumentation.removeMonitor(files)
            notebook.clear()
            // Instrumentation can kill the process before the last asynchronous cleanup finishes.
            assertTrue(notebook.prefs.edit().commit())
            pdf.delete()
            photo.delete()
        }
    }

    @Test
    fun selectedRegionAndPageNumberStayWithOnePageUntilRemoved() {
        assumeTrue(app.resources.configuration.smallestScreenWidthDp >= 600 && app.packageName.endsWith(".debug"))
        withLocalMaterials { notebook ->
            ActivityScenario.launch(MainActivity::class.java).use { ui ->
                ui.click("打开 PDF")
                dialogAction("使用新教材", "使用教材")
                ui.expectMaterial("我的教材 · 第 1 页")
                ui.click("下一页")
                ui.expectMaterial("我的教材 · 第 2 页")
                ui.click("第 2 页，共 2 页，点按跳页或校准印刷页码")
                dialogAction("跳转到指定页", "校准印刷页码")
                await("Set physical page to printed page 1") {
                    val root = automation.rootInActiveWindow ?: return@await false
                    if (root.findAccessibilityNodeInfosByText("保存并返回").isEmpty()) return@await false
                    val text = editable(root) ?: return@await false
                    val args = android.os.Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "1")
                    }
                    text.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                }
                dialogAction("校准印刷页码", "保存并返回")
                ui.expect("书页 1 · PDF 2")
                assertTrue(notebook.printed(2) == 1)
                ui.click("框选")
                ui.click("教材第 2 页，拖动框选或点按选中间区域")
                ui.click("加入提问")
                ui.expect("仅附选区")
                ui.write("请解释这张局部图")
                ui.recreate()
                ui.expectDraft("请解释这张局部图")
                ui.expect("仅附选区")
                ui.click("移除选区")
                ui.expect("仅发送文字")
                ui.click("发送")
                dialogAction("连接模型后发送", "继续编辑")
                ui.expectDraft("请解释这张局部图")
                ui.expectMaterial("我的教材 · 第 2 页")
                ui.click("上一页")
                ui.expectMaterial("我的教材 · 第 1 页")
                ui.expectDraft("")
                ui.expectMaterial("我的教材 · 第 1 页")
                ui.click("下一页")
                ui.expectMaterial("我的教材 · 第 2 页")
                ui.expectDraft("请解释这张局部图")
                ui.expect("仅发送文字")
                ui.click("附上整页")
                ui.onScreen("Full-page mode only after explicit reattachment") { action("讲解本页") != null }
            }
        }
    }

    @Test
    fun localMaterialsKeepIndependentDraftsAcrossHistoryAndHintReset() {
        assumeTrue(app.resources.configuration.smallestScreenWidthDp >= 650 && app.packageName.endsWith(".debug"))
        withLocalMaterials { notebook ->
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
                ui.expectMaterial("我的教材 · 第 1 页")
                ui.expectDraft("")
                ui.write("第一页的问题")
                ui.expectMaterial("我的教材 · 第 1 页")
                ui.click("下一页")
                ui.expectMaterial("我的教材 · 第 2 页")
                ui.expectDraft("")
                ui.write("第二页的问题")
                ui.click("打开 PDF")
                dialogAction("使用新教材", "取消")
                ui.expectMaterial("我的教材 · 第 2 页")
                ui.expectDraft("第二页的问题")
                ui.choosePhoto()
                ui.onScreen("The selected photo is visible") {
                    action("当前题图，点按放大")?.getGlobalVisibleRect(Rect()) == true
                }
                ui.expectDraft("")
                ui.write("自己的解题过程")
                notebook.save("photo.current", notebook.load("photo.current").apply {
                    turns.add("检查摩擦力方向" to "试着画出受力图。")
                })
                ui.click("学习首页", viaMenu = true)
                ui.click("全部对话")
                ui.click("教材")
                ui.write("摩擦力")
                ui.expect("没有找到相关记录")
                ui.click("拍题")
                ui.expect("拍题提示  ·  有未发送的问题")
                ui.onScreen("Open the filtered photo result, not the navigation shortcut") {
                    lastOrNull { it.contentDescription == "检查摩擦力方向" && it.isClickable && it.isLaidOut }
                        ?.performClick() == true
                }
                ui.expectMaterial("我的题图")
                ui.expectDraft("自己的解题过程")
                ui.click("返回")
                ui.expectDraft("摩擦力")
                ui.onScreen("History remembers its photo filter") { action("拍题")?.isSelected == true }
                ui.click("清空关键词")
                ui.expectDraft("")
                ui.click("返回")
                cacheHints(notebook)
                ui.click("继续拍题")
                ui.expectMaterial("我的题图")
                ui.expectDraft("自己的解题过程")
                ui.click("查看一级提示")
                ui.click("查看二级提示")
                ui.click("查看三级提示")
                ui.expect("3 / 3")
                ui.click("重新练习")
                dialogAction("重新练习这道题", "取消")
                ui.expect("3 / 3")
                ui.click("重新练习")
                dialogAction("重新练习这道题", "重新练习")
                ui.expect("0 / 3")
                ui.expectDraft("自己的解题过程")
                ui.click("查看一级提示")
                dialogAction("连接模型后发送", "继续编辑")
                ui.expect("0 / 3")
                ui.click("学教材", viaMenu = true)
                ui.expectMaterial("我的教材 · 第 2 页")
                ui.expectDraft("第二页的问题")
                ui.expectMaterial("我的教材 · 第 2 页")
                ui.click("上一页")
                ui.expectMaterial("我的教材 · 第 1 页")
                ui.expectDraft("第一页的问题")
            }
        }
    }

    private fun ActivityScenario<MainActivity>.writeField(prompt: String, value: String) = onScreen(prompt) {
        val control = filterIsInstance<EditText>().firstOrNull { it.hint?.contains(prompt) == true }
            ?: return@onScreen false
        control.setText(value)
        true
    }

    @Test fun clipEditAndRecoverANoteFromAnotherPageWithoutSending() {
        assumeTrue(app.resources.configuration.smallestScreenWidthDp >= 600 && app.packageName.endsWith(".debug"))
        withLocalMaterials { notebook ->
            notebook.clear(true)
            try {
                ActivityScenario.launch(MainActivity::class.java).use { ui ->
                    ui.click("打开 PDF")
                    dialogAction("使用新教材", "使用教材")
                    ui.expectMaterial("我的教材 · 第 1 页")
                    ui.click("学习首页", viaMenu = true)
                    ui.expect("继续阅读")
                    notebook.save("book.1", notebook.load("book.1").apply {
                        explanation = "先画受力图，再确定正方向。"
                        draft = "我还没有发送的问题"
                    })
                    ui.click("继续阅读")
                    ui.expectDraft("我还没有发送的问题")
                    ui.click("摘录整段")
                    ui.click("撤销")
                    await("Only the clipping was removed") { notebook.notes().isEmpty() }
                    ui.click("摘录整段")
                    ui.click("查看")
                    ui.writeField("笔记标题", "力的分解")
                    ui.writeField("写下你的想法", "以后先画图")
                    await("Auto-save local note") { notebook.notes().singleOrNull()?.body == "以后先画图" }
                    ui.recreate()
                    ui.onScreen("Note restored") { filterIsInstance<EditText>().any { it.text.toString() == "以后先画图" } }
                    ui.click("讲解")
                    ui.expectDraft("我还没有发送的问题")
                    ui.expectMaterial("我的教材 · 第 1 页")
                    ui.click("下一页")
                    ui.expectMaterial("我的教材 · 第 2 页")
                    ui.click("笔记")
                    ui.click("PDF 1 · 本页讲解  ·  回到原文")
                    ui.expect("先画受力图，再确定正方向。")
                    ui.click("查看教材   ·   PDF 1")
                    ui.expect("当前阅读位置未改变")
                    ui.click("回到当前")
                    assertTrue(notebook.page == 2)
                    ui.click("查看全部笔记")
                    ui.writeField("搜索标题", "先画图")
                    ui.click("力的分解")
                    ui.onScreen("Search found the note") {
                        filterIsInstance<EditText>().any { it.text.toString() == "以后先画图" }
                    }
                    ui.click("回到当前")
                    ui.click("打开 PDF")
                    dialogAction("使用新教材", "取消")
                    ui.onScreen("Prior note is retained when replacement is cancelled") {
                        filterIsInstance<EditText>().any { it.text.toString() == "以后先画图" }
                    }
                    assertTrue(notebook.page == 2 && !notebook.notes().single().independent)
                    ui.click("打开 PDF")
                    dialogAction("使用新教材", "替换并保留笔记")
                    ui.expectMaterial("我的教材 · 第 1 页")
                    assertTrue(notebook.notes().single().independent)
                    ui.click("学习首页", viaMenu = true)
                    ui.click("最近对话", viaMenu = true)
                    ui.click("全部笔记")
                    ui.click("独立笔记")
                    ui.click("力的分解")
                    ui.expect("原文不可用")
                }
            } finally { notebook.clear(true) }
        }
    }

    private fun dialogText(hint: String, value: String) = await("Enter $hint") {
        val root = automation.rootInActiveWindow ?: return@await false
        fun field(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isEditable && node.hintText?.toString() == hint) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                field(child)?.let { return it }
            }
            return null
        }
        val input = field(root) ?: return@await false
        input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        })
    }

    @Test fun buildChapterLinkTwoPagesAndReturnWithoutChangingReadingPosition() {
        assumeTrue(app.resources.configuration.smallestScreenWidthDp >= 600 && app.packageName.endsWith(".debug"))
        withLocalMaterials { notebook ->
            ActivityScenario.launch(MainActivity::class.java).use { ui ->
                ui.click("打开 PDF")
                dialogAction("使用新教材", "使用教材")
                ui.expectMaterial("我的教材 · 第 1 页")
                ui.click("下一页")
                ui.expectMaterial("我的教材 · 第 2 页")
                notebook.save("book.1", notebook.load("book.1").apply {
                    explanation = "正方向与重力投影"
                    turns.add("换一个方向呢" to "同页的补充")
                })
                ui.click("目录")
                ui.click("手动建目录")
                dialogText("章名", "相互作用")
                dialogText("小节名", "力的分解")
                dialogText("起始页", "1")
                dialogText("结束页", "2")
                dialogAction("添加小节", "保存小节")
                ui.click("补录讲解")
                ui.writeField("搜索本书", "正方向")
                ui.click("核对归属")
                dialogText("多个页码用逗号分开", "1,2")
                dialogAction("核对讲解归属", "确认关联")
                ui.click("补录讲解")
                ui.writeField("搜索本书", "同页")
                ui.click("核对归属")
                dialogAction("核对讲解归属", "确认关联")
                ui.click("讲解")
                ui.recreate()
                ui.expect("已筛选")
                ui.click("显示全部")
                ui.click("正方向与重力投影")
                ui.click("查看教材 · PDF 1")
                ui.expect("当前阅读位置未改变")
                ui.click("本页讲解")
                ui.expect("共 2 条")
                ui.click("回到当前")
                ui.expectMaterial("我的教材 · 第 2 页")
                assertTrue(notebook.page == 2)
                notebook.calibrate(1)
                assertTrue(notebook.index().onPage(1).size == 2)
                ui.click("目录")
                ui.click("整理目录")
                ui.click("力的分解")
                dialogAction("力的分解", "隐藏")
                ui.click("撤销")
                ui.click("返回")
                ui.expect("力的分解")
            }
        }
    }

    private fun ActivityScenario<MainActivity>.checkChoice(prefix: String) = onScreen(prefix) {
        val box = filterIsInstance<android.widget.CheckBox>().firstOrNull { it.text.startsWith(prefix) }
            ?: return@onScreen false
        if (!box.isChecked) box.performClick()
        box.isChecked
    }

    @Test fun associateAnAnswerRehearseCompareAndUnlinkOnlyOneSkill() {
        assumeTrue(app.resources.configuration.smallestScreenWidthDp >= 600 && app.packageName.endsWith(".debug"))
        withLocalMaterials { notebook ->
            ActivityScenario.launch(MainActivity::class.java).use { ui ->
                ui.click("打开 PDF")
                dialogAction("使用新教材", "使用教材")
                ui.expectMaterial("我的教材 · 第 1 页")
                ui.click("学习首页", viaMenu = true)
                ui.expect("继续阅读")
                notebook.save("book.1", notebook.load("book.1").apply {
                    explanation = "沿斜面分解重力，如何选取正方向？"
                    turns.add("我先选沿斜面向下为正。" to "看重力在斜面方向的投影。")
                    turns.add("所以投影为正。" to "正负号判断正确。")
                    draft = "待核对的问题"
                })
                val section = Section("相互作用", "力的分解", 1, 2)
                notebook.saveIndex(notebook.index().copy(sections = listOf(section)), 2)
                ui.click("继续阅读")
                ui.expectDraft("待核对的问题")
                ui.click("评估")
                ui.click("力的分解")
                ui.click("解题应用")
                ui.expect("尚未验证")
                ui.click("关联作答")
                for (word in listOf("我先选", "投影为正")) {
                    ui.writeField("搜索我的发言", word)
                    ui.checkChoice("PDF 1")
                }
                ui.checkChoice("A   概念理解")
                ui.recreate()
                for ((role, query) in listOf("原题" to "分解重力", "收到的帮助" to "看重力", "分项反馈原文" to "判断正确")) {
                    ui.click("选择$role")
                    dialogText("搜索老师原文", query)
                    await("Select $role") {
                        val root = automation.rootInActiveWindow ?: return@await false
                        val box = root.findAccessibilityNodeInfosByText("PDF 1").singleOrNull() ?: return@await false
                        box.isCheckable && box.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                    dialogAction("选择$role", "确认选择")
                }
                ui.checkChoice("解题应用反馈")
                ui.checkChoice("已核对原文")
                ui.click("确认关联")
                ui.expect("作答摘录")
                val first = notebook.evidence().records.single()
                assertTrue(first.answers.size == 2 && first.skills == setOf(Skill.A, Skill.C))
                assertTrue(first.feedbackSkills == setOf(Skill.C) && first.hasHelp)
                ui.click("核对原题、作答和提示")
                ui.expect("沿斜面分解重力")
                ui.click("再练一道")
                ui.writeField("写下或粘贴", "改为沿斜面向上呢？")
                ui.writeField("记录这次", "投影为负。")
                ui.recreate()
                ui.click("保存本次作答")
                ui.click("返回")
                ui.click("对照作答")
                ui.expect("共 2 次作答")
                ui.expect("看重力在斜面方向的投影")
                ui.click("查看原作答")
                ui.expect("沿斜面分解重力")
                ui.click("解除关联")
                dialogAction("解除「解题应用」关联", "解除")
                ui.expect("解题应用")
                val log = notebook.evidence()
                assertTrue(log.records.size == 2 && log.find(first.id)!!.skills == setOf(Skill.A))
                assertTrue(log.find(first.id)!!.help == first.help)
                assertTrue(log.records.last().ownAnswer == "投影为负。")
                ui.click("回到当前")
                ui.click("已关联作答 1 / 1")
                ui.expect("力的分解")
                ui.click("讲解")
                ui.expectDraft("待核对的问题")
            }
        }
    }

    @Test fun exportOnlyTheNoteAndKeepBothEditsAfterConflictAndRotation() {
        assumeTrue(app.resources.configuration.smallestScreenWidthDp >= 600 && app.packageName.endsWith(".debug"))
        val folder = File(app.cacheDir, "m0-photo").apply { mkdirs() }
        val target = File.createTempFile("export-test-", ".md", folder)
        try {
            withLocalMaterials(target) { notebook ->
                notebook.clear(true)
                try {
                    ActivityScenario.launch(MainActivity::class.java).use { ui ->
                        ui.click("打开 PDF")
                        dialogAction("使用新教材", "使用教材")
                        ui.expectMaterial("我的教材 · 第 1 页")
                        ui.click("讲解")
                        ui.write("仅保留在对话的问题")
                        ui.onActivity { activity ->
                            val input = activity.window.decorView.visibleViews().filterIsInstance<EditText>().single()
                            input.requestFocus()
                            val time = SystemClock.uptimeMillis()
                            val shortcut = KeyEvent(time, time, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_N, 0,
                                KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)
                            android.view.inputmethod.BaseInputConnection.setComposingSpans(input.text)
                            assertTrue(!activity.onKeyShortcut(KeyEvent.KEYCODE_N, shortcut))
                            android.view.inputmethod.BaseInputConnection.removeComposingSpans(input.text)
                            assertTrue(activity.dispatchKeyShortcutEvent(shortcut))
                        }
                        ui.writeField("笔记标题", "两次记录")
                        ui.writeField("写下你的想法", "第一次记录")
                        ui.click("笔记选项")
                        dialogAction("笔记选项", "导出 Markdown 文件")
                        await("Markdown reaches the selected file") { target.readText().contains("第一次记录") }
                        assertTrue(target.readText().startsWith("# 两次记录"))
                        assertTrue(!target.readText().contains("仅保留在对话"))
                        val first = notebook.notes().single()
                        notebook.writeNote(first.copy(body = "另一个窗口的新内容"))
                        ui.writeField("写下你的想法", "本窗口的改动")
                        ui.expect("未保存")
                        ui.recreate()
                        ui.onScreen("The conflicting draft survives a window change") {
                            filterIsInstance<EditText>().any { it.text.toString() == "本窗口的改动" }
                        }
                        ui.click("讲解")
                        dialogAction("这份笔记已有更新", "处理草稿")
                        dialogAction("保护当前草稿", "另存为独立笔记")
                        await("The original and the separate note both survive") { notebook.notes().size == 2 }
                        assertTrue(notebook.notes().single { it.independent }.body == "本窗口的改动")
                        assertTrue(notebook.notes().single { !it.independent }.body == "另一个窗口的新内容")
                        ui.click("讲解")
                        ui.expectDraft("仅保留在对话的问题")
                    }
                } finally { notebook.clear(true) }
            }
        } finally { target.delete() }
    }
}
