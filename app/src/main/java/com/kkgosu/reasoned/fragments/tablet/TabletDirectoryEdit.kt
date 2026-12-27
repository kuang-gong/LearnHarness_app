package com.kkgosu.reasoned.fragments.tablet

import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.widget.LinearLayout
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.controllers.StudyProbe.Task

internal fun TabletViews.sectionForm(index: Syllabus, old: Section? = null, defaultChapter: String? = null) {
    val bookName = field("书名（可选）", index.title.ifEmpty { store.name(Task.PAGE).orEmpty().removeSuffix(".pdf") })
    val edition = field("版次或卷次（可选）", index.edition)
    val chapter = field("章名", old?.chapter ?: defaultChapter ?: index.sections.lastOrNull()?.chapter.orEmpty())
    val title = field("小节名", old?.title.orEmpty())
    val first = field("起始页", old?.first?.takeIf { it > 0 }?.toString().orEmpty(), 4)
    val last = field("结束页", old?.last?.takeIf { it > 0 }?.toString().orEmpty(), 4)
    first.inputType = InputType.TYPE_CLASS_NUMBER
    last.inputType = InputType.TYPE_CLASS_NUMBER
    val box = column().apply {
        put(label(store.name(Task.PAGE) ?: "我的教材", 15, true, leaf))
        put(bookName, top = 9)
        put(edition, top = 9)
        put(chapter, top = 10)
        put(title, top = 10)
        put(label("PDF 起止页   ·   共 ${host.pageCount} 页", 15, true), top = 15)
        put(row().apply { grow(first); space(8); grow(last) }, top = 7)
        put(link("填入当前页 PDF ${host.pageNumber}") {
            val number = ctx.getString(R.string.tablet_pdf_page_number, host.pageNumber)
            first.setText(number)
            last.setText(number)
        }, WRAP)
        val offset = store.printed(host.pageNumber)?.let { "书页 $it 对应 PDF ${host.pageNumber}。" }.orEmpty()
        put(label(offset + "页码不确定时可同时留空。相邻小节可共用一页。", 14, color = muted))
    }
    val preview = host.preview
    val fields = if (wide && preview != null) row().apply {
        grow(column().apply {
            put(label("对照教材   ·   PDF " + host.pageNumber, 16, true, leaf))
            put(TabletPaper(this@sectionForm, preview.bitmap, "book.section." + host.pageNumber, true).apply {
                panOnly = true
            }, h = dp(385), top = 10)
        })
        space(22)
        grow(box)
    } else box
    val editor = form(if (old == null) "添加小节" else "修改小节", fields, "保存小节") {
        val start = first.text.toString()
        val end = last.text.toString()
        require(start.isBlank() == end.isBlank()) { "请同时填写起始页和结束页，或同时留空" }
        val item = (old ?: Section("", "")).copy(title = title.text.toString().trim(),
            chapter = chapter.text.toString().trim(),
            first = if (start.isEmpty()) 0 else start.toIntOrNull() ?: -1,
            last = if (end.isEmpty()) 0 else end.toIntOrNull() ?: -1)
        require(start.isEmpty() || item.first > 0 && item.last > 0) { "PDF 页码从 1 开始" }
        require(index.sections.none { it.id != item.id && it.label == item.label }) { "本章已经有同名小节，请核对" }
        val next = index.copy(title = bookName.text.toString().trim(), edition = edition.text.toString().trim(),
            sections = index.sections.replaceOrAppend(item) { it.id == item.id })
        saveOrPreview(next)
        host.render()
    }
    if (fields !== box) editor.window?.setLayout(dp(minOf(920, windowDp - 52)), WRAP)
}

private fun TabletViews.saveOrPreview(index: Syllabus) {
    if (study.page?.panel == Panel.MANAGE) {
        index.validate(host.pageCount)
        study.stage(index)
    } else store.saveIndex(index, host.pageCount)
}

internal fun TabletViews.newEntry(index: Syllabus, section: Section) {
    host.showDialog(host.dialogBuilder().setTitle(section.title)
        .setItems(arrayOf("关联已有讲解", "填写小节计划", "填写本章计划", "修改小节")) { d, selected ->
            d.dismiss()
            when (selected) {
                0 -> study.open(StudyPage(Panel.PASSAGES, section.id))
                1 -> planForm(index, section, LessonKind.PLAN)
                2 -> planForm(index, section, LessonKind.CHAPTER)
                3 -> sectionForm(index, section)
            }
        }.setNegativeButton("取消", null))
}

