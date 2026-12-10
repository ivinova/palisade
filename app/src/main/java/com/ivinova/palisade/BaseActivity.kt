package com.ivinova.palisade

import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * The app lock only guards private things: private tabs, private history and private bookmarks. Normal tabs and bookmarks
 * open without a password. Screens that show private things override [showsPrivate].
 */
open class BaseActivity : AppCompatActivity() {
    val app get() = application as App

    /** True while this screen shows private tabs, private history or private bookmarks. */
    open val showsPrivate: Boolean get() = false

    override fun onResume() {
        super.onResume()
        app.foreground = this
        applySecure()
        checkLock()
    }

    override fun onPause() {
        if (app.foreground === this) app.foreground = null
        super.onPause()
    }

    open fun checkLock() {
        if (showsPrivate && app.needsUnlock() && !app.lockShowing) {
            app.lockShowing = true
            startActivity(Intent(this, LockActivity::class.java))
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
    }

    fun applySecure() {
        if (app.prefs.getBoolean("secure", false)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private var askingExternal = false

    /**
     * A link for another app (intent:, mailto:, tel:, market:…). [loadFallback] gets an intent's web fallback.
     * A link you tapped opens straight away. A page can't send you to another app on its own (an ad redirect,
     * a script): it loads the intent's web fallback instead, or asks first when there is none.
     */
    fun openExternal(uri: String, userTapped: Boolean, loadFallback: (String) -> Unit) {
        val fallback = runCatching { Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url") }
            .getOrNull()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        fun launch() {
            try {
                startActivity(externalIntent(uri))
            } catch (e: Exception) {
                if (fallback != null) loadFallback(fallback) else toast("No app can open this link")
            }
        }
        when {
            userTapped -> launch()
            fallback != null -> loadFallback(fallback)
            askingExternal -> {} // one question at a time, however often the page tries
            else -> {
                askingExternal = true
                AlertDialog.Builder(this)
                    .setTitle("Open another app?")
                    .setMessage("This page wants to open a ${Uri.parse(uri).scheme ?: "special"}: link in another app.")
                    .setPositiveButton("Open") { _, _ -> launch() }
                    .setNegativeButton("Cancel", null)
                    .setOnDismissListener { askingExternal = false }
                    .show()
            }
        }
    }

    /** The app link as an intent. An intent: link may only reach browsable activities, and gets no access to files. */
    private fun externalIntent(uri: String): Intent =
        if (uri.startsWith("intent:")) {
            Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                component = null
                selector = null
                flags = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION).inv()
            }
        } else Intent(Intent.ACTION_VIEW, Uri.parse(uri))
}
