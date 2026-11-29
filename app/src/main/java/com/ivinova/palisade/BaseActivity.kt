package com.ivinova.palisade

import android.content.Intent
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * The app lock only guards private things: private tabs and private bookmarks. Normal tabs and bookmarks
 * open without a password. Screens that show private things override [showsPrivate].
 */
open class BaseActivity : AppCompatActivity() {
    val app get() = application as App

    /** True while this screen shows private tabs or private bookmarks. */
    open val showsPrivate: Boolean get() = false

    override fun onResume() {
        super.onResume()
        applySecure()
        checkLock()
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
}
