package com.kkgosu.reasoned.fragments.tablet

import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import com.kkgosu.reasoned.R

internal val TabletViews.ocean get() = tone("#355F8D", "#ADD1FC")
internal val TabletViews.sky get() = tone("#EAF2FC", "#223C56")
internal val TabletViews.caution get() = tone("#9B4D1D", "#FFBD93")

private fun TabletViews.dimensions(section: String, skill: Skill? = null) {
    study.open(StudyPage(Panel.DIMENSIONS, section, skill?.name.orEmpty()))
}

internal fun TabletViews.assessment(page: StudyPage? = null): View {
    val index = store.index()
    val log = store.evidence()
    val sections = index.visible()
    if (sections.isEmpty()) return scrolling(column().apply {
        inset(12, 22)
        put(label("还没有可评估的小节", 20, true))
        put(label("先核对教材章节，随后按小节关联作答。不会自动给学习能力打分。", 16, color = muted), top = 16)
        put(button("核对章节", true, R.drawable.pad_ic_book) { study.open(StudyPage(Panel.DIRECTORY)) }, top = 24)
    })
    val live = store.bookPassages().associate { it.source to it.text }
    val active = index.current(host.pageNumber)
    val chapter = sections.find { it.id == (page?.key ?: study.chapter) }?.chapter ?: active?.chapter ?: sections.first().chapter
    val scope = sections.filter { it.chapter == chapter }
    val coverage = chapterCoverage(index, log, chapter, live::get)
    val total = scope.size
    val filter = page?.filter ?: study.coverageFilter
    val groups = listOf(coverage.explained, coverage.attempted, coverage.feedback)
    val titles = listOf("有原讲解", "已关联作答", "有分项反馈")
    val hues = listOf(leaf, ocean, caution)
    val issues = log.records.filter { !it.verified(live::get) || it.skills.isEmpty() }
    fun filterBy(n: Int) {
        if (page != null) { page.filter = n; page.scroll = 0 } else study.coverageFilter = n
        host.render()
    }
    fun selectChapter() {
        val all = sections.distinctBy { it.chapter }
        host.showDialog(host.dialogBuilder().setTitle("选择章节").setItems(all.map { it.chapter }.toTypedArray()) { _, i ->
            if (page != null) page.key = all[i].id else study.chapter = all[i].id
            filterBy(0)
        })
    }
    val body = column().apply {
        inset(6, 7)
        put(row().apply {
            grow(label(chapter, 20, true))
            if (sections.any { it.chapter != chapter }) put(link("换章") { selectChapter() }, WRAP)
            put(link("目录") { study.open(StudyPage(Panel.DIRECTORY)) }, WRAP)
        })
        put(label("按小节统计   ·   共 $total 节，各项可以重合", 14, color = muted), top = 6)
        space(10)
        groups.forEachIndexed { i, group ->
            val count = group.size
            val chosen = filter == i + 1
            val activeColor = hues[i]
            put(row().apply {
                inset(7, 4)
                grow(label(titles[i], 15, true), 1.25f)
                grow(row().apply {
                    val steps = minOf(total, 12)
                    if (total <= 12) {
                        repeat(steps) { k ->
                            if (k > 0) space(3)
                            put(View(ctx).apply { background = shape(if (k < count) activeColor else line, 4) },
                                0, dp(8), 1f)
                        }
                    } else {
                        if (count > 0) put(View(ctx).apply { background = shape(activeColor, 4) }, 0, dp(8), count.toFloat())
                        if (total > count) put(View(ctx).apply { background = shape(line, 4) }, 0, dp(8), (total - count).toFloat())
                    }
                })
                space(12); put(label("$count / $total", 16, true, activeColor), WRAP)
            }.action(titles[i] + " $count / $total", if (chosen) soft else Color.TRANSPARENT) {
                filterBy(if (chosen) 0 else i + 1)
            }.apply { isSelected = chosen })
        }
        if (filter > 0) put(link("显示全部小节") { filterBy(0) }, WRAP)
        space(10); divider()
        val rows = scope.filter { filter == 0 || it.id in groups[filter - 1] }
        if (rows.isEmpty()) put(label("还没有符合条件的记录。", 15, color = muted), top = 16)
        rows.forEach { item ->
            val count = log.records.count { it.section == item.id && it.eligible(live::get) }
            val subtitle = when {
                count > 0 -> "$count 次作答"
                item.id in coverage.explained -> "只有讲解"
                else -> "缺原讲解"
            }
            put(row().apply {
                inset(9, 9)
                grow(label(item.title, 16, item == active, if (item == active) ocean else ink))
                put(label(subtitle, 14, color = muted), WRAP)
                space(6); put(art(R.drawable.pad_ic_next, muted), dp(15), dp(15))
            }.action(item.title, if (item == active) sky else Color.TRANSPARENT) { dimensions(item.id) }, top = 5)
        }
        if (issues.isNotEmpty()) {
            put(label("待核对   ·   ${issues.size} 条", 16, true, caution), top = 18)
            for (a in issues) put(entry((a.question?.text ?: a.ownQuestion.ifBlank { a.submitted }).take(70), R.drawable.pad_ic_file,
                if (a.skills.isEmpty()) "待重新关联" else "来源已失效，未计入有效作答") {
                study.open(StudyPage(Panel.OBSERVATION, a.skills.firstOrNull()?.name.orEmpty(), a.id))
            })
        }
        put(link("关联作答") { study.open(StudyPage(Panel.ASSOCIATE, active?.takeIf { it in scope }?.id
            ?: scope.first().id, start = -1)) }, WRAP)
        put(label("记录反映当时的作答情况。没有记录的维度保留为「尚未验证」。", 14, color = muted), top = 6)
        space(16)
    }
    return rememberScroll(body, page?.scroll ?: study.assessmentScroll) {
        if (page != null) page.scroll = it else study.assessmentScroll = it
    }
}

