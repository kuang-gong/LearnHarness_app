package com.kkgosu.reasoned

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.pdf.PdfDocument
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kkgosu.reasoned.api.Connections
import com.kkgosu.reasoned.api.ProviderFailure
import com.kkgosu.reasoned.controllers.ProbeTarget
import com.kkgosu.reasoned.controllers.StudyProbe
import com.kkgosu.reasoned.storage.ProbeMedia
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** No actual authorization, provider request, or personal files. Disposable emulator only. */
@RunWith(AndroidJUnit4::class)
class ProbeJourneyTest {
    private val app get() = ApplicationProvider.getApplicationContext<ReasonedApplication>()

    private fun settle() = InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(450, 5000)

    private fun ActivityScenario<MainActivity>.await(
        step: String = "Expected screen state", condition: MainActivity.() -> Boolean
    ) = runBlocking {
        var ready = false
        withTimeoutOrNull(10000) {
            while (!ready) {
                onActivity { ready = it.condition() }
                if (!ready) delay(30)
            }
        }
        assertTrue(step, ready)
    }

    private fun ActivityScenario<MainActivity>.click(id: Int) {
        await("Waiting for " + app.resources.getResourceEntryName(id)) {
            findViewById<View>(id)?.let { it.isShown && it.isEnabled && it.isLaidOut && it.hasWindowFocus() } == true
        }
        onActivity {
            val control = it.findViewById<View>(id)
            // A RadioGroup consumes the checked change without registering a click listener.
            val clicked = control.performClick()
            if (control is RadioButton) assertTrue(control.isChecked)
            else assertTrue(it.resources.getResourceEntryName(id), clicked)
        }
        if (id == R.id.home_probe) settle()
    }

    private fun MainActivity.text(id: Int) = findViewById<TextView>(id)?.text?.toString().orEmpty()

