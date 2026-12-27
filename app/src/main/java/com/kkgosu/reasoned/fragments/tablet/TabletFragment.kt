package com.kkgosu.reasoned.fragments.tablet

import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RectF
import android.provider.OpenableColumns
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.Toast
import com.kkgosu.reasoned.MainActivity
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.ReasonedApplication
import com.kkgosu.reasoned.api.ProviderFailure
import com.kkgosu.reasoned.controllers.ProbeTarget
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import com.kkgosu.reasoned.controllers.TabletQuestion
import com.kkgosu.reasoned.fragments.HomeFragment
import com.kkgosu.reasoned.fragments.ProviderSettingsFragment
import com.kkgosu.reasoned.fragments.tablet.Screen.*
import com.kkgosu.reasoned.storage.ProbeMedia
import com.kkgosu.reasoned.ui.text.runtimeError
import java.io.File
import kotlinx.coroutines.*
import me.grishka.appkit.Nav
import me.grishka.appkit.fragments.AppKitFragment
import me.grishka.appkit.views.FragmentRootLinearLayout

class TabletFragment : AppKitFragment() {
    private val app get() = activity.application as ReasonedApplication
    internal lateinit var book: TabletNotebook
    internal var screen = HOME
    internal var collapsed = false
    internal var drawer = false
    internal var focus = false
    internal var answer = false
    internal var target: ProbeTarget? = null
    internal var thread = ThreadText()
    internal var preview: ProbeMedia.Preview? = null
    internal var sending = false
    internal var loading = false
    private lateinit var picker: TabletPicker
    internal lateinit var scope: CoroutineScope
    internal lateinit var study: TabletStudy
    internal fun rootFrame() = root?.getChildAt(0) as? android.widget.FrameLayout
    private var root: FragmentRootLinearLayout? = null
    private var dialog: AlertDialog? = null
    private var attachments: PopupWindow? = null
    private var request: Job? = null
    private var preparingRegion = false
    private var prepare: Job? = null
    private var connection: Job? = null
    private var backRegistered = false
    // On API 33+ the system can dispatch directly to a restored background fragment.
    // Let AppKit resolve the visible course/settings stack before touching the workspace.
    private val onBack = Runnable {
        if (isVisible) back() else activity?.onBackPressed()
    }
    private val trail = mutableListOf<String>()
    private var chat = ""
    internal var historyQuery = ""
    internal var historyFilter = 0
    internal var historyScroll = 0
    internal var testedAt = 0L
    internal var returnToStudy = false
    internal var selecting = false
    internal var selectingBox: RectF? = null
    internal var selection: RectF? = null
        private set
    internal var textOnly = false
        private set
    internal var currentId = ""
        private set

    internal val dark: Boolean get() = book.prefs.getBoolean("dark",
        resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
    internal val background: Int get() = if (dark) Color.rgb(32, 32, 32) else Color.WHITE
    internal val task get() = if (screen == PHOTO) Task.HINT else Task.PAGE
    internal var hintLevel: Int
        get() = book.level
        private set(value) { book.level = value }
    internal val pageNumber get() = book.page
    internal val pageCount get() = preview?.pages ?: 1

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        book = TabletNotebook(inflater.context)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        study = TabletStudy(this)
        picker = TabletPicker(this, ::importFile) { toast(getString(it)) }
        picker.restore(saved)
        if (saved != null) {
            study.restore(saved)
            screen = Screen.valueOf(saved.getString("tab", HOME.name))
            collapsed = saved.getBoolean("rail")
            historyQuery = saved.getString("search", "")
            historyScroll = saved.getInt("scroll")
            historyFilter = saved.getInt("filter")
            selecting = saved.getBoolean("selecting")
            selectingBox = saved.getFloatArray("box")?.let { RectF(it[0], it[1], it[2], it[3]) }
            answer = saved.getBoolean("answer")
            focus = saved.getBoolean("focus")
            chat = saved.getString("chat", "")
            trail.clear()
            saved.getStringArrayList("trail")?.let { trail.addAll(it) }
        }
        if ((isReading() && book.file(task) == null) || (screen == TALK && !chat.startsWith("chat."))) {
            screen = HOME
            trail.clear()
            selecting = false
            focus = false
        }
        if (resources.configuration.screenWidthDp < 650) focus = false
        restoreThread()
        val view = FragmentRootLinearLayout(inflater.context).apply { orientation = LinearLayout.VERTICAL }
        root = view
        if (isReading()) preparePage(if (screen == BOOK) book.page else 1)
        else render()
        if (study.page?.panel == Panel.PAPER) study.reload()
        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // AppKit first applies the phone theme here, including when Android restores a window.
        setStatusBarColor(background)
        setNavigationBarColor(background)
    }

