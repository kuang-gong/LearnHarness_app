package com.kkgosu.reasoned.fragments.tablet

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT as MATCH
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.fragments.tablet.Screen.*

internal fun TabletViews.build(): View = FrameLayout(ctx).apply {
    setBackgroundColor(bg)
    val main = row()
    addView(main, FrameLayout.LayoutParams(MATCH, MATCH))
    if (wide) main.put(sidebar(rail), dp(if (rail) 78 else 236), MATCH)
    val desk = column()
    main.put(desk, 0, MATCH, 1f)
    desk.put(header())
    if (reading) desk.grow(workspace()) else {
        val body = column().apply {
            inset(pad, 8)
            when (screen) {
                HOME -> home(this)
                CHAT, TALK -> conversation(this)
                HISTORY -> history(this)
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
                    HOME -> "输入你的学习问题"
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
            put(art(id, ink), dp(23), dp(23))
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
        if (!compact) {
            space(11); divider(); space(5)
            put(row().apply {
                inset(11, 4)
                grow(label("最近对话", 14, false, muted))
                put(art(R.drawable.pad_ic_next, muted), dp(18), dp(18))
            }.action("最近对话") { host.go(HISTORY) })
            host.recent().take(2).forEach { r ->
                put(row().apply {
                    inset(10, 7)
                    put(art(r.icon, muted), dp(17), dp(17)); space(10)
                    grow(label(r.title, 14).apply {
                        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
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

private fun TabletViews.header() = row().apply {
    setPadding(dp(if (narrow) 4 else pad - 12), dp(9), dp(if (narrow) 4 else pad - 10), dp(9))
    put(icon(if (wide) R.drawable.pad_ic_panel else R.drawable.pad_ic_menu,
        if (!wide) "打开菜单" else if (rail) "展开侧栏" else "收起侧栏") { host.toggleMenu() }, dp(48))
    if (screen != HOME) put(icon(R.drawable.pad_ic_left, "返回") { host.back() }, dp(48))
    if (!narrow) space(9)
    grow(label(if (screen == HOME) "今天想学什么？" else screen.title,
        if (windowDp < 420) 17 else if (narrow) 20 else if (screen == HOME) 29 else 23, true))
    if (screen == HOME) {
        val state = if (host.target == null) "未配置" else "已配置"
        put(row().apply {
            inset(12, 5)
            if (windowDp >= 480) { put(art(R.drawable.pad_ic_plug, muted), dp(18), dp(18)); space(7) }
            put(label(state, 14, color = muted), WRAP)
        }.action(state, soft, 28) { host.go(CONNECT) }, WRAP)
        if (!narrow) space(7)
    }
    if (reading) {
        val pdf = screen == BOOK
        val action = if (pdf) "打开 PDF" else "拍照"
        put(row().apply {
            inset(12, 6)
            put(art(if (pdf) R.drawable.pad_ic_file else R.drawable.pad_ic_camera, ink), dp(20), dp(20))
            if (windowDp >= 460) { space(7); put(label(action, 15), WRAP) }
        }.action(action, soft, 24) { if (pdf) host.pick(true) else host.camera() }, WRAP)
        if (!narrow) {
            space(5)
            put(icon(if (host.focus) R.drawable.pad_ic_restore else R.drawable.pad_ic_focus,
                if (!host.focus) "专注阅读" else if (pdf) "恢复讲解" else "恢复提示") { host.toggleFocus() }, dp(48))
        }
    } else if (windowDp >= 385 || screen != HOME) {
        put(icon(if (dark) R.drawable.pad_ic_sun else R.drawable.pad_ic_moon,
            if (dark) "切换到浅色" else "切换到深色") { host.toggleTheme() }, dp(48))
    }
}

private fun TabletViews.home(body: LinearLayout) = with(body) {
    fun tile(pdf: Boolean) = row().apply {
        val roomy = windowDp >= 760
        orientation = if (roomy) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        inset(if (!roomy) 10 else 22, if (roomy) 18 else 10)
        minimumHeight = dp(if (roomy) 158 else 140)
        val heading = column().apply {
            put(label(if (pdf) "学教材" else "拍题提示", if (roomy) 24 else 18, true,
                if (pdf) ink else tone("#974619","#F7BB87")))
            put(label(if (pdf) "逐页讲解 PDF" else "按步骤检查解法", if (roomy) 15 else 13, color = muted), top = 5)
        }
        if (roomy) grow(heading) else put(heading)
        val image = art(if (pdf) R.drawable.pad_art_book else R.drawable.pad_art_photo)
        if (roomy) put(image, 0, dp(116), .88f) else put(image, MATCH, dp(78))
    }.action(if (pdf) "学教材" else "拍题提示",
        if (pdf) tone("#F2F8F5","#23332E") else tone("#FDF6EF","#362E27"), 24,
        if (pdf) tone("#E2EEE7","#334942") else tone("#F7EADF","#493B32")) {
        host.go(if (pdf) BOOK else PHOTO)
    }.apply { minimumHeight = dp(if (windowDp >= 760) 156 else 140) }

    put(row().apply {
        grow(tile(true)); space(if (narrow) 12 else 20); grow(tile(false))
    })
    space(if (narrow) 16 else 24)
    val recent = column().apply {
        put(row().apply {
            grow(label("最近对话", 20, true))
            put(row().apply {
                inset(8, 1); put(label("全部", 15, color = muted), WRAP)
                space(5); put(art(R.drawable.pad_ic_next, muted), dp(17), dp(17))
            }.action("全部对话") { host.go(HISTORY) }, WRAP)
        })
        host.recent().take(3).forEachIndexed { i, r ->
            if (i > 0) divider()
            put(entry(r.title, r.icon, end = if (i == 0) "继续" else "", tap = r.open))
        }
    }
    val sample = column().apply {
        inset(22, 16)
        put(row().apply {
            put(art(R.drawable.pad_ic_sparkles, leaf), dp(21), dp(21)); space(8)
            put(label("离线示例", 15, false, muted))
        })
        put(label("斜面上的滑块", 21, true), top = 9)
        put(art(R.drawable.pad_art_slope), MATCH, dp(134), top = 6)
        put(row().apply {
            grow(label("试读教材", 15))
            put(art(R.drawable.pad_ic_right, ink), dp(21), dp(21))
        }, top = 8)
    }.action("试读教材", bg, 22, line) { host.sample() }
    if (narrow) {
        put(recent);space(12);put(sample)
    } else put(row().apply {
        gravity = Gravity.TOP
        grow(recent, 1.34f); space(27); grow(sample)
    })
}
