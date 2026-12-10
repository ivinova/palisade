package com.ivinova.palisade

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.MediaSource

/**
 * Camera, microphone and location, asked per site like Brave and Chrome: "Allow" and "Block" are remembered for the
 * site, "This time" isn't. Settings → Site permissions lists remembered sites and forgets them.
 *
 * Private tabs keep their own answers in memory only, gone once the last private tab closes. They do follow
 * a site you blocked in a normal tab, never one you allowed.
 */
class SitePermissions(private val act: BaseActivity) {
    companion object {
        private const val PREFS = "site_permissions"
        const val CAMERA = "camera"
        const val MIC = "microphone"
        const val LOCATION = "location"
        private val ANDROID_OK = setOf(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION,
        )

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

        /** A remembered site and its choices (null: not asked yet). */
        data class Site(val origin: String, val camera: Boolean?, val mic: Boolean?, val location: Boolean?)

        fun sites(ctx: Context): List<Site> =
            prefs(ctx).all.keys.map { it.substringBeforeLast('|') }.distinct().sorted()
                .map { Site(it, saved(ctx, it, CAMERA), saved(ctx, it, MIC), saved(ctx, it, LOCATION)) }

        fun forget(ctx: Context, origin: String) =
            prefs(ctx).edit().remove("$origin|$CAMERA").remove("$origin|$MIC").remove("$origin|$LOCATION").apply()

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
        /** Gecko needs Android's camera / microphone / location permission first: Android asks once for all of Palisade. */
        override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<String>?, callback: PermissionDelegate.Callback) {
            val wanted = permissions.orEmpty().toList()
            if (wanted.isEmpty() || wanted.any { it !in ANDROID_OK }) {
                callback.reject(); return
            }
            if (wanted.all { act.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) { callback.grant(); return }
            pendingAndroid?.reject()
            pendingAndroid = callback
            androidLauncher.launch(wanted.toTypedArray())
        }

        /** Location, asked per site like camera and microphone. Other content permissions keep the engine's default. */
        override fun onContentPermissionRequest(session: GeckoSession, perm: ContentPermission): GeckoResult<Int>? {
            if (perm.permission != PermissionDelegate.PERMISSION_GEOLOCATION) return super.onContentPermissionRequest(session, perm)
            fun value(allow: Boolean) = if (allow) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY
            val origin = origin(perm.uri)
            choice(act, origin, LOCATION, private)?.let { return GeckoResult.fromValue(value(it)) }
            val result = GeckoResult<Int>()
            ask("Share your location?", "${Uri.parse(perm.uri).host ?: origin} wants to know your location.") { allow, keep ->
                if (keep) remember(act, origin, listOf(LOCATION), allow, private)
                result.complete(value(allow))
            }
            return result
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
            ask("Use $what?", "${Uri.parse(uri).host ?: origin} wants to use $what.") { allow, keep ->
                if (keep) remember(act, origin, kinds, allow, private)
                if (allow) callback.grant(camera, mic) else callback.reject()
            }
        }
    }

    /** Allow (remembered) / This time / Block (remembered). Closing the dialog blocks, this time only. */
    private fun ask(title: String, message: String, done: (allow: Boolean, keep: Boolean) -> Unit) {
        var answered = false
        fun answer(allow: Boolean, keep: Boolean) { answered = true; done(allow, keep) }
        AlertDialog.Builder(act)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Allow") { _, _ -> answer(allow = true, keep = true) }
            .setNeutralButton("This time") { _, _ -> answer(allow = true, keep = false) }
            .setNegativeButton("Block") { _, _ -> answer(allow = false, keep = true) }
            .setOnDismissListener { if (!answered) done(false, false) }
            .show()
    }
}