    override fun wantsLightStatusBar() = ::book.isInitialized && !dark
    override fun wantsLightNavigationBar() = wantsLightStatusBar()

    private fun isReading() = screen == BOOK || screen == PHOTO

    private fun restoreThread() {
        currentId = when (screen) {
            HOME, CHAT -> "new"
            TALK -> chat
            BOOK -> "book.$pageNumber"
            PHOTO -> "photo.current"
            else -> ""
        }
        thread = book.load(currentId)
        val region = if (screen == BOOK) book.prefs.getString("$currentId.region", null) else null
        selection = region?.let { parseRegion(it) }
        textOnly = region != null && selection == null
    }

    internal fun saveDraft() {
        if (currentId.isNotEmpty() && ::book.isInitialized) book.draft(currentId, thread.draft)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        saveDraft()
        out.putString("tab", screen.name)
        out.putBoolean("rail", collapsed)
        out.putString("search", historyQuery)
        out.putInt("filter", historyFilter)
        out.putInt("scroll", historyScroll)
        out.putBoolean("selecting", selecting)
        selectingBox?.let { out.putFloatArray("box", floatArrayOf(it.left, it.top, it.right, it.bottom)) }
        out.putBoolean("focus", focus)
        out.putBoolean("answer", answer)
        out.putString("chat", chat)
        out.putStringArrayList("trail", ArrayList(trail))
        picker.save(out)
        study.save(out)
    }

    internal fun controls() = with(resources.configuration) {
        TabletViews(this@TabletFragment, screenWidthDp, screenHeightDp)
    }

    internal fun render() {
        val frame = root ?: return
        attachments?.dismiss()
        val ui = controls()
        if (ui.narrow) focus = false
        if (ui.wide) drawer = false
        frame.setBackgroundColor(ui.bg)
        frame.setStatusBarColor(ui.bg)
        frame.setNavigationBarColor(ui.bg)
        study.message = null
        frame.removeAllViews()
        frame.addView(ui.build(), LinearLayout.LayoutParams(-1, -1))
        val handle = study.page != null || screen != HOME || drawer || focus || sending || trail.isNotEmpty()
        if (handle != backRegistered) {
            if (handle) addBackCallback(onBack) else removeBackCallback(onBack)
            backRegistered = handle
        }
    }

    internal fun hideKeyboard() {
        val frame = root ?: return
        activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(frame.windowToken, 0)
    }

    internal fun choosePhoto() {
        if (loading || sending) return
        hideKeyboard()
        showDialog(dialogBuilder().setTitle("选择题图")
            .setItems(arrayOf("拍照", "从相册选择")) { _, which ->
                if (which == 0) camera() else pick(false)
            }.setNegativeButton("取消", null))
    }

    private fun pushCurrent() {
        trail += listOf(screen.name, chat, answer.toString(), focus.toString()).joinToString("|")
        if (trail.size > 24) trail.removeAt(0)
    }

    internal fun openBookPage(n: Int) {
        if (n <= 0 || loading || sending) return
        if (screen == BOOK && study.page == null) { if (drawer) toggleMenu(); page(n); return }
        go(BOOK, requestedPage = n)
    }

    internal fun go(next: Screen, conversation: String = "", push: Boolean = true, requestedPage: Int? = null) {
        if (sending || loading) { toast("请等待当前操作完成，或先将其停止。"); return }
        if (study.pendingIndex != null) { toast("请先保存目录，或返回放弃调整"); return }
        if (!study.finishEdits()) return
        saveDraft()
        hideKeyboard()
        if (drawer) { drawer = false; render() }
        if (next == GRAPH) { openLegacy(true); return }
        if (next == BOOK && book.file(Task.PAGE) == null) { pick(true); return }
        if (next == PHOTO && book.file(Task.HINT) == null) { choosePhoto(); return }
        if (push && next != HOME && (screen != next || (next == TALK && chat != conversation))) pushCurrent()
        if (next == HOME) trail.clear()
        if (next == HISTORY && push && screen != HISTORY) {
            historyQuery = ""; historyFilter = 0; historyScroll = 0
        }
        focus = false
        answer = false
        selecting = false
        selectingBox = null
        study.reset()
        screen = next
        chat = conversation
        collapsed = isReading()
        preview = null
        restoreThread()
        if (isReading()) preparePage(if (next == BOOK) requestedPage ?: book.page else 1)
        else render()
    }

