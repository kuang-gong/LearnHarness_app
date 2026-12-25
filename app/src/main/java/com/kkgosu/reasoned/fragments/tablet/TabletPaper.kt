package com.kkgosu.reasoned.fragments.tablet

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * The clipped, scaled paper is drawn from the same bitmap used for the send preview.
 * Region coordinates are fractions of that bitmap, never of the surrounding viewport.
 */
internal class TabletPaper(
    private val ui: TabletViews,
    private val bitmap: Bitmap,
    private val stateKey: String,
    private val pdf: Boolean
) : View(ui.ctx) {
    private val host = ui.host
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val paper = RectF()
    private val frame = RectF()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var scale = ui.prefs.getFloat("$stateKey.zoom", 1f).coerceIn(1f, 6f)
    private var centerX = ui.prefs.getFloat("$stateKey.cx", .5f)
    private var centerY = ui.prefs.getFloat("$stateKey.cy", .5f)
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var anchorX = 0f
    private var anchorY = 0f
    private var initial: RectF? = null
    private var dragged = false
    private var multiple = false
    var panOnly = false
        set(value) {
            field = value
            position()
        }
    private val drawingBox get() = host.selecting && !panOnly

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var focusX = 0f
        private var focusY = 0f

        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            focusX = detector.focusX
            focusY = detector.focusY
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val factor = detector.scaleFactor
            if (!factor.isFinite()) return false
            val next = (scale * factor).coerceIn(1f, 6f)
            centerX = fractionX(focusX) + (width / 2f - detector.focusX) / paper.width() * scale / next
            centerY = fractionY(focusY) + (height / 2f - detector.focusY) / paper.height() * scale / next
            focusX = detector.focusX
            focusY = detector.focusY
            scale = next
            position()
            return true
        }
    }).apply { isQuickScaleEnabled = false; isStylusScaleEnabled = false }

    init {
        isFocusable = true
        isClickable = true
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (drawingBox) {
            // Keyboard and accessibility clicks provide a starting frame without a drag.
            host.selectingBox = RectF(fractionX(width * .25f), fractionY(height * .25f),
                fractionX(width * .75f), fractionY(height * .75f))
            invalidate()
        } else {
            scale = if (scale == 1f) 2.5f else 1f
            position()
            savePosition()
        }
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = position()

    private fun position() {
        if (width == 0 || height == 0) return
        val ratio = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height) * scale
        val w = bitmap.width * ratio
        val h = bitmap.height * ratio
        val marginX = (width / (2f * w)).coerceAtMost(.5f)
        val marginY = (height / (2f * h)).coerceAtMost(.5f)
        centerX = centerX.coerceIn(marginX, 1f - marginX)
        centerY = centerY.coerceIn(marginY, 1f - marginY)
        val left = width / 2f - centerX * w
        val top = height / 2f - centerY * h
        paper.set(left, top, left + w, top + h)
        val name = if (pdf) "教材第 ${host.pageNumber} 页" else "当前题图"
        val action = when {
            drawingBox -> "拖动框选或点按选中间区域"
            scale == 1f -> "点按放大"
            else -> "拖动平移，点按复原"
        }
        contentDescription = "$name，$action"
        invalidate()
    }

    private fun savePosition() {
        ui.prefs.edit().putFloat("$stateKey.zoom", scale).putFloat("$stateKey.cx", centerX)
            .putFloat("$stateKey.cy", centerY).apply()
    }

    private fun fractionX(x: Float) = ((x - paper.left) / paper.width()).coerceIn(0f, 1f)
    private fun fractionY(y: Float) = ((y - paper.top) / paper.height()).coerceIn(0f, 1f)

    private fun mapped(box: RectF): RectF {
        frame.set(paper.left + box.left * paper.width(), paper.top + box.top * paper.height(),
            paper.left + box.right * paper.width(), paper.top + box.bottom * paper.height())
        return frame
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawBitmap(bitmap, null, paper, paint)
        if (!host.selecting) return
        val box = mapped(host.selectingBox ?: return)
        paint.color = 0x243776CB
        canvas.drawRect(box, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = ui.dp(2).toFloat()
        val border = Color.rgb(34, 99, 186)
        paint.color = border
        canvas.drawRect(box, paint)
        paint.style = Paint.Style.FILL
        fun handle(x: Float, y: Float) {
            paint.color = border
            canvas.drawCircle(x, y, ui.dp(6).toFloat(), paint)
            paint.color = Color.WHITE
            canvas.drawCircle(x, y, ui.dp(4).toFloat(), paint)
        }
        handle(box.left, box.top); handle(box.right, box.top)
        handle(box.left, box.bottom); handle(box.right, box.bottom)
    }

    private fun beginBox() {
        initial = host.selectingBox
        anchorX = fractionX(startX)
        anchorY = fractionY(startY)
        val existing = initial ?: return
        val box = mapped(existing)
        val reach = ui.dp(24)
        val closeX = minOf(abs(startX - box.left), abs(startX - box.right)) <= reach
        val closeY = minOf(abs(startY - box.top), abs(startY - box.bottom)) <= reach
        if (closeX && closeY) {
            // Resizing fixes the opposite corner, even if the drag crosses the anchor.
            anchorX = if (startX < box.centerX()) existing.right else existing.left
            anchorY = if (startY < box.centerY()) existing.bottom else existing.top
        }
    }

    private fun dragBox(x: Float, y: Float) {
        host.selectingBox = RectF(anchorX, anchorY, fractionX(x), fractionY(y)).apply { sort() }
        invalidate()
    }

    fun addSelection() {
        val box = host.selectingBox
        if (box == null || box.width() * bitmap.width < 12 || box.height() * bitmap.height < 12) {
            host.toast("请放大教材，重新框选清晰的区域。")
            return
        }
        host.selectRegion(RectF(box))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (paper.isEmpty) return false
        val x = event.x
        val y = event.y
        pinch.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                startX = x; startY = y; lastX = x; lastY = y
                dragged = false; multiple = false
                if (drawingBox) beginBox()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiple = true
                if (drawingBox) { host.selectingBox = initial; invalidate() }
            }
            MotionEvent.ACTION_MOVE -> if (!multiple) {
                if (abs(x - startX) > slop || abs(y - startY) > slop) dragged = true
                if (dragged && drawingBox) dragBox(x, y)
                else if (dragged && scale > 1f) {
                    centerX += (lastX - x) / paper.width()
                    centerY += (lastY - y) / paper.height()
                    position()
                }
                lastX = x; lastY = y
            }
            MotionEvent.ACTION_UP -> {
                val dx = x - startX
                val swipe = abs(dx) > ui.dp(70) && abs(dx) > abs(y - startY) * 2
                when {
                    multiple -> savePosition()
                    drawingBox && (dragged || swipe) -> dragBox(x, y)
                    pdf && !host.selecting && scale == 1f && swipe ->
                        host.page(host.pageNumber + if (dx < 0) 1 else -1)
                    !dragged -> {
                        if (!drawingBox && scale == 1f) { centerX = fractionX(x); centerY = fractionY(y) }
                        performClick()
                    }
                    else -> savePosition()
                }
            }
            MotionEvent.ACTION_CANCEL -> if (drawingBox) { host.selectingBox = initial; invalidate() }
        }
        return true
    }
}
