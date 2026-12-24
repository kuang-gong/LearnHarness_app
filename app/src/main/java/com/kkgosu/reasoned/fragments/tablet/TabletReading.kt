package com.kkgosu.reasoned.fragments.tablet

import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT as MATCH
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.widget.LinearLayout
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.controllers.TabletQuestion
import com.kkgosu.reasoned.fragments.tablet.Screen.*

internal fun TabletViews.workspace(): View {
    val pdf = screen == BOOK
    val result = column().apply { inset(pad, 8) }
    when {
        host.focus -> result.grow(material(pdf))
        narrow -> {
            result.put(row().apply {
                grow(button(if (pdf) "教材" else "题目", !host.answer) { host.showAnswer(false) })
                space(10)
                grow(button(if (pdf) "讲解" else "提示", host.answer) { host.showAnswer(true) })
            })
            result.space(10)
            result.grow(if (host.answer) assistant(pdf) else material(pdf))
        }
        wide -> result.grow(row().apply {
            put(material(pdf), 0, MATCH, .6f)
            space(24)
            put(assistant(pdf), 0, MATCH, .4f)
        })
        else -> {
            // The two independent scroll regions keep the answer and input reachable with the IME open.
            result.grow(material(pdf), 1.06f)
            result.space(10)
            result.grow(assistant(pdf))
        }
    }
    result.space(9)
    return result
}

private fun TabletViews.material(pdf: Boolean) = column().apply {
    val paper = column().apply {
        inset(if (narrow) 15 else 24, if (wide) 24 else 15)
        background = shape(surface, 18, line)
        if (host.loading) {
            put(label("正在本机准备预览…", 16, color = muted))
        } else if (host.sample) {
            val index = if (pdf) host.pageNumber - 1 else 2
            put(row().apply {
                grow(label(if (pdf) "高中物理 · 示例" else "练习题 · 示例", 15, true, leaf))
                put(label(if (pdf) "第 3 章　相互作用" else "题目与解答", 14, color = muted), WRAP)
            })
            space(12); divider(); space(18)
            put(label(Lesson.titles[index], if (narrow) 23 else 28, true))
            put(label(Lesson.material[index], textSize + 1).apply { setLineSpacing(0f, 1.35f) }, top = 14)
            val figure = art(if (index == 1) R.drawable.pad_art_axis else R.drawable.pad_art_slope)
            figure.contentDescription = if (index == 1) "斜面上的滑块，蓝色箭头沿斜面向下，表示 x 轴正方向。"
                else "斜面上的滑块，重力竖直向下，支持力垂直于斜面。"
            figure.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            put(figure, MATCH, dp(when {
                narrow -> 183
                host.focus -> 290
                wide -> 230
                else -> 168
            }), 1f, 14)
            if (pdf) put(label(if (index == 0) "图 1　滑块的受力示意图" else "图 2　建立沿斜面方向的坐标轴",
                14, color = muted).apply { gravity = Gravity.CENTER }, top = 10)
            else put(label(Lesson.ATTEMPT, textSize + 2, color = tone("#305989","#A9CFFF")), top = 15)
        } else {
            val preview = host.preview
            if (preview == null) {
                put(label("无法打开上次的材料，请重新选择。", 17))
                put(button(if (pdf) "打开 PDF" else "从相册选择") { host.pick(pdf) }, top = 16)
            } else {
                put(label(if (pdf) "我的教材 · 第 ${host.pageNumber} 页" else "我的题图", 15, true, leaf))
                put(android.widget.ImageView(ctx).apply {
                    setImageBitmap(preview.bitmap)
                    adjustViewBounds = true
                    setBackgroundColor(android.graphics.Color.WHITE)
                }.action("放大当前材料") { host.zoom() }, MATCH, WRAP, 1f, 10)
            }
        }
    }
    grow(scrolling(paper))
    space(6)
    val nav = row()
    fun pageAction(title: String, image: Int, active: Boolean = true, click: () -> Unit) = row().apply {
        if (windowDp >= 395) { put(art(image, ink), dp(19), dp(19)); space(6) }
        put(label(title, 15, true), WRAP)
    }.action(title, tap = click).apply {
        isEnabled = active && !host.loading && !host.sending
        alpha = if (isEnabled) 1f else .36f
    }
    if (pdf) {
        val n = host.pageNumber
        val pages = host.pageCount
        nav.put(pageAction("上一页", R.drawable.pad_ic_left, n > 1) { host.page(n - 1) }, WRAP)
        val pageLabel = if (host.loading) "读取中…" else "第 $n 页，共 $pages 页"
        nav.grow(label(pageLabel, 15, color = muted).apply {
            gravity = Gravity.CENTER
        }.action(if (pages > 1) "$pageLabel，点按跳页" else pageLabel) { if (pages > 1) host.jump() })
        nav.put(pageAction("下一页", R.drawable.pad_ic_right, n < pages) { host.page(n + 1) }, WRAP)
    } else {
        nav.put(pageAction("重新拍照", R.drawable.pad_ic_camera) { host.camera() }, WRAP)
        // A plain View with wrap_content height consumes the entire available image area.
        nav.put(View(ctx), 0, 1, 1f)
        nav.put(pageAction("从相册选择", R.drawable.pad_ic_image) { host.pick(false) }, WRAP)
    }
    put(nav)
}

