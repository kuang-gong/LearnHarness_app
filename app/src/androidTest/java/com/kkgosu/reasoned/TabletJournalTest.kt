package com.kkgosu.reasoned

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import com.kkgosu.reasoned.fragments.tablet.*
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TabletJournalTest {
    private fun isolated(check: (TabletNotebook) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Context>()
        assumeTrue(app.packageName.endsWith(".debug") && app.resources.configuration.smallestScreenWidthDp >= 600)
        val book = TabletNotebook(app)
        book.clear(true)
        try { check(book) } finally { book.clear(true) }
    }

    @Test fun localNotesSurviveEvictionAndSameNamePdfReplacement() = isolated { book ->
        book.replace(Task.PAGE, book.staging(), "教材.pdf")
        val owner = requireNotNull(book.ownerFor("book.1"))
        assertEquals(owner, book.ownerFor("book.38"))
        assertNull(book.readNote(owner))
        val empty = StudyNote(owner, "教材.pdf")
        book.writeNote(empty)
        assertTrue(book.notes().isEmpty())
        val legacy = JSONArray().put(JSONArray().put("未导出的问题").put("相同讲解"))
        book.prefs.edit().putString("book.1.turns", legacy.toString()).apply()
        val first = book.passages("book.1").last()
        assertEquals(first, book.passages("book.1").last())
        val quote = Clipping("讲解", first.source, 2, "PDF 1")
        assertTrue(quote.matches(book.resolve(first.source)))
        val saved = book.writeNote(empty.copy(title = "投影", body = "我的文字", quotes = listOf(quote)))
        assertEquals(saved, book.readNote(owner))
        repeat(8) {
            book.save("book.1", book.load("book.1").apply { turns.add("相同问题" to "相同讲解") })
        }
        assertNull(book.resolve(first.source))
        assertEquals(8, book.load("book.1").turns.size)
        assertEquals(saved, book.readNote(owner))
        book.replace(Task.PAGE, book.staging(), "教材.pdf")
        assertNotEquals(owner, book.ownerFor("book.1"))
        val detached = book.notes().single()
        assertTrue(detached.independent)
        assertNull(detached.quotes.single().source)
        assertTrue(detached.markdown().contains("> 讲解"))
        assertFalse(detached.markdown().contains("未导出的"))
        book.clear()
        assertEquals(detached, book.notes().single())
    }

    @Test fun staleEditorsAndStaleReplaceConfirmationsCannotOverwriteChanges() = isolated { book ->
        val file = book.staging()
        book.replace(Task.HINT, file, "原题图")
        val owner = requireNotNull(book.ownerFor("photo.current"))
        val a = book.writeNote(StudyNote(owner, "原题图", body = "窗口一"))
        val b = book.writeNote(a.copy(body = "窗口二"))
        assertThrows(ChangedRecord::class.java) { book.writeNote(a.copy(body = "过期")) }
        assertThrows(ChangedRecord::class.java) {
            book.replace(Task.HINT, book.staging(), expectedRevision = a.revision)
        }
        assertEquals(file, book.file(Task.HINT))
        assertEquals(b, book.readNote(owner))
        book.replace(Task.HINT, book.staging(), keepNote = false, expectedRevision = b.revision)
        assertThrows(ChangedRecord::class.java) { book.writeNote(b) }
        assertTrue(book.notes().isEmpty())
        val chat = book.newChat()
        val c = book.writeNote(StudyNote(chat, "对话", body = "只有文字"))
        assertEquals(c, book.notes().single())
        book.writeNote(c, remove = true)
        assertTrue(book.notes().isEmpty())
    }
}
