package com.kkgosu.reasoned.fragments.tablet

import org.json.JSONArray
import org.json.JSONObject

internal enum class LessonKind(val title: String) {
    LESSON("讲解"), EXTRA("补充"), PLAN("小节计划"), CHAPTER("章计划");
    val plan get() = this == PLAN || this == CHAPTER
}

internal data class Section(
    val chapter: String, val title: String, val first: Int = 0, val last: Int = 0,
    val id: String = newRecordId(), val hidden: Boolean = false, val preferred: String = ""
) {
    val label get() = "$chapter  /  $title"
    val pages get() = when {
        first == 0 -> "页码待核对"
        first == last -> "PDF $first"
        else -> "PDF $first - $last"
    }
    fun contains(n: Int) = first > 0 && n in first..last
    fun encode() = JSONArray().put(chapter).put(title).put(first).put(last).put(id).put(hidden).put(preferred)
    companion object {
        fun read(a: JSONArray) = Section(a.getString(0), a.getString(1), a.getInt(2), a.getInt(3),
            a.getString(4), a.getBoolean(5), a.optString(6))
    }
}

internal data class Lesson(
    val section: String, val title: String, val kind: LessonKind,
    val source: Source? = null, val pages: List<Int> = emptyList(), val written: String = "",
    val id: String = newRecordId(), val hidden: Boolean = false, val created: Long = System.currentTimeMillis()
) {
    fun encode() = JSONObject().put("section", section).put("title", title).put("kind", kind.name)
        .put("source", source?.encode()).put("pages", JSONArray(pages)).put("text", written)
        .put("id", id).put("hidden", hidden).put("created", created)
    companion object {
        fun read(o: JSONObject): Lesson {
            val p = o.getJSONArray("pages")
            return Lesson(o.getString("section"), o.getString("title"), LessonKind.valueOf(o.getString("kind")),
                o.optJSONArray("source")?.let(Source::read), List(p.length()) { p.getInt(it) }, o.getString("text"),
                o.getString("id"), o.getBoolean("hidden"), o.getLong("created"))
        }
    }
}

internal data class Syllabus(
    val owner: String, val sections: List<Section> = emptyList(), val lessons: List<Lesson> = emptyList(),
    val edition: String = "", val revision: String = "", val title: String = ""
) {
    fun find(id: String) = sections.firstOrNull { it.id == id }
    fun visible() = sections.filterNot { it.hidden }
    fun current(n: Int): Section? = visible().filter { it.contains(n) }.singleOrNull()
    fun entries(id: String) = lessons.filter { !it.hidden && it.section == id }
    fun onPage(n: Int) = lessons.filter { n in it.pages && !it.hidden && find(it.section)?.hidden == false }
    fun matches(lesson: Lesson, filter: Int) = when (filter) {
        1 -> lesson.kind == LessonKind.LESSON
        2 -> lesson.kind == LessonKind.EXTRA
        3 -> lesson.kind.plan
        else -> true
    }
    fun preferred(section: Section): Lesson? {
        val plans = entries(section.id).filter { it.kind == LessonKind.PLAN }
        return plans.find { it.id == section.preferred } ?: plans.maxByOrNull { it.created }
    }
    fun validate(count: Int) {
        require(sections.map { it.id }.distinct().size == sections.size)
        require(lessons.map { it.id }.distinct().size == lessons.size)
        sections.forEach {
            require(it.title.isNotBlank() && it.chapter.isNotBlank()) { "请填写章名和小节名" }
            require((it.first == 0 && it.last == 0) || (it.first in 1..count && it.last in it.first..count)) {
                "请核对 PDF 起止页，范围应为 1 至 $count"
            }
        }
        lessons.forEach { lesson ->
            require(lesson.title.isNotBlank() && find(lesson.section) != null) { "请核对讲解标题和所属小节" }
            require(lesson.pages.distinct().size == lesson.pages.size && lesson.pages.all { it in 1..count }) {
                "请核对关联的 PDF 页码"
            }
            val ref = lesson.source
            require(if (ref == null) lesson.kind.plan && lesson.written.isNotBlank()
                else ref.owner == owner && ref.page != null && ref.part in listOf(Part.EXPLANATION, Part.REPLY) &&
                    lesson.written.isEmpty()) { "请核对原讲解或填写计划正文" }
        }
    }
    fun encode() = JSONObject().put("owner", owner).put("edition", edition).put("revision", revision).put("title", title)
        .put("sections", JSONArray().also { a -> sections.forEach { a.put(it.encode()) } })
        .put("lessons", JSONArray().also { a -> lessons.forEach { a.put(it.encode()) } }).toString()

    companion object {
        fun read(raw: String): Syllabus {
            val o = JSONObject(raw)
            val s = o.getJSONArray("sections")
            val l = o.getJSONArray("lessons")
            return Syllabus(o.getString("owner"), List(s.length()) { Section.read(s.getJSONArray(it)) },
                List(l.length()) { Lesson.read(l.getJSONObject(it)) }, o.getString("edition"), o.getString("revision"), o.optString("title"))
        }
    }
}

