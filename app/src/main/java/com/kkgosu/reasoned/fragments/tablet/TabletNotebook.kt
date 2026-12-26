package com.kkgosu.reasoned.fragments.tablet

import android.content.Context
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import org.json.JSONArray
import java.io.File
import java.util.UUID

internal enum class Screen(val title: String) {
    HOME("学习首页"), BOOK("学教材"), PHOTO("拍题提示"), CHAT("新建对话"), TALK("对话"),
    GRAPH("知识图谱"), HISTORY("最近对话"), CONNECT("连接与模型"), SETTINGS("设置")
}

internal data class ThreadText(
    var draft: String = "",
    val turns: MutableList<Pair<String, String>> = mutableListOf(),
    var explanation: String = "",
    val stamps: MutableList<Stamp> = mutableListOf(),
    var explained: Stamp? = null
)

/** Bounded local history, deliberately separate from graded sessions and the knowledge database. */
internal class TabletNotebook(context: Context) {
    val prefs = context.getSharedPreferences("tablet.study", Context.MODE_PRIVATE)
    private val dir = File(context.noBackupFilesDir, "tablet").apply { mkdirs() }

    init {
        migrate()
    }

    var page: Int
        get() = prefs.getInt("page", 1)
        set(value) { prefs.edit().putInt("page", value).apply() }
    var level: Int
        get() = prefs.getInt("level", 0)
        set(value) { prefs.edit().putInt("level", value.coerceIn(0, 3)).apply() }

    // Offsets belong to this private copy only. Page keys always refer to the physical PDF.
    fun calibrate(printed: Int?) {
        val edit = prefs.edit()
        if (printed == null) edit.remove("book.offset")
        else {
            require(printed in 1..999999)
            edit.putInt("book.offset", printed - page)
        }
        edit.apply()
    }

    fun printed(page: Int): Int? = if (prefs.contains("book.offset"))
        (page + prefs.getInt("book.offset", 0)).takeIf { it > 0 } else null

    fun file(task: Task): File? = prefs.getString("file.$task", null)?.let { File(dir, it) }?.takeIf { it.isFile }
    fun name(task: Task): String? = prefs.getString("name.$task", null)
    fun staging(): File = File.createTempFile("material-", ".bin", dir)

    fun replace(task: Task, file: File?, name: String? = null, keepNote: Boolean = true,
                expectedRevision: String? = null, expectedFile: String? = null) = synchronized(prefs) {
        val old = file(task)
        if (expectedFile != null && old?.name.orEmpty() != expectedFile) throw ChangedRecord()
        if (file != null && !file.isFile) throw SaveFailed()
        val owner = ownerFor(if (task == Task.PAGE) "book.1" else "photo.current")
        val note = owner?.let(::readNote)
        if (expectedRevision != null && note?.revision.orEmpty() != expectedRevision) throw ChangedRecord()
        val prefix = if (task == Task.PAGE) "book." else "photo."
        val changes = mutableMapOf<String, Any?>(
            "file.$task" to file?.name, "name.$task" to name,
            (if (task == Task.PAGE) "page" else "level") to null,
            "recent" to recent().filterNot { it.startsWith(prefix) }.joinToString(",")
        )
        for (key in prefs.all.keys) if (key.startsWith(prefix)) changes[key] = null
        if (note != null) {
            changes[NOTE_KEY + owner] = null
            changes[CURSOR_KEY + owner] = null
            if (keepNote) {
                val kept = note.detach().stamped()
                changes[NOTE_KEY + kept.owner] = kept.encode()
            }
        }
        prefs.commitRecords(changes)
        if (old != file) old?.delete()
        Unit
    }

    fun lastMaterial(): Task? {
        val preferred = if (prefs.getString("last", null) == Task.HINT.name) Task.HINT else Task.PAGE
        return listOf(preferred, Task.PAGE, Task.HINT).firstOrNull { file(it) != null }
    }

    fun opened(task: Task) {
        prefs.edit().putString("last", task.name).apply()
        val id = if (task == Task.PAGE) "book.$page" else "photo.current"
        // Browsing unrelated pages must not evict saved conversations.
        val keep = recent().filterNot { it.startsWith("book.") && it != id && !hasContent(it) }
        val next = listOf(id) + keep.filterNot { it == id }
        val edit = prefs.edit().putLong("$id.updated", System.currentTimeMillis())
        if (next.size <= 40 || hasContent(id)) edit.putString("recent", next.take(40).joinToString(","))
        edit.apply()
    }

    private fun hasContent(id: String) = prefs.contains("$id.draft") || prefs.contains("$id.turns") ||
        prefs.contains("$id.explanation") || prefs.contains("$id.region")

    fun updatedAt(id: String) = prefs.getLong("$id.updated", 0)

