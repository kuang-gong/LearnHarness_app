package com.kkgosu.reasoned.fragments.tablet

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.text.*
import android.text.style.BackgroundColorSpan
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT as MATCH
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.view.inputmethod.EditorInfo
import android.widget.*
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val TabletViews.study get() = host.study
internal val TabletViews.store get() = host.book

internal fun Long.displayTime() = if (this == 0L) "旧记录 · 时间不详" else
    Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))

internal fun TabletViews.field(prompt: String, initial: String = "", limit: Int = 120,
                                lines: Int = 1, onEdit: (String) -> Unit = {}): EditText =
    EditText(ctx).apply {
        hint = prompt
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        inputType = InputType.TYPE_CLASS_TEXT or if (lines == 1) 0 else InputType.TYPE_TEXT_FLAG_MULTI_LINE
        if (lines == 1) setSingleLine()
        else { minLines = minOf(3, lines); maxLines = lines; gravity = Gravity.TOP or Gravity.START }
        setTextColor(ink); setHintTextColor(muted)
        background = shape(soft, 13)
        textSize = if (lines == 1) 16f else this@field.textSize.toFloat()
        minimumHeight = dp(48)
        inset(13, 10)
        isSaveEnabled = false
        setText(initial)
        filters = arrayOf(InputFilter.LengthFilter(maxOf(limit, initial.length)))
        setSelection(length())
        addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(value: Editable?) = onEdit(value?.toString().orEmpty())
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        })
    }

internal fun TabletViews.link(title: String, tap: () -> Unit) = label(title, 15, true, leaf).apply {
    inset(8, 4); gravity = Gravity.CENTER
}.action(title, tap = tap)

internal fun TabletViews.strip(content: LinearLayout.() -> Unit) = HorizontalScrollView(ctx).apply {
    isHorizontalScrollBarEnabled = false
    addView(row().apply(content))
}

internal fun TabletViews.rememberScroll(child: View, y: Int, changed: (Int) -> Unit) = scrolling(child).apply {
    post {
        if (isAttachedToWindow) {
            scrollTo(0, y)
            setOnScrollChangeListener { _, _, top, _, _ -> changed(top) }
        }
    }
}

internal fun TabletViews.readable(original: String, ref: Source?, size: Int = textSize): TextView =
    label(original, size).apply {
        setTextIsSelectable(true)
        setLineSpacing(0f, 1.25f)
        if (ref != null && ref.part != Part.LEARNER) {
            customSelectionActionModeCallback = object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                    menu.add(0, 3901, 0, "加入笔记").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                    return true
                }
                override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
                override fun onDestroyActionMode(mode: ActionMode) = Unit
                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                    if (item.itemId != 3901) return false
                    val a = minOf(selectionStart, selectionEnd)
                    val b = maxOf(selectionStart, selectionEnd)
                    if (a >= 0 && b > a && b <= original.length) {
                        mode.finish()
                        host.clip(ref, original.substring(a, b), a)
                    }
                    return true
                }
            }
        }
    }

internal fun TabletNotebook.subject(owner: String) = when {
    owner.startsWith("book:") -> name(Task.PAGE) ?: "我的教材"
    owner.startsWith("photo:") -> name(Task.HINT) ?: "我的题图"
    else -> load(owner).turns.firstOrNull()?.first?.lineSequence()?.firstOrNull()?.take(40) ?: "文字对话"
}