internal fun TabletViews.planForm(index: Syllabus, section: Section, kind: LessonKind, old: Lesson? = null) {
    val title = field("计划标题或修订说明", if (old == null) kind.title else "")
    val body = field("写下学习目标和顺序", old?.let { store.originalText(it) }.orEmpty(), 30000, 9)
    val list = column().apply {
        put(label(if (kind == LessonKind.PLAN) section.label else section.chapter, 15, true, leaf))
        put(title, top = 10); put(body, top = 10)
        put(label("手动记录到本机，保留已有版本。", 15, color = muted), top = 10)
    }
    form(if (old == null) "新建计划" else "新增修订", list, "保存计划") {
        val plan = Lesson(section.id, title.text.toString().trim(), kind, written = body.text.toString().trim())
        saveEntry(index, plan)
        study.page?.apply { item = plan.id; scroll = 0 }
        host.render()
    }
}

internal fun TabletViews.saveEntry(index: Syllabus, entry: Lesson) {
    val next = index.copy(lessons = index.lessons.replaceOrAppend(entry) { it.id == entry.id })
    saveOrPreview(next)
}

internal fun TabletViews.lessonOptions(index: Syllabus, entry: Lesson) {
    val actions = mutableListOf<Pair<String, () -> Unit>>()
    actions += "修改标题、归属与页码" to { linkForm(index, entry, null, "") }
    if (entry.source != null) actions += "重新关联原文" to {
        study.open(StudyPage(Panel.PASSAGES, entry.section, entry.id))
    }
    actions += "整理顺序和隐藏" to { study.open(StudyPage(Panel.MANAGE)) }
    host.showDialog(host.dialogBuilder().setTitle(entry.title)
        .setItems(actions.map { it.first }.toTypedArray()) { d, choice ->
            d.dismiss()
            actions[choice].second()
        }.setNegativeButton("取消", null))
}

private fun TabletViews.linkForm(index: Syllabus, existing: Lesson?, passage: Passage?, section: String,
                                 page: Int? = null) {
    val sections = index.sections.filter { !it.hidden || it.id == existing?.section }
    if (sections.isEmpty()) { sectionForm(index); return }
    val source = passage?.source ?: existing?.source
    val kinds = if (source == null) listOf(requireNotNull(existing).kind) else LessonKind.entries
    val selected = choice(sections.map { it.label }, sections.indexOfFirst { it.id == (existing?.section ?: section) })
    val kind = choice(kinds.map { it.title }, kinds.indexOf(existing?.kind ?: LessonKind.LESSON))
    val excerpt = passage?.text ?: existing?.let { store.originalText(it) }
    val name = existing?.title ?: excerpt.orEmpty().lineSequence().first().take(32)
    val title = field("简短标题", name)
    val initial = existing?.pages.orEmpty() + listOfNotNull(page ?: source?.page?.takeIf { existing == null })
    val pages = field("多个页码用逗号分开", initial.distinct().joinToString(","), 12000)
    val list = column().apply {
        put(label("请核对原文", 15, true, leaf))
        put(label(excerpt?.take(650) ?: "原消息不可用，请重新关联。", 16), top = 8)
        put(title, top = 14)
        put(label("所属小节", 15, color = muted), top = 10)
        put(selected, top = 5)
        put(label("内容类型", 15, color = muted), top = 10)
        put(kind, top = 5)
        put(label("关联 PDF 页码   ·   留空可解除页码关联", 15, color = muted), top = 10)
        put(pages, top = 5)
        put(label("原始问答不变。请确认小节和页码与内容一致。", 14, color = muted), top = 8)
    }
    form("核对讲解归属", list, if (study.page?.panel == Panel.MANAGE) "加入预览" else "确认关联") {
        require(existing != null || passage != null) { "请选择原始讲解" }
        if (passage != null && store.resolve(passage.source) != passage.text) throw ChangedRecord()
        val row = (existing ?: Lesson("", "", LessonKind.LESSON)).copy(
            section = sections[selected.selectedItemPosition].id, kind = kinds[kind.selectedItemPosition],
            title = title.text.toString().trim(), source = source,
            pages = parsePages(pages.text.toString(), host.pageCount))
        require(source == null || index.lessons.none { it.id != row.id && it.source == source }) {
            "这条原文已在目录中，请修改已有记录"
        }
        saveEntry(index, row)
        if (study.page?.panel == Panel.PASSAGES) {
            study.close()
            host.toast("已关联到" + sections[selected.selectedItemPosition].title)
        } else host.render()
    }
}