    fun load(id: String): ThreadText {
        val text = ThreadText(prefs.getString("$id.draft", "").orEmpty(),
            explanation = prefs.getString("$id.explanation", "").orEmpty())
        val stored = prefs.getString("$id.turns", null)
        var migrateTurns = false
        if (text.explanation.isNotEmpty()) {
            text.explained = prefs.getString("$id.explained", null)
                ?.let { Stamp.read(JSONArray(it)) } ?: Stamp(time = 0).also {
                prefs.edit().putString("$id.explained", it.encode().toString()).apply()
            }
        }
        if (stored != null) runCatching {
            val list = JSONArray(stored)
            for (i in 0 until list.length()) list.getJSONArray(i).let {
                text.turns.add(it.getString(0) to it.getString(1))
                text.stamps.add(Stamp.read(it.optJSONArray(2)) ?: Stamp(time = 0).also { migrateTurns = true })
            }
            if (migrateTurns) prefs.edit().putString("$id.turns", encode(text)).apply()
        }
        return text
    }

    fun draft(id: String, content: String) {
        if (prefs.getString("$id.draft", "").orEmpty() == content) return
        val edit = prefs.edit().putString("$id.draft", content.ifEmpty { null })
        if (id != "new" && content.isNotEmpty()) markRecent(edit, id)
        edit.apply()
    }

    private fun markRecent(editor: android.content.SharedPreferences.Editor, id: String) {
        val next = listOf(id) + recent().filterNot { it == id }
        for (old in next.drop(40)) editor.remove("$old.turns").remove("$old.explanation")
            .remove("$old.explained").remove("$old.updated")
        editor.putLong("$id.updated", System.currentTimeMillis())
        editor.putString("recent", next.take(40).joinToString(","))
    }

    fun save(id: String, text: ThreadText) {
        while (text.stamps.size < text.turns.size) text.stamps.add(Stamp())
        while (text.turns.size > 8) { text.turns.removeAt(0); text.stamps.removeAt(0) }
        if (text.explanation.isBlank()) text.explained = null
        else if (text.explained == null || prefs.getString("$id.explanation", null) != text.explanation)
            text.explained = Stamp()
        val editor = prefs.edit()
            .putString("$id.turns", encode(text))
            .putString("$id.explanation", text.explanation.ifEmpty { null })
            .putString("$id.explained", text.explained?.encode()?.toString())
            .putString("$id.draft", text.draft.ifEmpty { null })
        markRecent(editor, id)
        editor.apply()
    }

    private fun encode(text: ThreadText) = JSONArray().also { list ->
        for (i in maxOf(0, text.turns.size - 8) until text.turns.size) {
            val (question, answer) = text.turns[i]
            list.put(JSONArray().put(question).put(answer).put((text.stamps.getOrNull(i) ?: Stamp(time = 0)).encode()))
        }
    }.toString()

    fun recent(): List<String> = prefs.getString("recent", "").orEmpty().split(',').filter { it.isNotEmpty() }
    fun newChat() = "chat." + UUID.randomUUID()

    /** Preserve personal follow-ups and drafts as text. Match the exact v0.1.1 seed pair only,
     * since after eight turns the initial prompt may have rolled out of the history. */
    private fun migrate() {
        if (prefs.getBoolean("personalOnly", false)) return
        val seeds = setOf(
            "382a0a11b198292cbe2ceac4652f218089e5c89a27a90ded8d0558be00a10e57",
            "ede3761971cb3df536ef2d831db1692724c6615b2c3f0b7ffc8366aee11a0cf1",
            "561a3a03827c998be592e4eb2afe9633f7915970952f1147ab85aa38fe2ac603",
        )
        val all = prefs.all
        val old = recent()
        val edit = prefs.edit()
        val ids = (old + all.keys.filter { it.endsWith(".draft") || it.endsWith(".turns") }
            .map { it.substringBeforeLast('.') }).distinct()
        val kept = mutableListOf<String>()
        for (id in ids) {
            if (id.startsWith("example.") || id.startsWith("sample.")) {
                val text = load(id)
                if (id.startsWith("example.")) text.turns.firstOrNull()?.let { (q, a) ->
                    val fingerprint = java.security.MessageDigest.getInstance("SHA-256")
                        .digest("$q\n$a".toByteArray()).joinToString("") { "%02x".format(it) }
                    if (fingerprint in seeds) { text.turns.removeAt(0); text.stamps.removeAt(0) }
                }
                if (text.draft.isEmpty() && text.turns.isEmpty()) continue
                val key = newChat()
                edit.putString("$key.turns", encode(text)).putString("$key.draft", text.draft.ifEmpty { null })
                kept.add(key)
            } else if (id.startsWith("chat.") || id.startsWith("book.") || id == "photo.current") kept.add(id)
        }
        for (key in all.keys) if (key.startsWith("example.") || key.startsWith("sample.")) edit.remove(key)
        if (file(Task.PAGE) != null) kept.add("book.$page")
        if (file(Task.HINT) != null) kept.add("photo.current")
        edit.putString("recent", kept.distinct().take(40).joinToString(","))
            .putBoolean("personalOnly", true).apply()
    }

    fun clear(includeIndependent: Boolean = false) = synchronized(prefs) {
        val keys = prefs.all.keys.filterNot {
            it == "dark" || it == "large" || (!includeIndependent &&
                (it.startsWith(NOTE_KEY + "independent.") || it.startsWith(CURSOR_KEY + "independent.")))
        }
        prefs.commitRecords(keys.associateWith { null })
        dir.listFiles()?.forEach {
            if (it.isFile && it.name.startsWith("material-") && it.name.endsWith(".bin")) it.delete()
        }
        Unit
    }
}