    internal fun back() {
        when {
            drawer -> toggleMenu()
            study.page != null -> study.close()
            sending -> stopRequest()
            loading -> { prepare?.cancel(); loading = false; go(HOME) }
            selecting -> { selecting = false; selectingBox = null; render() }
            focus -> toggleFocus()
            study.tab != StudyTab.LESSON -> study.showTab(StudyTab.LESSON)
            trail.isNotEmpty() -> {
                val parts = trail.removeAt(trail.lastIndex).split('|')
                go(Screen.valueOf(parts[0]), parts[1], push = false)
                answer = parts.getOrNull(2).toBoolean()
                focus = parts.getOrNull(3).toBoolean()
                render()
            }
            else -> go(HOME)
        }
    }

    internal fun toggleMenu() {
        if (resources.configuration.let { it.screenWidthDp >= 960 && it.screenWidthDp > it.screenHeightDp })
            collapsed = !collapsed else drawer = !drawer
        hideKeyboard()
        render()
    }

    internal fun toggleFocus() { if (study.finishEdits()) { focus = !focus; render() } }
    internal fun showAnswer(value: Boolean) { answer = value; hideKeyboard(); render() }
    internal fun toggleTheme() {
        book.prefs.edit().putBoolean("dark", !dark).apply()
        render()
        (activity as MainActivity).tabletChrome(background)
        (activity as MainActivity).invalidateSystemBarColors(this)
    }
    internal fun toggleText() {
        book.prefs.edit().putBoolean("large", !book.prefs.getBoolean("large", false)).apply()
        render()
    }

    internal fun page(n: Int) {
        if (sending || loading || selecting || n !in 1..pageCount || n == pageNumber) return
        if (!study.finishEdits()) return
        saveDraft()
        preparePage(n)
    }

    internal fun selectRegion(rect: RectF?) {
        if (loading || sending || screen != BOOK) return
        selection = rect?.let { RectF(it) }
        textOnly = rect == null
        val region = rect?.let { listOf(it.left, it.top, it.right, it.bottom).joinToString(",") } ?: "text"
        book.prefs.edit().putString("$currentId.region", region).apply()
        selecting = false
        selectingBox = null
        focus = false
        study.tab = StudyTab.LESSON
        answer = true
        saveDraft()
        render()
    }

    internal fun useFullPage() {
        if (loading || sending) return
        book.prefs.edit().remove("$currentId.region").apply()
        selection = null
        textOnly = false
        render()
    }

