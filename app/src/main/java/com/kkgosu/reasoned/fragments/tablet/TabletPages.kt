package com.kkgosu.reasoned.fragments.tablet

import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import com.kkgosu.reasoned.fragments.tablet.Screen.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal class Recent(
    val title: String, val icon: Int, val detail: String, val task: Task?,
    val updatedAt: Long, val terms: List<String>, val open: () -> Unit
)

internal fun TabletFragment.recentItem(id: String): Recent? {
    val page = if (id.startsWith("book.")) id.removePrefix("book.").toIntOrNull() else null
    val material = when {
        page != null && page > 0 -> Task.PAGE
        id == "photo.current" -> Task.HINT
        id.startsWith("chat.") -> null
        else -> return null
    }
    if (material != null && book.file(material) == null) return null
    val text = book.load(id)
    val name = material?.let { book.name(it) }.orEmpty()
    val questions = text.turns.map { it.first }
    val first = questions.firstOrNull()?.trim()?.lineSequence()?.firstOrNull().orEmpty()
    val title = first.ifBlank { name }.ifBlank {
        when (material) {
            Task.PAGE -> "我的教材"
            Task.HINT -> "我的题图"
            null -> "未发送的问题"
        }
    }
    val icon = when (material) {
        Task.PAGE -> R.drawable.pad_ic_file
        Task.HINT -> R.drawable.pad_ic_camera
        null -> R.drawable.pad_ic_chat
    }
    val info = if (page != null) {
        val pdf = "PDF 第 $page 页"
        book.printed(page)?.let { "书页 $it  ·  $pdf" } ?: pdf
    } else if (material == Task.HINT) {
        when (book.level) {
            1 -> "一级提示"
            2 -> "二级提示"
            3 -> "三级提示"
            else -> "拍题提示"
        }
    } else "对话"
    val detail = if (text.draft.isBlank()) info else "$info  ·  有未发送的问题"
    return Recent(title, icon, detail, material, book.updatedAt(id), questions + name + text.draft) {
        when {
            page != null -> openBookPage(page)
            material == Task.HINT -> go(PHOTO)
            else -> go(TALK, id)
        }
    }
}

internal fun TabletFragment.recent(limit: Int = 40, excluding: String? = null): List<Recent> =
    book.recent().asSequence().filter { it != excluding }.mapNotNull { recentItem(it) }.take(limit).toList()

