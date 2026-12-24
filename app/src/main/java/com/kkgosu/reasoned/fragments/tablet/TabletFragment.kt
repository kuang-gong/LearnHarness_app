package com.kkgosu.reasoned.fragments.tablet

import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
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
import com.kkgosu.reasoned.fragments.StudyProbeFragment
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
    private lateinit var scope: CoroutineScope
    private var root: FragmentRootLinearLayout? = null
    private var dialog: AlertDialog? = null
    private var attachments: PopupWindow? = null
    private var request: Job? = null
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
    private var useSample = false
    private var currentId = ""

    internal val dark: Boolean get() = book.prefs.getBoolean("dark",
        resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
    internal val background: Int get() = if (dark) Color.rgb(32, 32, 32) else Color.WHITE
    internal val task get() = if (screen == PHOTO) Task.HINT else Task.PAGE
    internal val sample: Boolean get() = useSample || book.file(task) == null
    internal var hintLevel: Int
        get() = if (sample) book.sampleLevel else book.level
        private set(value) {
            if (sample) book.sampleLevel = value else book.level = value
        }
    internal val pageNumber get() = if (sample) book.samplePage else book.page
    internal val pageCount get() = if (sample) 2 else preview?.pages ?: 1

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        book = TabletNotebook(inflater.context)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        picker = TabletPicker(this, ::importFile) { toast(getString(it)) }
        picker.restore(saved)
        if (saved != null) {
            screen = Screen.valueOf(saved.getString("tab", HOME.name))
            collapsed = saved.getBoolean("rail")
            useSample = saved.getBoolean("sample")
            answer = saved.getBoolean("answer")
            focus = saved.getBoolean("focus")
            chat = saved.getString("chat", "")
            trail.clear()
            saved.getStringArrayList("trail")?.let { trail.addAll(it) }
        }
        if (resources.configuration.screenWidthDp < 650) focus = false
        restoreThread()
        val view = FragmentRootLinearLayout(inflater.context).apply { orientation = LinearLayout.VERTICAL }
        root = view
        if (isReading() && !sample) preparePage(if (screen == BOOK) book.page else 1)
        else render()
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
            BOOK -> (if (sample) "sample." else "book.") + pageNumber
            PHOTO -> if (sample) "sample.photo" else "photo.current"
            else -> ""
        }
        thread = book.load(currentId)
    }

    private fun saveDraft() {
        if (currentId.isNotEmpty() && ::book.isInitialized) book.draft(currentId, thread.draft)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        saveDraft()
        out.putString("tab", screen.name)
        out.putBoolean("rail", collapsed)
        out.putBoolean("sample", useSample)
        out.putBoolean("focus", focus)
        out.putBoolean("answer", answer)
        out.putString("chat", chat)
        out.putStringArrayList("trail", ArrayList(trail))
        picker.save(out)
    }

    private fun controls() = with(resources.configuration) {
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
        frame.removeAllViews()
        frame.addView(ui.build(), LinearLayout.LayoutParams(-1, -1))
        val handle = screen != HOME || drawer || focus || sending || trail.isNotEmpty()
        if (handle != backRegistered) {
            if (handle) addBackCallback(onBack) else removeBackCallback(onBack)
            backRegistered = handle
        }
    }

    private fun hideKeyboard() {
        val frame = root ?: return
        activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(frame.windowToken, 0)
    }

    internal fun go(next: Screen, conversation: String = "", demo: Boolean = false, push: Boolean = true) {
        if (sending || loading) { toast("请等待当前操作完成，或先将其停止。"); return }
        saveDraft()
        hideKeyboard()
        if (push && next != HOME && (screen != next || (next == TALK && chat != conversation))) {
            trail += listOf(screen.name, chat, useSample.toString()).joinToString("|")
            if (trail.size > 24) trail.removeAt(0)
        }
        if (next == HOME) trail.clear()
        drawer = false
        focus = false
        answer = false
        screen = next
        chat = conversation
        collapsed = isReading()
        useSample = demo
        preview = null
        restoreThread()
        if (isReading() && !sample) preparePage(if (next == BOOK) book.page else 1)
        else render()
    }

    internal fun back() {
        when {
            drawer -> toggleMenu()
            sending -> stopRequest()
            loading -> { prepare?.cancel(); loading = false; go(HOME) }
            focus -> toggleFocus()
            trail.isNotEmpty() -> {
                val parts = trail.removeAt(trail.lastIndex).split('|')
                go(Screen.valueOf(parts[0]), parts[1], parts[2].toBoolean(), false)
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

    internal fun toggleFocus() { focus = !focus; render() }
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

    internal fun sample() {
        if (sending || loading) return
        book.samplePage = 1
        go(BOOK, demo = true)
    }

    internal fun page(n: Int) {
        if (sending || loading || n !in 1..pageCount || n == pageNumber) return
        saveDraft()
        if (sample) {
            book.samplePage = n
            restoreThread()
            render()
        } else preparePage(n)
    }

    internal fun jump() {
        val builder = dialogBuilder()
        val input = EditText(builder.context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.probe_jump_hint, pageCount)
        }
        val field = with(controls()) { column().apply { inset(22, 10); put(input) } }
        showDialog(builder.setTitle("跳转到指定页").setView(field)
            .setNegativeButton("取消", null).setPositiveButton("跳转") { _, _ ->
                val number = input.text.toString().toIntOrNull()
                if (number == null || number !in 1..pageCount) toast("请输入有效页码") else page(number)
            })
    }

    internal fun attach(anchor: ImageView) {
        if (sending || loading) return
        hideKeyboard()
        attachments?.dismiss()
        attachments = controls().attachments(anchor)
    }
    internal fun pick(pdf: Boolean) {
        if (!sending && !loading) picker.pick(if (pdf) Task.PAGE else Task.HINT)
    }
    internal fun camera() { if (!sending && !loading) picker.takePhoto() }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        picker.result(requestCode, resultCode, data)
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        picker.permission(code, results)
    }

    private fun importFile(mode: Task, uri: Uri, capture: File?) {
        val material = if (mode == Task.PAGE) "教材" else "题图"
        val message = if (book.file(mode) == null) {
            "将新${material}保存在这台平板上。导入时不会调用模型。"
        } else {
            "导入成功后，旧${material}和相关问答、草稿将被删除，无法在应用内恢复。导入时不会调用模型。"
        }
        confirm("使用新$material", message,
            "使用$material", "取消", { capture?.delete() }) {
            preparePage(1, mode, uri, capture)
        }
    }

    private fun preparePage(n: Int, mode: Task = task, uri: Uri? = null, capture: File? = null) {
        prepare?.cancel()
        saveDraft()
        val media = ProbeMedia(app)
        val library = book
        val source = library.file(mode)
        loading = true
        render()
        prepare = scope.launch {
            var staged: File? = null
            try {
                val result = withContext(Dispatchers.IO) {
                    val file = if (uri != null) {
                        library.staging().also { staged = it; media.importTo(uri, it) }
                    } else requireNotNull(source)
                    media.tabletPage(mode, file, n)
                }
                loading = false
                if (uri != null) {
                    saveDraft()
                    val destination = if (mode == Task.PAGE) BOOK else PHOTO
                    if (screen != destination) {
                        trail += listOf(screen.name, chat, useSample.toString()).joinToString("|")
                        if (trail.size > 24) trail.removeAt(0)
                    }
                    library.replace(mode, staged)
                    staged = null
                    screen = destination
                    useSample = false; collapsed = true; answer = false; focus = false
                }
                preview = result
                if (mode == Task.PAGE) library.page = n
                restoreThread()
                render()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                loading = false
                toast(getString(if (mode == Task.PAGE) R.string.probe_bad_page else R.string.probe_bad_photo))
                render()
            } finally {
                staged?.delete()
                capture?.delete()
            }
        }
    }

    internal fun zoom() {
        val bitmap = preview?.bitmap ?: return
        showDialog(dialogBuilder().setView(ImageView(activity).apply {
            contentDescription = if (screen == BOOK) "教材第 $pageNumber 页放大图" else "当前题图放大图"
            setImageBitmap(bitmap); adjustViewBounds = true
        }).setPositiveButton("关闭", null), expand = true)
    }

    private fun dialogBuilder() = AlertDialog.Builder(activity, if (dark)
        android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)

    private fun showDialog(builder: AlertDialog.Builder, expand: Boolean = false) {
        dialog?.takeIf { it.isShowing }?.cancel()
        val next = builder.create()
        dialog = next
        next.setOnDismissListener { if (dialog === it) dialog = null }
        next.show()
        controls().styleDialog(next)
        if (expand) next.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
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
        saveDraft()
        Nav.go(activity, ProviderSettingsFragment::class.java, Bundle().apply {
            putBoolean("probe", true); putString("tabletRoute", route)
        })
    }
    internal fun openLegacy(graph: Boolean) {
        saveDraft()
        Nav.go(activity, if (graph) HomeFragment::class.java else StudyProbeFragment::class.java, Bundle())
    }
    internal fun clear() {
        confirm("清除这台平板的学习记录？",
            "将删除导入的教材、题图、平板问答和草稿。清除后无法在应用内恢复。\n\n保留模型配置、显示偏好和原有课程。",
            "确认清除") {
            currentId = ""
            book.clear()
            go(HOME)
        }
    }

    internal fun example(index: Int) {
        val id = "example.$index"
        val text = book.load(id)
        if (text.turns.isEmpty()) text.turns += Lesson.examples[index]
        book.save(id, text)
        go(TALK, id)
    }

    internal fun hint(value: Int) {
        if (loading || sending) return
        if (!sample && value > hintLevel && book.prefs.getString("photo.hint.$value", null) == null) {
            ask("请给出第 $value 级提示，帮助我核对图中的尝试。", value)
            return
        }
        if (!sample && value == 0 && hintLevel == 3) {
            book.prefs.edit().remove("photo.hint.1").remove("photo.hint.2").remove("photo.hint.3").apply()
        }
        hintLevel = value
        render()
    }

    internal fun send() = ask(thread.draft.trim())

    internal fun ask(prompt: String, hint: Int? = null, explain: Boolean = false) {
        if (prompt.isBlank() || sending || loading) return
        val remote = target
        if (remote == null) {
            confirm("连接模型后发送", "请选择 ChatGPT 订阅或自定义 API 并设置模型。草稿会保留，返回后再确认发送。",
                "去连接", "继续编辑") { go(CONNECT) }
            return
        }
        val media = if (isReading() && !sample) preview?.input ?: run { toast("请先选择可读取的材料"); return } else null
        val level = if (screen == PHOTO) hint ?: hintLevel else -1
        val context = when (screen) {
            BOOK -> if (sample) "样例教材第 $pageNumber 页：" + Lesson.material[pageNumber-1] else ""
            PHOTO -> if (sample) Lesson.material.last() + Lesson.ATTEMPT else ""
            else -> ""
        }
        val question = TabletQuestion(if (context.isEmpty()) prompt else "$context\n$prompt",
            thread.turns.takeLast(TabletQuestion.MAX_TURNS), media, level)
        val source = if (remote.plan) "ChatGPT 订阅" else "自定义 API"
        val cost = if (remote.plan) "可能消耗 ChatGPT 订阅额度或点数。" else "可能产生 API 费用。"
        val message = "$source · ${remote.destination}\n模型　${remote.model}\n\n$prompt\n\n${question.sendSummary(screen)}$cost"
        confirm("确认发送", message, "发送") {
            hideKeyboard()
            sending = true
            render()
            request = scope.launch {
                try {
                    val reply = remote.ask(app, question)
                    ensureActive()
                    if (hint != null) {
                        book.prefs.edit().putString("photo.hint.$hint", reply).apply()
                        hintLevel = hint
                    } else if (explain) {
                        thread.explanation = reply
                    } else {
                        if (screen == HOME || screen == CHAT) {
                            trail += screen.name + "||false"
                            screen = TALK
                            chat = book.newChat()
                            book.draft("new", "")
                            currentId = chat
                        }
                        thread.turns += prompt to reply
                        thread.draft = ""
                    }
                    book.save(currentId, thread)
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
    }

    override fun onShown() {
        super.onShown()
        (activity as MainActivity).tabletChrome(background)
        connection?.cancel()
        connection = scope.launch {
            val selected = try { ProbeTarget.selected(app) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            if (selected != null || target != null) {
                target = selected
                render()
            }
        }
    }

    override fun onHidden() {
        saveDraft()
        connection?.cancel()
        if (sending) stopRequest()
        (activity as MainActivity).tabletChrome(null)
        super.onHidden()
    }

    override fun onStop() {
        saveDraft()
        if (sending) stopRequest()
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
        scope.cancel()
        preview = null
        root = null
        super.onDestroyView()
    }
}

/** Report only what accompanies the question, using the same bounded history as the request. */
internal fun TabletQuestion.sendSummary(screen: Screen): String = buildString {
    append("将发送本次问题")
    val material = when (image?.task) {
        Task.PAGE -> "当前页图片"
        Task.HINT -> "当前题图"
        null -> if (screen == BOOK || screen == PHOTO) "当前示例文字" else null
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
