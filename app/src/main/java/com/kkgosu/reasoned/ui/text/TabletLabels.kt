package com.kkgosu.reasoned.ui.text

import android.content.Context
import com.kkgosu.reasoned.model.ResearchReport

// Only presentation changes. Keep wire codes, stored lessons and user text untouched.
internal val Context.tabletLabels: Boolean
    get() = resources.configuration.smallestScreenWidthDp >= 600

internal fun Context.failureSummary(code: String): String {
    if (!tabletLabels) return code
    return when (code) {
        "network", "io", "web_unavailable" -> "网络连接失败，请检查网络"
        "timeout", "incomplete" -> "等待回复超时或中断，请检查网络"
        "rate_limit", "http_429" -> "已达用量或请求频率上限"
        "key_missing", "unauthorized", "http_401", "http_403" -> "请在「连接与模型」中检查授权或密钥"
        "context_limit", "context_length_exceeded" -> "内容过长，请精简问题或材料"
        "output_limit" -> "回复超过长度限制"
        "storage", "storage_error" -> "无法保存，请检查设备存储空间"
        "tool_denied", "invalid_tool_arguments" -> "模型返回了无法执行的操作"
        "server", "server_error", "http_503" -> "模型服务暂时不可用"
        else -> "未能完成操作，请检查网络和模型设置"
    }
}

internal fun Context.transferBlocker(message: String): String {
    if (!tabletLabels) return message
    val label = when (message.substringBefore(": ")) {
        "Shared node conflict" -> "共享知识点存在冲突"
        "Shared chain conflict" -> "共享论证存在冲突"
        "Existing lesson cannot be replaced" -> "无法替换已有课程"
        "Lesson has saved graph evidence; replacement is unsupported" -> "图谱已引用此课程，无法替换"
        "Lesson has saved native graph evidence; cited messages cannot be replaced" -> "无法替换图谱已引用的消息"
        "Lesson has an active or unrecovered turn" -> "课程中有正在进行或尚未恢复的问答"
        "Installed native graph size limit" -> return "已达到本机知识图谱容量上限"
        "Missing dependency or unsupported capability" -> return "缺少关联内容，或当前版本不支持此课程的部分功能"
        else -> return "无法确认课程兼容性，请检查来源和版本"
    }
    val id = message.substringAfter(": ", "")
    return if (id.isBlank()) label else "$label（$id）"
}

internal fun Context.researchLimits(codes: List<String>): String {
    if (!tabletLabels) return "Limitations: " + codes.joinToString(", ")
    val descriptions = codes.map {
        when (it) {
            "search_unconfigured" -> "未配置搜索服务"
            "search_call_limit" -> "搜索次数已达上限"
            "web_fetch_limit" -> "网页读取次数已达上限"
            "no_pages_read" -> "未能读取网页"
            "web_unavailable" -> "暂时无法联网检索"
            "tool_denied" -> "不支持此检索操作"
            else -> "部分来源无法访问"
        }
    }
    return "检索限制\n" + descriptions.distinct().joinToString("，")
}

internal fun Context.researchText(report: ResearchReport): String =
    if (tabletLabels) report.transcript("已阅读的来源（未经独立核实）", researchLimits(report.limitations))
    else report.transcript()
