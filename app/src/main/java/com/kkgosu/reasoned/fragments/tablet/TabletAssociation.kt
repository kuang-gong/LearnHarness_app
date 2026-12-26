package com.kkgosu.reasoned.fragments.tablet

import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.widget.AdapterView
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Spinner
import com.kkgosu.reasoned.R

internal fun TabletViews.tick(text: String, initial: Boolean, update: (Boolean) -> Unit) = CheckBox(ctx).apply {
    setText(text)
    setTextColor(ink)
    textSize = 16f
    minimumHeight = dp(48)
    buttonTintList = android.content.res.ColorStateList.valueOf(leaf)
    isChecked = initial
    setOnCheckedChangeListener { _, checked -> update(checked) }
}

private fun Spinner.observe(change: (Int) -> Unit) {
    onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = change(position)
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }
}

// Persist only choices in the navigation state. The messages must still resolve when the
// learner confirms; copying another material's history into the assessment is not allowed.
private fun StudyPage.ids(key: String) = choices.getStringArrayList(key).orEmpty()
private fun StudyPage.storeIds(key: String, ids: Collection<String>) = choices.putStringArrayList(key, ArrayList(ids))

internal fun TabletViews.associate(page: StudyPage, local: Boolean): View {
    val index = store.index()
    val sections = index.visible()
    val log = store.evidence()
    val old = log.find(page.item)
    if (sections.isEmpty()) return label("请先建立可见的章节目录。")
    if (page.item.isNotEmpty() && old == null) return label("这项关联已被移除，请返回核对。")
    val state = page.choices
    if (!state.containsKey("revision")) {
        state.putString("revision", log.revision)
        state.putString("index", index.revision)
        state.putString("book", index.owner)
        state.putString("section", old?.section ?: page.key)
        state.putInt("mark", old?.mark?.ordinal ?: 0)
        state.putInt("kind", old?.kind?.ordinal ?: 0)
        val selected = old?.skills?.takeIf { it.isNotEmpty() } ?: setOfNotNull(Skill.entries.getOrNull(page.start))
        page.storeIds("skills", selected.map { it.name })
        page.storeIds("responses", old?.answers.orEmpty().map { it.source.stamp.id })
        page.storeIds("feedbackSkills", old?.feedbackSkills.orEmpty().map { it.name })
        state.putBoolean("ack", old != null)
    }
    if (log.revision != state.getString("revision") || index.revision != state.getString("index") ||
        index.owner != state.getString("book")) return label("目录或作答已有更新，请返回原页重新核对。")
    val sectionSpinner = choice(sections.map { it.label }, sections.indexOfFirst { it.id == state.getString("section") })
    sectionSpinner.observe { state.putString("section", sections[it].id) }
    val skillNames = page.ids("skills").toMutableSet()
    val skills = column().apply {
        Skill.entries.forEach { skill ->
            put(tick(skill.name + "   " + skill.title, skill.name in skillNames) {
                if (it) skillNames.add(skill.name) else skillNames.remove(skill.name)
                page.storeIds("skills", skillNames)
            })
        }
    }
    val mark = choice(PersonalMark.entries.map { it.label }, state.getInt("mark"))
    mark.observe { state.putInt("mark", it) }
    val kind = choice(RecordKind.entries.map { it.label }, state.getInt("kind"))
    kind.observe { state.putInt("kind", it) }
    val responseIds = page.ids("responses").toMutableSet()
    val all = if (local) emptyList() else store.bookPassages()
    val mine = all.filter { it.source.part == Part.LEARNER }
    val teacher = all.filter { it.source.part != Part.LEARNER }
    val raw = (mine.map { EvidenceText(it.source, it.text) } + old?.answers.orEmpty())
        .distinctBy { it.source.stamp.id }
    val evidence = (teacher.map { EvidenceText(it.source, it.text) } + old?.pieces.orEmpty()
        .filter { it.source.part != Part.LEARNER }).distinctBy { it.source }
    fun key(value: EvidenceText) = value.source.part.name + ":" + value.source.stamp.id
    if (!state.getBoolean("sources")) {
        state.putBoolean("sources", true)
        page.storeIds("question", listOfNotNull(old?.question?.let(::key)))
        page.storeIds("help", old?.help.orEmpty().map(::key))
        page.storeIds("feedback", listOfNotNull(old?.feedback?.let(::key)))
    }
    fun selected(field: String) = evidence.filter { key(it) in page.ids(field) }.sortedBy { it.source.stamp.time }
    val feedbackSkills = page.ids("feedbackSkills").toMutableSet()
    val preview = column()
    fun redrawPreview() {
        preview.removeAllViews()
        val chosen = raw.filter { it.source.stamp.id in responseIds }.sortedBy { it.source.stamp.time }
        preview.put(label(if (chosen.isEmpty()) "尚未选择作答" else "已选 ${chosen.size} 段作答", 16, true, leaf))
        chosen.forEach { piece ->
            preview.put(label("PDF ${piece.source.page}   ·   " + piece.source.stamp.time.displayTime(), 14, color = muted), top = 8)
            preview.put(label(piece.text, 16), top = 3)
        }
    }
    redrawPreview()
    val draftKey = "book.practice." + page.key + "." + page.start
    fun localText(key: String, hint: String, saved: String): View {
        if (old != null) return label(saved.ifBlank { "未记录" }, 16)
        val field = "$draftKey.$key"
        return field(hint, prefs.getString(field, "").orEmpty(), 12000, 5) {
            prefs.edit().putString(field, it.ifEmpty { null }).apply()
        }
    }
    fun input(key: String, saved: String?): String = if (!local) "" else
        saved ?: prefs.getString("$draftKey.$key", "").orEmpty().trim()
    val left = column().apply {
        if (local) {
            put(label(if (old == null) "在本机记录一次新尝试" else "核对本机自练", 20, true))
            put(label("不发送给模型，不自动判分。提交前可以离开，稍后从同一小节和维度继续。", 15, color = muted), top = 8)
            put(label("题目", 15, true, ocean), top = 17)
            put(localText("prompt", "写下或粘贴自己的题目", old?.ownQuestion.orEmpty()), top = 7)
            put(label("我的作答", 15, true, ocean), top = 16)
            put(localText("answer", "记录这次的答案与理由", old?.ownAnswer.orEmpty()), top = 7)
            put(label("收到的帮助（选填）", 15, true, ocean), top = 16)
            put(localText("help", "这次用过什么提示？", old?.ownHelp.orEmpty()), top = 7)
        } else {
            put(label("核对我提交过的内容", 19, true))
            put(label("本教材内搜索。可选择同一次作答的多个片段。", 15, color = muted), top = 7)
            val rows = column()
            fun show(query: String) {
                rows.removeAllViews()
                val matches = raw.filter { it.text.contains(query.trim(), true) }
                if (matches.isEmpty()) rows.put(label("没有匹配的发言。可稍后补录，或从本节选择本机自练。", 16, color = muted))
                matches.forEach { piece ->
                    val id = piece.source.stamp.id
                    val used = log.records.firstOrNull { a -> a.id != old?.id && a.answers.any { it.source == piece.source } }
                    val label = "PDF ${piece.source.page}   ·   " + piece.source.stamp.time.displayTime()
                    if (used == null) rows.put(tick(label, id in responseIds) {
                        if (it) responseIds.add(id) else responseIds.remove(id)
                        page.storeIds("responses", responseIds)
                        redrawPreview()
                    })
                    else rows.put(link("已收录 · 查看关联") {
                        study.open(StudyPage(Panel.OBSERVATION, used.skills.firstOrNull()?.name.orEmpty(), used.id))
                    }, WRAP)
                    rows.put(label(piece.text.take(400), 16))
                    if (store.resolve(piece.source) != null) rows.put(link("查看原文") { study.original(piece.source) }, WRAP)
                    else rows.put(label("原文已不可用", 14, color = caution), top = 8)
                    rows.space(8); rows.divider()
                }
            }
            put(field("搜索我的发言", page.query, 180) { page.query = it; show(it) }, top = 12)
            put(rows, top = 10)
            show(page.query)
        }
        space(15)
    }
    val right = column().apply {
        if (!local) put(preview)
        put(label("所属小节", 15, true, ocean), top = 14)
        put(sectionSpinner, top = 6)
        put(label("观察维度   ·   可多选", 15, true, ocean), top = 15)
        put(skills)
        if (!local) {
            put(label("内容类型", 15, true, ocean), top = 10)
            put(kind, top = 6)
            put(label("预测、不知道、跳过均单独保留，不计入有效作答。", 14, color = muted), top = 6)
        }
        put(label("个人标记", 15, true, ocean), top = 15)
        put(mark, top = 6)
        if (!local) {
            for ((role, title) in listOf("question" to "原题", "help" to "收到的帮助", "feedback" to "分项反馈原文")) {
                put(row().apply {
                    grow(label(title, 16, true, ocean))
                    put(link("选择$title") {
                        pickTeacher(page, role, title, evidence, old?.help.orEmpty())
                    }, WRAP)
                }, top = 9)
                val picked = selected(role)
                if (picked.isEmpty()) put(label("未关联", 14, color = muted))
                picked.forEach { part -> put(label(part.text, 15), top = 4) }
                if (role == "feedback" && picked.isNotEmpty()) {
                    put(label("只勾选原文明示的反馈维度", 14, color = muted), top = 5)
                    Skill.entries.forEach { skill ->
                        put(tick(skill.title + "反馈", skill.name in feedbackSkills) {
                            if (it) feedbackSkills.add(skill.name) else feedbackSkills.remove(skill.name)
                            page.storeIds("feedbackSkills", feedbackSkills)
                        })
                    }
                }
            }
            put(tick("已核对原文、作答归属和帮助记录", state.getBoolean("ack")) {
                state.putBoolean("ack", it)
            }, top = 15)
        }
        put(label("保存所选文字和来源到本机。个人标记与原反馈分开保留。", 14, color = muted), top = 10)
        space(16)
    }
    val error = label("", 15, true, caution).apply { visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE }
    fun save() {
        try {
            if (!local) require(state.getBoolean("ack")) { "请先勾选确认已核对原文与帮助记录" }
            val answers = raw.filter { it.source.stamp.id in responseIds }.sortedBy { it.source.stamp.time }
            if (!local) require(answers.isNotEmpty() && answers.size == responseIds.size) { "请选中仍可核对的作答" }
            val feedback = selected("feedback").singleOrNull()
            require(feedback == null || feedbackSkills.isNotEmpty()) { "请注明分项反馈对应的维度" }
            require(listOf("question", "feedback", "help").all { selected(it).size == page.ids(it).size }) {
                "有原文发生变化，请重新核对"
            }
            val record = Attempt(sections[sectionSpinner.selectedItemPosition].id, skillNames.map(Skill::valueOf).toSet(),
                PersonalMark.entries[mark.selectedItemPosition], answers,
                selected("question").singleOrNull(), selected("help"), feedback,
                if (feedback == null) emptySet() else feedbackSkills.map(Skill::valueOf).toSet(),
                input("prompt", old?.ownQuestion), input("answer", old?.ownAnswer), input("help", old?.ownHelp),
                if (local) RecordKind.ANSWER else RecordKind.entries[kind.selectedItemPosition],
                old?.id ?: newRecordId(), old?.recorded ?: System.currentTimeMillis())
            store.saveEvidence(log.replace(record), index)
            if (local && old == null) {
                val edit = prefs.edit()
                for (key in listOf("prompt", "answer", "help")) edit.remove("$draftKey.$key")
                edit.apply()
            }
            study.close()
            host.toast("已保存到本机")
        } catch (e: Exception) {
            error.visibility = View.VISIBLE
            error.text = when (e) {
                is IllegalArgumentException -> e.message ?: "请核对输入内容"
                is ChangedRecord -> "原记录已变更，未保存。请返回后重新核对。"
                else -> "保存未完成，请检查存储空间。"
            }
        }
    }
    return column().apply {
        if (wide) grow(splitPanel(rememberScroll(left, page.sideScroll) { page.sideScroll = it },
            rememberScroll(right, page.scroll) { page.scroll = it }, false))
        else grow(rememberScroll(column().apply { put(left); divider(); put(right) }, page.scroll) { page.scroll = it })
        put(error)
        divider()
        put(row().apply {
            grow(button("取消") { study.close() })
            space(12)
            grow(button(if (old != null) "保存修改" else if (local) "保存本次作答" else "确认关联", true) { save() })
        }, top = 7)
    }
}

