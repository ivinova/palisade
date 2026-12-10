package com.ivinova.palisade

import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.MediaSource

/**
 * Lets sites use the camera, microphone and location, after asking. Location answers are remembered per
 * site by the engine (undo in Settings → Site permissions); camera/mic are asked each time, like Firefox.
 */
class SitePermissions(private val act: BaseActivity) : PermissionDelegate {
    private var pending: PermissionDelegate.Callback? = null

    private val androidAsk = act.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val cb = pending ?: return@registerForActivityResult
        pending = null
        if (r.values.any { it }) cb.grant() else cb.reject()
    }

    /** Gecko asks for the Android permission (CAMERA, RECORD_AUDIO, location) before using it. */
    override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<out String>?, callback: PermissionDelegate.Callback) {
        val missing = permissions.orEmpty().filter {
            ContextCompat.checkSelfPermission(act, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) { callback.grant(); return }
        pending?.reject()
        pending = callback
        androidAsk.launch(missing.toTypedArray())
    }

    override fun onContentPermissionRequest(session: GeckoSession, perm: ContentPermission): GeckoResult<Int>? {
        if (perm.permission != PermissionDelegate.PERMISSION_GEOLOCATION)
            return super.onContentPermissionRequest(session, perm)
        val result = GeckoResult<Int>()
        ask("${host(perm.uri)} wants to know your location") { allow ->
            result.complete(if (allow) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY)
        }
        return result
    }

    override fun onMediaPermissionRequest(
        session: GeckoSession, uri: String, video: Array<out MediaSource>?, audio: Array<out MediaSource>?,
        callback: PermissionDelegate.MediaCallback,
    ) {
        // Prefer the front camera (video calls); screen sharing isn't offered.
        val cams = video.orEmpty().filter { it.source == MediaSource.SOURCE_CAMERA }
        val cam = cams.firstOrNull { it.name?.contains("front", true) == true } ?: cams.firstOrNull()
        val mic = audio.orEmpty().firstOrNull { it.source == MediaSource.SOURCE_MICROPHONE }
        if (cam == null && mic == null) { callback.reject(); return }
        val what = listOfNotNull(cam?.let { "camera" }, mic?.let { "microphone" }).joinToString(" and ")
        ask("${host(uri)} wants to use your $what") { allow ->
            if (allow) callback.grant(cam, mic) else callback.reject()
        }
    }

    private fun host(uri: String) = Uri.parse(uri).host ?: uri

    private fun ask(message: String, done: (Boolean) -> Unit) {
        var answered = false
        AlertDialog.Builder(act)
            .setMessage(message)
            .setPositiveButton("Allow") { _, _ -> answered = true; done(true) }
            .setNegativeButton("Block") { _, _ -> answered = true; done(false) }
            .setOnDismissListener { if (!answered) done(false) }
            .show()
    }
}
