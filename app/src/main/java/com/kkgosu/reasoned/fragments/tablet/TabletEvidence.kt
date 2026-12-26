package com.kkgosu.reasoned.fragments.tablet

import org.json.JSONArray
import org.json.JSONObject

internal enum class Skill(val title: String) {
    A("概念理解"), B("独立推导"), C("解题应用")
}

internal enum class PersonalMark(val label: String) {
    NONE("未记录"), INDEPENDENT("独立完成"), GUIDED("提示后完成"), IDEA("仅有思路")
}

internal enum class RecordKind(val label: String) {
    ANSWER("已提交的作答"), PREDICTION("预测"), UNSURE("不知道"), SKIP("跳过")
}

internal data class EvidenceText(val source: Source, val text: String) {
    fun encode() = JSONArray().put(source.encode()).put(text)
    companion object {
        fun read(value: JSONArray) = EvidenceText(Source.read(value.getJSONArray(0)), value.getString(1))
    }
}

/** A saved observation can be linked to several skills. Only explicit feedback links count
 * as feedback. Neither an unassisted-looking answer nor a self-report is a teacher grade. */
internal data class Attempt(
    val section: String, val skills: Set<Skill>, val mark: PersonalMark,
    val answers: List<EvidenceText> = emptyList(),
    val question: EvidenceText? = null, val help: List<EvidenceText> = emptyList(),
    val feedback: EvidenceText? = null, val feedbackSkills: Set<Skill> = emptySet(),
    val ownQuestion: String = "", val ownAnswer: String = "", val ownHelp: String = "",
    val kind: RecordKind = RecordKind.ANSWER, val id: String = newRecordId(),
    val recorded: Long = System.currentTimeMillis()
) {
    val isLocal get() = answers.isEmpty()
    val pieces get() = answers + help + listOfNotNull(question, feedback)
    val date get() = if (isLocal) recorded else answers.maxOfOrNull { it.source.stamp.time } ?: 0
    val title get() = question?.text ?: ownQuestion.ifBlank { "未关联原题" }
    val submitted get() = if (isLocal) ownAnswer else answers.joinToString("\n") { it.text }
    val hasHelp get() = help.isNotEmpty() || ownHelp.isNotBlank()
    val conflict get() = mark == PersonalMark.INDEPENDENT && hasHelp
    private val missingAnswer get() = submitted.trim().trimEnd('。', '.', '！', '!').trim() in
        listOf("不知道", "跳过", "未作答", "我不知道")
    val graded get() = feedback != null && feedbackSkills.isNotEmpty()
    fun verified(resolve: (Source) -> String?) = pieces.all { resolve(it.source) == it.text }
    fun eligible(resolve: (Source) -> String?) = kind == RecordKind.ANSWER && skills.isNotEmpty() &&
        submitted.isNotBlank() && !missingAnswer && verified(resolve)
    fun unlink(skill: Skill): Attempt {
        return copy(skills = skills - skill, feedbackSkills = feedbackSkills - skill)
    }
    fun validate(owner: String, disconnected: Boolean = false) {
        require(disconnected || skills.isNotEmpty()) { "请选择至少一个观察维度" }
        require(submitted.isNotBlank()) { "请核对作答内容" }
        require(!missingAnswer || kind != RecordKind.ANSWER) {
            if (isLocal) "请填写具体作答，或稍后继续练习" else "请将这条记录归为「不知道」或「跳过」"
        }
        require(skills.containsAll(feedbackSkills) && (feedback != null || feedbackSkills.isEmpty())) {
            "请核对反馈原文和适用维度"
        }
        if (isLocal) {
            require(ownQuestion.isNotBlank() && pieces.isEmpty() && kind == RecordKind.ANSWER) { "请填写本次练习的题目与作答" }
        } else {
            require(ownQuestion.isEmpty() && ownAnswer.isEmpty() && ownHelp.isEmpty())
            require(answers.all { it.source.part == Part.LEARNER } &&
                answers.distinctBy { it.source }.size == answers.size)
            require((help + listOfNotNull(question, feedback)).all { it.source.part in listOf(Part.EXPLANATION, Part.REPLY) })
            require(pieces.all { it.source.owner == owner && it.source.page != null && it.text.isNotBlank() }) {
                "只可关联同一本教材的原消息"
            }
        }
    }
    fun encode() = JSONObject().put("id", id).put("section", section).put("kind", kind.name)
        .put("skills", JSONArray(skills.map { it.name })).put("mark", mark.name)
        .put("answers", JSONArray().also { a -> answers.forEach { a.put(it.encode()) } })
        .put("question", question?.encode()).put("help", JSONArray().also { a -> help.forEach { a.put(it.encode()) } })
        .put("feedback", feedback?.encode()).put("feedbackSkills", JSONArray(feedbackSkills.map { it.name }))
        .put("ownQuestion", ownQuestion).put("ownAnswer", ownAnswer).put("ownHelp", ownHelp).put("time", recorded)

    companion object {
        fun read(o: JSONObject): Attempt {
            fun texts(name: String) = o.getJSONArray(name).let { a -> List(a.length()) { EvidenceText.read(a.getJSONArray(it)) } }
            fun skills(name: String) = o.getJSONArray(name).let { a -> List(a.length()) { Skill.valueOf(a.getString(it)) }.toSet() }
            return Attempt(o.getString("section"), skills("skills"), PersonalMark.valueOf(o.getString("mark")),
                texts("answers"), o.optJSONArray("question")?.let(EvidenceText::read), texts("help"),
                o.optJSONArray("feedback")?.let(EvidenceText::read), skills("feedbackSkills"), o.getString("ownQuestion"),
                o.getString("ownAnswer"), o.getString("ownHelp"), RecordKind.valueOf(o.getString("kind")),
                o.getString("id"), o.getLong("time"))
        }
    }
}

