package com.kkgosu.reasoned.fragments.tablet

import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.widget.LinearLayout
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import com.kkgosu.reasoned.fragments.tablet.Screen.*

internal class Recent(val title: String, val icon: Int, val detail: String, val open: () -> Unit)

internal fun TabletFragment.recent(): List<Recent> {
    val results = mutableListOf<Recent>()
    fun question(id: String, title: String) {
        val label = if (id.startsWith("example.")) "示例 · $title" else title
        results += Recent(label, R.drawable.pad_ic_chat, "") { go(TALK, id) }
    }
    val saved = book.recent()
    for (id in saved.filter { it.startsWith("chat.") || it.startsWith("example.") }) {
        book.load(id).turns.firstOrNull()?.let { question(id, it.first) }
    }
    val pdf = book.file(Task.PAGE) != null
    results += Recent(if (pdf) "我的教材" else "示例 · 斜面受力分析", R.drawable.pad_ic_file,
        (if (pdf) "本机 PDF" else "物理讲义") + " · 第 ${if (pdf) book.page else book.samplePage} 页") { go(BOOK) }
    val photo = book.file(Task.HINT) != null
    val level = if (photo) book.level else book.sampleLevel
    results += Recent(if (photo) "我的题图" else "示例 · 分力的正负号",
        R.drawable.pad_ic_camera, if (level > 0) "拍题提示 · 当前第 $level 级" else "拍题提示 · 未展开") { go(PHOTO) }
    Lesson.examples.forEachIndexed { index, pair ->
        if ("example.$index" !in saved) results += Recent("示例 · ${pair.first}", R.drawable.pad_ic_chat, "离线讲解") { example(index) }
    }
    return results
}

internal fun TabletViews.history(body: LinearLayout) = with(body) {
    put(label("本机记录与离线示例", 15, color = muted), top = 6)
    host.recent().forEachIndexed { index, item ->
        if (index > 0) divider()
        put(entry(item.title, item.icon, item.detail, if (index == 0) "继续" else "", item.open))
    }
}

internal fun TabletViews.conversation(body: LinearLayout) = with(body) {
    if (screen == CHAT) {
        put(label("想问点什么？", 30, true), top = 23)
        put(label("输入自己的问题，或选择下方示例查看离线讲解。", 16, color = muted), top = 12)
        space(18)
        Lesson.examples.forEachIndexed { index, item ->
            if (index > 0) divider()
            put(entry(item.first, R.drawable.pad_ic_chat) { host.example(index) })
        }
        if (host.target == null) put(button("配置模型后提问", false, R.drawable.pad_ic_right) {
            host.go(CONNECT)
        }, WRAP, top = 20)
    } else {
        val demo = host.thread.turns.firstOrNull() in Lesson.examples
        if (demo) put(label("首轮为离线示例，追问需联网", 15, true, leaf))
        transcript(body)
        put(row().apply {
            if (demo) {
                put(button("对照教材") { host.sample() }, WRAP)
                space(10)
            }
            put(button(if (demo) "换个问题" else "新建对话") { host.go(CHAT) }, WRAP)
        }, top = 22)
    }
}

private fun TabletViews.panels(body: LinearLayout, a: LinearLayout.() -> Unit, b: LinearLayout.() -> Unit) {
    if (narrow || windowDp < 820) {
        body.a(); body.space(18); body.b()
    } else body.put(row().apply {
        gravity = Gravity.TOP
        grow(column().apply(a)); space(21); grow(column().apply(b))
    })
}