internal fun TabletViews.passagesPanel(page: StudyPage): View = column().apply {
    val index = store.index()
    val pageNumber = page.item.removePrefix("page:").toIntOrNull()
    val repair = index.lessons.find { it.id == page.item }
    val entries = store.bookPassages().filter { it.source.part != Part.LEARNER }
    val rows = column()
    val scroll = rememberScroll(rows, page.scroll) { page.scroll = it }
    fun display() {
        rows.removeAllViews()
        val q = page.query.trim()
        val matches = entries.filter { item ->
            val entry = index.lessons.find { it.source == item.source }
            listOfNotNull(item.text, entry?.title, index.find(entry?.section.orEmpty())?.label,
                "PDF " + item.source.page).any { it.contains(q, true) }
        }
        val total = matches.count { source -> index.lessons.none { it.source == source.source } }
        rows.put(label("候选 ${matches.size} 条   ·   其中 $total 条尚未归类", 15, color = muted), top = 12)
        if (matches.isEmpty()) rows.put(label(if (q.isNotEmpty()) "没有找到匹配的原文。" else
            "教材中还没有已保存的讲解或回复。可以先建目录、写计划，稍后再来关联。", 17), top = 20)
        for (item in matches) {
            val ref = item.source
            val used = index.lessons.firstOrNull { it.source == ref }
            val state = used?.let { if (it.hidden) "已隐藏" else index.find(it.section)?.label } ?: "待核对"
            rows.space(13); rows.divider()
            rows.put(label("PDF ${ref.page}   ·   ${ref.stamp.time.displayTime()}    /    $state", 15, true, leaf), top = 14)
            rows.put(label(item.text.take(260), 16).apply { maxLines = 4 }, top = 8)
            rows.put(strip {
                put(link("查看原文") { study.original(ref) }, WRAP)
                space(12)
                put(link(if (repair != null) "改用这条原文" else if (used == null) "核对归属" else "修改关联") {
                    linkForm(index, repair ?: used, item, page.key, pageNumber)
                }, WRAP)
            })
        }
    }
    val msg = pageNumber?.let { "关联到 PDF $it，先核对内容" } ?: "搜索本书中已有的讲解和回复"
    put(field(msg, page.query, 180) { page.query = it; scroll.scrollTo(0, 0); display() })
    if (index.visible().isEmpty())
        put(link("先添加小节") { sectionForm(index) }, WRAP)
    grow(scroll)
    display()
}

private data class SortTarget(val group: String, val id: String)
private fun TabletViews.sortable(view: View, target: SortTarget, drop: (String) -> Unit) {
    view.setOnLongClickListener {
        it.startDragAndDrop(null, View.DragShadowBuilder(it), target, 0)
    }
    view.setOnDragListener { v, event ->
        val source = event.localState as? SortTarget ?: return@setOnDragListener false
        if (source.group != target.group || source.id == target.id) return@setOnDragListener false
        when (event.action) {
            android.view.DragEvent.ACTION_DRAG_ENTERED -> v.alpha = .52f
            android.view.DragEvent.ACTION_DRAG_EXITED, android.view.DragEvent.ACTION_DRAG_ENDED -> v.alpha = 1f
            android.view.DragEvent.ACTION_DROP -> { v.alpha = 1f; drop(source.id) }
        }
        true
    }
}

private fun <T> List<T>.moveEntry(first: T, to: T): List<T> {
    val at = indexOf(to)
    return if (at < 0 || first == to) this else toMutableList().apply { remove(first); add(at, first) }
}