internal fun TabletFragment.clip(source: Source, text: String, start: Int) {
    if (text.isBlank() || !study.finishEdits()) return
    val owner = source.owner
    val subject = book.subject(owner)
    val origin = source.page?.let { "PDF $it" } ?: subject
    val entry = Clipping(text, source, start, "$origin · " + source.part.label)
    if (!entry.matches(book.resolve(source))) { toast("原文已变化，请重新选择"); return }
    try {
        val current = book.readNote(owner) ?: StudyNote(owner, subject)
        val saved = book.writeNote(current.copy(quotes = current.quotes + entry))
        study.note = NoteEditor(this, saved)
        val ui = controls()
        val target = rootFrame() ?: return
        study.message?.let(target::removeView)
        val banner = with(ui) {
            row().apply {
                background = shape(ink, 16)
                inset(14, 5)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                grow(label("已加入笔记", 15, true, bg))
                fun option(title: String, action: () -> Unit) {
                    put(label(title, 15, true, bg).apply { inset(12, 4) }.action(title) {
                        target.removeView(this)
                        study.message = null
                        action()
                    }, WRAP)
                }
                option("撤销") {
                    try {
                        book.writeNote(saved.copy(quotes = current.quotes))
                        study.note = null
                        toast("已撤销这次摘录")
                    } catch (_: Exception) { toast("笔记已变动，请在笔记中核对") }
                }
                option("查看") {
                    study.noteAnchor = entry.id
                    if (screen == Screen.TALK || study.page != null)
                        study.open(StudyPage(Panel.DOCUMENT, owner, entry.id))
                    else study.showTab(StudyTab.NOTE)
                }
            }
        }
        study.message = banner
        target.addView(banner, FrameLayout.LayoutParams(ui.dp(minOf(430, ui.windowDp - 32)),
            WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = ui.dp(86) })
        banner.postDelayed({
            if (study.message === banner) { target.removeView(banner); study.message = null }
        }, 6500)
    } catch (_: Exception) { toast("未能保存摘录，请检查存储空间后重试") }
}

internal fun TabletViews.notePanel(owner: String): View {
    val editor = study.note?.takeIf { it.value.owner == owner && it.dirty } ?: run {
        val value = runCatching { store.readNote(owner) ?: StudyNote(owner, store.subject(owner)) }
            .getOrElse { return label("暂时无法读取笔记。原记录已保留，请稍后重试。") }
        NoteEditor(host, value).also { study.note = it }
    }
    val doc = editor.value
    val content = column().apply { inset(6, 5) }
    val statusView = label(when {
        editor.error != null -> "未保存 · 点击处理"
        editor.dirty -> "正在保存…"
        doc.empty -> "还没有笔记"
        else -> "已保存到本机"
    }, 14, color = if (editor.error != null) ink else leaf).apply {
        minimumHeight = dp(48)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        setOnClickListener {
            if (editor.error != null) host.recoverNote(editor)
            else if (!editor.saveNow()) host.recoverNote(editor)
        }
    }
    editor.status = statusView
    val title = field("笔记标题", doc.title) { editor.update(editor.value.copy(title = it)) }
    title.textSize = 20f
    title.setTypeface(title.typeface, android.graphics.Typeface.BOLD)
    val input = field("写下你的想法，也可以长按讲解摘录原文", doc.body, 100000, Int.MAX_VALUE) {
        editor.update(editor.value.copy(body = it))
    }.apply {
        minLines = 5
        background = null
        inset(4, 6)
        setLineSpacing(0f, 1.2f)
        setSelection(prefs.getInt(CURSOR_KEY + owner, length()).coerceIn(0, length()))
        setOnFocusChangeListener { _, focused ->
            if (!focused && selectionEnd >= 0) prefs.edit().putInt(CURSOR_KEY + owner, selectionEnd).apply()
        }
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                if (selectionEnd >= 0 && prefs.contains(NOTE_KEY + owner)) {
                    prefs.edit().putInt(CURSOR_KEY + owner, selectionEnd).apply()
                }
                if (editor.status === statusView) editor.status = null
            }
        })
    }
    study.rememberEditor(input)
    val panel = study.page
    var anchor: View? = null
    content.put(label(if (doc.independent) "独立笔记  ·  " + doc.subject else doc.subject, 14, color = muted).apply {
        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
    })
    content.put(title, top = 10)
    doc.quotes.forEach { quote ->
        val available = quote.matches(store.resolve(quote.source))
        val excerpt = row().apply {
            put(View(ctx).apply { setBackgroundColor(leaf) }, dp(3), MATCH)
            space(12)
            grow(column().apply {
                put(readable(quote.text, null))
                put(row().apply {
                    val origin = if (available) quote.label + "  ·  回到原文" else quote.label + "  ·  原文不可用"
                    val source = label(origin, 14, true, if (available) leaf else muted)
                    if (available) source.action(origin) {
                        study.original(requireNotNull(quote.source), quote.start, quote.text.length)
                    }
                    grow(source)
                    put(icon(R.drawable.pad_ic_close, "移除这段摘录") {
                        host.confirm("移除这段摘录？", "只影响笔记，原讲解与个人补充会保留。", "移除") {
                            editor.update(editor.value.copy(quotes = editor.value.quotes.filterNot { it.id == quote.id }))
                            if (study.finishEdits()) host.render()
                        }
                    }, dp(48))
                })
            })
        }
        content.put(excerpt, top = 21)
        if (quote.id == (panel?.item ?: study.noteAnchor)) anchor = excerpt
        if (panel?.query?.isNotBlank() == true && quote.text.contains(panel.query, true) && anchor == null) anchor = excerpt
    }
    content.space(14)
    content.divider()
    content.put(row().apply {
        grow(label("我的补充", 15, true, muted))
        fun insert(label: String, prefix: String) {
            put(link(label) {
                input.requestFocus()
                val at = input.selectionStart.coerceAtLeast(0)
                input.text.insert(at, (if (at > 0 && input.text[at - 1] != '\n') "\n" else "") + prefix)
            }, WRAP)
        }
        insert("标题", "## ")
        insert("列表", "- ")
    })
    content.put(input)
    content.put(link("查看全部笔记") { study.open(StudyPage(Panel.NOTES)) })
    val scroll = rememberScroll(content, panel?.scroll ?: study.noteScroll) { y ->
        if (panel != null) panel.scroll = y else study.noteScroll = y
    }
    val find = panel?.query.orEmpty()
    if (find.isNotBlank() && anchor == null) {
        val found = doc.body.indexOf(find, ignoreCase = true)
        if (found >= 0) { input.setSelection(found, found + find.length); anchor = input }
    }
    scroll.post {
        if (scroll.isAttachedToWindow) {
            anchor?.let { scroll.scrollTo(0, it.top) }
            if (panel == null) study.noteAnchor = null
            if (study.noteFocus) { study.noteFocus = false; input.requestFocus() }
        }
    }
    return column().apply {
        put(row().apply {
            grow(label("会话笔记", 18, true))
            put(statusView, WRAP)
            put(icon(R.drawable.pad_ic_sliders, "笔记选项") { host.noteMenu(editor) }, dp(48))
        })
        grow(scroll)
    }
}

