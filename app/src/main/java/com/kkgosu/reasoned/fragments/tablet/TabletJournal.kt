package com.kkgosu.reasoned.fragments.tablet

import android.content.SharedPreferences
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal fun newRecordId() = UUID.randomUUID().toString()

internal data class Stamp(val id: String = newRecordId(), val time: Long = System.currentTimeMillis()) {
    fun encode() = JSONArray().put(id).put(time)

    companion object {
        fun read(a: JSONArray?) = a?.let { Stamp(it.getString(0), it.getLong(1)) }
    }
}

// Keep identities out of the provider's question/answer pairs. A fresh import gets a new
// random private file name even when both the display name and PDF page numbers match.
internal enum class Part(val label: String) {
    EXPLANATION("本页讲解"), REPLY("老师的回复"), LEARNER("我的发言"), HINT("提示")
}

internal data class Source(val owner: String, val thread: String, val stamp: Stamp, val part: Part) {
    val page get() = thread.removePrefix("book.").toIntOrNull()?.takeIf { thread.startsWith("book.") }
    fun encode() = JSONArray().put(owner).put(thread).put(stamp.encode()).put(part.name)
    companion object {
        fun read(a: JSONArray) = Source(a.getString(0), a.getString(1),
            requireNotNull(Stamp.read(a.getJSONArray(2))), Part.valueOf(a.getString(3)))
    }
}

internal data class Passage(val source: Source, val text: String)

internal data class Clipping(
    val text: String, val source: Source?, val start: Int, val label: String, val id: String = newRecordId()
) {
    fun matches(value: String?) = value != null && start >= 0 && text.isNotEmpty() &&
        value.regionMatches(start, text, 0, text.length)
    fun encode() = JSONObject().put("text", text).put("from", source?.encode())
        .put("start", start).put("label", label).put("id", id)

    companion object {
        fun read(obj: JSONObject) = Clipping(obj.getString("text"), obj.optJSONArray("from")?.let(Source::read),
            obj.getInt("start"), obj.getString("label"), obj.getString("id"))
    }
}

internal data class StudyNote(
    val owner: String, val subject: String, val title: String = "", val body: String = "",
    val quotes: List<Clipping> = emptyList(), val revision: String = "", val modified: Long = 0
) {
    val empty get() = title.isBlank() && body.isBlank() && quotes.isEmpty()
    val independent get() = owner.startsWith("independent.")
    val heading get() = title.trim().ifEmpty { subject }
    val searchable get() = listOf(title, subject, body) + quotes.map { it.text }
    fun detach() = copy(owner = "independent." + newRecordId(), revision = "",
        quotes = quotes.map { it.copy(source = null) })
    fun markdown() = buildString {
        appendLine("# $heading").appendLine()
        if (subject != heading) appendLine(subject).appendLine()
        for (quote in quotes) {
            quote.text.lineSequence().forEach { appendLine("> $it") }
            appendLine().appendLine("来源  " + quote.label).appendLine()
        }
        append(body)
    }
    fun encode() = JSONObject().put("owner", owner).put("subject", subject)
        .put("title", title).put("body", body).put("revision", revision).put("time", modified)
        .put("quotes", JSONArray().also { a -> quotes.forEach { a.put(it.encode()) } }).toString()

    companion object {
        fun read(raw: String): StudyNote {
            val obj = JSONObject(raw)
            val q = obj.getJSONArray("quotes")
            return StudyNote(obj.getString("owner"), obj.getString("subject"), obj.getString("title"),
                obj.getString("body"), List(q.length()) { Clipping.read(q.getJSONObject(it)) },
                obj.getString("revision"), obj.getLong("time"))
        }
    }
}

internal class ChangedRecord : Exception()
internal class SaveFailed : Exception()

/** A single preference commit also covers detaching notes and discarding material-local
 * records. SharedPreferences updates RAM even when the disk commit fails, so restore the
 * affected values before offering retry. Only successful writes advance a revision. */
