package com.kkgosu.reasoned.fragments

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.RadioGroup
import android.widget.TextView
import androidx.core.content.FileProvider
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.ReasonedApplication
import com.kkgosu.reasoned.api.ProviderFailure
import com.kkgosu.reasoned.controllers.ProbeRehearsal
import com.kkgosu.reasoned.controllers.ProbeTarget
import com.kkgosu.reasoned.controllers.StudyProbe
import com.kkgosu.reasoned.controllers.StudyProbe.Check
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import com.kkgosu.reasoned.storage.ProbeMedia
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.grishka.appkit.Nav
import me.grishka.appkit.fragments.ToolbarFragment

/** Ephemeral M0 diagnostic. No course, graph update, background generation or automatic retry. */
class StudyProbeFragment : ToolbarFragment(R.layout.fragment_shell) {
    private val app get() = activity.application as ReasonedApplication
    private var root: View? = null
    private var scope: CoroutineScope? = null
    private var load: Job? = null
    private var operation: Job? = null
    private var selection: Job? = null
    private var dialog: AlertDialog? = null
    private var source: Uri? = null
    private var cameraFile: File? = null
    private var preview: ProbeMedia.Preview? = null
    private var task = Task.PAGE
    private var target: ProbeTarget? = null
    private var loading = false
    private var running = false
    private var liveRequest = false
    private val book get() = task == Task.PAGE

    private fun button(id: Int) = requireNotNull(root).findViewById<Button>(id)
    private fun label(id: Int) = requireNotNull(root).findViewById<TextView>(id)
    private fun image() = requireNotNull(root).findViewById<ImageView>(R.id.probe_preview)

    override fun onCreateContentView(inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?): View {
        setTitle(R.string.probe_title)
        val views = inflater.inflate(R.layout.fragment_study_probe, container, false)
        root = views
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        if (saved?.getBoolean("question") == true) task = Task.HINT
        saved?.getString("capture")?.takeIf { Regex("shot-[0-9]+\\.jpg").matches(it) }?.let {
            cameraFile = File(app.cacheDir, "m0-photo/$it")
        }
        views.findViewById<RadioGroup>(R.id.probe_mode).apply {
            check(if (book) R.id.probe_book else R.id.probe_hint)
            setOnCheckedChangeListener { _, checked ->
                val next = if (checked == R.id.probe_book) Task.PAGE else Task.HINT
                if (next != task && !running) {
                    task = next
                    display(null, 1)
                }
            }
        }
        button(R.id.probe_prev).setOnClickListener { preview?.let { display(source, it.input.page - 1) } }
        button(R.id.probe_next).setOnClickListener { preview?.let { display(source, it.input.page + 1) } }
        button(R.id.probe_page).setOnClickListener { preview?.let { jump(it.pages) } }
        button(R.id.probe_camera).setOnClickListener { takePhoto() }
        button(R.id.probe_pick).setOnClickListener { pick() }
        button(R.id.probe_sample).setOnClickListener { display(null, 1) }
        button(R.id.probe_run).setOnClickListener { preview?.takeIf { it.sample }?.let { runCheck(it) } }
        button(R.id.probe_setup).setOnClickListener { openSettings() }
        button(R.id.probe_send).setOnClickListener { if (running) stop() else choose() }
        image().setOnClickListener {
            val bitmap = preview?.bitmap ?: return@setOnClickListener
            dialog = AlertDialog.Builder(activity).setView(ImageView(activity).apply {
                adjustViewBounds = true
                setImageBitmap(bitmap)
            }).setPositiveButton(android.R.string.ok, null).show()
        }
        display(null, if (book) saved?.getInt("page", 1)?.coerceIn(1, 2) ?: 1 else 1)
        return views
    }

