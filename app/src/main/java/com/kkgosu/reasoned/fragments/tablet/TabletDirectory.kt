package com.kkgosu.reasoned.fragments.tablet

import android.app.AlertDialog
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT as MATCH
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.controllers.StudyProbe.Task

internal fun TabletViews.form(title: String, fields: View, accept: String, submit: () -> Unit): AlertDialog {
    val warning = label("", 15, true, tone("#9B4111", "#FFC492")).apply {
        visibility = View.GONE
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
    }
    val scroll = scrolling(column().apply { inset(21, 7); put(fields); put(warning, top = 9) })
    val dialog = host.showDialog(host.dialogBuilder().setTitle(title).setView(scroll)
        .setNegativeButton("取消", null).setPositiveButton(accept, null))
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        try {
            submit()
            dialog.dismiss()
        } catch (e: Exception) {
            warning.text = when (e) {
                is IllegalArgumentException -> e.message ?: "请核对输入"
                is ChangedRecord -> "原记录已更改，请取消后重新打开核对。"
                else -> "未能保存，请检查存储空间后重试。"
            }
            warning.visibility = View.VISIBLE
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }
    return dialog
}

internal fun TabletViews.choice(items: List<String>, selected: Int = 0) = Spinner(ctx).apply {
    minimumHeight = dp(48)
    background = shape(soft, 12)
    adapter = object : ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_dropdown_item, items) {
        override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
            row().apply {
                inset(12, 4)
                grow(label(items[position], 16, true))
                put(art(R.drawable.pad_ic_next, muted).apply { rotation = 90f }, dp(18), dp(18))
            }
        override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
            label(items[position], 16).apply { minimumHeight = dp(50); inset(12, 5); setBackgroundColor(bg) }
    }
    setSelection(selected.coerceAtLeast(0))
}

internal fun TabletViews.splitPanel(master: View, main: View, showingDetail: Boolean): View {
    if (!wide) return if (showingDetail) main else master
    return row().apply {
        put(master, 0, MATCH, .38f)
        space(18)
        put(View(ctx).apply { setBackgroundColor(line) }, dp(1), MATCH)
        space(18)
        put(main, 0, MATCH, .62f)
    }
}