internal fun parsePages(raw: String, count: Int): List<Int> {
    if (raw.isBlank()) return emptyList()
    val numbers = mutableSetOf<Int>()
    for (part in raw.trim().split(Regex("[,，、\\s]+"))) {
        val range = part.split('-')
        val from = range.first().toIntOrNull() ?: 0
        val to = range.last().toIntOrNull() ?: 0
        require(range.size <= 2 && from in 1..count && to in from..count) { "请输入 1 至 $count 的 PDF 页码，例如 1,2" }
        numbers += from..to
    }
    return numbers.sorted()
}

internal fun TabletNotebook.index(): Syllabus {
    val owner = ownerFor("book.1").orEmpty()
    val raw = prefs.getString("book.index", null)
    return raw?.let { Syllabus.read(it) }?.takeIf { it.owner == owner } ?: Syllabus(owner)
}

internal fun TabletNotebook.saveIndex(next: Syllabus, count: Int): Syllabus = synchronized(prefs) {
    val previous = index()
    if (next.owner.isEmpty() || next.owner != previous.owner || next.revision != previous.revision)
        throw ChangedRecord()
    next.validate(count)
    for (item in next.lessons) {
        if (item.source != null && item !in previous.lessons && resolve(item.source) == null &&
            previous.lessons.none { it.id == item.id && it.source == item.source }) throw ChangedRecord()
    }
    val saved = next.copy(revision = newRecordId())
    prefs.commitRecords(mapOf("book.index" to saved.encode()))
    saved
}

// Previewing history never updates these timestamps. Continue at the last page actually
// read in the section, even if the last visited page is in a different chapter.
internal fun TabletNotebook.resumePage(section: Section, lesson: Lesson): Int? {
    if (section.contains(page)) return page
    val latest = prefs.all.asSequence().mapNotNull { (key, value) ->
        if (!key.startsWith("book.") || !key.endsWith(".updated") || value !is Long) return@mapNotNull null
        val n = key.removePrefix("book.").removeSuffix(".updated").toIntOrNull() ?: return@mapNotNull null
        if (section.contains(n)) n to value else null
    }.maxByOrNull { it.second }
    return latest?.first ?: lesson.pages.firstOrNull() ?: section.first.takeIf { it > 0 }
}

internal fun TabletNotebook.originalText(lesson: Lesson) =
    if (lesson.source == null) lesson.written else resolve(lesson.source)

internal fun TabletNotebook.bookPassages(): List<Passage> = prefs.all.keys.asSequence()
    .filter { it.startsWith("book.") && (it.endsWith(".turns") || it.endsWith(".explanation")) }
    .map { it.substringBeforeLast('.') }.distinct().flatMap { passages(it).asSequence() }
    .sortedByDescending { it.source.stamp.time }.toList()

internal fun <T> List<T>.replaceOrAppend(item: T, same: (T) -> Boolean): List<T> = toMutableList().apply {
    val index = indexOfFirst(same)
    if (index < 0) add(item) else set(index, item)
}