private const val EXPORT_NOTE = 126

internal fun TabletFragment.exportNote(doc: StudyNote, draft: Boolean = false) {
    if (doc.empty) { toast("还没有可导出的内容"); return }
    study.exportOwner = if (draft) null else doc.owner
    study.exportDraft = doc
    val name = doc.heading.filter { it.isLetterOrDigit() || it in "-_ " }.take(70).ifBlank { "学习笔记" }
    try {
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            type = "text/markdown"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_TITLE, "$name.md")
            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }, EXPORT_NOTE)
    } catch (_: Exception) { toast("无法打开文件选择器，请复制笔记") }
}

internal fun TabletFragment.exportResult(code: Int, result: Int, data: Intent?): Boolean {
    if (code != EXPORT_NOTE) return false
    val doc = study.exportDraft ?: study.exportOwner?.let { book.readNote(it) }
    study.exportOwner = null
    study.exportDraft = null
    if (result != Activity.RESULT_OK) return true
    val uri = data?.data
    if (doc == null || uri == null || uri.scheme != "content") {
        toast("导出未完成，请回到笔记重试"); return true
    }
    val resolver = activity.contentResolver
    scope.launch {
        try {
            withContext(Dispatchers.IO) {
                requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use {
                    it.write(doc.markdown())
                }
            }
            toast("笔记已导出")
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { toast("未能导出笔记，请检查目标位置后重试") }
    }
    return true
}

private fun TabletFragment.copyNote(doc: StudyNote) {
    runCatching {
        activity.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("学习笔记", doc.markdown()))
    }.onSuccess { toast("已复制到剪贴板") }.onFailure { toast("无法复制，请尝试导出") }
}

