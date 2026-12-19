package com.kkgosu.reasoned.fragments.tablet

import android.content.Context
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import org.json.JSONArray
import java.io.File
import java.util.UUID

internal enum class Screen(val title: String) {
    HOME("学习首页"), BOOK("学教材"), PHOTO("拍题提示"), CHAT("新建对话"), TALK("对话"),
    GRAPH("知识图谱"), HISTORY("最近对话"), CONNECT("连接与模型"), SETTINGS("设置")
}

internal data class ThreadText(
    var draft: String = "",
    val turns: MutableList<Pair<String, String>> = mutableListOf(),
    var explanation: String = ""
)

/** Bounded local history, deliberately separate from graded sessions and the knowledge database. */
internal class TabletNotebook(context: Context) {
    val prefs = context.getSharedPreferences("tablet.study", Context.MODE_PRIVATE)
    private val dir = File(context.noBackupFilesDir, "tablet").apply { mkdirs() }

    var page: Int
        get() = prefs.getInt("page", 1)
        set(value) { prefs.edit().putInt("page", value).apply() }
    var samplePage: Int
        get() = prefs.getInt("sample.page", 1)
        set(value) { prefs.edit().putInt("sample.page", value).apply() }
    var level: Int
        get() = prefs.getInt("level", 0)
        set(value) { prefs.edit().putInt("level", value.coerceIn(0, 3)).apply() }
    var sampleLevel: Int
        get() = prefs.getInt("sample.level", 0)
        set(value) { prefs.edit().putInt("sample.level", value.coerceIn(0, 3)).apply() }

    fun file(task: Task): File? = prefs.getString("file.$task", null)?.let { File(dir, it) }
    fun staging(): File = File.createTempFile("material-", ".bin", dir)

    fun replace(task: Task, file: File?) {
        val old = file(task)
        val editor = prefs.edit().putString("file.$task", file?.name)
        if (task == Task.PAGE) editor.remove("page") else editor.remove("level")
        val prefix = if (task == Task.PAGE) "book." else "photo."
        for (key in prefs.all.keys) if (key.startsWith(prefix)) editor.remove(key)
        editor.putString("recent", recent().filterNot { it.startsWith(prefix) }.joinToString(","))
        editor.apply()
        old?.delete()
    }

    fun load(id: String): ThreadText {
        val text = ThreadText(prefs.getString("$id.draft", "").orEmpty(),
            explanation = prefs.getString("$id.explanation", "").orEmpty())
        val stored = prefs.getString("$id.turns", null) ?: return text
        runCatching {
            val list = JSONArray(stored)
            for (i in 0 until list.length()) list.getJSONArray(i).let {
                text.turns.add(it.getString(0) to it.getString(1))
            }
        }
        return text
    }

    fun draft(id: String, content: String) {
        prefs.edit().putString("$id.draft", content.ifEmpty { null }).apply()
    }

    fun save(id: String, text: ThreadText) {
        val list = JSONArray()
        for ((question, answer) in text.turns.takeLast(8)) list.put(JSONArray().put(question).put(answer))
        val editor = prefs.edit()
            .putString("$id.turns", list.toString())
            .putString("$id.explanation", text.explanation.ifEmpty { null })
            .putString("$id.draft", text.draft.ifEmpty { null })
        val recent = (listOf(id) + recent().filter { it != id })
        for (old in recent.drop(40)) {
            editor.remove("$old.turns").remove("$old.explanation")
        }
        editor.putString("recent", recent.take(40).joinToString(",")).apply()
    }

    fun recent(): List<String> = prefs.getString("recent", "").orEmpty().split(',').filter { it.isNotEmpty() }
    fun newChat() = "chat." + UUID.randomUUID()

    fun clear() {
        val editor = prefs.edit()
        for (key in prefs.all.keys) if (key != "dark" && key != "large") editor.remove(key)
        editor.apply()
        // Include unfinished imports left behind if the system stopped the process.
        dir.listFiles()?.forEach {
            if (it.isFile && it.name.startsWith("material-") && it.name.endsWith(".bin")) it.delete()
        }
    }
}

internal object Lesson {
    val examples = listOf(
        "为什么支持力是斜的？" to "支持力垂直于接触面。把纸板慢慢抬高，想象一根垂直插在纸板上的针，针尖的朝向就是支持力的方向。",
        "正方向可以自己选吗？" to "可以。选好后，力和加速度都要遵循同一个约定。把坐标轴反过来，分量的符号也会跟着改变。",
        "斜面更陡，滑块会怎样？" to "在光滑斜面上，倾角越大，重力沿斜面的分量越大。可以比较接近水平和接近竖直的两个极端情况。"
    )
    val titles = listOf("斜面上的滑块", "如何选择正方向", "检查下面的解题步骤")
    val material = listOf(
        "质量为 m 的滑块放在倾角为 θ 的光滑斜面上。画出滑块所受的力，并标出方向。",
        "取沿斜面向下为 x 轴正方向。将重力分解为沿斜面和垂直斜面的两个分量。",
        "光滑斜面倾角为 θ，取沿斜面向下为正。请检查重力沿斜面方向的分量。"
    )
    const val ATTEMPT = "我的解答　Gₓ = −mg sin θ"
    val explanations = listOf(
        "只看滑块。地球给它竖直向下的重力 G，斜面给它垂直于斜面的支持力 N。\n\n题目说斜面光滑，所以这里不画摩擦力。",
        "正方向可以自己选。图中蓝色箭头沿斜面向下，这就是 x 轴的正方向。\n\n重力在 x 轴上的投影也向下，所以这个分量为正。"
    )
    val reflection = listOf("如果把斜面慢慢放平，哪一个力的方向会发生变化？","把 x 轴反过来，重力的方向会改变吗？")
    val thoughts = listOf("重力总是竖直向下。支持力跟着斜面转动，斜面放平时它竖直向上。","重力仍然竖直向下。反转坐标轴后，重力在这一轴上的分量会换符号。")
    val hintTitles = listOf("先自己检查", "一级提示 · 看方向", "二级提示 · 作投影", "三级提示 · 核对符号")
    val hints = listOf(
        "题目已经规定了正方向。试着圈出你最不确定的符号。",
        "画一条沿斜面向下的箭头，标上正号。再看重力在这条线上投向哪一边。",
        "从重力箭头的末端向斜面方向的坐标轴作垂线。比较投影与正方向。",
        "你的分量大小写对了。投影与正方向相同，检查一下式子开头的负号。"
    )
}
