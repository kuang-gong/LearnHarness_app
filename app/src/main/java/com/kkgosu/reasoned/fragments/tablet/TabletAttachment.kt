package com.kkgosu.reasoned.fragments.tablet

import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Base64
import android.widget.ImageView
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.controllers.StudyProbe
import com.kkgosu.reasoned.controllers.TabletQuestion
import com.kkgosu.reasoned.storage.ProbeMedia
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.floor

/** A page draft stores only normalized coordinates. Never infer full-page consent from a bad crop. */
internal fun parseRegion(value: String): RectF? {
    val v = value.split(',')
    if (v.size != 4) return null
    val n = v.map { it.toFloatOrNull()?.takeIf { x -> x in 0f..1f } ?: return null }
    return RectF(n[0], n[1], n[2], n[3]).takeUnless { it.isEmpty }
}

internal fun Bitmap.region(box: RectF): Bitmap {
    // Round inward so that the result never includes a pixel outside the selected area.
    val x = ceil(box.left * width).toInt()
    val y = ceil(box.top * height).toInt()
    val w = floor(box.right * width).toInt() - x
    val h = floor(box.bottom * height).toInt() - y
    require(w > 0 && h > 0 && x >= 0 && y >= 0 && x + w <= width && y + h <= height)
    return Bitmap.createBitmap(this, x, y, w, h)
}

internal fun Bitmap.jpegUrl(): String {
    val bytes = ByteArrayOutputStream()
    for (quality in intArrayOf(90, 75, 58, 40)) {
        bytes.reset()
        check(compress(Bitmap.CompressFormat.JPEG, quality, bytes))
        if (bytes.size() in 1..750_000)
            return "data:image/jpeg;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
    }
    throw IllegalArgumentException("Image exceeds the upload limit")
}

internal fun ProbeMedia.Preview.regionQuestion(prompt: String, box: RectF): TabletQuestion {
    require(input.task == StudyProbe.Task.PAGE)
    val cropped = bitmap.region(box)
    try {
        val image = StudyProbe.Input(input.task, input.page, input.code, cropped.jpegUrl())
        return TabletQuestion(prompt, emptyList(), image, -1, regionOnly = true)
    } finally {
        if (cropped !== bitmap) cropped.recycle()
    }
}

internal fun TabletViews.attachmentStrip() = row().apply {
    inset(4, 3)
    val box = host.selection
    val thumb = if (box == null) null else runCatching { host.preview?.bitmap?.region(box) }.getOrNull()
    if (thumb != null) {
        put(ImageView(ctx).apply {
            setImageBitmap(thumb)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }.action("放大选区") {
            host.showDialog(host.dialogBuilder().setTitle("选区预览")
                .setView(ImageView(ctx).apply { setImageBitmap(thumb); adjustViewBounds = true })
                .setPositiveButton("关闭", null))
        }, dp(58), dp(52))
        space(8)
    }
    grow(label(when {
        box == null -> "仅发送文字"
        thumb == null -> "请重新框选"
        else -> "仅附选区"
    }, 14, true, leaf))
    if (box != null) {
        put(button("重选") { host.startSelection() }, h = dp(48), w = dp(82))
        put(icon(R.drawable.pad_ic_close, "移除选区") { host.selectRegion(null) }, dp(48), dp(48))
    } else put(button("附上整页") { host.useFullPage() }, w = dp(112))
}

internal fun TabletFragment.confirmQuestion(question: TabletQuestion, service: String, cost: String,
                                            image: Bitmap?, onConfirm: () -> Unit) {
    val panel = with(controls()) {
        scrolling(column().apply {
            inset(22, 12)
            put(label(service, 15, true, leaf))
            put(label(question.prompt, 17, true), top = 16)
            if (image != null) put(ImageView(ctx).apply {
                contentDescription = when {
                    question.regionOnly -> "本次选区"
                    screen == Screen.BOOK -> "PDF 第 $pageNumber 页"
                    else -> "本次题图"
                }
                setImageBitmap(image)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, h = dp(104), top = 12)
            put(label(question.sendSummary(screen), 15), top = 12)
            put(label(cost, 15, color = muted), top = 8)
        })
    }
    showDialog(dialogBuilder().setTitle("确认发送").setView(panel)
        .setNegativeButton("继续编辑", null).setPositiveButton("确认发送") { _, _ -> onConfirm() })
}
