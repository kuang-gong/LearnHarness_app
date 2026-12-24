package com.kkgosu.reasoned.storage

import com.kkgosu.reasoned.R
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.kkgosu.reasoned.controllers.StudyProbe
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import com.kkgosu.reasoned.model.LessonFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import kotlin.math.max
import kotlin.math.roundToInt

/** Re-encode a single page/image for requests. Only the M0 verification flow adds a challenge code. */
internal class ProbeMedia(context: Context) {
    private val app = context.applicationContext
    private val cache = File(app.cacheDir, "m0-docs").apply { mkdirs() }
    private val random = SecureRandom()

    companion object {
        // Remove only M0-owned leftovers after a killed process. An external camera might
        // still be writing a pending capture, so leave recent captures for result delivery.
        fun cleanAfterRestart(context: Context, now: Long = System.currentTimeMillis()) {
            val temporary = Regex("""(page-[0-9]+\.pdf|photo-[0-9]+\.img)""")
            val shot = Regex("""shot-[0-9]+\.jpg""")
            File(context.cacheDir, "m0-docs").listFiles()?.forEach {
                if (it.isFile && temporary.matches(it.name)) it.delete()
            }
            File(context.cacheDir, "m0-photo").listFiles()?.forEach {
                if (it.isFile && shot.matches(it.name) && now - it.lastModified() > 24 * 60 * 60 * 1000L) it.delete()
            }
        }
    }

    class Preview(val input: StudyProbe.Input, val bitmap: Bitmap, val pages: Int, val sample: Boolean)

    fun preview(task: Task, uri: Uri?, page: Int): Preview {
        require(uri == null || uri.scheme == "content")
        return render(task, uri, page, null)
    }

    /** A tablet import is staged privately. The caller replaces its prior copy only after decoding. */
    fun importTo(uri: Uri, file: File) {
        require(uri.scheme == "content")
        copyBounded(uri, file)
    }

    fun tabletPage(task: Task, file: File, page: Int): Preview = render(task, null, page, file)

    private fun render(task: Task, uri: Uri?, page: Int, local: File?): Preview {
        var pages = 1
        val source = if (task == Task.PAGE) {
            val temp = local ?: File.createTempFile("page-", ".pdf", cache)
            try {
                if (local == null) {
                    if (uri == null) samplePdf(temp) else copyBounded(uri, temp)
                }
                ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    PdfRenderer(descriptor).use { pdf ->
                        pages = pdf.pageCount
                        require(pages in 1..2000 && page in 1..pages)
                        pdf.openPage(page - 1).use { selected ->
                            val scale = 1400f / max(selected.width, selected.height).coerceAtLeast(1)
                            Bitmap.createBitmap(
                                (selected.width * scale).roundToInt().coerceAtLeast(1),
                                (selected.height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888
                            ).also {
                                it.eraseColor(Color.WHITE)
                                selected.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                    }
                }
            } finally { if (local == null) temp.delete() }
        } else if (local != null) decodePhotoFile(local)
        else if (uri == null) {
            Bitmap.createBitmap(1200, 652, Bitmap.Config.ARGB_8888).also {
                Canvas(it).apply { scale(2f, 2f); drawLesson(this, 0) }
            }
        } else decodePhoto(uri)
        val code = random.nextInt(10000).toString().padStart(4, '0')
        val width = if (local != null) source.width else source.width.coerceAtLeast(600)
        val stamp = if (local != null) 0 else max(56, width / 15)
        val marked = Bitmap.createBitmap(width, source.height + stamp, Bitmap.Config.ARGB_8888)
        try {
            Canvas(marked).apply {
                drawColor(Color.WHITE)
                drawBitmap(source, (width - source.width) / 2f, stamp.toFloat(), null)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(23, 58, 61)
                    textSize = stamp * .68f
                    isFakeBoldText = true
                }
                if (stamp > 0) drawText("M0   $code", 16f, stamp * .78f, paint)
            }
            val bytes = ByteArrayOutputStream()
            for (quality in listOf(90, 75, 58, 40)) {
                bytes.reset()
                check(marked.compress(Bitmap.CompressFormat.JPEG, quality, bytes))
                if (bytes.size() <= 750_000) break
            }
            require(bytes.size() in 1..750_000)
            val compressed = bytes.toByteArray()
            val url = "data:image/jpeg;base64," + Base64.encodeToString(compressed, Base64.NO_WRAP)
            return Preview(StudyProbe.Input(task, page, code, url),
                requireNotNull(BitmapFactory.decodeByteArray(compressed, 0, compressed.size)), pages, uri == null && local == null)
        } finally {
            marked.recycle()
            source.recycle()
        }
    }

    private fun copyBounded(uri: Uri, dest: File) {
        requireNotNull(app.contentResolver.openInputStream(uri)).use { input ->
            dest.outputStream().use { output ->
                val block = ByteArray(32 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(block)
                    if (read < 0) break
                    total += read
                    require(total <= LessonFile.MAX_BYTES)
                    output.write(block, 0, read)
                }
                require(total > 0)
            }
        }
    }

    private fun decodePhoto(uri: Uri): Bitmap {
        val temp = File.createTempFile("photo-", ".img", cache)
        try {
            copyBounded(uri, temp)
            return decodePhotoFile(temp)
        } finally { temp.delete() }
    }

    private fun decodePhotoFile(temp: File): Bitmap {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(temp.path, opts)
        require(opts.outWidth in 32..32768 && opts.outHeight in 32..32768)
        var sample = 1
        while (max(opts.outWidth, opts.outHeight) / sample > 2000) sample *= 2
        opts.inSampleSize = sample
        opts.inJustDecodeBounds = false
        val raw = requireNotNull(BitmapFactory.decodeFile(temp.path, opts))
        val orientation = runCatching {
            ExifInterface(temp.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
        }
        val scale = minOf(1f, 1440f / max(raw.width, raw.height))
        matrix.postScale(scale, scale)
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
            if (it !== raw) raw.recycle()
        }
    }

    /** Generate a real two-page PDF, exercising the same renderer as a picked file. */
    private fun samplePdf(file: File) {
        val pdf = PdfDocument()
        try {
            for (index in 1..2) {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(600, 326, index).create())
                drawLesson(page.canvas, index)
                pdf.finishPage(page)
            }
            file.outputStream().use(pdf::writeTo)
        } finally { pdf.close() }
    }