internal fun TabletFragment.noteMenu(editor: NoteEditor) {
    showDialog(dialogBuilder().setTitle("笔记选项")
        .setItems(arrayOf("导出 Markdown 文件", "复制笔记", "另存为独立笔记", "删除这份笔记")) { _, which ->
            if (which == 1) { copyNote(editor.value); return@setItems }
            if (!study.finishEdits()) return@setItems
            val doc = editor.value
            if (doc.empty) { toast("还没有笔记内容"); return@setItems }
            when (which) {
                0 -> exportNote(doc)
                2 -> runCatching { book.writeNote(doc.detach()) }
                    .onSuccess { toast("已另存为独立笔记") }.onFailure { toast("未能另存，原笔记已保留") }
                3 -> confirm("删除这份笔记？", "将移除《${doc.heading}》和其中的 ${doc.quotes.size} 条摘录。原问答保留。", "删除") {
                    try {
                        book.writeNote(doc, remove = true)
                        study.note = null
                        if (study.page?.panel == Panel.DOCUMENT) study.close() else render()
                    } catch (_: Exception) { toast("删除未完成，请重新打开核对") }
                }
            }
        }.setNegativeButton("取消", null))
}

internal fun TabletFragment.recoverNote(editor: NoteEditor) {
    val current = editor.value
    val conflict = editor.error is ChangedRecord
    fun reload() {
        study.note = null
        if (study.page?.panel == Panel.DOCUMENT && book.readNote(current.owner) == null) study.close()
        else render()
    }
    val actions = arrayOf("重试保存", "复制草稿", "导出草稿为 Markdown", "另存为独立笔记", "载入已存版本")
    val panel = with(controls()) {
        val saved = runCatching { book.readNote(current.owner) }.getOrNull()
        val list = column().apply {
            inset(21, 8)
            put(label("当前草稿   ·   未保存", 15, true, leaf))
            put(label(current.markdown().take(350), 16), top = 6)
            if (saved != null) {
                put(label("本机已保存   ·   " + saved.modified.displayTime(), 15, true, leaf), top = 12)
                put(label(saved.markdown().take(350), 16), top = 6)
            } else put(label("原记录已移除或尚未保存。", 15, color = muted), top = 8)
        }
        scrolling(list)
    }
    showDialog(dialogBuilder().setTitle(if (conflict) "这份笔记已有更新" else "未能保存，请检查存储空间")
        .setView(panel).setNegativeButton("继续编辑", null).setPositiveButton("处理草稿") { _, _ ->
            showDialog(dialogBuilder().setTitle("保护当前草稿").setItems(actions) { _, which ->
                when (which) {
                    0 -> if (!editor.saveNow()) recoverNote(editor) else render()
                    1 -> copyNote(current)
                    2 -> exportNote(current, true)
                    3 -> try {
                        if (current.empty) { toast("草稿为空，请重新载入"); return@setItems }
                        book.writeNote(current.detach())
                        toast("已另存为独立笔记")
                        reload()
                    } catch (_: Exception) { toast("另存失败，请先复制草稿") }
                    4 -> confirm("放弃当前草稿？", "将用已保存的内容替换当前草稿，尚未保存的改动会丢失。", "确认载入") {
                        reload()
                    }
                }
            }.setNegativeButton("继续编辑", null))
        })
}

internal fun TabletViews.studyPanel(page: StudyPage): View = column().apply {
    inset(pad, 8)
    grow(when (page.panel) {
        Panel.OVERVIEW -> assessment(page)
        Panel.DIMENSIONS -> skillPanel(page)
        Panel.OBSERVATION -> observation(page)
        Panel.ASSOCIATE -> associate(page, false)
        Panel.PRACTICE -> associate(page, true)
        Panel.COMPARE -> compareAttempts(page)
        Panel.DIRECTORY -> directory(page)
        Panel.PASSAGES -> passagesPanel(page)
        Panel.MANAGE -> managePanel(page)
        Panel.LINKS -> pageLessons(page.key.toInt(), page)
        Panel.NOTES -> noteList(page)
        Panel.DOCUMENT -> notePanel(page.key)
        Panel.SOURCE -> sourcePanel(page)
        Panel.PAPER -> {
            val image = study.historyImage
            when {
                study.imageError || page.key != store.ownerFor("book.1") -> label("原教材已不可用，请返回核对。")
                image == null -> label("正在打开原教材…")
                else -> column().apply {
                    put(row().apply {
                        grow(label("回看   ·   PDF ${page.item}    当前阅读位置未改变", 16, true, leaf))
                        put(link("本页讲解") { study.open(StudyPage(Panel.LINKS, page.item)) }, WRAP)
                    })
                    grow(TabletPaper(this@studyPanel, image.bitmap, "book.review.${page.item}", false))
                }
            }
        }
    })
}

