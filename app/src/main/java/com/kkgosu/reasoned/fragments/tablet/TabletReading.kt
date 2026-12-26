package com.kkgosu.reasoned.fragments.tablet

import android.graphics.RectF
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.ViewGroup.LayoutParams.MATCH_PARENT as MATCH
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.fragments.tablet.Screen.*
import kotlin.math.roundToInt

private fun View.editingWithKeyboard() = findFocus() is EditText &&
    (Build.VERSION.SDK_INT < 30 || rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true)

internal fun TabletFragment.startSelection() {
    if (screen != BOOK || preview == null || loading || sending) return
    if (!study.finishEdits()) return
    selectingBox = selection?.let { RectF(it) }
    selecting = true
    showAnswer(false)
}

internal fun TabletViews.workspace(): View {
    val pdf = screen == BOOK
    val paper = material(pdf)
    if (host.focus || (host.selecting && !wide)) {
        return column().apply { inset(pad, 8); grow(paper) }
    }

    // Keep both panes alive when the keyboard resizes a portrait window. Rebuilding the
    // editor here would lose Chinese composition and the active cursor position.
    val tools = mutableListOf((if (pdf) "讲解" else "提示") to StudyTab.LESSON, "笔记" to StudyTab.NOTE)
    if (pdf) tools += "评估" to StudyTab.ASSESSMENT
    fun tabBar(withPaper: Boolean) = row().apply {
        fun tab(title: String, active: Boolean, pick: () -> Unit) {
            grow(column().apply {
                put(label(title, 16, active, if (active) leaf else muted).apply { gravity = Gravity.CENTER }, h = dp(46))
                put(View(ctx).apply { setBackgroundColor(if (active) leaf else line) }, h = dp(2))
            }.action(title, tap = pick).apply {
                isSelected = active
                isEnabled = !host.loading && !host.sending
                if (!isEnabled) alpha = .55f
            })
        }
        if (withPaper) tab(if (pdf) "教材" else "题目", !host.answer) { host.showAnswer(false) }
        tools.forEach { (title, view) ->
            tab(title, (study.tab == view || view == StudyTab.LESSON && study.tab == StudyTab.PAGE_LINKS) && (!withPaper || host.answer)) { study.showTab(view) }
        }
    }
    val tabs = tabBar(true)
    val other = tabBar(false)
    val answer = if (host.selecting) selectionGuide() else column().apply {
        put(other)
        val owner = study.activeOwner
        grow(when {
            owner == null || study.tab == StudyTab.LESSON -> assistant(pdf)
            study.tab == StudyTab.ASSESSMENT && pdf -> assessment()
            study.tab == StudyTab.PAGE_LINKS && pdf -> pageLessons(host.pageNumber)
            else -> notePanel(owner)
        })
    }
    val gap = View(ctx)
    val panes = if (wide) row().apply {
        put(paper, 0, MATCH, .6f)
        space(12)
        put(View(ctx).apply { setBackgroundColor(line) }, dp(1), MATCH)
        space(12)
        put(answer, 0, MATCH, .4f)
    } else column().apply {
        grow(paper, 1.06f)
        put(gap, MATCH, dp(10))
        grow(answer)
    }
    return object : LinearLayout(ctx) {
        init {
            orientation = VERTICAL
            inset(pad, 8)
            put(tabs)
            grow(panes)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val compact = !wide && MeasureSpec.getSize(heightMeasureSpec) < dp(520)
            val typing = answer.editingWithKeyboard()
            val single = narrow || compact
            val showAnswer = host.answer || (compact && typing)
            tabs.visibility = if (single && !(compact && typing)) VISIBLE else GONE
            other.visibility = if (single) GONE else VISIBLE
            paper.visibility = if (single && showAnswer) GONE else VISIBLE
            answer.visibility = if (single && !showAnswer) GONE else VISIBLE
            gap.visibility = if (single) GONE else VISIBLE
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
}

private fun TabletViews.selectionGuide() = column().apply {
    put(label("框选提问", 20, true))
    put(label("用手指或手写笔在教材上拖出一个框。拖动四角调整范围，双指可缩放。", textSize), top = 18)
    put(label("点「加入提问」只会更新草稿。确认发送时仅附选中区域，不发送整页和历史问答。", textSize, color = muted), top = 14)
    if (host.thread.draft.isNotBlank()) {
        put(label("当前问题", 15, true, leaf), top = 24)
        put(label(host.thread.draft, textSize).apply { setTextIsSelectable(true) }, top = 10)
    }
}.let { scrolling(it) }

private val TabletViews.pageKey: String
    get() = if (screen == BOOK) "book.${host.pageNumber}" else "photo.current"

private fun TabletViews.material(pdf: Boolean) = column().apply {
    val preview = host.preview
    if (host.loading || preview == null) {
        grow(scrolling(column().apply {
            inset(16, 14)
            if (host.loading) put(label("正在本机准备预览…", 16, color = muted))
            else {
                put(label("无法打开上次的材料，请重新选择。", 17))
                put(button(if (pdf) "打开 PDF" else "从相册选择") { host.pick(pdf) }, top = 16)
            }
        }))
        return@apply
    }
    val image = TabletPaper(this@material, preview.bitmap, pageKey, pdf)
    val title = when {
        host.selecting -> "拖动框选，四角可调整"
        pdf -> "我的教材 · 第 ${host.pageNumber} 页"
        else -> "我的题图"
    }
    grow(column().apply {
        inset(9, 7)
        background = shape(surface, 16, line)
        put(row().apply {
            val heading = label(title, 15, true, leaf).apply { inset(5, 4) }
            grow(heading)
            if (host.selecting) {
                val toggle = label("平移", 15, true).apply { inset(16, 4) }
                put(toggle.action("平移", soft) {
                    image.panOnly = !image.panOnly
                    heading.text = if (image.panOnly) "放大后拖动平移" else title
                    toggle.text = if (image.panOnly) "框选" else "平移"
                    toggle.contentDescription = toggle.text
                }, WRAP)
            }
        })
        grow(image)
    })
    space(5)
    if (host.selecting) {
        put(row().apply {
            grow(button("取消") { host.back() })
            space(6)
            grow(button("重选") { host.selectingBox = null; host.render() })
            space(6)
            grow(button("加入提问", true) { image.addSelection() }, 1.5f)
        })
    } else if (pdf) put(pageControls())
    else put(row().apply {
        grow(button("从相册选择", image = R.drawable.pad_ic_image) { host.pick(false) })
        space(8)
        grow(button("查看大图", image = R.drawable.pad_ic_focus) {
            host.showDialog(host.dialogBuilder()
                .setView(TabletPaper(this@material, preview.bitmap, "$pageKey.full", false))
                .setPositiveButton("关闭", null), expand = true)
        })
    })
}

private fun TabletViews.pageControls() = row().apply {
    val n = host.pageNumber
    val pages = host.pageCount
    fun navigate(title: String, image: Int, to: Int) = row().apply {
        gravity = Gravity.CENTER
        minimumWidth = dp(48)
        put(art(image, ink), dp(19), dp(19))
        if (windowDp >= 480 && ctx.resources.configuration.fontScale <= 1.35f) {
            space(5); put(label(title, 15, true), WRAP)
        }
    }.action(title) { host.page(to) }.apply {
        isEnabled = to in 1..pages && !host.sending
        alpha = if (isEnabled) 1f else .36f
    }
    if (!host.focus && !host.loading && !host.sending) {
        val entries = store.index().onPage(n)
        val dest = {
            if (entries.size == 1) study.open(StudyPage(Panel.DIRECTORY, item = entries.single().id))
            else study.showTab(StudyTab.PAGE_LINKS)
        }
        if (windowDp < 520 || ctx.resources.configuration.fontScale > 1.25f) {
            put(icon(R.drawable.pad_ic_chat, "本页讲解", color = leaf, tap = dest), dp(48))
        } else put(link("本页讲解 " + entries.size, dest), WRAP)
    }
    put(navigate("上一页", R.drawable.pad_ic_left, n - 1), WRAP)
    val pageLabel = host.book.printed(n)?.let { "书页 $it · PDF $n" } ?: "第 $n 页，共 $pages 页"
    grow(label(pageLabel, 15, color = muted).apply {
        gravity = Gravity.CENTER
    }.action("$pageLabel，点按跳页或校准印刷页码") { host.jump() })
    put(navigate("下一页", R.drawable.pad_ic_right, n + 1), WRAP)
}

internal fun TabletViews.transcript(body: LinearLayout) = with(body) {
    val sources = store.passages(host.currentId, host.thread).filter { it.source.part == Part.REPLY }
    for ((i, pair) in host.thread.turns.withIndex()) {
        val (question, response) = pair
        put(row().apply {
            gravity = Gravity.END
            put(label(question, textSize).apply {
                background = shape(soft, 21)
                inset(16, 11)
                setTextIsSelectable(true)
            }, WRAP)
        }, top = 15)
        val source = sources.getOrNull(i)?.source
        put(readable(response, source), top = 15)
        if (source != null && !host.sending) put(link("摘录整段") { host.clip(source, response, 0) }, WRAP)
    }
    if (host.sending) put(label("正在等待回复…", 15, color = muted).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }, top = 16)
}

private fun TabletViews.assistant(pdf: Boolean): View {
    val page = host.pageNumber
    val level = host.hintLevel
    val heading = row().apply {
        put(art(if (pdf) R.drawable.pad_ic_sparkles else R.drawable.pad_ic_bulb, leaf), dp(22), dp(22))
        space(8)
        grow(label(if (pdf) "本页讲解" else "分级提示", 20, true))
        if (pdf) put(icon(R.drawable.pad_ic_type, "切换阅读字号") { host.toggleText() }, dp(48))
        else put(label("$level / 3", 16, color = muted).apply {
            contentDescription = if (level == 0) "未展开提示，共 3 级" else "当前第 $level 级提示，共 3 级"
        }, WRAP)
        minimumHeight = dp(48)
    }
    val body = column()
    val actions = row()
    val ready = !host.loading && host.preview != null
    if (ready && pdf) {
        val explanation = host.thread.explanation
        if (explanation.isNotBlank()) {
            val source = store.passages(host.currentId, host.thread).firstOrNull { it.source.part == Part.EXPLANATION }?.source
            body.put(readable(explanation, source), top = 8)
            if (source != null && !host.sending) body.put(link("摘录整段") { host.clip(source, explanation, 0) }, WRAP)
        } else if (host.thread.turns.isEmpty()) {
            val notice = when {
                host.selection != null -> "只发送框选图片和问题，不附带整页或历史问答。"
                host.textOnly -> "图片已移除。只发送本次问题。"
                else -> "翻页不会发送图片。点「讲解本页」或输入问题，确认后才会发送当前页图片和问题。"
            }
            body.put(label(notice, textSize, color = muted), top = 10)
        }
        if (host.selection == null && !host.textOnly) {
            actions.put(button("讲解本页", image = R.drawable.pad_ic_book) {
                host.ask("请用中文分步讲解这一页的重点和思路。", explain = true)
            }, WRAP)
            actions.space(8)
        }
        actions.put(button("拍题提示", true, R.drawable.pad_ic_camera) { host.go(PHOTO) }, WRAP)
    } else if (ready) {
        hintSteps(body, actions, level)
    }
    transcript(body)
    body.space(16)
    val scroll = scrolling(body)
    if (ready && !host.sending) rememberAnswer(scroll)
    if (host.sending) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    val strip = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        addView(actions)
    }
    val placeholder = when {
        !pdf -> "追问这一步"
        host.selection != null -> "问问选中区域"
        host.textOnly -> "输入文字问题"
        host.thread.turns.isEmpty() -> "问问这一页"
        else -> "继续追问第 $page 页"
    }
    return object : LinearLayout(ctx) {
        init {
            orientation = VERTICAL
            put(heading)
            grow(scroll)
            put(strip)
            put(composer(placeholder), top = 8)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val available = MeasureSpec.getSize(heightMeasureSpec)
            val typing = editingWithKeyboard()
            heading.visibility = if (available < dp(245)) GONE else VISIBLE
            strip.visibility = if (!ready || host.sending || (typing && available < dp(395))) GONE else VISIBLE
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
}

private fun TabletViews.hintSteps(body: LinearLayout, actions: LinearLayout, level: Int) {
    body.put(label(if (level == 0) "请先核对题图和作答。确认发送后再获取一级提示。"
        else "可以回看已经获取的提示。追问会停留在当前级别。", textSize, color = muted), top = 8)
    val names = listOf("先自己检查", "一级提示", "二级提示", "三级提示")
    for (step in 1..3) {
        val hint = prefs.getString("photo.hint.$step", null)
        val active = step == level && hint != null
        val canOpen = !host.sending && !active && (hint != null || step == level + 1)
        val state = when {
            active -> "当前"
            hint != null -> "回看"
            step == level + 1 -> "获取"
            else -> "未解锁"
        }
        val group = column().apply {
            inset(14, 12)
            put(row().apply {
                grow(label(names[step], 16, true, if (active) leaf else ink))
                put(label(state, 14, color = if (active) leaf else muted), WRAP)
            })
            if (active) {
                val source = store.passages("photo.current", host.thread).filter { it.source.part == Part.HINT }
                    .getOrNull(step - 1)?.source
                put(readable(hint.orEmpty(), source), top = 10)
                if (source != null) put(link("摘录整段") { host.clip(source, hint.orEmpty(), 0) }, WRAP)
            }
        }
        if (canOpen) group.action(state + names[step], soft) { host.hint(step) }
        else group.background = shape(if (active) tone("#EAF6F0", "#223D33") else soft, 14)
        body.put(group, top = 10)
    }
    if (level > 0) {
        actions.put(button(if (level == 1) "收起提示" else "上一级提示") { host.hint(level - 1) }, WRAP)
        actions.space(8)
    }
    val title = if (level == 3) "重新练习" else "查看" + names[level + 1]
    actions.put(button(title, true) { host.hint((level + 1) % 4) }, WRAP)
}

/** Restore relative progress after font or width changes, without merging unrelated pages. */
private fun TabletViews.rememberAnswer(scroll: ScrollView) {
    val key = "$pageKey.position"
    val task = host.task
    val material = host.book.file(task)
    val turns = host.thread.turns
    val last = turns.lastOrNull()?.hashCode() ?: 0
    val current = if (screen == PHOTO) host.hintLevel else host.thread.explanation.hashCode()
    val sameTurn = prefs.getInt("$key.turn", 0) == last
    val sameContent = prefs.getInt("$key.content", 0) == current
    val restore = when {
        !sameTurn && turns.isNotEmpty() -> 1f
        !sameContent -> 0f
        else -> prefs.getFloat(key, 0f)
    }
    fun range() = (scroll.getChildAt(0).height - scroll.height).coerceAtLeast(0)
    scroll.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) {
            if (view.height <= 0 || host.book.file(task) != material) return
            val distance = range()
            val ratio = if (distance > 0) (view.scrollY.toFloat() / distance).coerceIn(0f, 1f) else restore
            if (distance > 0 || prefs.contains(key)) {
                prefs.edit().putFloat(key, ratio).putInt("$key.turn", last)
                    .putInt("$key.content", current).apply()
            }
        }
    })
    scroll.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
            if (v.height <= 0) return
            v.removeOnLayoutChangeListener(this)
            scroll.scrollTo(0, (range() * restore).roundToInt())
        }
    })
}