internal fun TabletViews.transcript(body: LinearLayout) = with(body) {
    for ((question, response) in host.thread.turns) {
        put(row().apply {
            gravity = Gravity.END
            put(label(question, textSize).apply {
                background = shape(soft, 21)
                inset(16, 11)
                setTextIsSelectable(true)
            }, WRAP)
        }, top = 15)
        put(label(response, textSize).apply {
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.3f)
        }, top = 15)
    }
    if (host.sending) put(label("正在等待回复…", 15, color = muted).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }, top = 16)
}

private fun TabletViews.assistant(pdf: Boolean) = column().apply {
    val p = host.pageNumber
    val level = host.hintLevel
    put(row().apply {
        put(art(if (pdf) R.drawable.pad_ic_sparkles else R.drawable.pad_ic_bulb, leaf), dp(22), dp(22))
        space(8)
        grow(label(if (pdf) "本页讲解" else "分级提示", 20, true))
        if (pdf) put(icon(R.drawable.pad_ic_type, "切换阅读字号") { host.toggleText() }, dp(48))
        else put(label("$level / 3", 16, color = muted).apply {
            contentDescription = if (level == 0) "未展开提示，共 3 级" else "当前第 $level 级提示，共 3 级"
        }, WRAP)
    }, h = dp(48))
    val body = column()
    fun tip(name: String, text: String) = body.put(row().apply {
        put(View(ctx).apply { setBackgroundColor(line) }, dp(3), MATCH)
        space(14)
        grow(column().apply {
            put(label(name, textSize, true))
            put(label(text, textSize - 1, color = muted).apply { setLineSpacing(0f, 1.3f) }, top = 6)
        })
    }, top = 17)
    if (!host.loading) {
        if (pdf) {
            if (host.thread.turns.isNotEmpty()) {
                body.put(label(if (host.sample) "高中物理 · 第 $p 页" else "我的教材 · 第 $p 页", 14, color = muted))
            } else if (host.sample) {
                body.put(label(Lesson.explanations[p - 1], textSize).apply { setLineSpacing(0f, 1.24f) }, top = 8)
                tip("想一想", Lesson.reflection[p - 1])
            } else if (host.thread.explanation.isEmpty()) {
                body.put(label("翻页不会发送图片。点「讲解本页」或输入问题，确认后才会发送当前页图片和问题。", textSize, color = muted), top = 12)
            }
            if (host.thread.explanation.isNotBlank()) body.put(label(host.thread.explanation, textSize).apply {
                setTextIsSelectable(true)
            }, top = 8)
        } else {
            if (host.sample) body.put(label("已读到你的式子 Gₓ = −mg sin θ。\n先检查分量的方向，再检查大小。", textSize), top = 8)
            else body.put(label("请先核对题图和作答。确认后会发送当前题图、本次问题和本题最近的问答（最多 ${TabletQuestion.MAX_TURNS} 轮）。追问不会升级提示。", textSize), top = 8)
            val text = if (host.sample) Lesson.hints[level] else
                prefs.getString("photo.hint.$level", null) ?: "先标出最没有把握的那一步。"
            tip(if (host.sample || level == 0) Lesson.hintTitles[level] else listOf("", "一级提示", "二级提示", "三级提示")[level], text)
        }
    }
    transcript(body)
    body.space(16)
    val actions = row()
    if (pdf) {
        if (host.sample) {
            actions.put(button("看看思路", false, R.drawable.pad_ic_bulb) {
                host.note("思路", Lesson.thoughts[p - 1])
            }, WRAP)
        } else {
            actions.put(button("讲解本页", true) {
                host.ask("请用中文分步讲解这一页的重点和思路。", explain = true)
            }, WRAP)
        }
        actions.space(8)
        if (host.sample) actions.put(button("练一道同类题", true) { host.go(PHOTO, demo = true) }, WRAP)
        else actions.put(button("拍题提示") { host.go(PHOTO) }, WRAP)
    } else {
        if (level > 0) {
            actions.put(button(if (level == 1) "收起提示" else "上一级提示") { host.hint(level - 1) }, WRAP)
            actions.space(8)
        }
        val name = listOf("查看一级提示", "查看二级提示", "查看三级提示", "重新练习")[level]
        actions.put(button(name, true, if (level == 3) null else R.drawable.pad_ic_bulb) {
            host.hint((level + 1) % 4)
        }, WRAP)
    }
    val scroll = scrolling(body)
    grow(scroll)
    if (host.thread.turns.isNotEmpty()) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    if (!host.sending && !host.loading) {
        put(android.widget.HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(actions)
        })
        space(10)
    }
    put(composer(if (!pdf) "追问这一步" else if (host.thread.turns.isEmpty()) "问问这一页" else "继续追问第 $p 页"))
}
