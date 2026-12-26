package com.kkgosu.reasoned

import com.kkgosu.reasoned.fragments.tablet.*
import org.junit.Assert.*
import org.junit.Test

class TabletSyllabusTest {
    private val owner = "book:private-a"
    private val first = Section("第一章", "方向", 1, 4)
    private val second = Section("第一章", "投影", 4, 8)
    private val src = Source(owner, "book.4", Stamp(), Part.EXPLANATION)

    @Test fun physicalPageCanHaveSeveralLessonsAndNeedsSectionDisambiguation() {
        val a = Lesson(first.id, "正方向", LessonKind.LESSON, src, listOf(3, 4))
        val b = Lesson(second.id, "正方向", LessonKind.EXTRA, src.copy(stamp = Stamp()), listOf(4))
        val index = Syllabus(owner, listOf(first, second), listOf(a, b), edition = "上卷", title = "力学")
        index.validate(8)
        assertEquals(index, Syllabus.read(index.encode()))
        assertNull(index.current(4))
        assertEquals(second, index.current(5))
        assertEquals(listOf(a, b), index.onPage(4))
        val edited = index.copy(lessons = listOf(a.copy(hidden = true), b))
        assertEquals(listOf(b), edited.onPage(4))
        assertEquals(2, edited.lessons.size)
        assertEquals(listOf(2, 3, 4, 7), parsePages("2-4， 4,7", 8))
        assertEquals(emptyList<Int>(), parsePages("", 8))
    }

    @Test fun rejectImpossibleRangesAndCrossBookLinks() {
        listOf("0", "5-3", "9", "abc", "2-3-4", "-1").forEach {
            assertThrows(IllegalArgumentException::class.java) { parsePages(it, 8) }
        }
        val section = first.copy(last = 10)
        assertThrows(IllegalArgumentException::class.java) { Syllabus(owner, listOf(section)).validate(8) }
        for (invalid in listOf(src.copy(owner = "book:other"), src.copy(part = Part.LEARNER))) {
            val bad = Lesson(first.id, "同名内容", LessonKind.LESSON, invalid, listOf(4))
            assertThrows(IllegalArgumentException::class.java) {
                Syllabus(owner, listOf(first), listOf(bad)).validate(8)
            }
        }
    }

    @Test fun revisionsOnlyChangeDefaultWhenRequestedOrDefaultIsHidden() {
        val original = Lesson(first.id, "旧计划", LessonKind.PLAN, written = "先画图", created = 1)
        val next = Lesson(first.id, "补充条件", LessonKind.PLAN, written = "再定方向", created = 2)
        val index = Syllabus(owner, listOf(first), listOf(original, next))
        assertEquals(next, index.preferred(first))
        assertEquals(original, index.preferred(first.copy(preferred = original.id)))
        val edited = index.copy(lessons = listOf(original.copy(hidden = true), next))
        assertEquals(next, edited.preferred(first.copy(preferred = original.id)))
        assertEquals(2, index.lessons.size)
    }
}