internal fun TabletViews.skillPanel(page: StudyPage): View {
    val index = store.index()
    val s = index.find(page.key) ?: return label("原小节已不可用")
    val log = store.evidence()
    val records = log.records.filter { it.section == s.id }.sortedByDescending { it.date }
    val live = store.bookPassages().associate { it.source to it.text }
    val valid = records.filter { it.eligible(live::get) }
    val selected = Skill.entries.firstOrNull { it.name == page.item }
    val current = selected ?: Skill.entries.firstOrNull { skill -> valid.any { skill in it.skills } } ?: Skill.A
    val attempts = records.filter { current in it.skills }
    val master = column().apply {
        inset(14, 14)
        put(label(s.title, 21, true))
        put(label(s.chapter + "    ·    " + s.pages, 14, color = muted), top = 8)
        for (skill in Skill.entries) {
            val entries = valid.filter { skill in it.skills }
            val info = when {
                entries.isEmpty() -> "尚未验证"
                entries.any { it.hasHelp || it.mark == PersonalMark.GUIDED } -> "${entries.size} 次作答  ·  用过提示"
                else -> "${entries.size} 次作答"
            }
            put(row().apply {
                inset(10, 12)
                put(label(skill.name, 17, true, ocean).apply {
                    gravity = Gravity.CENTER; background = shape(sky, 20)
                }, dp(36), dp(36))
                space(13)
                grow(column().apply {
                    put(label(skill.title, 17, true))
                    put(label(info, 15, color = muted), top = 5)
                })
                put(art(R.drawable.pad_ic_next, muted), dp(19), dp(19))
            }.action(skill.title, if (wide && current == skill) sky else soft) {
                if (wide) { page.item = skill.name; page.scroll = 0; host.render() }
                else dimensions(s.id, skill)
            }, top = 12)
        }
        put(link("回到本章概览") {
            if (study.stack.size == 1) study.close()
            else study.open(StudyPage(Panel.OVERVIEW, s.id))
        }, top = 17)
    }
    val detail = column().apply {
        put(row().apply {
            grow(label(current.name + "   " + current.title, 21, true))
            put(link("查看目录") { study.open(StudyPage(Panel.DIRECTORY)) }, WRAP)
        })
        if (attempts.none { it.eligible(live::get) }) {
            put(label("尚未验证", 19, true, ocean), top = 22)
            put(label("暂时没有可核对的作答。可以关联已提交的文字，或在本机完成一次练习。", 16, color = muted), top = 9)
        }
        for (record in attempts) {
            space(15); divider()
            val state = when {
                !record.verified(live::get) -> "原文不可用   ·   待核对"
                record.kind != RecordKind.ANSWER -> record.kind.label + "   ·   不计入作答"
                else -> "个人标记   ·   " + record.mark.label
            }
            put(label(record.date.displayTime() + "    /    " + state, 14, true,
                if (record.conflict || record.hasHelp) caution else muted), top = 12)
            put(label(record.title.take(140), 18, true).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END }, top = 12)
            put(label("作答摘录", 15, true, ocean), top = 14)
            put(label(record.submitted.take(180), 16), top = 6)
            if (current in record.feedbackSkills && record.feedback != null) {
                put(label("分项反馈原文  ·  " + current.title, 15, true, ocean), top = 14)
                put(label(record.feedback.text.take(200), 16), top = 6)
            } else put(label("未关联本项反馈", 14, color = muted), top = 10)
            put(link("核对原题、作答和提示") {
                study.open(StudyPage(Panel.OBSERVATION, current.name, record.id))
            }, WRAP)
        }
    }
    val right = column().apply {
        grow(rememberScroll(detail, page.scroll) { page.scroll = it })
        divider()
        put(strip {
            put(button("关联作答", image = R.drawable.pad_ic_plus) {
                study.open(StudyPage(Panel.ASSOCIATE, s.id, start = current.ordinal))
            }, WRAP); space(8)
            put(button("本机自练", true) {
                study.open(StudyPage(Panel.PRACTICE, s.id, start = current.ordinal))
            }, WRAP)
            if (valid.count { current in it.skills } >= 2) {
                space(8)
                put(link("对照作答") { study.open(StudyPage(Panel.COMPARE, s.id, current.name)) }, WRAP)
            }
        }, top = 8)
    }
    return splitPanel(scrolling(master), right, selected != null)
}

