package com.kkgosu.reasoned

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RectF
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kkgosu.reasoned.controllers.StudyProbe
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import com.kkgosu.reasoned.fragments.tablet.TabletNotebook
import com.kkgosu.reasoned.fragments.tablet.ThreadText
import com.kkgosu.reasoned.fragments.tablet.parseRegion
import com.kkgosu.reasoned.fragments.tablet.regionQuestion
import com.kkgosu.reasoned.storage.ProbeMedia
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated, unconfigured debug emulator only. No external documents, accounts or HTTP. */
@RunWith(AndroidJUnit4::class)
class TabletPersonalTest {
    private val app get() = ApplicationProvider.getApplicationContext<ReasonedApplication>()

    @Test fun upgradeKeepsLearnerTextAndPositionsWithoutSampleLessons() {
        assumeTrue(app.packageName.endsWith(".debug") && app.resources.configuration.smallestScreenWidthDp >= 600)
        val prefs = app.getSharedPreferences("tablet.study", Context.MODE_PRIVATE)
        val notebook = TabletNotebook(app)
        notebook.clear()
        try {
            val seed = JSONArray().put("正方向可以自己选吗？")
                .put("可以。选好后，力和加速度都要遵循同一个约定。把坐标轴反过来，分量的符号也会跟着改变。")
            val followUp = JSONArray().put("那速度呢？").put("速度也有方向。")
            val file = notebook.staging()
            assertTrue(prefs.edit()
                .putString("example.1.turns", JSONArray().put(seed).put(followUp).toString())
                .putString("example.2.turns", JSONArray().put(followUp).toString())
                .putString("sample.1.draft", "保留我的问题")
                .putString("sample.photo.draft", "我的想法")
                .putString("recent", "example.1,example.2,book.48")
                .putString("file.PAGE", file.name)
                .putString("book.48.draft", "第 48 页")
                .putString("new.draft", "明天继续")
                .putInt("page", 48).putBoolean("dark", true).commit())
            val upgraded = TabletNotebook(app)
            val ids = upgraded.recent()
            assertFalse(prefs.all.keys.any { it.startsWith("sample.") || it.startsWith("example.") })
            assertEquals(ids, TabletNotebook(app).recent())
            assertEquals(4, ids.count { it.startsWith("chat.") })
            assertEquals(listOf("那速度呢？" to "速度也有方向。"), upgraded.load(ids[0]).turns)
            assertEquals(upgraded.load(ids[0]).turns, upgraded.load(ids[1]).turns)
            assertTrue(ids.map { upgraded.load(it).draft }.containsAll(listOf("保留我的问题", "我的想法", "第 48 页")))
            assertEquals(48, upgraded.page)
            assertEquals("明天继续", upgraded.load("new").draft)
            upgraded.calibrate(42)
            assertEquals(43, TabletNotebook(app).printed(49))
            assertNull(upgraded.printed(6))
            upgraded.page = 49
            upgraded.draft("book.49", "第 49 页")
            upgraded.calibrate(null)
            assertNull(upgraded.printed(49))
            assertEquals("第 48 页", upgraded.load("book.48").draft)
            upgraded.calibrate(43)
            upgraded.replace(Task.PAGE, upgraded.staging(), "教材.pdf")
            assertFalse(file.exists())
            assertNull(upgraded.printed(49))
            assertEquals(1, upgraded.page)
            assertEquals("", upgraded.load("book.49").draft)
            assertEquals("明天继续", upgraded.load("new").draft)
            repeat(42) { upgraded.save(upgraded.newChat(), ThreadText("新问题 $it")) }
            assertEquals(40, upgraded.recent().size)
        } finally {
            notebook.clear()
            assertTrue(prefs.edit().remove("dark").commit())
        }
    }

    @Test fun cropPayloadContainsOnlySelectedPixelsAndNoHistory() {
        val bitmap = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.RED)
        for (x in 60 until 180) for (y in 30 until 90) bitmap.setPixel(x, y, Color.BLUE)
        try {
            val page = StudyProbe.Input(Task.PAGE, 3, "0000", "data:image/jpeg;base64,/9j/2Q==")
            val preview = ProbeMedia.Preview(page, bitmap, 5, false)
            val box = requireNotNull(parseRegion("0.25,0.25,0.75,0.75"))
            val question = preview.regionQuestion("解释这一步", box)
            assertTrue(question.regionOnly)
            assertTrue(question.history.isEmpty())
            val url = requireNotNull(question.image).imageUrl
            assertNotEquals(page.imageUrl, url)
            val bytes = Base64.decode(url.substringAfter(','), Base64.NO_WRAP)
            val picture = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            assertEquals(120, picture.width)
            assertEquals(60, picture.height)
            assertTrue(Color.blue(picture.getPixel(0, 0)) > 240)
            assertTrue(Color.blue(picture.getPixel(119, 59)) > 240)
            picture.recycle()
            assertNull(parseRegion("0.9,0.1,0.3,0.4"))
            assertNull(parseRegion("NaN,0,1,1"))
            assertNull(parseRegion("text"))
            assertTrue(runCatching { preview.regionQuestion("问", RectF(0f, 0f, .0001f, 1f)) }.isFailure)
            assertFalse(bitmap.isRecycled)
        } finally {
            bitmap.recycle()
        }
    }
}
