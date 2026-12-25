package com.kkgosu.reasoned.fragments.tablet

import android.app.AlertDialog
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import com.kkgosu.reasoned.R

/** Page numbers in storage, model input and navigation always refer to the physical PDF page. */
internal fun TabletFragment.jump() {
    if (loading || sending || preview == null || screen != Screen.BOOK) return
    controls().pageDialog(calibrating = false)
}

private fun TabletViews.pageDialog(calibrating: Boolean) {
    val pdf = host.pageNumber
    val count = host.pageCount
    val printed = host.book.printed(pdf)
    val offset = host.book.printed(count)?.minus(count)
    val builder = host.dialogBuilder()
    val content = column().apply { inset(23, 10) }
    val printedChoice = RadioButton(builder.context).apply {
        id = View.generateViewId()
        setText(R.string.tablet_by_printed_page)
        minimumHeight = dp(48)
    }
    content.put(label("当前 PDF 第 $pdf 页，共 $count 页" +
        (printed?.let { "  ·  书页 $it" } ?: ""), 16, true))
    val input = EditText(builder.context).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        filters = arrayOf(InputFilter.LengthFilter(7))
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        minimumHeight = dp(48)
    }
    val feedback = label("", 15, color = leaf).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    fun range() = if (printedChoice.isChecked && offset != null)
        maxOf(1, 1 + offset)..(count + offset) else 1..count
    fun updateHint() {
        val range = range()
        input.hint = if (calibrating) "纸上印的页码" else "请输入 ${range.first}–${range.last}"
        input.error = null
        val n = input.text.toString().toIntOrNull() ?: 0
        feedback.text = when {
            calibrating && n <= 0 -> "输入本页印刷页码，预览对应关系。"
            calibrating && pdf < count -> "输入书页 ${n + 1} 时，会打开 PDF 第 ${pdf + 1} 页。"
            calibrating -> "书页 $n 对应 PDF 第 $pdf 页。"
            printedChoice.isChecked && offset != null && n in range -> "将打开 PDF 第 ${n - offset} 页。"
            else -> ""
        }
        feedback.visibility = if (feedback.text.isEmpty()) View.GONE else View.VISIBLE
    }
    if (calibrating) {
        content.put(label("设置这本教材的固定页差。前言或附录单独编号时，请使用 PDF 页码。", 15, color = muted), top = 10)
        printed?.let { input.setText(ctx.getString(R.string.tablet_page_value, it)); input.selectAll() }
    } else if (offset != null) {
        val pdfChoice = RadioButton(builder.context).apply {
            id = View.generateViewId()
            setText(R.string.tablet_by_pdf_page)
            minimumHeight = dp(48)
        }
        content.put(RadioGroup(builder.context).apply {
            orientation = if (windowDp < 440) RadioGroup.VERTICAL else RadioGroup.HORIZONTAL
            addView(pdfChoice)
            addView(printedChoice)
            check(if (printed == null) pdfChoice.id else printedChoice.id)
            setOnCheckedChangeListener { _, _ -> input.text.clear(); updateHint() }
        }, top = 6)
    }
    input.addTextChangedListener(object : TextWatcher {
        override fun afterTextChanged(s: Editable?) = updateHint()
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
    })
    content.put(input, top = 10)
    content.put(feedback, top = 6)
    updateHint()
    lateinit var dialog: AlertDialog
    if (!calibrating) {
        content.put(button("校准印刷页码") {
            dialog.dismiss()
            pageDialog(calibrating = true)
        }, top = 12)
    } else if (offset != null) {
        content.put(button("恢复 PDF 页码") {
            dialog.dismiss()
            host.book.calibrate(null)
            host.render()
        }, top = 12)
    }
    dialog = host.showDialog(builder.setTitle(if (calibrating) "校准印刷页码" else "跳转到指定页")
        .setView(ScrollView(builder.context).apply { addView(content) })
        .setNegativeButton("取消", null)
        .setPositiveButton(if (calibrating) "保存并返回" else "跳转", null))
    val action = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    action.setOnClickListener {
        val n = input.text.toString().toIntOrNull()
        val valid = if (calibrating) 1..999999 else range()
        if (n == null || n !in valid) {
            input.error = "请输入 ${valid.first} 到 ${valid.last} 之间的页码"
            input.requestFocus()
        } else {
            dialog.dismiss()
            if (calibrating) {
                host.book.calibrate(n)
                host.render()
            } else host.page(if (printedChoice.isChecked && offset != null) n - offset else n)
        }
    }
    input.setOnEditorActionListener { _, key, _ -> key == EditorInfo.IME_ACTION_DONE && action.performClick() }
}
