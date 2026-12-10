package com.ivinova.palisade

import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebExtension

/**
 * Asks before an add-on is installed, the way Firefox does: what it can do. Without this a website could add an
 * add-on to Palisade without you knowing. Private tabs are a separate container rather than Gecko's private
 * browsing, so add-ons run in them too; the prompt says so instead of offering a choice Gecko can't enforce.
 */
object AddonPrompt {
    val DENY = WebExtension.PermissionPromptResponse(false, false, false)

    private val everySite = setOf("<all_urls>", "*://*/*", "http://*/*", "https://*/*")

    /** Plain words for the permissions people most need to know about; the rest are shown as named. */
    private val words = mapOf(
        "tabs" to "See your open tabs",
        "history" to "Read and delete your browsing history",
        "bookmarks" to "Read and change your bookmarks",
        "downloads" to "Download files and read your downloads",
        "clipboardRead" to "Read what you copy",
        "clipboardWrite" to "Put text on your clipboard",
        "cookies" to "Read and change cookies",
        "webRequest" to "See and change what websites send and receive",
        "webRequestBlocking" to "Block or change requests to websites",
        "webNavigation" to "See where you browse",
        "privacy" to "Change privacy settings",
        "proxy" to "Send your traffic through a proxy",
        "nativeMessaging" to "Talk to other apps",
        "geolocation" to "See your location",
        "notifications" to "Show notifications",
        "management" to "Manage other add-ons",
        "browsingData" to "Clear browsing data",
    )

    /** An add-on file opened in a tab (e.g. "Add to Firefox" on addons.mozilla.org): install it, asking first. */
    fun installFromWeb(app: App, url: String) {
        fun toast(msg: String) = Toast.makeText(app, msg, Toast.LENGTH_LONG).show()
        app.runtime.webExtensionController.install(url).accept({ ext ->
            if (ext != null) toast("Added ${ext.metaData.name ?: "the add-on"}")
        }, { e ->
            val code = (e as? WebExtension.InstallException)?.code
            when (code) {
                WebExtension.InstallException.ErrorCodes.ERROR_USER_CANCELED -> {}
                WebExtension.InstallException.ErrorCodes.ERROR_SIGNEDSTATE_REQUIRED ->
                    toast("Couldn't add it: only add-ons signed by Mozilla can be installed")
                WebExtension.InstallException.ErrorCodes.ERROR_INCOMPATIBLE -> toast("Couldn't add it: it doesn't work on Android")
                WebExtension.InstallException.ErrorCodes.ERROR_BLOCKLISTED,
                WebExtension.InstallException.ErrorCodes.ERROR_SOFT_BLOCKED -> toast("Couldn't add it: Mozilla has blocked this add-on")
                else -> toast("Couldn't add the add-on${e?.message?.let { ": $it" } ?: ""}")
            }
        })
    }

    fun describe(permissions: Array<String>, origins: Array<String>): String {
        val lines = mutableListOf<String>()
        when {
            origins.any { it in everySite } -> lines += "Read and change everything on every website"
            origins.isNotEmpty() -> {
                val hosts = origins.map { it.substringAfter("://").substringBefore('/') }.distinct()
                lines += "Read and change your data on " + hosts.take(5).joinToString(", ") +
                    if (hosts.size > 5) " and ${hosts.size - 5} more" else ""
            }
        }
        permissions.mapTo(lines) { words[it] ?: it }
        return if (lines.isEmpty()) "It asks for no special permissions."
        else "It will be able to:\n" + lines.joinToString("\n") { "• $it" }
    }

    fun ask(a: BaseActivity, ext: WebExtension, permissions: Array<String>, origins: Array<String>):
        GeckoResult<WebExtension.PermissionPromptResponse> {
        val result = GeckoResult<WebExtension.PermissionPromptResponse>()
        a.runOnUiThread {
            if (a.isFinishing || a.isDestroyed) { result.complete(DENY); return@runOnUiThread }
            val pad = (20 * a.resources.displayMetrics.density).toInt()
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, 0)
                addView(TextView(a).apply {
                    text = describe(permissions, origins) + "\n\nIt also runs in private tabs. Only add add-ons you trust."
                    textSize = 15f
                })
            }
            var answered = false
            AlertDialog.Builder(a)
                .setTitle("Add “${ext.metaData.name ?: ext.id}”?")
                .setView(box)
                .setPositiveButton("Add") { _, _ ->
                    answered = true
                    result.complete(WebExtension.PermissionPromptResponse(true, false, false))
                }
                .setNegativeButton("Cancel", null)
                .setOnDismissListener { if (!answered) result.complete(DENY) }
                .show()
        }
        return result
    }
}
