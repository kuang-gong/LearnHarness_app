package com.kkgosu.reasoned.fragments.tablet

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT as MATCH
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.text.Editable
import android.text.TextWatcher
import com.kkgosu.reasoned.R
import kotlin.math.roundToInt

/** Shared native controls for the tablet workspace. The phone's theme is deliberately separate. */
internal class TabletViews(val host: TabletFragment, val windowDp: Int, val heightDp: Int) {
    val ctx = host.activity
    val screen = host.screen
    val dark = host.dark
    val prefs = host.book.prefs
    val wide = windowDp >= 960 && windowDp > heightDp
    val narrow = windowDp < 650
    val reading = screen == Screen.BOOK || screen == Screen.PHOTO
    val rail = host.collapsed
    val pad = if (narrow) 14 else if (windowDp >= 1150) 34 else 23
    val textSize = if (prefs.getBoolean("large", false)) 21 else 17
    fun dp(n: Int) = (n * ctx.resources.displayMetrics.density).roundToInt()
    fun tone(day: String, night: String) = Color.parseColor(if (dark) night else day)
    val bg = host.background
    val side = tone("#F8F8F8","#171717")
    val ink = tone("#171818","#FAFAFA")
    val muted = tone("#606468","#BEBFC1")
    val line = tone("#E4E6E7","#414141")
    val select = tone("#E9EAEA","#373838")
    val soft = tone("#F3F4F4","#303131")
    val leaf = tone("#126A54","#83DBBF")
    val surface = tone("#FFFEFA","#282828")
    fun shape(fill: Int, radius: Int = 15, border: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (border != null) setStroke(dp(1), border)
    }
    fun column() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    fun LinearLayout.put(v: View, w: Int = MATCH, h: Int = WRAP, weight: Float = 0f, top: Int = 0) {
        addView(v, LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top) })
    }
    fun LinearLayout.space(n: Int) {
        if (orientation == LinearLayout.VERTICAL) put(View(ctx), MATCH, dp(n))
        else put(View(ctx), dp(n), 1)
    }
    fun LinearLayout.grow(v: View, weight: Float = 1f) {
        if (orientation == LinearLayout.VERTICAL) put(v, MATCH, 0, weight) else put(v, 0, WRAP, weight)
    }
    fun LinearLayout.divider() = put(View(ctx).apply { setBackgroundColor(line) }, MATCH, dp(1))
    fun View.inset(x: Int, y: Int) { setPadding(dp(x), dp(y), dp(x), dp(y)) }
    fun scrolling(child: View) = ScrollView(ctx).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(child, FrameLayout.LayoutParams(MATCH, WRAP))
    }
    fun label(value: String, sp: Int = 16, heavy: Boolean = false, color: Int = ink) = TextView(ctx).apply {
        text = value
        textSize = sp.toFloat()
        setTextColor(color)
        typeface = Typeface.create("sans-serif", if (heavy) Typeface.BOLD else Typeface.NORMAL)
        setLineSpacing(0f, 1.12f)
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
    }
    fun art(id: Int, color: Int? = null) = ImageView(ctx).apply {
        setImageResource(id)
        if (color != null) setColorFilter(color)
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private fun clickableBackground(fill: Int, radius: Int, stroke: Int? = null) =
        RippleDrawable(ColorStateList.valueOf(tone("#19000000","#28ffffff")),
            shape(fill, radius, stroke), shape(ink, radius))

    fun <T : View> T.action(title: String, fill: Int = Color.TRANSPARENT, radius: Int = 14,
                            stroke: Int? = null, tap: () -> Unit): T {
        contentDescription = title
        isFocusable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        minimumHeight = dp(48)
        background = clickableBackground(fill, radius, stroke)
        setOnClickListener { tap() }
        return this
    }
    fun icon(id: Int, title: String, fill: Int = Color.TRANSPARENT, color: Int = ink, tap: () -> Unit) =
        art(id, color).apply { inset(12,12); minimumWidth = dp(48); tooltipText = title }
            .action(title, fill, 26, tap = tap)
    fun button(title: String, primary: Boolean = false, image: Int? = null, tap: () -> Unit) =
        row().apply {
            inset(13, 6)
            gravity = Gravity.CENTER
            val color = if (primary) bg else ink
            if (image != null) {
                put(art(image, color), dp(19), dp(19)); space(6)
            }
            put(label(title, 15, primary, color).apply { gravity = Gravity.CENTER }, WRAP)
        }.action(title, if (primary) ink else bg, 30, if (primary) null else line, tap)
    fun entry(title: String, symbol: Int, info: String = "", end: String = "", tap: () -> Unit) =
        row().apply {
            inset(6, 11)
            minimumHeight = dp(64)
            put(art(symbol, ink), dp(23), dp(23)); space(14)
            grow(column().apply {
                put(label(title, 16).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                if (info.isNotEmpty()) put(label(info, 14, color = muted), top = 3)
            })
            if (end.isNotEmpty()) put(label(end, 14, color = muted), WRAP)
            space(7); put(art(R.drawable.pad_ic_next, muted), dp(18), dp(18))
        }.action(title, tap = tap)
    fun LinearLayout.group(title: String, body: LinearLayout.() -> Unit) {
        put(column().apply {
            inset(20, 17)
            background = shape(bg, 20, line)
            put(label(title, 20, true))
            space(11); body()
        })
    }
    fun composer(placeholder: String): View {
        val bar = row().apply {
            inset(7, 6)
            background = shape(bg, 32, line)
            elevation = dp(3).toFloat()
        }
        val sending = host.sending
        val busy = sending || host.loading
        val input = EditText(ctx).apply {
            background = null
            hint = placeholder
            setHintTextColor(muted)
            setTextColor(ink)
            textSize = 16f
            inset(9, 7)
            minimumHeight = dp(48)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            maxLines = 4
            filters = arrayOf(InputFilter.LengthFilter(3500))
            setText(host.thread.draft)
            setSelection(length())
            isEnabled = !busy
        }
        val send = if (sending) icon(R.drawable.pad_ic_stop, "停止请求", ink, bg) { host.stopRequest() }
            else icon(R.drawable.pad_ic_send, "发送", ink, bg) { host.send() }
        fun enabled() {
            send.isEnabled = sending || (!busy && input.text.isNotBlank())
            send.alpha = if (send.isEnabled) 1f else .32f
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(value: Editable?) {
                host.thread.draft = value?.toString().orEmpty()
                enabled()
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        })
        enabled()
        lateinit var plus: ImageView
        plus = icon(R.drawable.pad_ic_plus, "添加材料", soft) { host.attach(plus) }
        plus.isEnabled = !busy
        bar.put(plus, dp(48), dp(48)); bar.grow(input); bar.put(send, dp(48), dp(48))
        if (screen == Screen.BOOK && (host.selection != null || host.textOnly)) return column().apply {
            put(attachmentStrip())
            put(bar)
        }
        return bar
    }

    fun attachments(anchor: ImageView): PopupWindow {
        val list = column().apply { inset(8, 8) }
        val popup = PopupWindow(scrolling(list), dp(minOf(245, windowDp - 40)), WRAP, true)
        fun option(name: String, image: Int, open: () -> Unit) {
            list.put(row().apply {
                inset(12, 8)
                put(art(image, ink), dp(21), dp(21))
                space(12)
                grow(label(name))
            }.action(name) { popup.dismiss(); open() })
        }
        option("打开 PDF", R.drawable.pad_ic_file) { host.pick(true) }
        list.divider()
        option("拍照", R.drawable.pad_ic_camera) { host.camera() }
        list.divider()
        option("从相册选择", R.drawable.pad_ic_image) { host.pick(false) }
        popup.setBackgroundDrawable(shape(bg, 20, line))
        popup.elevation = dp(9).toFloat()
        popup.isOutsideTouchable = true
        popup.setOnDismissListener {
            anchor.setImageResource(R.drawable.pad_ic_plus)
            anchor.setColorFilter(ink)
            anchor.background = clickableBackground(soft, 26)
            anchor.contentDescription = "添加材料"
        }
        anchor.setImageResource(R.drawable.pad_ic_close)
        anchor.setColorFilter(bg)
        anchor.background = clickableBackground(ink, 26)
        anchor.contentDescription = "收起附件菜单"
        // Measure before positioning. A wrap_content dropdown can be clipped by the system taskbar.
        list.measure(View.MeasureSpec.makeMeasureSpec(popup.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        popup.height = minOf(list.measuredHeight, popup.getMaxAvailableHeight(anchor) - dp(14)).coerceAtLeast(dp(48))
        popup.showAsDropDown(anchor, 0, -anchor.height - popup.height - dp(14), Gravity.START)
        return popup
    }

    // Retain native scrolling, cancellation and accessibility for long send confirmations.
    fun styleDialog(dialog: AlertDialog) {
        dialog.window?.apply {
            setBackgroundDrawable(shape(bg, 24))
            setLayout(dp(minOf(500, windowDp - 36)), WRAP)
        }
        dialog.findViewById<TextView>(android.R.id.message)?.apply {
            setTextColor(muted)
            setLineSpacing(0f, 1.18f)
        }
        for (id in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE)) {
            val primary = id == AlertDialog.BUTTON_POSITIVE
            dialog.getButton(id)?.apply {
                isAllCaps = false
                minimumWidth = dp(100)
                minimumHeight = dp(48)
                inset(14, 7)
                setTextColor(if (primary) bg else ink)
                background = clickableBackground(if (primary) ink else soft, 26)
                (layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                    it.marginStart = dp(8)
                    it.bottomMargin = dp(8)
                    layoutParams = it
                }
            }
        }
    }
}