    private fun dialog(id: Int, click: Boolean) = runBlocking {
        val label = app.getString(id)
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        withTimeout(6000) {
            while (true) {
                var node = ui.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)
                    ?.firstOrNull { it.text?.toString() == label }
                if (!click && node != null) break
                while (node != null && !node.isClickable) node = node.parent
                if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) break
                delay(30)
            }
        }
    }

    @Test fun pageSwitchAndHintStayLocalAndNeverRestoreOutputAsANewAnswer() {
        val before = app.sessions.list()
        ActivityScenario.launch(MainActivity::class.java).use { ui ->
            ui.click(R.id.home_probe)
            ui.click(R.id.probe_run)
            ui.await { text(R.id.probe_result).contains("先单独看滑块") }
            ui.click(R.id.probe_next)
            ui.await { text(R.id.probe_page) == getString(R.string.probe_page, 2, 2) }
            ui.onActivity { assertEquals("", it.text(R.id.probe_result)) }
            ui.click(R.id.probe_run)
            ui.await { text(R.id.probe_result).contains("先让正方向") }
            ui.recreate()
            ui.await { text(R.id.probe_page) == getString(R.string.probe_page, 2, 2) }
            ui.onActivity { assertEquals("", it.text(R.id.probe_result)) }
            ui.click(R.id.probe_hint)
            ui.click(R.id.probe_run)
            ui.await { text(R.id.probe_result).endsWith(StudyProbe.hints.getValue("direction")) }
            ui.onActivity {
                assertEquals(app.getString(R.string.probe_passed), it.text(R.id.probe_status))
                assertFalse(it.text(R.id.probe_result).contains("sin"))
            }
        }
        assertEquals(before, app.sessions.list())
    }

    @Test fun setupRequiresHttpsAndCancellationStaysOnTheSamePreview() {
        val prefs = app.providerPreferences
        val old = prefs.getString("connection", null)
        val oldEndpoint = prefs.getString("custom_endpoint", null)
        val server = "https://test-" + UUID.randomUUID() + ".invalid/v1"
        val key = Connections.endpointId(server)
        val connection = Connections.customConnection(key)
        try {
            app.saveConnection(Connections.key("openai"))
            ActivityScenario.launch(MainActivity::class.java).use { ui ->
                ui.click(R.id.home_probe)
                ui.click(R.id.probe_send)
                dialog(R.string.probe_not_ready, false)
                dialog(R.string.probe_setup, true)
                ui.await("Settings is the active window") {
                    findViewById<View>(R.id.runtime_custom_url)?.let { it.isShown && it.hasWindowFocus() } == true
                }
                // Wait for AppKit's onShown and local credential state before editing the form.
                settle()
                ui.onActivity {
                    assertFalse(it.findViewById<View>(R.id.research_key).isShown)
                    assertFalse(it.findViewById<View>(R.id.runtime_key).isShown)
                    it.findViewById<EditText>(R.id.runtime_custom_url).setText("http://localhost/v1")
                    it.findViewById<Button>(R.id.runtime_custom_save).performClick()
                    assertEquals(app.getString(R.string.probe_bad_url),
                        it.findViewById<EditText>(R.id.runtime_custom_url).error.toString())
                    assertEquals(Connections.key("openai"), app.savedConnection())
                    it.findViewById<EditText>(R.id.runtime_custom_url).setText(server)
                    it.findViewById<View>(R.id.runtime_custom_keyless).performClick()
                    it.findViewById<Button>(R.id.runtime_custom_save).performClick()
                }
                ui.await("Custom endpoint saved and rendered") {
                    app.savedConnection() == connection && text(R.id.runtime_provider).contains(".invalid")
                }
                assertTrue(app.providerConfig(connection)?.keyless == true)
                settle()
                app.saveConnection(connection, "demo-model")
                ui.onActivity { it.onBackPressed() }
                ui.await("Model is selected after returning from settings") {
                    text(R.id.probe_connection).contains("demo-model")
                }
                settle()
                ui.click(R.id.probe_send)
                dialog(R.string.probe_choose_book, true)
                dialog(R.string.probe_confirm, false)
                dialog(R.string.probe_cancel, true)
                ui.onActivity {
                    assertEquals("", it.text(R.id.probe_result))
                    assertEquals("", it.text(R.id.probe_status))
                    assertEquals(it.getString(R.string.probe_page, 1, 2), it.text(R.id.probe_page))
                }
            }
            runBlocking {
                val target = requireNotNull(ProbeTarget.selected(app))
                app.saveConnection(connection, "changed-model")
                val input = ProbeMedia(app).preview(StudyProbe.Task.HINT, null, 1).input
                try {
                    target.send(app, input, StudyProbe.Check.STUDY)
                    fail("A stale billing selection must stop before the transport")
                } catch (failure: ProviderFailure) {
                    assertEquals("probe_changed", failure.reason)
                }
            }
        } finally {
            prefs.edit().putString("connection", old).putString("custom_endpoint", oldEndpoint)
                .remove("custom_url:$key").remove("custom_keyless:$key").remove("model:$connection").commit()
        }
    }

    @Test fun pickedMaterialUsesARealPreviewAndCannotReceiveTheSampleAnswer() {
        val files = File(app.cacheDir, "m0-photo/fixtures").apply { mkdirs() }
        val pdf = File.createTempFile("test-", ".pdf", files)
        val photo = File.createTempFile("test-", ".jpg", files)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val chosen = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_OPEN_DOCUMENT) return null
                assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
                assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
                assertFalse(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
                val file = when (intent.type) {
                    "application/pdf" -> pdf
                    "image/*" -> photo
                    else -> error("Unexpected type")
                }
                val uri = FileProvider.getUriForFile(app, app.packageName + ".probe", file)
                return Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
            }
        }
        try {
            val doc = PdfDocument()
            try {
                for (number in 1..2) {
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(400, 600, number).create())
                    page.canvas.drawColor(if (number == 1) Color.RED else Color.BLUE)
                    doc.finishPage(page)
                }
                pdf.outputStream().use(doc::writeTo)
            } finally { doc.close() }
            val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.GREEN)
            photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            bitmap.recycle()
            instrumentation.addMonitor(chosen)
            ActivityScenario.launch(MainActivity::class.java).use { ui ->
                fun checkPreview(color: Int) {
                    ui.await {
                        val preview = findViewById<ImageView>(R.id.probe_preview)
                        val image = (preview?.drawable as? BitmapDrawable)?.bitmap
                        val pixel = image?.getPixel(image.width / 2, image.height / 2)
                        pixel != null && Color.red(pixel) / 128 == Color.red(color) / 128 &&
                            Color.green(pixel) / 128 == Color.green(color) / 128 &&
                            Color.blue(pixel) / 128 == Color.blue(color) / 128
                    }
                    ui.onActivity {
                        assertEquals(View.GONE, it.findViewById<Button>(R.id.probe_run).visibility)
                        assertEquals("", it.text(R.id.probe_result))
                    }
                }
                ui.click(R.id.home_probe)
                ui.click(R.id.probe_pick)
                checkPreview(Color.RED)
                ui.click(R.id.probe_next)
                checkPreview(Color.BLUE)
                ui.click(R.id.probe_hint)
                ui.click(R.id.probe_pick)
                checkPreview(Color.GREEN)
                ui.click(R.id.probe_sample)
                ui.click(R.id.probe_run)
                ui.await { text(R.id.probe_result).endsWith(StudyProbe.hints.getValue("direction")) }
            }
            assertTrue(pdf.length() > 0 && photo.length() > 0)
        } finally {
            instrumentation.removeMonitor(chosen)
            pdf.delete()
            photo.delete()
        }
    }

    @Test fun unsafeAddressesCannotAppearAsReady() {
        assertTrue(ProbeTarget.validEndpoint("https://endpoint.invalid:8443/v1"))
        for (url in listOf("http://localhost/v1", "https://user:pass@host.invalid/v1",
            "https://host.invalid/v1?key=no", "https://host.invalid/v1/chat/completions",
            "https://host.invalid\\@other.invalid/v1")) assertFalse(ProbeTarget.validEndpoint(url))
    }
}
