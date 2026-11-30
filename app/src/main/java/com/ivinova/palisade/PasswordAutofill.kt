package com.ivinova.palisade

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager

/**
 * Lets the phone's password manager (Bitwarden, 1Password, Proton Pass, Google…) fill in logins on web pages.
 * GeckoView does the real work: it describes each page's form fields and the site's domain to Android's
 * autofill framework. Palisade only decides where that's allowed and points people to the system setting.
 */
object PasswordAutofill {
    fun enabled(p: SharedPreferences) = p.getBoolean("autofill", true)

    /**
     * Off by default: the password manager sees the site and any login typed, and may save it. That record
     * lives outside Palisade, so it would outlast the private tab.
     */
    fun enabledInPrivate(p: SharedPreferences) = p.getBoolean("autofill_private", false)

    /** Whether the password manager may see and fill forms in this tab. */
    fun allowed(p: SharedPreferences, private: Boolean): Boolean =
        enabled(p) && (!private || enabledInPrivate(p))

    /** True when a password manager is chosen in Android's settings and autofill is on. */
    fun serviceActive(context: Context): Boolean =
        context.getSystemService(AutofillManager::class.java)?.isEnabled == true

    /**
     * Opens Android's screen for choosing the password manager. Android 14+ has a link to it ("Passwords,
     * passkeys & accounts"; it only resolves with a package: URI). Older versions have no public link to the
     * autofill picker, so they get the Settings app.
     */
    fun openSystemSettings(context: Context) {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= 34) {
                // Settings.ACTION_CREDENTIAL_PROVIDER is public from API 35, but Android 14's Settings already has it.
                add(Intent("android.settings.CREDENTIAL_PROVIDER", Uri.parse("package:${context.packageName}")))
            }
            add(Intent(Settings.ACTION_SETTINGS))
        }
        for (intent in candidates) {
            try { context.startActivity(intent); return } catch (_: ActivityNotFoundException) {}
        }
    }

    /** Where to find the setting on Android versions that open the Settings app's home page. */
    val settingsHint: String? =
        if (Build.VERSION.SDK_INT >= 34) null else "In Settings: System → Languages & input → Autofill service"
}