internal data class EvidenceLog(val owner: String, val records: List<Attempt> = emptyList(), val revision: String = "") {
    fun find(id: String) = records.firstOrNull { it.id == id }

    fun replace(next: Attempt): EvidenceLog {
        next.validate(owner)
        val other = records.filter { it.id != next.id }.flatMap { it.answers }.map { it.source }.toSet()
        require(next.answers.none { it.source in other }) { "该作答已关联，请修改已有记录的维度或归属" }
        val old = find(next.id)
        if (old != null && !old.isLocal) {
            require(next.help.containsAll(old.help)) { "已保存的求助记录不可被个人标记覆盖" }
        }
        return copy(records = records.replaceOrAppend(next) { it.id == next.id })
    }

    fun unlink(record: Attempt, skill: Skill) = copy(records = records.map {
        if (it.id == record.id) it.unlink(skill) else it
    })

    fun encode() = JSONObject().put("owner", owner).put("revision", revision)
        .put("rows", JSONArray().also { a -> records.forEach { a.put(it.encode()) } }).toString()

    companion object {
        fun read(raw: String): EvidenceLog {
            val o = JSONObject(raw)
            val rows = o.getJSONArray("rows")
            return EvidenceLog(o.getString("owner"), List(rows.length()) { Attempt.read(rows.getJSONObject(it)) },
                o.getString("revision"))
        }
    }
}

internal data class ChapterCoverage(val explained: Set<String>, val attempted: Set<String>, val feedback: Set<String>)

internal fun chapterCoverage(index: Syllabus, log: EvidenceLog, chapter: String, resolve: (Source) -> String?): ChapterCoverage {
    val scope = index.visible().filter { it.chapter == chapter }.map { it.id }.toSet()
    val lessons = index.lessons.filter {
        it.section in scope && it.kind == LessonKind.LESSON && !it.hidden && it.source != null &&
            it.source.owner == index.owner && !resolve(it.source).isNullOrBlank()
    }.map { it.section }.toSet()
    val answers = if (index.owner == log.owner) log.records.filter { it.section in scope && it.eligible(resolve) }
        else emptyList()
    return ChapterCoverage(lessons, answers.map { it.section }.toSet(), answers.filter { it.graded }.map { it.section }.toSet())
}

internal fun TabletNotebook.evidence(): EvidenceLog {
    val owner = ownerFor("book.1").orEmpty()
    return prefs.getString("book.evidence", null)?.let { EvidenceLog.read(it) }?.takeIf { it.owner == owner }
        ?: EvidenceLog(owner)
}

internal fun TabletNotebook.saveEvidence(next: EvidenceLog, expectedIndex: Syllabus) = synchronized(prefs) {
    val previous = evidence()
    if (next.owner.isEmpty() || previous.owner != next.owner || previous.revision != next.revision ||
        expectedIndex.owner != next.owner || index().revision != expectedIndex.revision) throw ChangedRecord()
    val live = bookPassages().associate { it.source to it.text }
    for (item in next.records.filter { it !in previous.records }) {
        item.validate(next.owner, disconnected = item.skills.isEmpty() && previous.find(item.id) != null)
        if (expectedIndex.find(item.section) == null) throw ChangedRecord()
        val prior = previous.find(item.id)
        if (item.pieces.any { live[it.source] != it.text && it !in prior?.pieces.orEmpty() }) throw ChangedRecord()
    }
    val saved = next.copy(revision = newRecordId())
    prefs.commitRecords(mapOf("book.evidence" to saved.encode()))
    saved
}