private fun TabletViews.pickTeacher(page: StudyPage, role: String, title: String, all: List<EvidenceText>,
                                     locked: List<EvidenceText>) {
    fun key(value: EvidenceText) = value.source.part.name + ":" + value.source.stamp.id
    val selection = page.ids(role).toMutableSet()
    val rows = column()
    fun search(query: String) {
        rows.removeAllViews()
        val matches = all.filter { it.text.contains(query.trim(), true) }
        if (matches.isEmpty()) rows.put(label("没有找到原文，可以留空。", 16, color = muted))
        matches.forEach { source ->
            val id = key(source)
            val fixed = role == "help" && source in locked
            val selected = id in selection
            val label = "PDF ${source.source.page}  ·  " + source.source.stamp.time.displayTime()
            rows.put(tick(label + if (fixed) "  已记录" else "", selected) { checked ->
                if (fixed) return@tick
                if (role != "help") selection.clear()
                if (checked) selection.add(id) else selection.remove(id)
                if (role != "help") search(query)
            }.apply { isEnabled = !fixed })
            rows.put(label(source.text, 15))
            rows.space(10); rows.divider()
        }
    }
    val list = column().apply {
        put(field("搜索老师原文", limit = 180, onEdit = ::search))
        put(label(if (role == "help") "可以多选，已记录的帮助会保留。" else "单选原文，取消勾选可留空。", 14, color = muted), top = 7)
        put(rows, top = 12)
    }
    search("")
    form("选择$title", list, "确认选择") {
        page.storeIds(role, selection)
        if (role == "feedback" && selection.isEmpty()) page.storeIds("feedbackSkills", emptyList())
        host.render()
    }
}