// Keep the editor alive while filtering. Rebuilding the whole workspace interrupts Chinese IME composition.
internal fun TabletViews.history(): View = column().apply {
    inset(pad, 8)
    val records = host.recent()
    val results = column()
    val scrollingResults = scrolling(results)
    val search = EditText(ctx).apply {
        background = null
        hint = "搜索标题、文件名或已保存的问题"
        setHintTextColor(muted)
        setTextColor(ink)
        textSize = 16f
        minimumHeight = dp(48)
        inset(8, 6)
        setSingleLine()
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        filters = arrayOf(InputFilter.LengthFilter(180))
        setText(host.historyQuery)
        setSelection(length())
        setOnEditorActionListener { view, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) false else {
                ctx.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(view.windowToken, 0)
                true
            }
        }
    }
    val clear = icon(R.drawable.pad_ic_close, "清空关键词") { search.setText("") }
    put(row().apply {
        inset(12, 3)
        background = shape(soft, 28)
        put(art(R.drawable.ic_search, muted), dp(22), dp(22))
        grow(search)
        put(clear, dp(48))
    })
    val filters = listOf("全部", "教材", "拍题", "对话")
    val pills = filters.map { label(it, 15).apply { gravity = Gravity.CENTER } }
    put(row().apply {
        pills.forEachIndexed { i, pill ->
            if (i > 0) space(6)
            if (narrow) grow(pill) else put(pill, dp(96))
        }
    }, top = 12)
    space(8)
    grow(scrollingResults)

    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val rows = mutableMapOf<Recent, View>()
    fun update() {
        val query = host.historyQuery.trim()
        clear.visibility = if (host.historyQuery.isEmpty()) View.GONE else View.VISIBLE
        val matches = records.filter { item ->
            val kind = when (item.task) {
                Task.PAGE -> 1
                Task.HINT -> 2
                null -> 3
            }
            (host.historyFilter == 0 || kind == host.historyFilter) &&
                (query.isEmpty() || item.title.contains(query, true) ||
                    item.terms.any { it.contains(query, true) })
        }
        results.removeAllViews()
        if (matches.isEmpty()) {
            results.put(label(if (records.isEmpty()) "还没有对话" else "没有找到相关记录", 18, true), top = 20)
            if (records.isNotEmpty()) results.put(button("清空搜索") {
                host.historyFilter = 0
                search.setText("")
                pills.first().performClick()
            }, WRAP, top = 14)
        }
        var previous = ""
        for (item in matches) {
            val section = when (Instant.ofEpochMilli(item.updatedAt).atZone(zone).toLocalDate()) {
                today -> "今天"
                today.minusDays(1) -> "昨天"
                else -> "更早"
            }
            if (previous != section) results.put(label(section, 15, true, leaf), top = 16)
            else results.divider()
            previous = section
            results.put(rows.getOrPut(item) { entry(item.title, item.icon, item.detail, tap = item.open) })
        }
        results.put(row().apply {
            inset(15, 13)
            background = shape(tone("#EAF6F0","#23332E"), 14)
            put(art(R.drawable.pad_ic_shield, leaf), dp(20), dp(20)); space(8)
            grow(label("只搜索本机仍保留的内容，不会发送给模型。", 15, color = leaf))
        }, top = 18)
        results.space(16)
    }

    fun select(index: Int) {
        host.historyFilter = index
        pills.forEachIndexed { i, pill ->
            val active = i == index
            pill.isSelected = active
            pill.setTextColor(if (active) bg else ink)
            pill.action(filters[i], if (active) ink else bg, 25, if (active) null else line) {
                scrollingResults.scrollTo(0, 0)
                select(i)
            }
        }
        update()
    }
    select(host.historyFilter.coerceIn(filters.indices))
    scrollingResults.post {
        if (scrollingResults.isAttachedToWindow) {
            scrollingResults.scrollTo(0, host.historyScroll)
            scrollingResults.setOnScrollChangeListener { _, _, y, _, _ -> host.historyScroll = y }
        }
    }
    search.addTextChangedListener(object : TextWatcher {
        override fun afterTextChanged(value: Editable?) {
            host.historyQuery = value?.toString().orEmpty()
            scrollingResults.scrollTo(0, 0)
            update()
        }
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
    })
}

internal fun TabletViews.conversation(body: LinearLayout) = with(body) {
    if (screen == CHAT) {
        gravity = Gravity.CENTER
        put(label("你想弄清楚什么？", if (narrow) 24 else 30, true).apply { gravity = Gravity.CENTER })
        put(label("可以先写问题，也可以从一页教材开始。", 16, color = muted).apply {
            gravity = Gravity.CENTER
        }, top = 12)
        put(row().apply {
            val stacked = windowDp < 410 || ctx.resources.configuration.fontScale > 1.3f
            if (stacked) orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            put(button("打开 PDF", image = R.drawable.pad_ic_file) { host.pick(true) }, WRAP)
            space(12)
            put(button("拍一道题", image = R.drawable.pad_ic_camera) { host.choosePhoto() }, WRAP)
        }, top = 24)
    } else {
        transcript(body)
        put(button("新建对话", image = R.drawable.pad_ic_edit) { host.go(CHAT) }, WRAP, top = 22)
    }
}

private fun TabletViews.panels(body: LinearLayout, a: LinearLayout.() -> Unit, b: LinearLayout.() -> Unit) {
    if (windowDp < 820 || ctx.resources.configuration.fontScale > 1.35f) {
        body.a(); body.space(18); body.b()
    } else body.put(row().apply {
        gravity = Gravity.TOP
        grow(column().apply(a)); space(21); grow(column().apply(b))
    })
}