internal fun TabletViews.settings(body: LinearLayout) {
    panels(body, {
        group("常用设置") {
            put(entry("连接与模型", R.drawable.pad_ic_plug, host.target?.model ?: "未配置") { host.go(CONNECT) })
            divider()
            put(entry("学习偏好", R.drawable.pad_ic_sliders, "分级提示说明与阅读字号") {
                host.confirm("学习偏好", "拍题时每次只推进一级提示，追问不会升级。教材、讲解和提示正文使用同一字号。",
                    if (textSize > 17) "切换到标准字号" else "切换到较大字号") { host.toggleText() }
            })
            divider()
            put(entry("关于与隐私", R.drawable.pad_ic_shield) {
                host.note("StudySteps · ${com.kkgosu.reasoned.BuildConfig.VERSION_NAME}",
                    "这台平板只保留最近导入的一份教材和一张题图。替换材料会清除旧材料的问答和草稿。平板学习记录与原有课程分开保存。\n\n" +
                        "在平板学习页，确认后才会向所选服务发送本次问题和相关问答。涉及个人材料时，只附当前页图片或当前题图，不发送整本 PDF。")
            })
        }
    }, {
        group("显示") {
            put(entry("外观", if (dark) R.drawable.pad_ic_moon else R.drawable.pad_ic_sun,
                if (!prefs.contains("dark")) "跟随系统" else if (dark) "深色" else "浅色") { host.toggleTheme() })
            divider()
            put(entry("阅读字号", R.drawable.pad_ic_type, if (textSize == 17) "标准" else "较大") { host.toggleText() })
            divider()
            put(entry("预览教材", R.drawable.pad_ic_book) { host.go(BOOK) })
        }
    })
    body.space(24)
    body.put(entry("学习验证", R.drawable.pad_ic_bulb, "测试模型连接、读图和讲解") { host.openLegacy(false) })
    body.put(entry("清除平板学习记录", R.drawable.pad_ic_close, "删除导入的教材、题图、平板问答和草稿") { host.clear() })
}

internal fun TabletViews.connection(body: LinearLayout) {
    val current = host.target
    panels(body, {
        group("ChatGPT 订阅") {
            put(label(if (current?.plan == true) "已配置 · ${current.model}" else
                "在浏览器中授权，返回后选择模型并确认使用。", 16, color = muted))
            put(button(if (current?.plan == true) "管理订阅连接" else "连接订阅", true, R.drawable.pad_ic_plug) {
                host.setup("plan")
            }, top = 20)
        }
    }, {
        group("自定义 API") {
            put(label(if (current?.plan == false) "已配置 · ${current.model}" else
                "填写服务地址，按需设置密钥，再选择模型。", 16, color = muted))
            put(button("配置 API", false, R.drawable.pad_ic_key) { host.setup("api") }, top = 20)
        }
    })
    body.put(label("订阅额度和 API 费用分别计算，不会自动切换。配置完成后，请返回原页面确认发送。", 15, color = muted), top = 23)
}

internal fun TabletViews.graph(body: LinearLayout) = with(body) {
    group("斜面上的滑块") {
        put(label("示例图谱 · 不计入学习记录", 15, color = muted))
        put(object : View(ctx) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = 16 * resources.displayMetrics.scaledDensity
            }
            init { contentDescription = "受力分析包含重力和支持力，重力可分解为沿斜面的分力。" }
            override fun onDraw(canvas: Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                val size = minOf(dp(172).toFloat(), w * .46f)
                val gap = dp(26).toFloat()
                fun node(x: Float, y: Float, name: String, color: Int) {
                    paint.color = color
                    canvas.drawRoundRect(x - size/2, y - gap, x + size/2, y + gap, 26f, 26f, paint)
                    paint.color = ink
                    val scale = paint.textSize
                    paint.textSize *= minOf(1f,(size - dp(8)) / paint.measureText(name))
                    canvas.drawText(name, x, y - (paint.descent() + paint.ascent())/2, paint)
                    paint.textSize = scale
                }
                paint.color = leaf
                paint.strokeWidth = dp(2).toFloat()
                val x = w/2
                val delta = minOf(dp(145).toFloat(),w/4)
                canvas.drawLine(x,h*.17f,x-delta,h*.5f,paint)
                canvas.drawLine(x,h*.17f,x+delta,h*.5f,paint)
                canvas.drawLine(x-delta,h*.5f,x-delta,h*.84f,paint)
                val sand = tone("#F9EEE3","#543C2B")
                node(x,h*.17f,"受力分析",tone("#DEF1E9","#274D43"))
                node(x-delta,h*.5f,"重力",sand)
                node(x+delta,h*.5f,"支持力",soft)
                node(x-delta,h*.84f,"沿斜面的分力",sand)
            }
        }, h = dp(300))
        put(row().apply {
            grow(button("查看教材") { host.sample() }); space(12)
        grow(button("练习分力", true) { host.go(PHOTO, demo = true) })
        })
    }
    put(entry("我的知识图谱", R.drawable.pad_ic_graph, "查看已有课程中的知识点") { host.openLegacy(true) }, top = 18)
}
