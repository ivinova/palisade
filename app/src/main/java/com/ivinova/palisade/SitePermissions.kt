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
 * site (undo in Settings → Site permissions); camera/mic are asked each time, like Firefox.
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
        val site = host(perm.uri)
        // Answers are kept per site (not for private tabs), so a site asks only once.
        if (!perm.privateMode) remembered(act.app, site)?.let { return GeckoResult.fromValue(it.toValue()) }
        val result = GeckoResult<Int>()
        ask("$site wants to know your location") { allow ->
            if (!perm.privateMode) act.app.prefs.edit().putBoolean(KEY + site, allow).apply()
            result.complete(allow.toValue())
        }
        return result
    }

    private fun Boolean.toValue() = if (this) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY

    companion object {
        private const val KEY = "geo:"

        private fun remembered(app: App, site: String): Boolean? =
            if (app.prefs.contains(KEY + site)) app.prefs.getBoolean(KEY + site, false) else null

        /** Remembered location answers: site → allowed. */
        fun locationAnswers(app: App): Map<String, Boolean> = app.prefs.all
            .filterKeys { it.startsWith(KEY) }
            .mapNotNull { (k, v) -> (v as? Boolean)?.let { k.removePrefix(KEY) to it } }
            .toMap().toSortedMap()

        fun forget(app: App, site: String) = app.prefs.edit().remove(KEY + site).apply()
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