internal fun TabletViews.settings(body: LinearLayout) {
    panels(body, {
        group("学习与连接") {
            put(entry("连接与模型", R.drawable.pad_ic_plug, if (host.target == null) "未配置" else "已配置") {
                host.go(CONNECT)
            })
            divider()
            put(entry("学习偏好", R.drawable.pad_ic_sliders) {
                host.confirm("学习偏好", "拍题时每次只推进一级提示，追问不会升级。可以调整讲解与提示的字号，教材图片可单独缩放。",
                    if (textSize > 17) "切换到标准字号" else "切换到较大字号") { host.toggleText() }
            })
            divider()
            put(entry("学习验证", R.drawable.pad_ic_bulb) { host.openLegacy(false) })
        }
    }, {
        group("阅读与外观") {
            put(entry("外观", if (dark) R.drawable.pad_ic_moon else R.drawable.pad_ic_sun,
                if (!prefs.contains("dark")) "跟随系统" else if (dark) "深色" else "浅色") { host.toggleTheme() })
            divider()
            put(entry("阅读字号", R.drawable.pad_ic_type, if (textSize == 17) "标准" else "较大") { host.toggleText() })
            divider()
            val hasBook = host.book.file(Task.PAGE) != null
            put(entry(if (hasBook) "查看当前教材" else "打开 PDF", R.drawable.pad_ic_book) { host.go(BOOK) })
        }
    })
    body.put(label("本机记录与隐私", 19, true), top = 26)
    body.put(entry("关于与隐私", R.drawable.pad_ic_shield, com.kkgosu.reasoned.BuildConfig.VERSION_NAME) {
        host.note("StudySteps · " + com.kkgosu.reasoned.BuildConfig.VERSION_NAME,
            "这台平板只保留最近导入的一份教材和一张题图。替换材料会清除旧材料的问答和草稿。平板学习记录与原有课程分开保存。\n\n" +
                "确认后才会向所选服务发送问题和列出的材料及问答。教材最多附当前页图片，不发送整本 PDF。")
    }, top = 10)
    body.divider()
    val danger = tone("#984716","#F8BB8E")
    body.put(row().apply {
        inset(6, 12)
        put(art(R.drawable.pad_ic_close, danger), dp(23), dp(23)); space(14)
        grow(column().apply {
            put(label("清除平板学习记录", 16, true, danger))
            put(label("删除教材副本、题图、平板问答和草稿。", 14, color = muted), top = 5)
        })
        put(art(R.drawable.pad_ic_next, danger), dp(18), dp(18))
    }.action("清除平板学习记录") { host.clear() })
}

internal fun TabletViews.connection(body: LinearLayout) {
    val current = host.target
    if (current != null) {
        val provider = if (current.plan) "ChatGPT 订阅" else "自定义 API"
        val tested = host.testedAt
        val status = if (tested <= 0L) "已配置，尚未测试" else {
            val whenTested = Instant.ofEpochMilli(tested).atZone(ZoneId.systemDefault())
            "测试通过  ·  " + whenTested.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        }
        body.put(row().apply {
            background = shape(tone("#EAF6F0","#23332E"), 18)
            inset(18, 16)
            val info = column().apply {
                put(label("当前使用  ·  $provider", 17, true, leaf))
                put(label(current.model + "  ·  " + status, 15, color = muted), top = 5)
            }
            if (narrow || ctx.resources.configuration.fontScale > 1.35f) {
                orientation = LinearLayout.VERTICAL
                put(info); space(12)
            } else {
                grow(info); space(14)
            }
            if (host.sending) put(button("停止测试") { host.stopRequest() }, WRAP)
            else put(button("测试连接") { host.openLegacy(false) }, WRAP)
        })
        body.space(20)
    }
    panels(body, {
        group("ChatGPT 订阅") {
            put(label("在浏览器授权，返回后选择模型。可能消耗订阅额度或点数。", 16, color = muted))
            put(button(if (current?.plan == true) "管理订阅连接" else "连接订阅", true, R.drawable.pad_ic_plug) {
                host.setup("plan")
            }, top = 20)
        }
    }, {
        group("自定义 API") {
            put(label("填写服务地址，按需保存密钥。模型服务方可能收取费用。", 16, color = muted))
            put(button("配置 API", false, R.drawable.pad_ic_key) { host.setup("api") }, top = 20)
        }
    })
    if (current != null) {
        body.put(label("模型选择", 19, true), top = 26)
        body.put(entry(current.model, R.drawable.pad_ic_sliders, "当前使用") {
            host.setup(if (current.plan) "plan" else "api")
        }, top = 8)
        body.divider()
    }
    body.put(label("订阅额度和 API 费用分别计算。选好模型并确认后才切换，学习问题需返回原页发送。", 15, color = muted), top = 22)
}

// Old saved navigation stacks can still refer to GRAPH. New navigation opens the course graph directly.
internal fun TabletViews.graph(body: LinearLayout) {
    body.put(entry("我的知识图谱", R.drawable.pad_ic_graph, "查看已有知识点，或新建课程") {
        host.openLegacy(true)
    })
}
