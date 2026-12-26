package com.kkgosu.reasoned.fragments.tablet

import android.os.Bundle
import android.text.Selection
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.widget.EditText
import android.widget.TextView
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import com.kkgosu.reasoned.storage.ProbeMedia
import kotlinx.coroutines.*
import org.json.JSONArray
import java.lang.ref.WeakReference

internal enum class StudyTab { LESSON, NOTE, PAGE_LINKS, ASSESSMENT }
internal enum class Panel(val title: String) {
    NOTES("全部笔记"), DOCUMENT("会话笔记"), SOURCE("回看原文"), PAPER("查看原教材"),
    DIRECTORY("章节目录"), PASSAGES("核对讲解"), MANAGE("整理目录"), LINKS("本页讲解"),
    OVERVIEW("学习评估"), DIMENSIONS("分项记录"), OBSERVATION("回看作答"), ASSOCIATE("关联作答"),
    PRACTICE("本机自练"), COMPARE("对照作答")
}

// The stack contains identifiers and view positions only. Historical navigation never calls
// opened(), changes the reading cursor, or replaces the current question and attachment.
internal class StudyPage(
    val panel: Panel, var key: String = "", var item: String = "", val ref: Source? = null,
    val start: Int = 0, val length: Int = 0,
    var scroll: Int = 0, var sideScroll: Int = 0, var query: String = "", var filter: Int = 0,
    val choices: Bundle = Bundle()
) {
    fun state() = Bundle().apply {
        putString("panel", panel.name); putString("key", key); putString("item", item)
        putString("ref", ref?.encode()?.toString())
        putInt("start", start); putInt("length", length)
        putInt("scroll", scroll); putInt("side", sideScroll)
        putString("query", query); putInt("filter", filter); putBundle("choices", choices)
    }

    companion object {
        fun restore(b: Bundle) = StudyPage(Panel.valueOf(b.getString("panel").orEmpty()),
            b.getString("key").orEmpty(), b.getString("item").orEmpty(),
            b.getString("ref")?.let { Source.read(JSONArray(it)) },
            b.getInt("start"), b.getInt("length"), b.getInt("scroll"), b.getInt("side"),
            b.getString("query").orEmpty(), b.getInt("filter"), b.getBundle("choices") ?: Bundle())
    }
}

internal class TabletStudy(val host: TabletFragment) {
    private val book get() = host.book
    val stack = mutableListOf<StudyPage>()
    val page get() = stack.lastOrNull()
    var tab = StudyTab.LESSON
    var pendingIndex: Syllabus? = null
        private set
    private val undo = mutableListOf<Syllabus?>()
    fun stage(value: Syllabus) {
        undo.add(pendingIndex)
        if (undo.size > 30) undo.removeAt(0)
        pendingIndex = value
    }
    fun undoIndex() {
        if (undo.isNotEmpty()) pendingIndex = undo.removeAt(undo.lastIndex)
        else discardIndex()
    }
    fun discardIndex() {
        pendingIndex = null; undo.clear()
        book.prefs.edit().remove("book.pendingIndex").apply()
    }
    var note: NoteEditor? = null
    var chapter = ""
    var coverageFilter = 0
    var assessmentScroll = 0
    var noteScroll = 0
    var noteAnchor: String? = null
    private var recoveryId: String? = null
    var noteFocus = false
    var exportOwner: String? = null
    var exportDraft: StudyNote? = null
    var historyImage: ProbeMedia.Preview? = null
    var imageError = false
    var message: View? = null
    private var imageJob: Job? = null
    private var noteFocusView: WeakReference<EditText>? = null
    val activeOwner: String? get() = if (page?.panel == Panel.DOCUMENT) page?.key else book.ownerFor(host.currentId)

    fun rememberEditor(view: EditText) { noteFocusView = WeakReference(view) }

    fun showTab(next: StudyTab, openRight: Boolean = true) {
        if (host.loading || host.sending || host.selecting || !finishEdits()) return
        tab = next
        host.focus = false
        host.showAnswer(openRight)
    }

    fun open(next: StudyPage) {
        if (host.sending || host.loading || !finishEdits()) return
        host.saveDraft()
        host.hideKeyboard()
        if (stack.size >= 24) stack.removeAt(0)
        stack.add(next)
        reload()
    }

    fun close(all: Boolean = false) {
        if (pendingIndex != null && (all || page?.panel == Panel.MANAGE)) {
            host.confirm("放弃未保存的目录调整？", "原目录和问答会保留。", "放弃调整") {
                discardIndex()
                close(all)
            }
            return
        }
        if (!finishEdits()) return
        host.hideKeyboard()
        if (all) stack.clear() else if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
        reload()
    }

