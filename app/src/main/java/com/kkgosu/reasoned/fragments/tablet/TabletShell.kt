package com.kkgosu.reasoned.fragments.tablet

import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT as MATCH
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import com.kkgosu.reasoned.fragments.tablet.Screen.*

internal fun TabletViews.build(): View = FrameLayout(ctx).apply {
    setBackgroundColor(bg)
    val main = row()
    addView(main, FrameLayout.LayoutParams(MATCH, MATCH))
    if (wide && !host.focus && !host.selecting) main.put(sidebar(rail), dp(if (rail) 78 else 236), MATCH)
    val desk = column()
    main.put(desk, 0, MATCH, 1f)
    val fresh = screen == HOME && host.book.lastMaterial() == null && host.book.recent().isEmpty()
    desk.put(header(fresh))
    val studyPage = study.page
    if (studyPage != null) desk.grow(studyPanel(studyPage))
    else if (screen == TALK && study.tab == StudyTab.NOTE) {
        desk.grow(column().apply { inset(pad, 8); grow(notePanel(host.currentId)) })
    } else if (reading) desk.grow(workspace()) else if (screen == HISTORY) desk.grow(history()) else {
        val body = column().apply {
            inset(pad, 8)
            when (screen) {
                HOME -> home(this, fresh)
                CHAT, TALK -> conversation(this)
                SETTINGS -> settings(this)
                CONNECT -> connection(this)
                GRAPH -> graph(this)
                else -> Unit
            }
            space(16)
        }
        desk.grow(scrolling(body).apply {
            if (screen == TALK) post { fullScroll(View.FOCUS_DOWN) }
        })
        if (screen == HOME || screen == CHAT || screen == TALK) {
            desk.put(column().apply {
                inset(pad, 16)
                put(composer(when (screen) {
                    HOME -> "输入学习问题"
                    CHAT -> "输入你的问题"
                    else -> "继续提问"
                }))
            })
        }
    }
    if (host.drawer && !wide) {
        main.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val scrim = View(ctx).action("收起菜单", 0x48141718, 0) { host.toggleMenu() }
        addView(scrim, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(sidebar(false), FrameLayout.LayoutParams(dp(minOf(windowDp - 46, 322)), MATCH, Gravity.START))
    }
}

private fun TabletViews.sidebar(compact: Boolean): View {
    fun item(id: Int, target: Screen): View {
        val current = screen == target || (screen == TALK && target == CHAT)
        val title = target.title
        return row().apply {
            gravity = if (compact) Gravity.CENTER else Gravity.CENTER_VERTICAL
            inset(if (compact) 3 else 13, 9)
            put(art(id, if (current) leaf else ink), dp(23), dp(23))
            if (!compact) { space(14); grow(label(title, 16, current)) }
            tooltipText = if (compact) title else null
        }.action(title, if (current) select else Color.TRANSPARENT, 14) {
            host.go(target)
        }.apply { minimumHeight = dp(51); isSelected = current }
    }
    val nav = column().apply {
        setBackgroundColor(side)
        inset(if (compact) 10 else 14, 15)
        put(row().apply {
            gravity = if (compact) Gravity.CENTER else Gravity.CENTER_VERTICAL
            inset(9, 7)
            put(art(R.drawable.pad_art_logo), dp(33), dp(33))
            if (!compact) {
                space(10); grow(label("StudySteps", 20, true))
                if (!wide) put(icon(R.drawable.pad_ic_close, "关闭菜单") { host.toggleMenu() }, dp(48))
            }
        })
        space(14)
        for ((icon, target) in listOf(R.drawable.pad_ic_home to HOME, R.drawable.pad_ic_book to BOOK,
            R.drawable.pad_ic_scan to PHOTO, R.drawable.pad_ic_edit to CHAT, R.drawable.pad_ic_graph to GRAPH)) {
            put(item(icon, target)); space(4)
        }
        val recent = if (compact) emptyList() else host.recent(limit = 3)
        if (recent.isNotEmpty() || (!compact && store.prefs.all.keys.any { it.startsWith(NOTE_KEY) })) {
            space(11); divider(); space(5)
            put(row().apply {
                inset(11, 4)
                grow(label("最近对话", 14, screen == HISTORY, muted))
                put(art(R.drawable.pad_ic_next, muted), dp(18), dp(18))
            }.action("最近对话") { host.go(HISTORY) })
            recent.forEach { r ->
                put(row().apply {
                    inset(10, 7)
                    put(art(r.icon, muted), dp(17), dp(17)); space(10)
                    grow(label(r.title, 14).apply {
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    })
                }.action(r.title, tap = r.open))
            }
        }
        grow(View(ctx))
        space(15)
        put(item(R.drawable.pad_ic_plug, CONNECT))
        put(item(R.drawable.pad_ic_settings, SETTINGS))
    }
    return scrolling(nav).apply { setBackgroundColor(side) }
}

private fun TabletViews.header(fresh: Boolean) = row().apply {
    setPadding(dp(if (narrow) 4 else pad - 12), dp(9), dp(if (narrow) 4 else pad - 10), dp(9))
    if (!host.focus && !host.selecting) put(icon(if (wide) R.drawable.pad_ic_panel else R.drawable.pad_ic_menu,
        if (!wide) "打开菜单" else if (rail) "展开侧栏" else "收起侧栏") { host.toggleMenu() }, dp(48))
    if (screen != HOME) put(icon(R.drawable.pad_ic_left, "返回") { host.back() }, dp(48))
    if (!narrow) space(9)
    val studyPage = study.page
    if (studyPage != null) {
        grow(label(studyPage.panel.title, if (narrow) 18 else 22, true))
        if (studyPage.panel == Panel.DIRECTORY && !narrow && host.preview != null)
            put(link("添加小节") { sectionForm(store.index()) }, WRAP)
        if (studyPage.panel == Panel.DIRECTORY && windowDp >= 450)
            put(link("本章评估") {
                val index = store.index()
                val section = index.lessons.find { it.id == studyPage.item }?.section ?: index.current(host.pageNumber)?.id
                study.open(StudyPage(Panel.OVERVIEW, section.orEmpty()))
            }, WRAP)
        put(link("回到当前") { study.close(all = true) }, WRAP)
        return@apply
    }
    val welcome = screen == HOME && !fresh && !narrow
    grow(label(if (welcome) "今天想学什么？" else screen.title,
        if (windowDp < 420) 17 else if (narrow) 20 else if (welcome) 29 else 23, true))
    if (screen == HISTORY) put(link("全部笔记") { study.open(StudyPage(Panel.NOTES)) }, WRAP)
    if (screen == TALK) {
        val note = study.tab == StudyTab.NOTE
        put(link(if (note) "返回对话" else "会话笔记") {
            study.showTab(if (note) StudyTab.LESSON else StudyTab.NOTE)
        }, WRAP)
    }
    if (screen == HOME) {
        val state = if (host.target == null) "未配置" else "已配置"
        val color = if (host.target == null) muted else leaf
        put(row().apply {
            inset(12, 5)
            if (windowDp >= 480) { put(art(R.drawable.pad_ic_plug, color), dp(18), dp(18)); space(7) }
            put(label(state, 14, color = color), WRAP)
        }.action(state, if (host.target == null) soft else tone("#EAF6F0","#23332E"), 28) {
            host.go(CONNECT)
        }, WRAP)
        if (!narrow) space(7)
    }
    if (reading) {
        fun tool(image: Int, title: String, tap: () -> Unit) {
            if (windowDp < 540 || ctx.resources.configuration.fontScale > 1.35f) {
                put(icon(image, title, soft, tap = tap), dp(48))
            } else put(button(title, false, image, tap), WRAP)
        }
        val pdf = screen == BOOK
        if (host.selecting) {
            tool(R.drawable.pad_ic_close, "退出框选") { host.back() }
        } else {
            if (pdf && host.preview != null && !host.loading && !host.sending) {
                if (!host.focus) {
                    tool(R.drawable.pad_ic_menu, "目录") { study.open(StudyPage(Panel.DIRECTORY)) }
                    space(5)
                }
                tool(R.drawable.pad_ic_scan, "框选") { host.startSelection() }
                space(7)
            }
            if (pdf) tool(R.drawable.pad_ic_file, "打开 PDF") { host.pick(true) }
            else tool(R.drawable.pad_ic_camera, "重新拍照") { host.camera() }
            if (!narrow) {
                space(5)
                put(icon(if (host.focus) R.drawable.pad_ic_restore else R.drawable.pad_ic_focus,
                    if (!host.focus) "专注阅读" else if (pdf) "恢复讲解" else "恢复提示") { host.toggleFocus() }, dp(48))
            }
        }
    } else if (windowDp >= 385 || screen != HOME) {
        put(icon(if (dark) R.drawable.pad_ic_sun else R.drawable.pad_ic_moon,
            if (dark) "切换到浅色" else "切换到深色") { host.toggleTheme() }, dp(48))
    }
}

private fun TabletViews.home(body: LinearLayout, fresh: Boolean) = with(body) {
    fun tile(pdf: Boolean): View {
        val title = if (fresh) {
            if (pdf) "打开 PDF" else "拍一道题"
        } else if (pdf) "学教材" else "拍题提示"
        val subtitle = if (fresh) {
            if (pdf) "从文件中选择教材" else "拍照或从相册选择"
        } else if (pdf) "打开或继续阅读 PDF" else "按步骤检查解法"
        val roomy = windowDp >= 760 && ctx.resources.configuration.fontScale <= 1.3f
        return row().apply {
            orientation = if (roomy) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            inset(if (roomy) 20 else 12, if (roomy) 18 else 10)
            val heading = column().apply {
                put(label(title, if (roomy) 23 else 18, true,
                    if (!pdf) tone("#974619","#F7BB87") else if (fresh) leaf else ink))
                put(label(subtitle, if (roomy) 15 else 14, color = muted), top = 5)
            }
            if (roomy) grow(heading) else put(heading)
            val image = art(if (pdf) R.drawable.pad_art_book else R.drawable.pad_art_photo)
            if (roomy) put(image, 0, dp(112), .80f) else put(image, MATCH, dp(78))
        }.action(title, if (pdf) tone("#F2F8F5","#23332E") else tone("#FDF6EF","#362E27"), 22,
            if (pdf) tone("#E2EEE7","#334942") else tone("#F7EADF","#493B32")) {
            host.go(if (pdf) BOOK else PHOTO)
        }
    }

    if (fresh) {
        gravity = Gravity.CENTER_VERTICAL
        put(label("今天想学什么？", if (narrow) 24 else 30, true).apply { gravity = Gravity.CENTER })
        put(label("选择一本教材、拍一道题，或直接在下方输入问题。", 16, color = muted).apply {
            gravity = Gravity.CENTER
        }, top = 13)
        space(32)
    }
    put(row().apply {
        if (windowDp < 400) {
            orientation = LinearLayout.VERTICAL
            put(tile(true)); space(12); put(tile(false))
        } else {
            grow(tile(true)); space(if (narrow) 12 else 20); grow(tile(false))
        }
    })
    if (fresh) return@with

    val resume = host.book.lastMaterial()?.let { if (it == Task.PAGE) "book." + host.book.page else "photo.current" }
    if (resume != null) host.recentItem(resume)?.let { saved ->
        val pdf = saved.task == Task.PAGE
        val caption = if (pdf) "继续阅读" else "继续拍题"
        val stacked = windowDp < 480 || ctx.resources.configuration.fontScale > 1.45f
        put(row().apply {
            inset(if (stacked) 12 else 18, 15)
            if (!stacked) {
                put(art(saved.icon, leaf).apply {
                    background = shape(soft, 9)
                    inset(12, 12)
                }, dp(56), dp(72))
                space(16)
            }
            val content = column().apply {
                put(label("继续学习", 14, true, leaf))
                put(label(saved.title, 19, true).apply {
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                }, top = 5)
                put(label(saved.detail, 14, color = muted), top = 4)
            }
            if (stacked) {
                orientation = LinearLayout.VERTICAL
                put(content); space(14)
            } else {
                grow(content); space(14)
            }
            put(label(caption, 15, true, bg).apply {
                gravity = Gravity.CENTER
                background = shape(ink, 28)
                inset(19, 10)
                minimumHeight = dp(48)
            }, if (stacked) MATCH else WRAP)
        }.action(caption, bg, 19, line, saved.open), top = 22)
    }

    val others = host.recent(limit = 3, excluding = resume)
    if (others.isEmpty()) return@with
    space(if (narrow) 16 else 24)
    put(row().apply {
        grow(label("最近对话", 20, true))
        put(row().apply {
            inset(8, 1); put(label("全部", 15, color = muted), WRAP)
            space(5); put(art(R.drawable.pad_ic_next, muted), dp(17), dp(17))
        }.action("全部对话") { host.go(HISTORY) }, WRAP)
    })
    others.forEachIndexed { index, saved ->
        if (index > 0) divider()
        put(entry(saved.title, saved.icon, saved.detail, tap = saved.open))
    }
}