    internal fun attach(anchor: ImageView) {
        if (sending || loading) return
        hideKeyboard()
        attachments?.dismiss()
        attachments = controls().attachments(anchor)
    }
    internal fun pick(pdf: Boolean) {
        if (!sending && !loading && study.finishEdits()) {
            saveDraft()
            picker.pick(if (pdf) Task.PAGE else Task.HINT)
        }
    }
    internal fun camera() { if (!sending && !loading && study.finishEdits()) picker.takePhoto() }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (!exportResult(requestCode, resultCode, data)) picker.result(requestCode, resultCode, data)
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        picker.permission(code, results)
    }

    private fun importFile(mode: Task, uri: Uri, capture: File?) {
        // A restored page may still be decoding when the system picker returns.
        if (sending) { capture?.delete(); return }
        preparePage(1, mode, uri, capture)
    }

    private fun preparePage(n: Int, mode: Task = task, uri: Uri? = null, capture: File? = null) {
        // Also used by the initial view restoration. Do not cancel an import until the
        // replacement has been decoded and explicitly accepted.
        prepare?.cancel()
        saveDraft()
        val media = ProbeMedia(app)
        val library = book
        val source = library.file(mode)
        val resolver = app.contentResolver
        loading = true
        render()
        prepare = scope.launch {
            var staged: File? = null
            var name: String? = null
            try {
                val result = withContext(Dispatchers.IO) {
                    val file = if (uri != null) {
                        if (capture == null) name = runCatching {
                            val column = OpenableColumns.DISPLAY_NAME
                            resolver.query(uri, arrayOf(column), null, null, null)?.use {
                                if (it.moveToFirst()) it.getString(0)?.substringAfterLast('/')
                                    ?.filterNot(Char::isISOControl)?.take(120) else null
                            }
                        }.getOrNull()
                        library.staging().also { staged = it; media.importTo(uri, it) }
                    } else requireNotNull(source)
                    media.tabletPage(mode, file, n)
                }
                loading = false
                if (uri == null) {
                    displayPage(result, mode, n)
                } else {
                    render()
                    val file = requireNotNull(staged)
                    previewImport(file, name, mode, result)
                    staged = null // Dialog now owns the file until confirmation or cancellation.
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                loading = false
                toast(if (mode == Task.PAGE) "无法读取教材。请使用未加密、25 MiB 以内且不超过 2000 页的 PDF。"
                    else getString(R.string.probe_bad_photo))
                if (uri != null) restoreAfterImport()
                else if (preview == null && isReading()) back() else render()
            } finally {
                staged?.delete()
                capture?.delete()
            }
        }
    }

    private fun restoreAfterImport() {
        if (preview == null && isReading() && !loading && root != null && isResumed) {
            preparePage(if (screen == BOOK) book.page else 1)
        } else render()
    }

    private fun displayPage(result: ProbeMedia.Preview, mode: Task, n: Int) {
        if (mode == Task.PAGE && n != book.page) {
            study.chapter = ""; study.assessmentScroll = 0; study.coverageFilter = 0
        }
        if (preview != null || mode != Task.PAGE) {
            selecting = false
            selectingBox = null
        }
        preview = result
        if (mode == Task.PAGE) book.page = n
        book.opened(mode)
        restoreThread()
        render()
    }

    private fun previewImport(file: File, name: String?, mode: Task, result: ProbeMedia.Preview) {
        val material = if (mode == Task.PAGE) "教材" else "题图"
        val old = book.file(mode)
        val previous = old != null
        val carry = if (screen == HOME || screen == CHAT) thread.draft else ""
        val destination = if (mode == Task.PAGE) BOOK else PHOTO
        val owner = book.ownerFor(if (mode == Task.PAGE) "book.1" else "photo.current")
        val saved = owner?.let { book.readNote(it) }
        val prefix = if (mode == Task.PAGE) "book." else "photo."
        val keys = book.prefs.all.keys.filter { it.startsWith(prefix) }
        val turns = keys.filter { it.endsWith(".turns") }.sumOf { book.load(it.removeSuffix(".turns")).turns.size }
        val drafts = keys.count { it.endsWith(".draft") } +
            keys.filter { it.startsWith("book.practice.") }.map { it.substringBeforeLast('.') }.distinct().size
        val warning = if (previous) "旧$material   ·   ${book.name(mode) ?: "本机副本"}\n" +
            "将移除旧副本、$turns 轮问答和 $drafts 条草稿。原文件不受影响。"
            else "将${material}保存在本机，不会自动发送。"
        val keep = android.widget.CheckBox(activity).apply {
            text = "保留为独立笔记"; isChecked = true; setTextColor(controls().ink)
            minimumHeight = controls().dp(48)
        }
        val panel = with(controls()) {
            scrolling(column().apply {
                inset(22, 10)
                put(ImageView(ctx).apply {
                    contentDescription = "新${material}预览"
                    setImageBitmap(result.bitmap)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, h = dp(if (saved == null) 160 else 112))
                if (!name.isNullOrBlank()) put(label(name, 15, true), top = 10)
                put(label(warning, 16), top = 10)
                if (previous && mode == Task.PAGE) {
                    val index = book.index()
                    put(label("将移除 ${index.sections.size} 个小节、${index.lessons.size} 条目录记录和 ${book.evidence().records.size} 份作答记录。", 15, color = muted), top = 7)
                }
                if (saved != null) {
                    put(keep, top = 8)
                    put(label("1 份笔记 · ${saved.quotes.size} 段摘录。保留文字和来源说明，原文入口将失效。", 15, color = muted))
                    put(link("先导出笔记，稍后再选择文件") { exportNote(saved) })
                }
                if (carry.isNotBlank()) put(label("将带入当前未发送的问题。", 15, color = leaf), top = 8)
            })
        }
        fun abort() { file.delete(); if (isResumed) restoreAfterImport() }
        fun accept() {
            if (!study.finishEdits()) { abort(); return }
            saveDraft()
            try {
                book.replace(mode, file, name, keep.isChecked, saved?.revision.orEmpty(), old?.name.orEmpty())
            } catch (e: Exception) {
                abort()
                toast(if (e is ChangedRecord) "材料或笔记已有更新，请重新核对。" else "保存未完成，已停止替换。")
                return
            }
            if (screen != destination) pushCurrent()
            study.reset()
            screen = destination
            if (carry.isNotBlank()) {
                book.draft(if (mode == Task.PAGE) "book.1" else "photo.current", carry)
                book.draft("new", "")
            }
            collapsed = true
            answer = carry.isNotBlank()
            focus = false
            selecting = false
            selectingBox = null
            displayPage(result, mode, 1)
        }
        val prompt = showDialog(dialogBuilder().setTitle("使用新$material").setView(panel)
            .setNegativeButton("取消") { _, _ -> abort() }
            .setOnCancelListener { abort() }
            .setPositiveButton(if (saved == null) "使用$material" else "替换并保留笔记") { d, _ ->
                d.dismiss()
                if (saved == null || keep.isChecked) accept()
                else confirm("替换并删除笔记？", "将同时删除 1 份笔记和 ${saved.quotes.size} 段摘录，无法恢复。",
                    "确认删除", cancel = ::abort) { accept() }
            })
        keep.setOnCheckedChangeListener { _, checked ->
            prompt.getButton(AlertDialog.BUTTON_POSITIVE).text = if (checked) "替换并保留笔记" else "替换并删除笔记"
        }
    }

    internal fun dialogBuilder() = AlertDialog.Builder(activity, if (dark)
        android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)

    internal fun showDialog(builder: AlertDialog.Builder, expand: Boolean = false): AlertDialog {
        dialog?.takeIf { it.isShowing }?.cancel()
        val next = builder.create()
        dialog = next
        next.setOnDismissListener { if (dialog === it) dialog = null }
        next.show()
        controls().styleDialog(next)
        if (expand) next.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        return next
    }

    internal fun confirm(title: String, message: String, yes: String, no: String = "取消",
                         cancel: (() -> Unit)? = null, ok: () -> Unit) {
        showDialog(dialogBuilder().setTitle(title).setMessage(message)
            .setNegativeButton(no) { _, _ -> cancel?.invoke() }
            .setOnCancelListener { cancel?.invoke() }
            .setPositiveButton(yes) { _, _ -> ok() })
    }
    internal fun note(title: String, text: String) {
        showDialog(dialogBuilder().setTitle(title).setMessage(text).setPositiveButton("知道了", null))
    }
    internal fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
    internal fun setup(route: String) {
        if (sending || loading) return
        saveDraft()
        Nav.go(activity, ProviderSettingsFragment::class.java, Bundle().apply {
            putBoolean("probe", true); putString("tabletRoute", route)
        })
    }
    internal fun openLegacy(graph: Boolean) {
        saveDraft()
        if (!loading && !sending) {
            if (graph) Nav.go(activity, HomeFragment::class.java, Bundle()) else testConnection()
        }
    }
    internal fun clear() {
        val notes = book.notes()
        val independent = notes.count { it.independent }
        val include = android.widget.CheckBox(activity).apply {
            text = context.getString(R.string.tablet_delete_independent_notes, independent)
            setTextColor(controls().ink)
            minimumHeight = controls().dp(48)
        }
        val panel = with(controls()) {
            scrolling(column().apply {
                inset(22, 8)
                put(label("将删除导入的教材、题图、平板问答、草稿、章节目录、作答记录及 ${notes.size - independent} 份会话笔记。清除后无法恢复。"))
                if (independent > 0) put(include, top = 8)
                put(label("保留模型配置、显示偏好和原有课程。", 15, color = muted), top = 10)
            })
        }
        showDialog(dialogBuilder().setTitle("清除这台平板的学习记录？").setView(panel)
            .setNegativeButton("取消", null).setPositiveButton("确认清除") { _, _ ->
                try { book.clear(include.isChecked) }
                catch (_: Exception) { toast("未能清除，请检查存储空间"); return@setPositiveButton }
                currentId = ""
                historyQuery = ""
                historyScroll = 0
                historyFilter = 0
                study.reset()
                go(HOME)
            })
    }

    internal fun hint(value: Int) {
        if (loading || sending || value !in 0..3 || screen != PHOTO) return
        if (value > hintLevel && book.prefs.getString("photo.hint.$value", null) == null) {
            if (value == hintLevel + 1) ask("请给出第 $value 级提示，帮助我核对图中的尝试。", value)
            return
        }
        if (value == 0 && hintLevel == 3) {
            confirm("重新练习这道题？", "将清除已获取的三级提示，保留题图和问答。再次获取可能产生费用。", "重新练习") {
                book.prefs.edit().also { edit ->
                    for (step in 1..3) edit.remove("photo.hint.$step").remove("photo.hintStamp.$step")
                }.apply()
                hintLevel = 0
                render()
            }
            return
        }
        hintLevel = value
        render()
    }

    internal fun send() = ask(thread.draft.trim())

    private fun testConnection() {
        if (sending || loading) return
        val remote = target ?: run { go(CONNECT); toast("请先选择连接和模型"); return }
        val prompt = "请只回复“连接成功”。"
        val source = if (remote.plan) "ChatGPT 订阅" else "自定义 API"
        val cost = if (remote.plan) "可能消耗订阅额度或点数。" else "可能产生 API 费用。"
        confirm("测试连接", "$source · ${remote.destination}\n模型　${remote.model}\n\n仅发送文字「$prompt」，不附带材料和对话。$cost", "开始测试") {
            testedAt = 0L
            sending = true
            render()
            request = scope.launch {
                try {
                    remote.ask(app, TabletQuestion(prompt, emptyList(), null, -1))
                    ensureActive()
                    testedAt = System.currentTimeMillis()
                    note("连接测试通过", "已收到完整文字回复。图片能力需在实际学习中另行验证。")
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    note("测试未完成", "请检查网络、服务及模型设置。重试可能再次产生费用。")
                } finally {
                    if (isActive) { sending = false; render() }
                }
            }
        }
    }

    internal fun ask(prompt: String, hint: Int? = null, explain: Boolean = false) {
        if (prompt.isBlank() || sending || loading) return
        val remote = target
        if (remote == null) {
            confirm("连接模型后发送", "请选择 ChatGPT 订阅或自定义 API 并设置模型。草稿会保留，返回后再确认发送。",
                "去连接", "继续编辑") { go(CONNECT) }
            return
        }
        val box = selection?.let { RectF(it) }
        val source = if (isReading() && !textOnly) preview ?: run { toast("请先选择可读取的材料"); return } else null
        val level = if (screen == PHOTO) hint ?: hintLevel else -1
        saveDraft()
        if (box != null) {
            if (source == null || hint != null) return
            loading = true
            preparingRegion = true
            prepare = scope.launch {
                try {
                    val question = withContext(Dispatchers.Default) { source.regionQuestion(prompt, box) }
                    ensureActive()
                    loading = false
                    if (thread.draft.trim() != prompt) {
                        toast("问题已修改，请重新确认发送。")
                        return@launch
                    }
                    sendConfirmed(remote, question, source.bitmap.region(box), hint, explain)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    loading = false
                    note("未能生成选区图片", "请放大后重新框选。未发送整页或问题。")
                } finally { preparingRegion = false }
            }
        } else {
            val history = if (textOnly) emptyList() else thread.turns.takeLast(TabletQuestion.MAX_TURNS)
            val question = TabletQuestion(prompt, history, source?.input, level)
            sendConfirmed(remote, question, source?.bitmap, hint, explain)
        }
    }

    private fun sendConfirmed(remote: ProbeTarget, question: TabletQuestion, image: android.graphics.Bitmap?,
                              hint: Int?, explain: Boolean) {
        val prompt = question.prompt
        val source = if (remote.plan) "ChatGPT 订阅" else "自定义 API"
        val cost = if (remote.plan) "可能消耗 ChatGPT 订阅额度或点数。" else "可能产生 API 费用。"
        confirmQuestion(question, "$source · ${remote.destination}\n模型　${remote.model}", cost, image) {
            hideKeyboard()
            sending = true
            render()
            request = scope.launch {
                try {
                    val reply = remote.ask(app, question)
                    ensureActive()
                    if (hint != null) {
                        book.prefs.edit().putString("photo.hint.$hint", reply)
                            .putString("photo.hintStamp.$hint", Stamp().encode().toString()).apply()
                        hintLevel = hint
                    } else if (explain) {
                        thread.explanation = reply
                        thread.explained = Stamp()
                    } else {
                        if (screen == HOME || screen == CHAT) {
                            pushCurrent()
                            screen = TALK
                            chat = book.newChat()
                            book.draft("new", "")
                            currentId = chat
                        }
                        thread.turns += prompt to reply
                        thread.draft = ""
                    }
                    book.save(currentId, thread)
                    if (isReading()) answer = true
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    val failure = when (val reason = (e as? ProviderFailure)?.reason?.substringBefore(':')) {
                        "probe_changed" -> "配置已变更，请重新核对服务和模型。"
                        "probe_hint" -> "未能生成本级提示，已隐藏不符合要求的回复。重试可能再次计费。"
                        "rate_limit" -> getString(R.string.probe_error_quota)
                        "unauthorized", "key_missing" -> getString(R.string.probe_error_auth)
                        "invalid_request" -> getString(R.string.probe_error_server)
                        "timeout", "probe_stream", "incomplete", null ->
                            "未收到完整回复，请检查网络和模型设置。未自动重发，重试可能再次计费。"
                        else -> activity.runtimeError(reason)
                    }
                    note("请求未完成", failure)
                } finally {
                    if (coroutineContext[Job]?.isActive == true) { sending = false; render() }
                }
            }
        }
    }

    internal fun stopRequest() {
        request?.cancel()
        sending = false
        render()
        if (isResumed && isVisible) toast("已停止，未自动重试。再次发送可能产生费用。")
    }

    override fun onShown() {
        super.onShown()
        (activity as MainActivity).tabletChrome(background)
        connection?.cancel()
        connection = scope.launch {
            val selected = try { ProbeTarget.selected(app) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            if (selected?.sameSelection(target) != true) testedAt = 0L
            if (returnToStudy) {
                returnToStudy = false
                target = selected
                if (screen == CONNECT) back() else render()
            } else if (selected != null || target != null) {
                target = selected
                render()
            }
        }
    }

    override fun onHidden() {
        study.note?.saveNow()
        saveDraft()
        connection?.cancel()
        if (sending) stopRequest()
        (activity as MainActivity).tabletChrome(null)
        super.onHidden()
    }

    override fun onResume() {
        super.onResume()
        if (preview == null && isReading() && !loading && dialog?.isShowing != true && root != null) {
            preparePage(if (screen == BOOK) book.page else 1)
        }
    }

    override fun onStop() {
        study.note?.saveNow()
        saveDraft()
        if (sending) stopRequest()
        if (loading && preparingRegion) {
            prepare?.cancel()
            loading = false
            render()
        }
        attachments?.dismiss()
        dialog?.takeIf { it.isShowing }?.cancel()
        super.onStop()
    }

    override fun onDestroyView() {
        if (backRegistered) removeBackCallback(onBack)
        backRegistered = false
        attachments?.dismiss()
        attachments = null
        dialog?.takeIf { it.isShowing }?.cancel()
        dialog = null
        study.note?.saveNow()
        scope.cancel()
        preview = null
        root = null
        super.onDestroyView()
    }
}

/** Report only what accompanies the question, using the same bounded history as the request. */
internal fun TabletQuestion.sendSummary(screen: Screen): String = buildString {
    if (regionOnly) {
        append("仅发送本次问题和选区图片，不含整页和历史问答。")
        return@buildString
    }
    append("将发送本次问题")
    val material = when (image?.task) {
        Task.PAGE -> "当前页图片"
        Task.HINT -> "当前题图"
        null -> null
    }
    if (material != null) append(if (history.isEmpty()) "和" else "、").append(material)
    if (history.isNotEmpty()) {
        val scope = when (screen) {
            BOOK -> "本页"
            PHOTO -> "本题"
            else -> "本次对话"
        }
        append("和${scope}最近 ${history.size} 轮问答")
    }
    append("。")
}