internal fun TabletViews.directory(page: StudyPage): View {
    val index = store.index()
    val visible = index.visible()
    val filter = prefs.getInt("book.directory.filter", 0).coerceIn(0, 3)
    val selected = index.lessons.firstOrNull { it.id == page.item && !it.hidden && index.find(it.section)?.hidden == false }
    val current = index.current(host.pageNumber)
    val shown = visible.flatMap { section -> index.entries(section.id).filter { index.matches(it, filter) } }
    val preview = selected ?: if (wide) {
        shown.firstOrNull { it.section == current?.id && host.pageNumber in it.pages }
            ?: shown.firstOrNull { it.section == current?.id } ?: shown.firstOrNull()
    } else null
    fun pick(lesson: Lesson) {
        if (page.item != lesson.id) study.open(StudyPage(Panel.DIRECTORY, item = lesson.id, sideScroll = page.sideScroll))
    }
    fun filterBy(next: Int) {
        prefs.edit().putInt("book.directory.filter", next).apply()
        page.item = ""; page.scroll = 0; page.sideScroll = 0
        host.render()
    }
    val tree = column().apply {
        inset(11, 6)
        val bookLabel = listOf(index.title, index.edition).filter { it.isNotBlank() }.joinToString("  ·  ")
        if (bookLabel.isNotEmpty()) {
            put(label(bookLabel, 15, true, muted).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            space(10)
        }
        if (visible.isEmpty()) {
            put(label(if (index.sections.isEmpty()) "还没有章节目录" else "小节都已隐藏", 20, true), top = 14)
            put(label("对照自己的 PDF 手动填写章节，随后可从已有讲解中选择要关联的原文。", 16, color = muted), top = 14)
            put(button("手动建目录", true) { sectionForm(index) }, top = 20)
            put(button("从已有讲解整理") { study.open(StudyPage(Panel.PASSAGES)) }, top = 10)
            put(link("先看当前页") { study.close(true) }, top = 10)
        } else {
            put(row().apply {
                listOf("全部", "讲解", "补充", "计划").forEachIndexed { i, name ->
                    if (i > 0) space(4)
                    grow(label(name, 15, filter == i, if (filter == i) bg else ink).apply {
                        gravity = Gravity.CENTER; isSelected = filter == i
                    }.action(name, if (filter == i) ink else soft, 22) { filterBy(i) })
                }
            })
            put(row().apply {
                grow(label("共 " + shown.size + " 条" + (if (filter > 0) "  ·  已筛选" else ""), 14, color = muted))
                if (filter > 0) put(link("显示全部") { filterBy(0) }, WRAP)
            }, top = 8)
            if (shown.isEmpty() && filter > 0) put(label("没有匹配的记录，可显示全部。", 15, color = muted))
        }
        for ((chapter, group) in visible.groupBy { it.chapter }) {
            val expanded = !prefs.getBoolean("book.fold.chapter." + group.first().id, false)
            val chapterEntries = shown.filter { it.kind == LessonKind.CHAPTER && group.contains(index.find(it.section)) }
            fun foldChapter() {
                prefs.edit().putBoolean("book.fold.chapter." + group.first().id, expanded).apply()
                host.render()
            }
            put(row().apply {
                put(icon(R.drawable.pad_ic_next, if (expanded) "收起$chapter" else "展开$chapter") {
                    foldChapter()
                }.apply { rotation = if (expanded) 90f else 0f }, dp(48))
                grow(label(chapter, 19, true).action(chapter) {
                    val plan = chapterEntries.maxByOrNull { it.created }
                    if (plan == null) foldChapter() else pick(plan)
                })
            }, top = 12)
            if (!expanded) continue
            for (plan in chapterEntries) put(link("章计划  ·  " + plan.title) { pick(plan) })
            for (s in group) {
                val folded = prefs.getBoolean("book.fold." + s.id, false)
                fun toggle() { prefs.edit().putBoolean("book.fold." + s.id, !folded).apply(); host.render() }
                val lessons = shown.filter { it.section == s.id && it.kind != LessonKind.CHAPTER }
                put(row().apply {
                    put(icon(R.drawable.pad_ic_next, if (folded) "展开" + s.title else "收起" + s.title) {
                        toggle()
                    }.apply { rotation = if (folded) 0f else 90f }, dp(48))
                    val plan = index.preferred(s)
                    grow(label(s.title, 16, true).action(s.title) {
                        if (plan != null && store.originalText(plan) != null) pick(plan) else toggle()
                    }.apply { setOnLongClickListener { sectionForm(index, s); true } })
                    if (current == s) put(label("当前", 14, true, leaf), WRAP)
                    put(icon(R.drawable.pad_ic_plus, "为" + s.title + "添加内容") { newEntry(index, s) }, dp(48))
                })
                if (folded) continue
                if (lessons.isEmpty() && filter == 0)
                    put(label("    " + s.pages + "   ·   暂无内容", 14, color = muted))
                for (entry in lessons) {
                    val active = preview == entry
                    val pos = entry.pages.takeIf { it.isNotEmpty() }?.let { "PDF " + it.take(3).joinToString("、") }.orEmpty()
                    put(column().apply {
                        inset(16, 8)
                        put(label(entry.title, 16, active, if (active) leaf else ink))
                        put(label(entry.kind.title + "   " + pos, 14, color = muted), top = 3)
                    }.action(entry.title, if (active) soft else Color.TRANSPARENT) { pick(entry) }
                        .apply { isSelected = active; setOnLongClickListener { lessonOptions(index, entry); true } })
                }
            }
        }
        space(16)
    }
    val master = column().apply {
        grow(rememberScroll(tree, page.sideScroll) { page.sideScroll = it })
        divider()
        put(strip {
            put(link("核对章节") { sectionForm(index) }, WRAP)
            put(link("整理目录") { study.open(StudyPage(Panel.MANAGE)) }, WRAP)
            put(link("补录讲解") { study.open(StudyPage(Panel.PASSAGES)) }, WRAP)
        })
    }
    val detail = if (preview == null) column().apply {
        gravity = Gravity.CENTER
        put(art(R.drawable.pad_ic_book, leaf), dp(48), dp(48))
        put(label("先选一条原讲解或计划", 21, true).apply { gravity = Gravity.CENTER }, top = 18)
        put(label("没有目录也可以继续阅读和记笔记。", 16, color = muted).apply { gravity = Gravity.CENTER }, top = 9)
    } else lessonDetail(index, preview, page)
    return splitPanel(master, detail, selected != null)
}

private fun TabletViews.lessonDetail(index: Syllabus, entry: Lesson, page: StudyPage): View {
    val section = requireNotNull(index.find(entry.section))
    val text = store.originalText(entry)
    val revisions = index.lessons.filter { it.kind.plan && it.kind == entry.kind && !it.hidden &&
        (if (it.kind == LessonKind.CHAPTER) index.find(it.section)?.chapter == section.chapter else it.section == entry.section) }
        .sortedBy { it.created }
    val body = column().apply {
        inset(4, 1)
        put(row().apply {
            grow(label(section.label, 15, true, leaf))
            put(icon(R.drawable.pad_ic_sliders, "讲解选项") { lessonOptions(index, entry) }, dp(48))
        })
        put(label(entry.title, 24, true), top = 12)
        val date = (entry.source?.stamp?.time ?: entry.created).displayTime()
        val version = if (entry.kind.plan) "   ·   第 ${revisions.indexOf(entry) + 1} 版" else ""
        put(label(entry.kind.title + version + "    /    " + date +
            (if (entry.source == null) "    ·   手动记录" else ""), 15, color = muted), top = 8)
        if (entry.pages.isNotEmpty()) put(strip {
            for (n in entry.pages.take(5)) put(link(store.printed(n)?.let { "书页 $it · PDF $n" } ?: "查看教材 · PDF $n") {
                study.paper(n)
            }, WRAP)
            if (entry.pages.size > 5) put(link("全部页码") {
                host.showDialog(host.dialogBuilder().setTitle("选择教材页")
                    .setItems(entry.pages.map { "PDF $it" }.toTypedArray()) { _, i -> study.paper(entry.pages[i]) })
            }, WRAP)
        })
        if (entry.source != null && text != null) put(link("定位原消息") { study.original(entry.source) }, WRAP)
        if (text == null) {
            put(label("原讲解已不可用。请核对后重新关联，或保留在待核对区。", 17, color = muted), top = 16)
            put(button("重新关联") { study.open(StudyPage(Panel.PASSAGES, section.id, entry.id)) }, top = 12)
        } else put(readable(text, entry.source), top = 22)
        if (entry.kind.plan) {
            space(22); divider()
            put(label("计划修订   ·   共 ${revisions.size} 版", 17, true), top = 16)
            revisions.asReversed().forEachIndexed { i, plan ->
                val chosen = plan == index.preferred(section)
                put(link("第 ${revisions.size - i} 版  " + plan.title + if (chosen) "  ·  默认" else "") {
                    study.open(StudyPage(Panel.DIRECTORY, item = plan.id, sideScroll = page.sideScroll))
                }, WRAP)
            }
            if (entry.kind == LessonKind.PLAN && entry != index.preferred(section))
                put(button("设为小节默认计划") {
                    indexAction { store.saveIndex(index.copy(sections = index.sections.map {
                        if (it == section) it.copy(preferred = entry.id) else it
                    }), host.pageCount) }
                }, WRAP)
            put(link("新增修订") { planForm(index, section, entry.kind, entry) }, WRAP)
        }
        space(28)
    }
    return column().apply {
        grow(rememberScroll(body, page.scroll) { page.scroll = it })
        divider()
        put(strip {
            if (entry.kind.plan) {
                val first = index.entries(section.id).firstOrNull { it.kind == LessonKind.LESSON && store.originalText(it) != null }
                if (first != null) {
                    put(button("直接开讲") { study.open(StudyPage(Panel.DIRECTORY, item = first.id)) }, WRAP)
                    space(8)
                }
            }
            put(button("继续本节", true) {
                val n = store.resumePage(section, entry)
                if (n == null) host.toast("请先核对本节页码")
                else { study.close(true); if (host.pageNumber != n) host.page(n) }
            }, WRAP)
            space(8)
            put(link("本节评估") { study.open(StudyPage(Panel.DIMENSIONS, section.id)) }, WRAP)
            put(link("回到目录") {
                if (study.stack.dropLast(1).lastOrNull()?.panel == Panel.DIRECTORY) study.close()
                else { page.item = ""; page.scroll = 0; host.render() }
            }, WRAP)
        }, top = 10)
    }
}

internal fun TabletViews.pageLessons(n: Int, page: StudyPage? = null): View {
    val index = store.index()
    val list = index.onPage(n)
    val body = column().apply {
        put(label("本页讲解", 19, true), top = 10)
        put(label(store.printed(n)?.let { "书页 $it   ·   " }.orEmpty() + "PDF $n   ·   共 ${list.size} 条", 15, color = muted), top = 8)
        if (list.isEmpty()) put(label("还没有关联。选择一条已有讲解，核对原文和小节后即可关联。", 16, color = muted), top = 18)
        for (item in list) {
            val original = store.originalText(item)
            space(16); divider()
            val details = item.kind.title + "   /   " + index.find(item.section)?.title +
                "   ·   " + (item.source?.stamp?.time ?: item.created).displayTime()
            put(entry(item.title, R.drawable.pad_ic_book, details) {
                study.open(StudyPage(Panel.DIRECTORY, item = item.id))
            })
            put(label(original?.take(120) ?: "原文已不可用，请核对", 15, color = muted).apply {
                maxLines = 3; ellipsize = TextUtils.TruncateAt.END
            })
            put(link("解除本页关联") {
                host.confirm("从 PDF $n 解除关联？", "只移除这一页的入口。讲解、其他页码和目录项会保留。", "解除") {
                    indexAction { saveEntry(index, item.copy(pages = item.pages - n)) }
                }
            }, WRAP)
        }
    }
    return column().apply {
        grow(rememberScroll(body, page?.scroll ?: 0) { page?.scroll = it })
        put(button("关联已有讲解", image = R.drawable.pad_ic_plus) {
            study.open(StudyPage(Panel.PASSAGES, item = "page:$n"))
        }, top = 8)
    }
}

internal fun TabletViews.indexAction(action: () -> Unit) {
    try { action(); host.render() }
    catch (_: ChangedRecord) { host.toast("记录已有更新，请重新核对"); host.render() }
    catch (_: Exception) { host.toast("未能保存，原记录已保留") }
}