internal fun SharedPreferences.commitRecords(changes: Map<String, Any?>) {
    val before = all
    fun write(values: Map<String, Any?>) = edit().apply {
        for ((key, value) in values) when (value) {
            null -> remove(key)
            is String -> putString(key, value)
            is Long -> putLong(key, value)
            is Float -> putFloat(key, value)
            is Int -> putInt(key, value)
            is Boolean -> putBoolean(key, value)
            else -> error("Unexpected tablet preference")
        }
    }.commit()
    if (!runCatching { write(changes) }.getOrDefault(false)) {
        runCatching { write(changes.keys.associateWith { before[it] }) }
        throw SaveFailed()
    }
}

internal fun TabletNotebook.ownerFor(id: String): String? = when {
    id.startsWith("book.") -> file(Task.PAGE)?.let { "book:" + it.name }
    id == "photo.current" -> file(Task.HINT)?.let { "photo:" + it.name }
    id.startsWith("chat.") -> id
    else -> null
}

internal fun TabletNotebook.passages(thread: String, text: ThreadText = load(thread)): List<Passage> {
    val owner = ownerFor(thread) ?: return emptyList()
    return buildList {
        fun include(stamp: Stamp?, part: Part, body: String) {
            if (stamp != null && body.isNotBlank()) add(Passage(Source(owner, thread, stamp, part), body))
        }
        include(text.explained, Part.EXPLANATION, text.explanation)
        if (thread == "photo.current") for (step in 1..3) {
            val body = prefs.getString("photo.hint.$step", null) ?: continue
            val key = "photo.hintStamp.$step"
            val stamp = Stamp.read(prefs.getString(key, null)?.let(::JSONArray)) ?: Stamp(time = 0).also {
                prefs.edit().putString(key, it.encode().toString()).apply()
            }
            include(stamp, Part.HINT, body)
        }
        text.turns.forEachIndexed { index, pair ->
            val stamp = text.stamps.getOrNull(index)
            include(stamp, Part.LEARNER, pair.first)
            include(stamp, Part.REPLY, pair.second)
        }
    }
}

internal fun TabletNotebook.resolve(source: Source?) = source?.takeIf { ownerFor(it.thread) == it.owner }
    ?.let { ref -> passages(ref.thread).firstOrNull { it.source == ref }?.text }

internal const val NOTE_KEY = "journal."
internal const val CURSOR_KEY = "caret."

internal fun TabletNotebook.readNote(owner: String): StudyNote? =
    prefs.getString(NOTE_KEY + owner, null)?.let { StudyNote.read(it) }

internal fun TabletNotebook.notes() = prefs.all.keys.asSequence().filter { it.startsWith(NOTE_KEY) }
    .mapNotNull { key -> runCatching { readNote(key.removePrefix(NOTE_KEY)) }.getOrNull() }
    .sortedByDescending { it.modified }.toList()

internal fun StudyNote.stamped() = copy(revision = newRecordId(), modified = System.currentTimeMillis())

internal fun TabletNotebook.writeNote(note: StudyNote, remove: Boolean = false): StudyNote = synchronized(prefs) {
    val owner = note.owner
    val saved = readNote(owner)
    if (saved?.revision.orEmpty() != note.revision) throw ChangedRecord()
    if (owner.startsWith("book:") && ownerFor("book.1") != owner ||
        owner.startsWith("photo:") && ownerFor("photo.current") != owner) throw ChangedRecord()
    if (saved == null && note.empty) return@synchronized note
    val next = if (remove || note.empty) note.copy(title = "", body = "", quotes = emptyList(), revision = "")
        else note.stamped()
    val changes = mutableMapOf<String, Any?>(NOTE_KEY + owner to next.takeUnless { it.empty }?.encode())
    if (next.empty) changes[CURSOR_KEY + owner] = null
    prefs.commitRecords(changes)
    next
}