    private fun drawLesson(canvas: Canvas, index: Int) = with(canvas) {
        drawColor(Color.rgb(250, 248, 242))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val dark = Color.rgb(24, 48, 55)
        val accent = Color.rgb(0, 102, 96)
        fun label(s: String, x: Int, y: Int, size: Int, ink: Int = dark) {
            p.color = ink; p.textSize = size.toFloat()
            drawText(s, x.toFloat(), y.toFloat(), p)
        }
        label(if (index == 0) "自带题    /    学生的尝试" else "物理   02    /    斜面上的运动                                 $index / 2", 24, 34, 17, accent)
        label(when (index) {
            0 -> "检查第二行的正负号"
            1 -> "01   画出滑块所受的力"
            else -> "02   选择正方向"
        }, 24, 77, 28)
        p.color = dark; p.strokeWidth = 2.5f
        drawLine(32f, 251f, 253f, 251f, p)
        drawLine(32f, 251f, 253f, 135f, p)
        drawLine(253f, 135f, 253f, 251f, p)
        save()
        translate(149f, 189.5f); rotate(-27.7f)
        p.color = accent
        drawRoundRect(-29f, -39f, 29f, 0f, 3f, 3f, p)
        restore()
        label("θ", 88, 244, 18)
        label("光滑斜面，滑块从静止释放。", 283, 142, 20)
        val lines = when (index) {
            0 -> listOf("① 取沿斜面向下为正。", "② 沿斜面有 ma = −mg sin θ。", app.getString(R.string.probe_example_question))
            1 -> listOf("研究对象为滑块。", "重力方向竖直向下。", "支持力方向垂直斜面。")
            else -> listOf("取沿斜面向下为正。", "将重力分解到两条坐标轴上。", "沿斜面的分量如何判断？")
        }
        lines.forEachIndexed { i, s -> label(s, 283, 180 + i * 37, 19, if (index == 0) accent else dark) }
        label(if (index == 0) "示例题图" else "示例教材    ·    第 $index 页", 24, 301, 16, accent)
    }
}