    private fun draw() {
        val item = preview
        val ready = item != null && !loading
        val sample = item?.sample != false
        val idle = !loading && !running
        val views = root ?: return
        for (id in listOf(R.id.probe_book, R.id.probe_hint, R.id.probe_pick, R.id.probe_camera,
            R.id.probe_sample, R.id.probe_setup)) views.findViewById<View>(id).isEnabled = idle
        val name = if (book) {
            if (sample) R.string.probe_sample_book else R.string.probe_picked_book
        } else if (sample) R.string.probe_sample_hint else R.string.probe_picked_hint
        label(R.id.probe_label).text = getString(if (book) R.string.probe_label_book else R.string.probe_label_hint, getString(name))
        views.findViewById<View>(R.id.probe_pages).visibility = if (book && ready) View.VISIBLE else View.GONE
        button(R.id.probe_prev).isEnabled = idle && item != null && item.input.page > 1
        button(R.id.probe_next).isEnabled = idle && item != null && item.input.page < item.pages
        if (item != null) button(R.id.probe_page).apply {
            text = getString(R.string.probe_page, item.input.page, item.pages)
            contentDescription = getString(R.string.probe_jump_description, text)
            isEnabled = idle && item.pages > 1
        }
        button(R.id.probe_pick).setText(if (book) R.string.probe_pick else R.string.probe_album)
        button(R.id.probe_camera).visibility = if (book) View.GONE else View.VISIBLE
        button(R.id.probe_sample).visibility = if (sample && item != null) View.GONE else View.VISIBLE
        button(R.id.probe_run).apply {
            visibility = if (sample && ready) View.VISIBLE else View.GONE
            isEnabled = idle
            setText(if (book) R.string.probe_run_book else R.string.probe_run_hint)
        }
        label(R.id.probe_note).apply {
            visibility = if (ready) View.VISIBLE else View.GONE
            text = getString(if (sample) R.string.probe_local_note else R.string.probe_real_note) +
                if (book) "" else "\n" + getString(R.string.probe_photo_tip)
        }
        image().visibility = if (ready) View.VISIBLE else View.GONE
        button(R.id.probe_send).apply {
            isEnabled = ready
            setText(if (running) R.string.probe_stop else R.string.probe_send)
        }
        label(R.id.probe_connection).text = target?.let(::description) ?: getString(R.string.probe_no_connection)
    }

    private fun display(uri: Uri?, page: Int, captured: File? = null) {
        val application = app
        val mode = task
        load?.cancel()
        loading = true
        preview = null
        source = null
        image().setImageDrawable(null)
        message(getString(R.string.probe_loading))
        draw()
        load = scope?.launch {
            try {
                val item = withContext(Dispatchers.IO) { ProbeMedia(application).preview(mode, uri, page) }
                preview = item
                if (book) source = uri
                image().setImageBitmap(item.bitmap)
                message("")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message(getString(if (book) R.string.probe_bad_page else R.string.probe_bad_photo), error = true)
            } finally {
                captured?.delete()
                if (task == mode && root != null && coroutineContext[Job]?.isActive == true) {
                    loading = false
                    draw()
                }
            }
        }
    }

