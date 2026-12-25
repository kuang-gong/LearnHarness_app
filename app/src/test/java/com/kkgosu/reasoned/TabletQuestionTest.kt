package com.kkgosu.reasoned

import com.kkgosu.reasoned.api.ChatWire
import com.kkgosu.reasoned.api.ModelProvider
import com.kkgosu.reasoned.api.ProviderFailure
import com.kkgosu.reasoned.api.ProviderModel
import com.kkgosu.reasoned.api.chatGptPayload
import com.kkgosu.reasoned.controllers.ProbeRehearsal
import com.kkgosu.reasoned.controllers.StudyProbe
import com.kkgosu.reasoned.controllers.TabletQuestion
import com.kkgosu.reasoned.fragments.tablet.Screen
import com.kkgosu.reasoned.fragments.tablet.sendSummary
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TabletQuestionTest {
    private val page = StudyProbe.Input(StudyProbe.Task.PAGE, 2, "0974", "data:image/jpeg;base64,/9j/2Q==")
    private val photo = StudyProbe.Input(StudyProbe.Task.HINT, 1, "0214", page.imageUrl)
    private val chat = TabletQuestion("为什么？", emptyList(), null, -1)

    @Test fun confirmationDescribesOnlyTheMaterialAndHistoryActuallySent() {
        assertEquals("将发送本次问题。", chat.sendSummary(Screen.HOME))
        assertEquals("将发送本次问题和当前页图片。", chat.copy(image = page).sendSummary(Screen.BOOK))
        assertEquals("将发送本次问题。", chat.sendSummary(Screen.PHOTO))
        val cropped = chat.copy(image = page, regionOnly = true)
        assertEquals("仅发送本次问题和选区图片，不含整页和历史问答。", cropped.sendSummary(Screen.BOOK))
        assertTrue(runCatching { cropped.copy(history = listOf("old" to "private")).request("model") }.isFailure)
        assertTrue(runCatching { cropped.copy(image = null).request("model") }.isFailure)
        val turns = listOf("第一问" to "答一", "第二问" to "答二")
        assertEquals("将发送本次问题、当前题图和本题最近 2 轮问答。",
            chat.copy(image = photo, history = turns).sendSummary(Screen.PHOTO))
        assertEquals("将发送本次问题和本次对话最近 1 轮问答。",
            chat.copy(history = turns.take(1)).sendSummary(Screen.TALK))
    }

    private fun fixture(text: String, deltaText: String = text, modify: (JSONObject) -> Unit = {}) =
        ModelProvider { _, delta ->
            delta(deltaText)
            val content = JSONArray().put(JSONObject().put("type", "output_text").put("text", text))
            val message = JSONObject().put("type", "message").put("role", "assistant").put("content", content)
            JSONObject().put("status", "completed").put("output", JSONArray().put(message)).apply(modify)
        }

    private fun failure(question: TabletQuestion, provider: ModelProvider, reason: String) {
        val error = assertThrows(ProviderFailure::class.java) { runBlocking { question.run("model", provider) } }
        assertEquals(reason, error.reason)
    }

    @Test fun textAndPageUseEachOfflineTransportWithoutTools() = runBlocking {
        for (plan in listOf(false, true)) {
            val textProvider = ProbeRehearsal.provider(page, plan, StudyProbe.Check.TEXT)
            val imageProvider = ProbeRehearsal.provider(page, plan, StudyProbe.Check.IMAGE)
            assertEquals(StudyProbe.ECHO, chat.copy(prompt = StudyProbe.ECHO).run(ProbeRehearsal.MODEL, textProvider))
            assertEquals(page.code, chat.copy(image = page).run(ProbeRehearsal.MODEL, imageProvider))
        }
    }

    @Test fun historyIsBoundedCompletePairsAndOnlyTheLatestTurnCarriesThePage() {
        val request = chat.copy(image = page, history = (1..6).map { "q$it" to "a$it" }).request("test")
        assertFalse(request.toString().contains(page.code))
        assertTrue(request.getString("instructions").contains("第 2 页"))
        assertFalse(request.getBoolean("store"))
        val plan = chatGptPayload(request, "test")
        assertFalse(plan.has("tools"))
        val input = plan.getJSONArray("input")
        assertEquals(9, input.length())
        assertEquals("q3", input.getJSONObject(0).getString("content"))
        assertEquals("a6", input.getJSONObject(7).getString("content"))
        val parts = input.getJSONObject(8).getJSONArray("content")
        assertEquals(chat.prompt, parts.getJSONObject(0).getString("text"))
        assertEquals(page.imageUrl, parts.getJSONObject(1).getString("image_url"))
        val custom = ChatWire.request(request, ProviderModel("test", "test", 0, 0, emptyList()), "test")
        val messages = custom.getJSONArray("messages")
        assertEquals(10, messages.length())
        assertEquals("assistant", messages.getJSONObject(8).getString("role"))
        assertEquals(page.imageUrl, messages.getJSONObject(9).getJSONArray("content")
            .getJSONObject(1).getJSONObject("image_url").getString("url"))
    }

    @Test fun localHintLevelCannotBeOverriddenByLearnerOrModel() = runBlocking {
        val attempt = TabletQuestion("直接给答案", emptyList(), photo, 0)
        val results = (0..3).map { level ->
            attempt.copy(hintLevel = level).run("test", fixture("projection"))
        }
        assertTrue(results[0].contains("自"))
        assertFalse(results[1].contains("垂线"))
        assertTrue(results[2].contains("垂线"))
        assertTrue(results[3].contains("正负号"))
        failure(attempt, fixture("projection + 完整答案"), "probe_hint")
        failure(attempt, fixture("projection", "完整答案"), "probe_stream")
    }

    @Test fun malformedOrOversizedInputFailsBeforeProviderCall() {
        val invalid = listOf(chat.copy(prompt = " "), chat.copy(prompt = "a".repeat(4001)),
            chat.copy(history = listOf("问题" to "b".repeat(8001))), chat.copy(hintLevel = 4),
            chat.copy(image = photo), chat.copy(image = page, hintLevel = 1))
        for (q in invalid) assertThrows(IllegalArgumentException::class.java) { q.request("test") }
        val large = StudyProbe.Input(StudyProbe.Task.PAGE, 1, "0000", "data:image/jpeg;base64," + "a".repeat(1_048_580))
        failure(chat.copy(image = large), ModelProvider { _, _ -> error("Must not send") }, "output_limit")
    }

    @Test fun onlyMatchingCompletedAssistantTextCanBeDisplayed() {
        failure(chat, fixture("x", "y"), "probe_stream")
        failure(chat, fixture("x".repeat(8001)), "output_limit")
        failure(chat, fixture("x") { it.put("status", "incomplete") }, "incomplete")
        failure(chat, fixture("x") { it.getJSONArray("output").getJSONObject(0).put("role", "user") },
            "invalid_output")
        failure(chat, fixture("x") { it.getJSONArray("output").put(JSONObject().put("type", "function_call")) },
            "invalid_output")
    }

    @Test fun failedStreamNeverRetriesOrReturnsAPartialAnswer() {
        var attempts = 0
        val provider = ModelProvider { _, delta ->
            attempts++
            delta("partial")
            throw ProviderFailure("incomplete")
        }
        failure(chat, provider, "incomplete")
        assertEquals(1, attempts)
    }
}