    fun reload() {
        imageJob?.cancel()
        historyImage = null
        imageError = false
        val current = page
        if (current?.panel == Panel.PAPER) {
            val owner = book.ownerFor("book.1")
            val file = book.file(Task.PAGE)
            val n = current.item.toIntOrNull()
            val media = ProbeMedia(host.activity.application as com.kkgosu.reasoned.ReasonedApplication)
            imageJob = host.scope.launch {
                try {
                    require(file != null && owner == current.key && n != null && n > 0)
                    historyImage = withContext(Dispatchers.IO) { media.tabletPage(Task.PAGE, file, n) }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { imageError = true }
                if (page === current) host.render()
            }
        }
        host.render()
    }

    fun paper(n: Int) {
        val owner = book.ownerFor("book.1") ?: return
        open(StudyPage(Panel.PAPER, owner, n.toString()))
    }

    fun original(ref: Source, start: Int = 0, length: Int = 0) {
        if (book.resolve(ref) == null) { host.toast("原消息已不可用"); return }
        open(StudyPage(Panel.SOURCE, ref = ref, start = start, length = length))
    }

    fun shortcut(): Boolean {
        if (host.sending || host.loading || host.selecting || host.drawer) return false
        val input = host.activity.currentFocus as? EditText
        if (input != null && BaseInputConnection.getComposingSpanStart(input.text) != -1) return false
        if (page != null && page?.panel != Panel.DOCUMENT) return false
        if (activeOwner == null) return false
        if (tab == StudyTab.NOTE || page?.panel == Panel.DOCUMENT) {
            noteFocusView?.get()?.let { edit ->
                if (!edit.hasFocus()) edit.requestFocus()
                edit.bringPointIntoView(Selection.getSelectionEnd(edit.text).coerceAtLeast(0))
            }
        } else {
            noteFocus = true
            showTab(StudyTab.NOTE)
        }
        return true
    }

    fun finishEdits(): Boolean {
        val editor = note ?: return true
        if (editor.saveNow()) return true
        host.recoverNote(editor)
        return false
    }

    fun reset() {
        imageJob?.cancel()
        historyImage = null
        message = null
        note = null
        noteScroll = 0
        noteAnchor = null
        recoveryId?.let { NoteEditor.forget(it) }
        recoveryId = null
        chapter = ""; coverageFilter = 0; assessmentScroll = 0
        noteFocus = false
        stack.clear()
        tab = StudyTab.LESSON
    }

    fun save(out: Bundle) {
        // Keep conflicting text out of the system state bundle. Rotation must not
        // silently replace a failed edit with a newer copy from another window.
        recoveryId?.let { NoteEditor.forget(it) }
        recoveryId = note?.takeUnless { it.saveNow() }?.retain()
        out.putString("noteRecovery", recoveryId)
        pendingIndex?.let {
            book.prefs.edit().putString("book.pendingIndex", it.encode()).apply()
            out.putBoolean("pendingIndex", true)
        }
        out.putString("studyTab", tab.name)
        out.putString("chapter", chapter); out.putInt("coverageFilter", coverageFilter)
        out.putInt("assessmentScroll", assessmentScroll)
        out.putInt("noteScroll", noteScroll)
        out.putString("exportNote", exportOwner)
        out.putInt("panelCount", stack.size)
        stack.forEachIndexed { i, v -> out.putBundle("panel$i", v.state()) }
    }

    fun restore(saved: Bundle) {
        saved.getString("noteRecovery")?.let { note = NoteEditor.recover(host, it) }
        if (saved.getBoolean("pendingIndex")) {
            pendingIndex = book.prefs.getString("book.pendingIndex", null)?.let(Syllabus::read)
                ?.takeIf { it.owner == book.ownerFor("book.1") }
        }
        tab = StudyTab.valueOf(saved.getString("studyTab", StudyTab.LESSON.name))
        chapter = saved.getString("chapter").orEmpty(); coverageFilter = saved.getInt("coverageFilter")
        assessmentScroll = saved.getInt("assessmentScroll")
        noteScroll = saved.getInt("noteScroll")
        exportOwner = saved.getString("exportNote")
        repeat(saved.getInt("panelCount").coerceIn(0, 24)) { i ->
            saved.getBundle("panel$i")?.let { stack += StudyPage.restore(it) }
        }
    }
}

/** Typing never blocks on a disk write. Wait for the last queued write before leaving so a
 * stale Activity cannot write past a replacement or silently clobber another window. */
internal class NoteEditor(private val host: TabletFragment, initial: StudyNote) {
    private val store = host.book
    private var pending: Job? = null
    private var base = initial
    var value = initial
        private set
    var error: Exception? = null
        private set
    var status: TextView? = null
    val dirty get() = value != base

    // Only unsaved conflicts are retained, never an Activity, view, or service.
    // A process stop can still lose text that the device could not write.
    private data class Draft(val base: StudyNote, val edited: StudyNote, val conflict: Boolean)
    companion object {
        private val drafts = linkedMapOf<String, Draft>()
        fun forget(id: String) { drafts.remove(id) }
        fun recover(host: TabletFragment, id: String): NoteEditor? {
            val draft = drafts.remove(id) ?: return null
            return NoteEditor(host, draft.base).apply {
                value = draft.edited
                error = if (draft.conflict) ChangedRecord() else SaveFailed()
            }
        }
    }

    fun retain(): String {
        if (drafts.size >= 4) drafts.remove(drafts.keys.first())
        return newRecordId().also { drafts[it] = Draft(base, value, error is ChangedRecord) }
    }

    private val gate = Any()
    private var disk = initial
    @Volatile private var sequence = 0L

    private fun persist(next: StudyNote, ticket: Long): StudyNote = synchronized(gate) {
        if (ticket != sequence) return@synchronized disk
        val edit = next.copy(revision = disk.revision, modified = disk.modified)
        if (edit == disk) disk else store.writeNote(edit).also { disk = it }
    }

    fun update(next: StudyNote) {
        value = next
        val ticket = ++sequence
        pending?.cancel()
        status?.text = "正在保存…"
        pending = host.scope.launch {
            delay(500)
            try {
                val saved = withContext(Dispatchers.IO) { persist(next, ticket) }
                accept(saved)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = e
                status?.text = "未保存 · 点击处理"
            }
        }
    }

    private fun accept(saved: StudyNote) {
        base = saved
        value = saved
        error = null
        status?.text = if (saved.empty) "未写入内容" else "已保存到本机"
    }

    fun saveNow(): Boolean {
        pending?.cancel()
        pending = null
        return try {
            accept(persist(value, ++sequence))
            true
        } catch (e: Exception) {
            error = e
            status?.text = "未保存 · 点击处理"
            false
        }
    }
}
