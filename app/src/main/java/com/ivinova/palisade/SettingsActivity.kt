package com.ivinova.palisade

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MenuItem
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import com.ivinova.palisade.update.AppUpdater
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.StorageController
import kotlin.concurrent.thread

class SettingsActivity : BaseActivity() {
    private lateinit var root: LinearLayout
    private val p get() = app.prefs
    private val dp get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Settings"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, (24 * dp).toInt()) }
        setContentView(ScrollView(this).apply { addView(root) }) // filled by onResume
    }

    override fun onResume() {
        super.onResume()
        render() // a password manager may have been chosen in Android's settings
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    private fun render() {
        root.removeAllViews()

        header("Search")
        item("Search engine", Search.engine(p)) {
            val names = Search.engines.keys.toTypedArray()
            AlertDialog.Builder(this).setTitle("Search engine")
                .setSingleChoiceItems(names, names.indexOf(Search.engine(p))) { d, i ->
                    p.edit().putString("engine", names[i]).apply(); d.dismiss(); render()
                }.show()
        }

        header("Passwords")
        switch("Let your password manager fill in logins", "Works with Bitwarden, 1Password, Proton Pass and others", PasswordAutofill.enabled(p)) {
            p.edit().putBoolean("autofill", it).apply(); render()
        }
        if (PasswordAutofill.enabled(p)) {
            val active = PasswordAutofill.serviceActive(this)
            val status = if (active) "Chosen in Android settings" else "None set up yet. Tap to choose one"
            item("Password manager", listOfNotNull(status, PasswordAutofill.settingsHint).joinToString("\n")) {
                PasswordAutofill.openSystemSettings(this)
            }
        }

        header("Appearance")
        switch("Address bar at the bottom", "Easier to reach with one hand", p.getBoolean("toolbar_bottom", false)) {
            p.edit().putBoolean("toolbar_bottom", it).apply(); render()
        }
        if (p.getBoolean("toolbar_bottom", false)) {
            switch("Hide toolbar while scrolling", "Scroll up to bring it back", p.getBoolean("toolbar_autohide", true)) {
                p.edit().putBoolean("toolbar_autohide", it).apply()
            }
        }

        header("Tabs")
        switch("Reopen your tabs", "Tabs stay open when you close Palisade. Private tabs never do", TabStore.reopen(p)) {
            p.edit().putBoolean("restore_tabs", it).apply()
        }

        header("Videos")
        switch("Picture-in-picture", "A fullscreen video keeps playing in a small window when you leave Palisade", p.getBoolean("pip", true)) {
            p.edit().putBoolean("pip", it).apply()
        }

        header("Private tabs")
        val enabled = Lock.enabled(p)
        switch("Lock private tabs", "Ask for your password before showing private tabs and private bookmarks", enabled) { on ->
            if (on) setPasswordDialog() else confirmPassword { Lock.disable(p); app.locked = false; render() }
        }
        if (enabled) {
            item("Change password") { confirmPassword { setPasswordDialog() } }
            if (Lock.biometricAvailable(this)) {
                switch("Unlock with fingerprint / face", "Password still works as a backup", Lock.biometricEnabled(p)) {
                    p.edit().putBoolean("lock_biometric", it).apply()
                }
            } else {
                item("Fingerprint / face unlock unavailable", "Set up a fingerprint or face unlock in Android settings first") {}
            }
            item("Lock", Lock.timeouts[Lock.timeoutMs(p)] ?: "After 5 minutes") {
                val keys = Lock.timeouts.keys.toList()
                AlertDialog.Builder(this).setTitle("Lock again after leaving the app")
                    .setSingleChoiceItems(Lock.timeouts.values.toTypedArray(), keys.indexOf(Lock.timeoutMs(p))) { d, i ->
                        p.edit().putLong("lock_timeout", keys[i]).apply(); d.dismiss(); render()
                    }.show()
            }
        }
        if (PasswordAutofill.enabled(p)) {
            switch("Password manager in private tabs", "It can see the site and may save the login, which outlasts the private tab", PasswordAutofill.enabledInPrivate(p)) {
                p.edit().putBoolean("autofill_private", it).apply()
            }
        }
        switch("Close private tabs when leaving Palisade", "Off: they stay until you exit Palisade. On: they close as soon as you switch away or lock the phone", p.getBoolean("private_close_on_leave", false)) {
            p.edit().putBoolean("private_close_on_leave", it).apply()
        }
        switch("Hide in recent apps", "Blank preview in the app switcher and block screenshots", p.getBoolean("secure", false)) {
            p.edit().putBoolean("secure", it).apply(); applySecure()
        }

        header("Ad blocking")
        item("uBlock Origin", "Filter lists, my filters, trusted sites") {
            val url = app.uBlockDashboard()
            if (url == null) toast(app.uBlockError ?: "uBlock Origin is still starting…")
            else openInTab(url)
        }

        header("YouTube")
        item("SponsorBlock", "Skip sponsors, intros & self-promo") {
            val url = app.sponsorBlockOptions()
            if (url == null) toast(app.sponsorBlockError ?: "SponsorBlock is still starting…")
            else openInTab(url)
        }
        val unhookOn = p.getBoolean("unhook", false)
        switch("Unhook", "Hide recommendations, Shorts, comments & other distractions. Installed from addons.mozilla.org", unhookOn) {
            app.setUnhook(it); render()
        }
        if (unhookOn) {
            item("Unhook options", "Choose what to hide") {
                app.unhookOptions { url ->
                    if (url == null) toast(app.unhookError ?: "Unhook is still starting…") else openInTab(url)
                }
            }
        }

        switch("Hide community posts", "Remove channel posts from feeds, search and channel pages", p.getBoolean("hide_posts", false)) {
            app.setHidePosts(it)
        }

        header("Updates")
        item("Check for updates", "Installed: version ${AppUpdater.installedVersionName(this)}") { Updater.palisade.check(this) }
        switch("Check automatically", "Once a day when Palisade opens", AppUpdater.autoEnabled(this)) {
            AppUpdater.setAutoEnabled(this, it)
        }

        header("Privacy")
        item("Site permissions", "Sites you allowed or blocked from using your location") { sitePermissions() }
        item("Clear history") {
            confirm("Clear all browsing history?") { app.db.clearHistory(); toast("History cleared") }
        }
        item("Clear cookies & cache", "Signs you out of websites") {
            confirm("Clear cookies, logins and cached files?") {
                app.runtime.storageController.clearData(
                    StorageController.ClearFlags.COOKIES or StorageController.ClearFlags.ALL_CACHES or
                        StorageController.ClearFlags.AUTH_SESSIONS
                )
                toast("Cleared")
            }
        }
    }

    /** Remembered location answers; tap one to forget it, so the site asks again. */
    private fun sitePermissions() {
        app.runtime.storageController.getAllPermissions().accept({ all ->
            val list = all.orEmpty().filter {
                it.permission == GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION &&
                    it.value != GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT
            }
            if (list.isEmpty()) { toast("No sites have asked yet"); return@accept }
            val labels = list.map {
                val v = if (it.value == GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW) "allowed" else "blocked"
                "${android.net.Uri.parse(it.uri).host ?: it.uri}: location $v"
            }.toTypedArray()
            AlertDialog.Builder(this).setTitle("Tap a site to forget it")
                .setItems(labels) { _, i ->
                    app.runtime.storageController.setPermission(list[i], GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT)
                    toast("Forgotten: the site will ask again")
                }
                .setNegativeButton("Close", null).show()
        }, { toast("Couldn't read site permissions") })
    }

    private fun openInTab(url: String) {
        setResult(RESULT_OK, Intent().putExtra(LibraryActivity.EXTRA_URL, url).putExtra(LibraryActivity.EXTRA_NEW_TAB, true))
        finish()
    }

    // ---- password dialogs

    private fun passwordField(hint: String) = EditText(this).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        isSingleLine = true
    }

    private fun setPasswordDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0) }
        val a = passwordField("New password (min. 4 characters)")
        val b = passwordField("Repeat password")
        box.addView(a); box.addView(b)
        val d = AlertDialog.Builder(this)
            .setTitle("Set password")
            .setMessage("There's no way to recover a forgotten password — you'd have to clear the app's data.")
            .setView(box)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { render() }
            .show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val pw = a.text.toString()
            when {
                pw.length < 4 -> a.error = "At least 4 characters"
                pw != b.text.toString() -> b.error = "Passwords don't match"
                else -> {
                    it.isEnabled = false
                    thread {
                        Lock.setPassword(p, pw)
                        runOnUiThread { app.locked = false; toast("Password set"); d.dismiss() }
                    }
                }
            }
        }
    }

    private fun confirmPassword(onOk: () -> Unit) {
        val input = passwordField("Current password")
        val box = LinearLayout(this).apply { setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0); addView(input, LinearLayout.LayoutParams(-1, -2)) }
        var ok = false
        val d = AlertDialog.Builder(this)
            .setTitle("Enter current password")
            .setView(box)
            .setPositiveButton("OK", null)
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { if (!ok) render() }
            .show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { btn ->
            btn.isEnabled = false
            val pw = input.text.toString()
            thread {
                val good = Lock.verify(p, pw)
                runOnUiThread {
                    btn.isEnabled = true
                    if (good) { ok = true; d.dismiss(); onOk() } else input.error = "Wrong password"
                }
            }
        }
    }

    private fun confirm(msg: String, action: () -> Unit) {
        AlertDialog.Builder(this).setMessage(msg)
            .setPositiveButton("OK") { _, _ -> action() }
            .setNegativeButton("Cancel", null).show()
    }

    // ---- simple rows

    private fun header(text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextColor(getColor(R.color.palisade_accent))
            setPadding((16 * dp).toInt(), (20 * dp).toInt(), (16 * dp).toInt(), (6 * dp).toInt())
        })
    }

    private fun texts(title: String, subtitle: String?) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(context).apply { text = title; textSize = 16f })
        if (subtitle != null) addView(TextView(context).apply { text = subtitle; textSize = 13f; alpha = 0.7f })
    }

    private fun rowLayout() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = (56 * dp).toInt()
        setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
        val attrs = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        background = attrs.getDrawable(0)
        attrs.recycle()
    }

    private fun item(title: String, subtitle: String? = null, onClick: () -> Unit) {
        val row = rowLayout()
        row.addView(texts(title, subtitle), LinearLayout.LayoutParams(0, -2, 1f))
        row.setOnClickListener { onClick() }
        root.addView(row)
    }

    private fun switch(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
        val row = rowLayout()
        row.addView(texts(title, subtitle), LinearLayout.LayoutParams(0, -2, 1f))
        val sw = SwitchCompat(this).apply { isChecked = checked; isClickable = false }
        row.addView(sw)
        row.setOnClickListener { sw.isChecked = !sw.isChecked; onChange(sw.isChecked) }
        root.addView(row)
    }
}
