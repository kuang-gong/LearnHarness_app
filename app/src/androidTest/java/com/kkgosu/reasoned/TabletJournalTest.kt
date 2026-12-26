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

    @Test fun lastReadPageAndVerifiedLinksBelongOnlyToTheCurrentCopy() = isolated { book ->
        book.replace(Task.PAGE, book.staging(), "力学.pdf")
        book.page = 3
        book.save("book.3", ThreadText(turns = mutableListOf("沿斜面" to "留意正方向"), explanation = "原始讲解"))
        book.calibrate(1)
        val section = Section("力学", "投影", 2, 5)
        val lesson = Lesson(section.id, "方向", LessonKind.LESSON,
            book.passages("book.3").first().source, listOf(2, 3))
        val index = book.saveIndex(book.index().copy(sections = listOf(section), lessons = listOf(lesson)), 6)
        book.prefs.edit().putInt("book.directory.filter", 1).apply()
        book.page = 6
        book.opened(Task.PAGE)
        assertEquals(3, book.resumePage(section, lesson))
        assertEquals(1, book.printed(3))
        val attempt = Attempt(section.id, setOf(Skill.C), PersonalMark.NONE,
            listOf(EvidenceText(book.passages("book.3")[1].source, "沿斜面")))
        val saved = book.saveEvidence(book.evidence().replace(attempt), index)
        assertTrue(attempt.eligible(book::resolve))
        assertThrows(ChangedRecord::class.java) { book.saveEvidence(saved.copy(revision = ""), index) }
        val next = book.saveIndex(index.copy(edition = "上"), 6)
        assertThrows(ChangedRecord::class.java) { book.saveEvidence(saved, index) }
        repeat(8) { book.save("book.3", book.load("book.3").apply { turns.add("另一个问题" to "回答") }) }
        assertFalse(book.evidence().records.single().eligible(book::resolve))
        assertTrue(chapterCoverage(next, book.evidence(), section.chapter, book::resolve).attempted.isEmpty())
        assertEquals("沿斜面", book.evidence().records.single().submitted)
        book.replace(Task.PAGE, book.staging(), "力学.pdf")
        assertTrue(book.index().sections.isEmpty())
        assertTrue(book.evidence().records.isEmpty())
        assertFalse(book.prefs.contains("book.directory.filter"))
        assertNull(book.printed(3))
        assertThrows(ChangedRecord::class.java) { book.saveIndex(next, 6) }
        assertThrows(ChangedRecord::class.java) { book.saveEvidence(saved, next) }
    }
}
