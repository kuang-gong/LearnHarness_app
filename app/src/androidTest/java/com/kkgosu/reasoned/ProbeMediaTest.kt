package com.kkgosu.reasoned

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kkgosu.reasoned.controllers.ProbeRehearsal
import com.kkgosu.reasoned.controllers.StudyProbe
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import com.kkgosu.reasoned.storage.ProbeMedia
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProbeMediaTest {
    private val app get() = ApplicationProvider.getApplicationContext<ReasonedApplication>()
    private val temp get() = File(app.cacheDir, "m0-docs")
    private fun uri(file: File) = FileProvider.getUriForFile(app, app.packageName + ".probe", file)

    @Test fun twoPagesAndAnExerciseTraverseBothOfflineAdapters() = runBlocking {
        val media = ProbeMedia(app)
        val first = media.preview(Task.PAGE, null, 1)
        val second = media.preview(Task.PAGE, null, 2)
        val question = media.preview(Task.HINT, null, 1)
        assertEquals(2, first.pages)
        assertEquals(2, second.input.page)
        assertEquals(1, question.pages)
        assertFalse(first.bitmap.sameAs(second.bitmap))
        for (preview in listOf(first, second, question)) {
            val input = preview.input
            assertTrue(preview.sample)
            assertTrue(input.code.matches(Regex("[0-9]{4}")))
            val bytes = Base64.decode(input.imageUrl.substringAfter(','), Base64.DEFAULT)
            assertTrue(bytes.size in 10_000..750_000)
            assertTrue(preview.bitmap.sameAs(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)))
            val expected = when (preview) {
                first -> "滑块"
                second -> "正方向"
                else -> StudyProbe.hints.getValue("direction")
            }
            for (plan in listOf(false, true)) {
                val output = StudyProbe.run(input, ProbeRehearsal.MODEL, plan, ProbeRehearsal.provider(input, plan))
                assertTrue(output.contains(expected))
            }
        }
        assertTrue(temp.listFiles().isNullOrEmpty())
    }

    @Test fun correctsCameraRotationAndDropsMetadata() {
        val media = ProbeMedia(app)
        val file = File.createTempFile("camera-", ".jpg", File(app.cacheDir, "m0-photo").apply { mkdirs() })
        try {
            file.outputStream().use {
                Bitmap.createBitmap(3000, 1800, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it)
            }
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                setAttribute(ExifInterface.TAG_MAKE, "test camera")
                saveAttributes()
            }
            val photo = media.preview(Task.HINT, uri(file), 1)
            assertFalse(photo.sample)
            assertEquals(864, photo.bitmap.width)
            assertTrue(photo.bitmap.height in 1440..1540)
            val jpg = Base64.decode(photo.input.imageUrl.substringAfter(','), Base64.DEFAULT)
            assertNull(ExifInterface(jpg.inputStream()).getAttribute(ExifInterface.TAG_MAKE))
            assertTrue(temp.listFiles().isNullOrEmpty())
        } finally { file.delete() }
    }

    @Test fun aRestartCleansOnlyOrphanedMedia() {
        val photos = File(app.cacheDir, "m0-photo").apply { mkdirs() }
        val now = System.currentTimeMillis()
        val interrupted = File.createTempFile("page-", ".pdf", temp.apply { mkdirs() })
        val old = File.createTempFile("shot-", ".jpg", photos)
        val pending = File.createTempFile("shot-", ".jpg", photos)
        val unrelated = File.createTempFile("other-", ".jpg", photos)
        try {
            assertTrue(old.setLastModified(now - 2 * 86400000L))
            assertTrue(unrelated.setLastModified(now - 2 * 86400000L))
            ProbeMedia.cleanAfterRestart(app, now)
            assertFalse(interrupted.exists())
            assertFalse(old.exists())
            assertTrue(pending.exists())
            assertTrue(unrelated.exists())
        } finally { listOf(interrupted, old, pending, unrelated).forEach { it.delete() } }
    }

    @Test fun rejectsUnsharedFilesAndInvalidInputsWithoutKeepingCopies() {
        val media = ProbeMedia(app)
        val file = File.createTempFile("broken-", ".jpg", File(app.cacheDir, "m0-photo").apply { mkdirs() })
        try {
            file.writeText("not media")
            assertTrue(runCatching { uri(File(temp, "secret")) }.isFailure)
            assertTrue(runCatching { media.preview(Task.HINT, Uri.fromFile(file), 1) }.isFailure)
            assertTrue(runCatching { media.preview(Task.PAGE, null, 3) }.isFailure)
            for (task in Task.entries) assertTrue(runCatching { media.preview(task, uri(file), 1) }.isFailure)
            assertTrue(temp.listFiles().isNullOrEmpty())
        } finally { file.delete() }
    }
}
