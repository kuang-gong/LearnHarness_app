package com.kkgosu.reasoned

import com.kkgosu.reasoned.api.*
import com.kkgosu.reasoned.controllers.ProbeRehearsal
import com.kkgosu.reasoned.controllers.StudyProbe
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StudyProbeTest {
    private fun sample(task: Task = Task.HINT) =
        StudyProbe.Input(task, 2, "0974", "data:image/jpeg;base64,/9j/2Q==")

    private fun reply(code: String = "0974", focus: String = "direction") = JSONObject()
        .put("status", "completed").put("output", JSONArray().put(JSONObject()
            .put("type", "function_call").put("name", "offer_h1").put("call_id", "test")
            .put("arguments", JSONObject().put("visual_code", code).put("focus", focus).toString())))

    private fun blocked(reason: String, block: () -> Unit) {
        try { block(); fail("Expected failure: $reason") }
        catch (e: ProviderFailure) { assertEquals(reason, e.reason) }
    }

    @Test fun bothTransportsHandleOnePageAndOneHintWithoutCredentials() = runBlocking {
        for (plan in listOf(false, true)) for (task in Task.entries) {
            val source = sample(task)
            val result = StudyProbe.run(source, ProbeRehearsal.MODEL, plan, ProbeRehearsal.provider(source, plan))
            if (task == Task.HINT) assertEquals(StudyProbe.hints["direction"], result)
            else assertTrue(result.contains("斜面向下"))
        }
    }

    @Test fun imageChallengeIsNotInTextAndIncludesOnlySelectedPage() {
        val request = StudyProbe.request(sample(Task.PAGE), "example")
        assertFalse(request.toString().contains("0974"))
        val input = request.getJSONArray("input")
        assertEquals(1, input.length())
        val parts = input.getJSONObject(0).getJSONArray("content")
        assertEquals(2, parts.length())
        assertTrue(parts.getJSONObject(0).getString("text").contains("第 2 页"))
        assertEquals(sample().imageUrl, parts.getJSONObject(1).getString("image_url"))
        assertEquals(1, request.getJSONArray("tools").length())
        assertFalse(request.getBoolean("store"))
        assertTrue(request.getBoolean("stream"))
    }

    @Test fun rejectsForeignOrExcessiveImageData() {
        assertThrows(IllegalArgumentException::class.java) {
            StudyProbe.Input(Task.PAGE, 1, "1234", "https://example.org/private.jpg")
        }
        blocked("output_limit") {
            StudyProbe.request(StudyProbe.Input(Task.PAGE, 1, "1234",
                "data:image/jpeg;base64," + "a".repeat(1_048_580)), "example")
        }
    }

    @Test fun wrongVisualCodeOrUnexpectedHintIsNotDisplayed() {
        blocked("probe_image") { StudyProbe.evaluate(sample(), true, reply("0975")) }
        blocked("probe_hint") { StudyProbe.evaluate(sample(), false, reply(focus = "完整解答")) }
        val extra = reply()
        extra.getJSONArray("output").getJSONObject(0)
            .put("arguments", """{"visual_code":"0974","focus":"direction","answer":"secret"}""")
        blocked("invalid_tool_arguments") { StudyProbe.evaluate(sample(), false, extra) }
    }

    @Test fun rejectsMixedProseDuplicateCallsAndUnknownTools() {
        val mixed = reply()
        mixed.getJSONArray("output").put(JSONObject().put("type", "message").put("content", "spoiler"))
        blocked("probe_tool") { StudyProbe.evaluate(sample(), true, mixed) }
        val duplicate = reply()
        duplicate.getJSONArray("output").put(duplicate.getJSONArray("output").getJSONObject(0))
        blocked("probe_tool") { StudyProbe.evaluate(sample(), false, duplicate) }
        val foreign = reply()
        foreign.getJSONArray("output").getJSONObject(0).put("namespace", "untrusted")
        blocked("probe_tool") { StudyProbe.evaluate(sample(), true, foreign) }
        val unexpected = reply()
        unexpected.getJSONArray("output").getJSONObject(0).put("name", "conclude")
        blocked("probe_tool") { StudyProbe.evaluate(sample(), false, unexpected) }
    }

    @Test fun noToolExecutesWhenSseEndsBeforeTerminal() {
        for (plan in listOf(true, false)) {
            val firstFrame = ProbeRehearsal.stream(sample(), plan).substringBefore("\n\n") + "\n\n"
            blocked("incomplete") {
                val source = Buffer().writeUtf8(firstFrame)
                runBlocking {
                    if (plan) readResponseStream(source) {}
                    else ChatWire.read(source) {}
                }
            }
        }
    }

    @Test fun quotaErrorAfterProvisionalTextNeverRetriesOrReturnsTheProse() {
        var calls = 0
        val provider = ModelProvider { _, delta ->
            calls++
            delta("private solution")
            val source = Buffer().writeUtf8(
                """data: {"type":"response.failed","response":{"error":{"code":"subscription_sharing_usage_limit_exceeded"}}}""" + "\n\n"
            )
            readResponseStream(source, delta)
        }
        blocked("subscription_sharing_usage_limit_exceeded") {
            runBlocking { StudyProbe.run(sample(), "example", true, provider) }
        }
        assertEquals(1, calls)
    }

    @Test fun eachCapabilityCanBeTestedAloneWithoutLeakingImages() = runBlocking {
        val source = sample()
        for (plan in listOf(true, false)) for (check in StudyProbe.Check.entries) {
            val request = StudyProbe.diagnostic(source, ProbeRehearsal.MODEL, check)
            val content = request.getJSONArray("input").getJSONObject(0).getJSONArray("content")
            assertEquals(if (check.image) 2 else 1, content.length())
            assertEquals(if (check.tool) 1 else 0, request.getJSONArray("tools").length())
            assertFalse(request.toString().contains(source.code))
            val provider = ProbeRehearsal.provider(source, plan, check)
            val result = StudyProbe.run(source, ProbeRehearsal.MODEL, plan, provider, check)
            assertEquals(when (check) {
                StudyProbe.Check.TEXT -> StudyProbe.ECHO
                StudyProbe.Check.IMAGE -> source.code
                StudyProbe.Check.TOOL -> StudyProbe.ECHO_TOOL
                StudyProbe.Check.STUDY -> StudyProbe.hints["direction"]
            }, result)
        }
    }

    @Test fun onlyMatchingStreamAndFinalMessageCountAsTextSuccess() {
        val provider = ModelProvider { _, _ ->
            readResponseStream(Buffer().writeUtf8(
                ProbeRehearsal.stream(sample(), true, StudyProbe.Check.TEXT))) {}
        }
        blocked("probe_stream") {
            runBlocking { StudyProbe.run(sample(), "example", true, provider, StudyProbe.Check.TEXT) }
        }
    }

    @Test fun hiddenToolProseCannotBeReclassifiedAsAValidHint() {
        val provider = ModelProvider { _, delta -> delta("secret"); reply() }
        blocked("probe_tool") { runBlocking { StudyProbe.run(sample(), "example", true, provider) } }
    }
}