internal fun TabletViews.observation(page: StudyPage): View {
    val index = store.index()
    val log = store.evidence()
    val record = log.find(page.item) ?: return label("关联已解除，可返回查看其他记录。")
    val section = index.find(record.section)
    val skill = Skill.entries.find { it.name == page.key && it in record.skills } ?: record.skills.firstOrNull()
    val body = column()
    fun part(title: String, entry: EvidenceText?, text: String = "") {
        val source = entry?.source
        val live = source != null && store.resolve(source) == entry.text
        body.put(row().apply {
            grow(label(title, 16, true, ocean))
            if (source != null && live) put(link("看原消息") { study.original(source) }, WRAP)
        }, top = 15)
        if (source != null) body.put(label(source.stamp.time.displayTime() + "   ·   PDF " + source.page +
            if (live) "" else "   ·   原文不可用，以下为留存片段", 14, color = muted))
        body.put(readable(entry?.text ?: text, null), top = 7)
    }
    with(body) {
        put(label(section?.label ?: "原小节不可用", 20, true))
        put(label("个人标记   ·   ${record.mark.label}     /     " +
            if (record.isLocal) "本机自练" else record.kind.label, 15, true, leaf), top = 12)
        put(label(record.skills.joinToString("、") { it.title }.ifEmpty { "待重新关联" }, 15, color = muted), top = 8)
        if (record.conflict) put(label("个人标记与本次求助记录不一致，请核对。", 16, true, caution), top = 9)
        if (!record.verified(store::resolve)) put(label("来源待核对，未计入有效作答。", 16, true, caution), top = 9)
        space(15); divider()
        part("原题", record.question, record.ownQuestion.ifBlank { "未关联原题" })
        record.question?.source?.page?.let { n -> put(link("查看教材 · PDF $n") { study.paper(n) }, WRAP) }
        if (record.isLocal) part("我的作答", null, record.ownAnswer)
        else {
            val steps = (record.answers + record.help).sortedBy { it.source.stamp.time }
            steps.forEach { step -> part(if (step in record.help) "收到的帮助" else "我的作答", step) }
        }
        if (record.help.isEmpty()) part("收到的帮助", null, record.ownHelp.ifBlank { "未记录求助情况" })
        val dims = record.feedbackSkills.joinToString("、") { it.title }
        part(if (dims.isEmpty()) "反馈" else "反馈原文   ·   $dims", record.feedback, "尚未关联分项反馈")
        space(18)
    }
    return column().apply {
        grow(rememberScroll(body, page.scroll) { page.scroll = it })
        divider()
        put(strip {
            put(button("修改关联") {
                study.open(StudyPage(if (record.isLocal) Panel.PRACTICE else Panel.ASSOCIATE,
                    record.section, record.id, start = skill?.ordinal ?: -1))
            }, WRAP)
            if (skill != null) {
                space(8)
                put(link("解除关联") {
                    host.confirm("解除「${skill.title}」关联？",
                        "只移除「${section?.title.orEmpty()}」中的这项关联。其他维度和原作答保留。", "解除") {
                        indexAction {
                            val saved = store.saveEvidence(log.unlink(record, skill), index)
                            val from = study.stack.getOrNull(study.stack.lastIndex - 1)
                            if (from?.panel == Panel.COMPARE && saved.records.count {
                                it.section == from.key && skill in it.skills && it.eligible(store::resolve)
                            } < 2) study.stack.removeAt(study.stack.lastIndex - 1)
                            study.close()
                        }
                    }
                }, WRAP)
            }
            space(8)
            put(button("再练一道", true) {
                study.open(StudyPage(Panel.PRACTICE, record.section, start = skill?.ordinal ?: -1))
            }, WRAP)
        }, top = 8)
    }
}