internal fun TabletViews.managePanel(page: StudyPage): View = column().apply {
    val index = study.pendingIndex ?: store.index()
    val changed = study.pendingIndex != null
    fun stage(next: Syllabus) { study.stage(next); host.render() }
    fun options(title: String, edit: () -> Unit, hidden: Boolean, hide: () -> Unit,
                up: (() -> Unit)?, down: (() -> Unit)?) {
        val actions = mutableListOf("修改" to edit)
        if (up != null) actions += "上移" to up
        if (down != null) actions += "下移" to down
        actions += (if (hidden) "恢复显示" else "隐藏") to hide
        host.showDialog(host.dialogBuilder().setTitle(title).setItems(actions.map { it.first }.toTypedArray()) { d, n ->
            d.dismiss()
            actions[n].second()
        }.setNegativeButton("取消", null))
    }
    put(row().apply {
        grow(label(if (changed) "修改预览 · 尚未保存" else "点按修改，长按拖动排序", 16, true, leaf))
        if (changed) {
            put(link("撤销") { study.undoIndex(); host.render() }, WRAP)
            put(button("保存目录", true) {
                indexAction {
                    store.saveIndex(index, host.pageCount)
                    study.discardIndex()
                    study.close()
                }
            }, WRAP)
        }
    })
    val body = column()
    body.put(strip {
        put(link("添加小节") { sectionForm(index) }, WRAP)
        put(link(if (page.filter == 0) "查看已隐藏" else "返回整理") {
            page.filter = 1 - page.filter; page.scroll = 0; host.render()
        }, WRAP)
    })
    val hidden = page.filter == 1
    val groups = index.sections.groupBy { it.chapter }
    val chapters = groups.keys.toList()
    var total = 0
    chapters.forEachIndexed { chapterIndex, chapter ->
        val units = groups.getValue(chapter)
        val head = label(chapter, 19, true, leaf).apply { inset(5, 5) }
        fun moveChapter(other: String) {
            val sorted = chapters.moveEntry(other, chapter)
            stage(index.copy(sections = sorted.flatMap { groups.getValue(it) }))
        }
        fun shiftChapter(by: Int) {
            val sorted = chapters.moveEntry(chapter, chapters[chapterIndex + by])
            stage(index.copy(sections = sorted.flatMap { groups.getValue(it) }))
        }
        if (!hidden) {
            val actions = mutableListOf<Pair<String, () -> Unit>>()
            actions += "修改章名" to {
                val name = field("章名", chapter)
                form("修改章名", name, "加入预览") {
                    val value = name.text.toString().trim()
                    require(value.isNotBlank() && (value == chapter || value !in chapters)) { "章名为空或重复" }
                    stage(index.copy(sections = index.sections.map {
                        if (it.chapter == chapter) it.copy(chapter = value) else it
                    }))
                }
            }
            if (chapterIndex > 0) actions += "上移" to { shiftChapter(-1) }
            if (chapterIndex < chapters.lastIndex) actions += "下移" to { shiftChapter(1) }
            head.action(chapter) {
                host.showDialog(host.dialogBuilder().setTitle(chapter)
                    .setItems(actions.map { it.first }.toTypedArray()) { d, i -> d.dismiss(); actions[i].second() })
            }
            sortable(head, SortTarget("chapter", chapter), ::moveChapter)
            body.put(head, top = 10)
        }
        units.forEachIndexed { i, s ->
            val list = index.lessons.filter { it.section == s.id }
            fun move(a: Section, b: Section) {
                stage(index.copy(sections = index.sections.moveEntry(a, b)))
            }
            if (s.hidden == hidden) {
                total++
                val row = entry(s.title, R.drawable.pad_ic_menu, (if (hidden) s.chapter + " · " else "") + s.pages) {
                    options(s.title, { sectionForm(index, s) }, s.hidden, {
                        stage(index.copy(sections = index.sections.map { if (it == s) it.copy(hidden = !s.hidden) else it }))
                    }, units.getOrNull(i - 1)?.let { { move(s, it) } }, units.getOrNull(i + 1)?.let { { move(s, it) } })
                }
                sortable(row, SortTarget("section:$chapter", s.id)) { id -> move(units.first { it.id == id }, s) }
                body.put(row)
            }
            list.forEachIndexed { j, lesson ->
                if (lesson.hidden != hidden || !hidden && s.hidden) return@forEachIndexed
                total++
                fun moveLesson(a: Lesson, b: Lesson) { stage(index.copy(lessons = index.lessons.moveEntry(a, b))) }
                val row = entry(lesson.title, R.drawable.pad_ic_file, s.title + "  ·  " + lesson.kind.title) {
                    options(lesson.title, { linkForm(index, lesson, null, s.id) }, lesson.hidden, {
                        stage(index.copy(lessons = index.lessons.map { if (it == lesson) it.copy(hidden = !lesson.hidden) else it }))
                    }, list.getOrNull(j - 1)?.let { { moveLesson(lesson, it) } },
                        list.getOrNull(j + 1)?.let { { moveLesson(lesson, it) } })
                }
                sortable(row, SortTarget("lesson:" + s.id, lesson.id)) { id ->
                    moveLesson(list.first { it.id == id }, lesson)
                }
                body.put(row.apply { setPaddingRelative(dp(36), dp(8), dp(6), dp(8)) })
            }
        }
    }
    if (total == 0) body.put(label(if (hidden) "没有隐藏的记录" else "可以先添加小节。", color = muted), top = 16)
    grow(rememberScroll(body, page.scroll) { page.scroll = it })
    if (!hidden && !changed) put(button("核对旧记录") { study.open(StudyPage(Panel.PASSAGES)) }, top = 8)
}