private fun TabletViews.noteList(page: StudyPage): View = column().apply {
    val all = store.notes()
    val items = column()
    val list = rememberScroll(items, page.scroll) { page.scroll = it }
    fun update() {
        val query = page.query.trim()
        val found = all.filter { doc -> (page.filter == 0 || doc.independent) &&
            doc.searchable.any { it.contains(query, true) } }
        items.removeAllViews()
        items.put(label(if (found.isEmpty()) {
            if (query.isBlank()) "还没有笔记，在讲解中长按文字即可摘录。" else "没有找到笔记，请更换关键词。"
        } else "本机找到 ${found.size} 份笔记", 15, color = muted), top = 14)
        found.forEach { doc ->
            items.space(16); items.divider()
            val origin = if (doc.independent) "独立笔记" else doc.subject
            val preview = doc.searchable.drop(2).firstOrNull { it.isNotEmpty() && it.contains(query, true) }
            val excerpt = doc.quotes.firstOrNull { query.isEmpty() || it.text.contains(query, true) }
                ?: doc.quotes.firstOrNull()
            items.put(entry(doc.heading, R.drawable.pad_ic_edit,
                "$origin   ·   ${doc.modified.displayTime()}") {
                study.open(StudyPage(Panel.DOCUMENT, doc.owner, query = query))
            })
            if (preview != null) items.put(label(preview.drop((preview.indexOf(query, ignoreCase = true) - 24)
                .coerceAtLeast(0)).take(130), 16).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
            if (excerpt != null) {
                val ref = excerpt.source
                if (ref != null && excerpt.matches(store.resolve(ref)))
                    items.put(link("定位原讲解") { study.original(ref, excerpt.start, excerpt.text.length) }, WRAP)
                else items.put(label("原讲解不可用", 14, color = muted), top = 8)
            }
        }
    }
    val input = field("搜索标题、摘录和补充", page.query, 180) {
        page.query = it; list.scrollTo(0, 0); update()
    }
    put(row().apply { grow(input); put(icon(R.drawable.pad_ic_close, "清空关键词") { input.setText("") }, dp(48)) })
    put(strip {
        listOf("全部笔记", "独立笔记").forEachIndexed { i, label ->
            put(button(label, page.filter == i) { page.filter = i; page.scroll = 0; host.render() }, WRAP); space(8)
        }
    }, top = 10)
    grow(list)
    update()
}

private fun TabletViews.sourcePanel(page: StudyPage): View {
    val ref = page.ref ?: return label("原消息不可用")
    val original = store.resolve(ref) ?: return label("原消息已清理，仍可从笔记查看摘录。")
    val body = column()
    val views = store.passages(ref.thread)
    val draw = readable(original, ref)
    val start = page.start.coerceIn(0, original.length)
    val end = if (page.length == 0) original.length else (start + page.length).coerceAtMost(original.length)
    draw.setText(SpannableString(original).apply {
        setSpan(BackgroundColorSpan(tone("#FFF0B8", "#70552C")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }, TextView.BufferType.SPANNABLE)
    body.put(label("正在回看   ·   " + ref.part.label + "   ·   " + ref.stamp.time.displayTime(), 15, true, leaf))
    ref.page?.let { n ->
        body.put(link("查看教材   ·   PDF $n") { study.paper(n) }, WRAP)
    }
    val related = views.filter { it.source.stamp == ref.stamp }
    for (part in related) {
        body.put(label(part.source.part.label, 16, true, muted), top = 18)
        body.put(if (part.source == ref) draw else readable(part.text, part.source), top = 8)
    }
    return rememberScroll(body, page.scroll) { page.scroll = it }.apply {
        if (page.scroll == 0 && page.length > 0) post {
            val lines = draw.layout ?: return@post
            val top = draw.top + lines.getLineTop(lines.getLineForOffset(start))
            if (top > height - dp(80)) scrollTo(0, top - dp(50))
        }
    }
}
