package com.kkgosu.reasoned.fragments.tablet

import android.Manifest
import android.app.Activity
import android.app.Fragment
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.kkgosu.reasoned.R
import com.kkgosu.reasoned.controllers.StudyProbe.Task
import java.io.File

/** Keep the requested material type independent of the currently visible pane. */
internal class TabletPicker(
    private val host: Fragment,
    private val accept: (Task, Uri, File?) -> Unit,
    private val error: (Int) -> Unit
) {
    private var pending = 0
    private var capture: File? = null

    fun pick(task: Task) {
        if (pending != 0 || !host.isAdded) return
        pending = if (task == Task.PAGE) PDF else IMAGE
        try {
            host.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = if (task == Task.PAGE) "application/pdf" else "image/*"
                putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            }, pending)
        } catch (_: Exception) {
            pending = 0
            error(R.string.probe_no_picker)
        }
    }

    fun takePhoto() {
        val activity = host.activity ?: return
        if (pending != 0) return
        if (activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCamera(activity)
            return
        }
        pending = PERMISSION
        try {
            host.requestPermissions(arrayOf(Manifest.permission.CAMERA), PERMISSION)
        } catch (_: Exception) {
            pending = 0
            error(R.string.probe_permission)
        }
    }

    fun permission(code: Int, results: IntArray) {
        if (code != PERMISSION || pending != PERMISSION) return
        pending = 0
        val activity = host.activity ?: return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) launchCamera(activity)
        else error(R.string.probe_permission)
    }

    private fun photoUri(activity: Activity, file: File): Uri =
        FileProvider.getUriForFile(activity, activity.packageName + ".probe", file)

    private fun launchCamera(activity: Activity) {
        try {
            val dir = File(activity.cacheDir, "m0-photo").apply { mkdirs() }
            val file = File.createTempFile("shot-", ".jpg", dir)
            capture = file
            val uri = photoUri(activity, file)
            pending = CAMERA
            host.startActivityForResult(Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, uri)
                clipData = ClipData.newRawUri("photo", uri)
                addFlags(GRANTS)
            }, CAMERA)
        } catch (_: Exception) {
            pending = 0
            capture?.delete()
            capture = null
            error(R.string.probe_no_camera)
        }
    }

    fun result(code: Int, resultCode: Int, data: Intent?) {
        if (code != pending || code !in PDF..CAMERA) return
        pending = 0
        if (code == CAMERA) {
            val file = capture ?: return
            capture = null
            val uri = try {
                val activity = requireNotNull(host.activity)
                photoUri(activity, file).also { activity.revokeUriPermission(it, GRANTS) }
            } catch (_: Exception) {
                file.delete()
                if (resultCode == Activity.RESULT_OK) error(R.string.probe_bad_photo)
                return
            }
            // Ignore any thumbnail or unrelated URI in the returned intent.
            if (resultCode != Activity.RESULT_OK) file.delete()
            else if (file.length() == 0L) {
                file.delete()
                error(R.string.probe_bad_photo)
            } else accept(Task.HINT, uri, file) // The importer now owns cleanup.
        } else if (resultCode == Activity.RESULT_OK) {
            val uri = data?.data
            if (uri?.scheme == "content" && !uri.authority.isNullOrBlank()) {
                accept(if (code == PDF) Task.PAGE else Task.HINT, uri, null)
            } else error(R.string.probe_no_picker)
        }
    }

    fun save(out: Bundle) {
        out.putInt("tablet.picker", pending)
        capture?.let { out.putString("tablet.capture", it.name) }
    }

    fun restore(saved: Bundle?) {
        if (saved == null) return
        pending = saved.getInt("tablet.picker").takeIf { it in PDF..PERMISSION } ?: 0
        capture = if (pending == CAMERA) saved.getString("tablet.capture")
            ?.takeIf { Regex("""shot-[0-9]+\.jpg""").matches(it) }
            ?.let { File(host.activity.cacheDir, "m0-photo/$it") }
        else null
        if (pending == CAMERA && capture == null) pending = 0
    }

    private companion object {
        const val PDF = 80
        const val IMAGE = 81
        const val CAMERA = 82
        const val PERMISSION = 83
        const val GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
