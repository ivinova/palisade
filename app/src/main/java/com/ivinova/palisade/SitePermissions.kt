package com.ivinova.palisade

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.MediaSource

/**
 * Camera and microphone, asked per site like Brave and Chrome: "Allow" and "Block" are remembered for the
 * site, "This time" isn't. Settings → Camera & microphone lists remembered sites and forgets them.
 *
 * Private tabs keep their own answers in memory only, gone once the last private tab closes. They do follow
 * a site you blocked in a normal tab, never one you allowed.
 */
class SitePermissions(private val act: BaseActivity) {
    companion object {
        private const val PREFS = "site_permissions"
        const val CAMERA = "camera"
        const val MIC = "microphone"

        private val privateChoices = mutableMapOf<String, Boolean>()

        private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** scheme://host[:port] of the page asking. */
        fun origin(uri: String): String {
            val u = Uri.parse(uri)
            return "${u.scheme}://${u.host}" + if (u.port != -1) ":${u.port}" else ""
        }

        private fun saved(ctx: Context, origin: String, kind: String): Boolean? =
            prefs(ctx).run { if (contains("$origin|$kind")) getBoolean("$origin|$kind", false) else null }

        fun choice(ctx: Context, origin: String, kind: String, private: Boolean): Boolean? {
            val normal = saved(ctx, origin, kind)
            if (!private) return normal
            return privateChoices["$origin|$kind"] ?: normal?.takeIf { !it }
        }

        private fun remember(ctx: Context, origin: String, kinds: List<String>, allow: Boolean, private: Boolean) {
            if (private) kinds.forEach { privateChoices["$origin|$it"] = allow }
            else prefs(ctx).edit().apply { kinds.forEach { putBoolean("$origin|$it", allow) } }.apply()
        }

        /** Remembered sites, each with its camera and microphone choice (null: not asked yet). */
        fun sites(ctx: Context): List<Triple<String, Boolean?, Boolean?>> =
            prefs(ctx).all.keys.map { it.substringBeforeLast('|') }.distinct().sorted()
                .map { Triple(it, saved(ctx, it, CAMERA), saved(ctx, it, MIC)) }

        fun forget(ctx: Context, origin: String) =
            prefs(ctx).edit().remove("$origin|$CAMERA").remove("$origin|$MIC").apply()

        /** The last private tab closed. */
        fun forgetPrivate() = privateChoices.clear()
    }

    private var pendingAndroid: PermissionDelegate.Callback? = null

    private val androidLauncher = act.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val cb = pendingAndroid ?: return@registerForActivityResult
        pendingAndroid = null
        if (res.isNotEmpty() && res.values.all { it }) cb.grant() else cb.reject()
    }

    fun delegate(private: Boolean) = object : PermissionDelegate {
        /** Gecko needs Android's camera / microphone permission first: Android asks once for all of Palisade. */
        override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<String>?, callback: PermissionDelegate.Callback) {
            val wanted = permissions.orEmpty().toList()
            if (wanted.isEmpty() || wanted.any { it != Manifest.permission.CAMERA && it != Manifest.permission.RECORD_AUDIO }) {
                callback.reject(); return
            }
            if (wanted.all { act.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) { callback.grant(); return }
            pendingAndroid?.reject()
            pendingAndroid = callback
            androidLauncher.launch(wanted.toTypedArray())
        }

        override fun onMediaPermissionRequest(
            session: GeckoSession, uri: String, video: Array<MediaSource>?, audio: Array<MediaSource>?,
            callback: PermissionDelegate.MediaCallback,
        ) {
            val camera = video?.firstOrNull { it.source == MediaSource.SOURCE_CAMERA }
            val mic = audio?.firstOrNull { it.source == MediaSource.SOURCE_MICROPHONE }
            // Screen sharing and other sources aren't offered.
            if ((video?.isNotEmpty() == true && camera == null) || (audio?.isNotEmpty() == true && mic == null) ||
                (camera == null && mic == null)
            ) { callback.reject(); return }

            val origin = origin(uri)
            val kinds = listOfNotNull(camera?.let { CAMERA }, mic?.let { MIC })
            val choices = kinds.map { choice(act, origin, it, private) }
            when {
                choices.any { it == false } -> { callback.reject(); return }
                choices.all { it == true } -> { callback.grant(camera, mic); return }
            }

            val what = when {
                camera != null && mic != null -> "your camera and microphone"
                camera != null -> "your camera"
                else -> "your microphone"
            }
            var answered = false
            fun answer(allow: Boolean, keep: Boolean) {
                answered = true
                if (keep) remember(act, origin, kinds, allow, private)
                if (allow) callback.grant(camera, mic) else callback.reject()
            }
            AlertDialog.Builder(act)
                .setTitle("Use $what?")
                .setMessage("${Uri.parse(uri).host ?: origin} wants to use $what.")
                .setPositiveButton("Allow") { _, _ -> answer(allow = true, keep = true) }
                .setNeutralButton("This time") { _, _ -> answer(allow = true, keep = false) }
                .setNegativeButton("Block") { _, _ -> answer(allow = false, keep = true) }
                .setOnDismissListener { if (!answered) callback.reject() }
                .show()
        }
    }
}
