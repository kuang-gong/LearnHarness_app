package com.kkgosu.reasoned

import com.kkgosu.reasoned.fragments.tablet.*
import org.junit.Assert.*
import org.junit.Test

class TabletEvidenceTest {
    private val owner = "book:a"
    private val s = Section("相互作用", "力的分解", 1, 2)
    private val second = Section("相互作用", "重力", 3, 4)
    private val raw = Source(owner, "book.1", Stamp(), Part.LEARNER)
    private val reply = raw.copy(part = Part.REPLY)
    private val source = reply.copy(part = Part.EXPLANATION, stamp = Stamp())
    private val response = EvidenceText(raw, "先定方向")
    private val guidance = EvidenceText(source, "观察正方向")
    private val feedback = EvidenceText(reply, "投影正确")
    private val record = Attempt(s.id, setOf(Skill.A, Skill.C), PersonalMark.GUIDED, listOf(response),
        help = listOf(guidance), feedback = feedback, feedbackSkills = setOf(Skill.C))
    private val texts = record.pieces.associate { it.source to it.text }
    private val lesson = Lesson(s.id, "重力", LessonKind.LESSON, source, listOf(1))
    private val index = Syllabus(owner, listOf(s, second), listOf(lesson))

    @Test fun distinctCoverageIsNotMasteryAndKeepsPreviousHelp() {
        val local = Attempt(s.id, setOf(Skill.C), PersonalMark.INDEPENDENT,
            ownQuestion = "换方向", ownAnswer = "负号")
        val log = EvidenceLog(owner).replace(record).replace(local)
        assertEquals(log, EvidenceLog.read(log.encode()))
        val coverage = chapterCoverage(index, log, s.chapter, texts::get)
        assertEquals(setOf(s.id), coverage.explained)
        assertEquals(setOf(s.id), coverage.attempted)
        assertEquals(setOf(s.id), coverage.feedback)
        val marked = record.copy(mark = PersonalMark.INDEPENDENT)
        assertTrue(log.replace(marked).find(record.id)!!.conflict)
        assertThrows(IllegalArgumentException::class.java) { log.replace(marked.copy(help = emptyList())) }
        assertThrows(IllegalArgumentException::class.java) { log.replace(record.copy(id = "other")) }
    }

    @Test fun unlinkKeepsAnswersAndUnaffectedSkillsAndDoesNotRewriteFeedback() {
        val log = EvidenceLog(owner).replace(record)
        val after = log.unlink(record, Skill.C)
        val a = after.records.single()
        assertEquals(setOf(Skill.A), a.skills)
        assertEquals(record.help, a.help)
        assertEquals(record.feedback, a.feedback)
        assertTrue(chapterCoverage(index, after, s.chapter, texts::get).feedback.isEmpty())
        val none = after.unlink(a, Skill.A)
        assertEquals(listOf(response), none.records.single().answers)
        assertTrue(chapterCoverage(index, none, s.chapter, texts::get).attempted.isEmpty())
        assertEquals(1, none.replace(record).records.size)
    }

    @Test fun unavailableOrNonAnswerOrUnrelatedMaterialNeverCounts() {
        for (kind in listOf(RecordKind.SKIP, RecordKind.PREDICTION, RecordKind.UNSURE)) {
            val result = chapterCoverage(index, EvidenceLog(owner).replace(record.copy(kind = kind)), s.chapter, texts::get)
            assertTrue(result.attempted.isEmpty())
            assertTrue(result.feedback.isEmpty())
        }
        val log = EvidenceLog(owner).replace(record)
        assertFalse(record.eligible { null })
        assertTrue(chapterCoverage(index, log, s.chapter) { if (it == reply) "其他回复" else texts[it] }.attempted.isEmpty())
        assertTrue(chapterCoverage(index, log.copy(owner = "book:b"), s.chapter, texts::get).attempted.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { EvidenceLog("book:b").replace(record) }
        assertThrows(IllegalArgumentException::class.java) { log.replace(record.copy(answers = listOf(feedback))) }
        assertThrows(IllegalArgumentException::class.java) { log.replace(record.copy(answers = listOf(response.copy(text = "不知道")))) }
    }

    @Test fun missingQuestionIsNotInferredAndNonAnswersNeverInflateLocalPractice() {
        assertEquals("未关联原题", record.title)
        val blank = Attempt(s.id, setOf(Skill.A), PersonalMark.NONE, ownQuestion = "方向？", ownAnswer = "我不知道。")
        assertFalse(blank.eligible(texts::get))
        assertThrows(IllegalArgumentException::class.java) { EvidenceLog(owner).replace(blank) }
        val secondPiece = response.copy(source = raw.copy(stamp = Stamp()), text = "再标出夹角")
        val steps = record.copy(answers = listOf(response, secondPiece))
        assertEquals("先定方向\n再标出夹角", steps.submitted)
        assertEquals(steps, Attempt.read(steps.encode()))
    }

    @Test fun onlyOriginalLessonsCountAndHiddenSectionsStayOutOfScope() {
        val log = EvidenceLog(owner).replace(record)
        val plan = lesson.copy(kind = LessonKind.PLAN)
        assertTrue(chapterCoverage(index.copy(lessons = listOf(plan)), log, s.chapter, texts::get).explained.isEmpty())
        val hidden = index.copy(sections = listOf(s.copy(hidden = true), second))
        assertTrue(chapterCoverage(hidden, log, s.chapter, texts::get).attempted.isEmpty())
    }
}