internal fun TabletViews.compareAttempts(page: StudyPage): View {
    val log = store.evidence()
    val live = store.bookPassages().associate { it.source to it.text }
    val skill = Skill.valueOf(page.item)
    val list = log.records.filter { it.section == page.key && skill in it.skills && it.eligible(live::get) }
        .sortedBy { it.date }
    if (list.size < 2) return label("本项需要至少两次可核对的作答。")
    fun half(at: Int, left: Boolean) = column().apply {
        inset(14, 14)
        background = shape(soft, 15)
        val attempt = list[at]
        put(link("第 ${at + 1} 次   ·   ${attempt.date.displayTime()}  ·  切换") {
            host.showDialog(host.dialogBuilder().setTitle("选择作答").setItems(
                list.mapIndexed { i, a -> "第 ${i + 1} 次   " + a.title.take(35) }.toTypedArray()
            ) { _, new ->
                if (left) page.filter = new + 1 else page.sideScroll = new + 1
                host.render()
            })
        }, WRAP)
        put(label(attempt.title, 18, true), top = 10)
        put(label("我的作答", 15, true, ocean), top = 16)
        put(readable(attempt.submitted, null), top = 6)
        put(label("个人标记  ·  " + attempt.mark.label, 15, true, if (attempt.hasHelp) caution else leaf), top = 18)
        if (attempt.conflict) put(label("个人标记与求助记录不一致，请核对。", 15, true, caution), top = 6)
        if (attempt.hasHelp) {
            put(label("收到的帮助", 15, true, ocean), top = 13)
            if (attempt.isLocal) put(readable(attempt.ownHelp, null, 16), top = 6)
            else attempt.help.forEach { put(readable(it.text, null, 16), top = 6) }
        } else put(label("未记录求助，无法据此判断是否独立完成", 15), top = 6)
        put(label("分项反馈", 15, true, ocean), top = 13)
        val result = attempt.feedback?.takeIf { skill in attempt.feedbackSkills }
        put(label(result?.text ?: "尚无本项反馈", 16, color = muted), top = 6)
        put(link("查看原作答") { study.open(StudyPage(Panel.OBSERVATION, skill.name, attempt.id)) }, WRAP, top = 12)
    }
    val l = (page.filter - 1).takeIf { it in list.indices } ?: list.lastIndex - 1
    val r = (page.sideScroll - 1).takeIf { it in list.indices } ?: list.lastIndex
    val content = column().apply {
        put(label(skill.title + "    /    共 ${list.size} 次作答", 18, true))
        if (l == r) put(label("两边为同一次作答，请切换其中一条。", 15, color = caution), top = 8)
        if (wide) put(row().apply {
            gravity = Gravity.TOP
            grow(half(l, true)); space(16); grow(half(r, false))
        }, top = 14) else { put(half(l, true), top = 12); put(half(r, false), top = 12) }
        put(label("每次作答的题目与求助情况分别保存，不会覆盖旧记录或自动判定掌握。", 15, color = muted), top = 14)
    }
    return rememberScroll(content, page.scroll) { page.scroll = it }
}
