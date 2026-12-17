package com.kkgosu.reasoned.controllers

import com.kkgosu.reasoned.controllers.StudyProbe.Check
import com.kkgosu.reasoned.api.Connections
import com.kkgosu.reasoned.api.ModelProvider
import com.kkgosu.reasoned.api.OpenAiProvider
import com.kkgosu.reasoned.api.Provider
import com.kkgosu.reasoned.api.Wire
import com.kkgosu.reasoned.api.WireProvider
import com.kkgosu.reasoned.api.openAiHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Synthetic, keyless rehearsal. Intercepts before DNS, never calls proceed or reads user settings. */
internal object ProbeRehearsal {
    const val MODEL = "offline-sample"

    fun provider(input: StudyProbe.Input, plan: Boolean, check: Check = Check.STUDY): ModelProvider {
        val client = openAiHttpClient().newBuilder()
            .dns(object : okhttp3.Dns {
                override fun lookup(hostname: String): List<java.net.InetAddress> =
                    throw java.net.UnknownHostException("Local rehearsal only")
            })
            .addInterceptor { chain ->
                val request = chain.request()
                val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                val json = JSONObject(body)
                val tools = json.optJSONArray("tools")
                val name = if (check == Check.STUDY) input.task.tool else StudyProbe.ECHO_TOOL
                val toolOk = if (!check.tool) tools == null else {
                    val tool = tools?.getJSONObject(0) ?: throw IOException("Missing tool")
                    if (plan) tool.getString("type") == "namespace" &&
                        tool.getJSONArray("tools").getJSONObject(0).getString("name") == name
                    else tool.getJSONObject("function").getString("name") == name
                }
                val correct = if (plan) {
                    request.url.toString() == "https://api.openai.com/v1/responses" &&
                        request.header("Authorization") == "Bearer fixture" && !json.getBoolean("store")
                } else {
                    request.url.toString() == "https://offline.invalid/v1/chat/completions" &&
                        request.header("Authorization") == null
                }
                val content = if (plan) json.getJSONArray("input").getJSONObject(0).get("content")
                    else json.getJSONArray("messages").getJSONObject(1).get("content")
                val mediaOk = if (!check.image) !body.contains("data:image/") && content.toString().contains(StudyProbe.ECHO)
                    else (content as JSONArray).getJSONObject(1).let {
                        if (plan) it.getString("image_url") == input.imageUrl
                        else it.getJSONObject("image_url").getString("url") == input.imageUrl
                    }
                if (!correct || !toolOk || !mediaOk || json.getString("model") != MODEL || !json.getBoolean("stream"))
                    throw IOException("Unexpected rehearsal request")
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Local")
                    .body(stream(input, plan, check).toResponseBody("text/event-stream".toMediaType())).build()
            }.build()
        return if (plan) OpenAiProvider({ "fixture" }, client)
        else WireProvider(Provider(Connections.CUSTOM, "Local", Wire.CHAT, "https://offline.invalid/v1",
            null, emptyList(), keyless = true), { error("Unexpected credential request") }, client)
    }

    private fun textStream(text: String, plan: Boolean): String {
        fun delta(part: String, last: Boolean): String {
            if (plan) return sse(JSONObject().put("type", "response.output_text.delta").put("delta", part))
            val choice = JSONObject().put("delta", JSONObject().put("content", part))
            if (last) choice.put("finish_reason", "stop")
            return sse(JSONObject().put("choices", JSONArray().put(choice)))
        }
        val chunks = delta(text.take(2), false) + delta(text.drop(2), true)
        if (!plan) return chunks + "data: [DONE]\n\n"
        val message = JSONObject().put("type", "message").put("role", "assistant")
            .put("content", JSONArray().put(JSONObject().put("type", "output_text").put("text", text)))
        val done = JSONObject().put("status", "completed").put("output", JSONArray().put(message))
        return chunks + sse(JSONObject().put("type", "response.completed").put("response", done))
    }

    private fun sse(event: JSONObject) = "data: " + event + "\n\n"

    internal fun stream(input: StudyProbe.Input, plan: Boolean, check: Check = Check.STUDY): String {
        if (!check.tool) return textStream(if (check.image) input.code else StudyProbe.ECHO, plan)
        val name = if (check == Check.STUDY) input.task.tool else StudyProbe.ECHO_TOOL
        val answer = when {
            input.task == StudyProbe.Task.HINT -> "direction"
            input.page == 1 -> "先单独看滑块。重力竖直向下，支持力垂直斜面。这两个方向由力的来源决定，不会随所选坐标轴改变。"
            else -> "先让正方向沿斜面向下。这样重力沿斜面的分量指向正方向，支持力与这个方向垂直。"
        }
        val args = if (check == Check.TOOL) JSONObject().put("echo", StudyProbe.ECHO).toString()
            else JSONObject().put("visual_code", input.code).put(input.task.field, answer).toString()
        if (plan) {
            val call = JSONObject().put("type", "function_call").put("id", "fc_local")
                .put("namespace", RuntimeTools.NAMESPACE).put("name", name)
                .put("call_id", "local").put("arguments", args).put("status", "completed")
            val done = JSONObject().put("status", "completed").put("output", JSONArray().put(call))
            return sse(JSONObject().put("type", "response.output_item.done").put("output_index", 0).put("item", call)) +
                sse(JSONObject().put("type", "response.completed").put("response", done))
        }
        fun event(part: String, last: Boolean): String {
            val fn = JSONObject().put("arguments", part)
            val call = JSONObject().put("index", 0).put("function", fn)
            if (!last) { call.put("id", "local"); fn.put("name", name) }
            val delta = JSONObject().put("tool_calls", JSONArray().put(call))
            val choice = JSONObject().put("delta", delta)
            if (last) choice.put("finish_reason", "tool_calls")
            return sse(JSONObject().put("choices", JSONArray().put(choice)))
        }
        return event(args.take(12), false) + event(args.drop(12), true) + "data: [DONE]\n\n"
    }
}
