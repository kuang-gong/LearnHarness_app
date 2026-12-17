package com.kkgosu.reasoned.controllers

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

    fun provider(input: StudyProbe.Input, plan: Boolean): ModelProvider {
        val client = openAiHttpClient().newBuilder()
            .dns(object : okhttp3.Dns {
                override fun lookup(hostname: String): List<java.net.InetAddress> =
                    throw java.net.UnknownHostException("Local rehearsal only")
            })
            .addInterceptor { chain ->
                val request = chain.request()
                val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                val json = JSONObject(body)
                val correct = if (plan) {
                    val tool = json.getJSONArray("tools").getJSONObject(0)
                    request.url.toString() == "https://api.openai.com/v1/responses" &&
                        request.header("Authorization") == "Bearer fixture" &&
                        !json.getBoolean("store") && tool.getString("type") == "namespace" &&
                        tool.getJSONArray("tools").getJSONObject(0).getString("name") == input.task.tool &&
                        json.getJSONArray("input").getJSONObject(0).getJSONArray("content")
                            .getJSONObject(1).getString("image_url") == input.imageUrl
                } else {
                    request.url.toString() == "https://offline.invalid/v1/chat/completions" &&
                        request.header("Authorization") == null &&
                        json.getJSONArray("tools").getJSONObject(0).getJSONObject("function").getString("name") == input.task.tool &&
                        json.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
                            .getJSONObject(1).getJSONObject("image_url").getString("url") == input.imageUrl
                }
                if (!correct || json.getString("model") != MODEL || !json.getBoolean("stream"))
                    throw IOException("Unexpected rehearsal request")
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Local")
                    .body(stream(input, plan).toResponseBody("text/event-stream".toMediaType())).build()
            }.build()
        return if (plan) OpenAiProvider({ "fixture" }, client)
        else WireProvider(Provider(Connections.CUSTOM, "Local", Wire.CHAT, "https://offline.invalid/v1",
            null, emptyList(), keyless = true), { error("Unexpected credential request") }, client)
    }

    internal fun stream(input: StudyProbe.Input, plan: Boolean): String {
        val answer = when {
            input.task == StudyProbe.Task.HINT -> "direction"
            input.page == 1 -> "先单独看滑块。重力竖直向下，支持力垂直斜面。这两个方向由力的来源决定，不会随所选坐标轴改变。"
            else -> "先让正方向沿斜面向下。这样重力沿斜面的分量指向正方向，支持力与这个方向垂直。"
        }
        val args = JSONObject().put("visual_code", input.code).put(input.task.field, answer).toString()
        fun sse(event: JSONObject) = "data: " + event + "\n\n"
        if (plan) {
            val call = JSONObject().put("type", "function_call").put("id", "fc_local")
                .put("namespace", RuntimeTools.NAMESPACE).put("name", input.task.tool)
                .put("call_id", "local").put("arguments", args).put("status", "completed")
            val done = JSONObject().put("status", "completed").put("output", JSONArray().put(call))
            return sse(JSONObject().put("type", "response.output_item.done").put("output_index", 0).put("item", call)) +
                sse(JSONObject().put("type", "response.completed").put("response", done))
        }
        fun event(part: String, last: Boolean): String {
            val fn = JSONObject().put("arguments", part)
            val call = JSONObject().put("index", 0).put("function", fn)
            if (!last) { call.put("id", "local"); fn.put("name", input.task.tool) }
            val delta = JSONObject().put("tool_calls", JSONArray().put(call))
            val choice = JSONObject().put("delta", delta)
            if (last) choice.put("finish_reason", "tool_calls")
            return sse(JSONObject().put("choices", JSONArray().put(choice)))
        }
        return event(args.take(12), false) + event(args.drop(12), true) + "data: [DONE]\n\n"
    }
}