    private fun jump(pages: Int) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.probe_jump_hint, pages)
            setSingleLine()
        }
        dialog = AlertDialog.Builder(activity).setTitle(R.string.probe_jump_title)
            .setView(input).setNegativeButton(R.string.probe_cancel, null)
            .setPositiveButton(R.string.probe_jump_action, null).show().apply {
                getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val n = input.text.toString().toIntOrNull()
                    if (n == null || n !in 1..pages) input.error = input.hint
                    else { dismiss(); display(source, n) }
                }
            }
    }

    private fun message(info: String, answer: String = "", error: Boolean = false) {
        if (root == null) return
        label(R.id.probe_status).apply {
            setTextColor(context.getColor(if (error) R.color.answer_incorrect else R.color.muted_foreground))
            visibility = if (info.isEmpty()) View.GONE else View.VISIBLE
            text = info
        }
        label(R.id.probe_result).apply {
            visibility = if (answer.isEmpty()) View.GONE else View.VISIBLE
            text = answer
        }
    }

    private fun description(item: ProbeTarget): String = getString(
        R.string.probe_ready, getString(if (item.plan) R.string.probe_plan else R.string.probe_custom, item.destination),
        item.model
    )

    private fun title(check: Check) = getString(when (check) {
        Check.TEXT -> R.string.probe_text
        Check.TOOL -> R.string.probe_tool
        Check.IMAGE -> R.string.probe_image
        Check.STUDY -> if (book) R.string.probe_choose_book else R.string.probe_choose_hint
    })

    private fun openSettings() {
        Nav.go(activity, ProviderSettingsFragment::class.java, Bundle().apply { putBoolean("probe", true) })
    }

    private fun choose() {
        val item = preview ?: return
        val connection = target
        if (connection == null) {
            dialog = AlertDialog.Builder(activity).setTitle(R.string.probe_live_title)
                .setMessage(R.string.probe_not_ready).setNegativeButton(R.string.probe_cancel, null)
                .setPositiveButton(R.string.probe_setup) { _, _ ->
                    openSettings()
                }.show()
            return
        }
        val choices = Check.entries
        dialog = AlertDialog.Builder(activity).setTitle(R.string.probe_choose)
            .setItems(choices.map(::title).toTypedArray()) { _, index ->
                val check = choices[index]
                val payload = if (check.image) getString(R.string.probe_send_image, item.input.code)
                    else getString(R.string.probe_send_text)
                dialog = AlertDialog.Builder(activity).setTitle(R.string.probe_confirm)
                    .setMessage(getString(R.string.probe_destination, description(connection), title(check), payload))
                    .setNegativeButton(R.string.probe_cancel, null)
                    .setPositiveButton(R.string.probe_once) { _, _ ->
                        if (item === preview && connection === target && isResumed) runCheck(item, connection, check)
                        else message(getString(R.string.probe_changed), error = true)
                    }.show()
            }.setNegativeButton(R.string.probe_cancel, null).show()
    }

    private fun runCheck(item: ProbeMedia.Preview, connection: ProbeTarget? = null, check: Check = Check.STUDY) {
        if (running || loading || item !== preview || connection == null && !item.sample) return
        val application = app
        val offline = connection == null
        running = true
        liveRequest = !offline
        draw()
        message(getString(if (offline) R.string.probe_working else R.string.probe_live_working))
        operation = scope?.launch {
            try {
                val answer = withContext(Dispatchers.IO) {
                    if (connection != null) connection.send(application, item.input, check)
                    else {
                        val examples = listOf(false, true).map { plan ->
                            var output = ""
                            for (part in Check.entries) {
                                val mock = ProbeRehearsal.provider(item.input, plan, part)
                                val value = StudyProbe.run(item.input, ProbeRehearsal.MODEL, plan, mock, part)
                                if (part == Check.STUDY) output = value
                            }
                            output
                        }
                        examples.distinct().single()
                    }
                }
                val info = if (connection == null) getString(R.string.probe_passed)
                    else getString(R.string.probe_real_ok, description(connection), when (check) {
                        Check.TEXT -> getString(R.string.probe_success_text)
                        Check.TOOL -> getString(R.string.probe_success_tool)
                        Check.IMAGE -> getString(R.string.probe_success_image, answer)
                        Check.STUDY -> getString(R.string.probe_success_study)
                    })
                val heading = getString(if (book) R.string.probe_answer_book else R.string.probe_answer_hint)
                val caption = if (offline) getString(R.string.probe_answer_demo, heading) else heading
                message(info, if (check == Check.STUDY) "$caption\n$answer" else "")
                val result = label(if (check == Check.STUDY) R.id.probe_result else R.id.probe_status)
                result.post { result.requestRectangleOnScreen(android.graphics.Rect(0, 0, result.width, result.height)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = if (offline) getString(R.string.probe_error_mock) else
                    getString(reason(e)) + "\n" + getString(R.string.probe_error_suffix)
                message(failure, error = true)
            } finally {
                if (coroutineContext[Job]?.isActive == true) {
                    running = false
                    draw()
                }
            }
        }
    }

    private fun reason(error: Exception): Int {
        val code = (error as? ProviderFailure)?.reason
            ?: return if (error is IOException) R.string.probe_error_lost else R.string.probe_error_generic
        return when (code.substringBefore(':')) {
            "probe_image" -> R.string.probe_error_image
            "probe_stream", "probe_text" -> R.string.probe_error_text
            "probe_tool", "probe_hint", "tool_denied", "invalid_tool_arguments" -> R.string.probe_error_tool
            "probe_changed" -> R.string.probe_changed
            "rate_limit", "subscription_sharing_usage_limit_exceeded" -> R.string.probe_error_quota
            "unauthorized", "key_missing", "chatgpt_http_403", "chatgpt_http_401",
            "subscription_sharing_user_not_eligible", "chatpass_v2_scope_not_authorized",
            "chatgpt_plan_permission_required", "chatgpt_sign_in_required" -> R.string.probe_error_auth
            "timeout", "incomplete" -> R.string.probe_error_lost
            "invalid_request", "provider_unavailable", "subscription_sharing_unsupported_capability",
            "subscription_sharing_route_not_supported" -> R.string.probe_error_server
            else -> R.string.probe_error_generic
        }
    }

    private fun stop() {
        if (!running) return
        operation?.cancel()
        running = false
        message(if (liveRequest) getString(R.string.probe_stopped) else "")
        draw()
    }

    private fun pick() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = if (book) "application/pdf" else "image/*"
                putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            }, PICK)
        } catch (_: Exception) { message(getString(R.string.probe_no_picker), error = true) }
    }

    private fun photoUri(file: File) = FileProvider.getUriForFile(app, app.packageName + ".probe", file)

    private fun takePhoto() {
        if (book || running || cameraFile != null) return
        if (activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA)
            return
        }
        try {
            val file = File.createTempFile("shot-", ".jpg", File(app.cacheDir, "m0-photo").apply { mkdirs() })
            cameraFile = file
            val uri = photoUri(file)
            startActivityForResult(Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, uri)
                clipData = ClipData.newRawUri("photo", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }, CAMERA)
        } catch (_: Exception) {
            cameraFile?.delete()
            cameraFile = null
            message(getString(R.string.probe_no_camera), error = true)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != CAMERA || root == null) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) takePhoto()
        else message(getString(R.string.probe_permission), error = true)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CAMERA) {
            val file = cameraFile ?: return
            cameraFile = null
            val uri = photoUri(file)
            activity.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            if (resultCode == Activity.RESULT_OK && !book && root != null) display(uri, 1, file)
            else file.delete()
        } else if (requestCode == PICK && resultCode == Activity.RESULT_OK && root != null) {
            val uri = data?.data
            if (uri?.scheme == "content") display(uri, 1)
            else message(getString(R.string.probe_no_picker), error = true)
        }
    }

    override fun onShown() {
        super.onShown()
        val application = app
        target = null
        draw()
        selection?.cancel()
        selection = scope?.launch {
            target = try { ProbeTarget.selected(application) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            draw()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("question", !book)
        preview?.takeIf { it.sample }?.let { outState.putInt("page", it.input.page) }
        cameraFile?.let { outState.putString("capture", it.name) }
    }

    override fun onStop() {
        stop()
        dialog?.dismiss()
        super.onStop()
    }

    override fun onHidden() {
        stop()
        selection?.cancel()
        dialog?.dismiss()
        super.onHidden()
    }

    override fun onDestroyView() {
        dialog?.dismiss()
        dialog = null
        scope?.cancel()
        scope = null
        preview = null
        source = null
        root = null
        running = false
        super.onDestroyView()
    }

    private companion object {
        const val PICK = 70
        const val CAMERA = 71
    }
}
