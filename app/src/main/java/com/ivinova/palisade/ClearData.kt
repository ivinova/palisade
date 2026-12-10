package com.ivinova.palisade

import androidx.appcompat.app.AlertDialog

/**
 * "Clear browsing data", the way browsers usually offer it: the last hour, the last 7 days or everything.
 * Normal and private are cleared separately; each only touches its own side.
 */
object ClearData {
    private const val HOUR = 3_600_000L
    private val ranges = linkedMapOf("Last hour" to HOUR, "Last 7 days" to 7 * 24 * HOUR, "All time" to 0L)

    /**
     * History is cleared for the chosen time. Gecko can only clear cookies and site data all at once, so private
     * logins go only with "All time"; that also forgets private site permissions.
     */
    fun ask(a: BaseActivity, private: Boolean, done: () -> Unit = {}) {
        val names = ranges.keys.toTypedArray()
        var pick = 0
        AlertDialog.Builder(a)
            .setTitle(if (private) "Clear private data" else "Clear history")
            .setSingleChoiceItems(names, pick) { _, i -> pick = i }
            .setPositiveButton("Clear") { _, _ ->
                val span = ranges.getValue(names[pick])
                val all = span == 0L
                a.app.db.clearHistory(if (all) 0L else System.currentTimeMillis() - span, private)
                if (private && all) {
                    a.app.runtime.storageController.clearDataForSessionContext(App.PRIVATE_CONTEXT)
                    SitePermissions.forgetPrivate()
                }
                a.toast(when {
                    private && all -> "Private history cleared and signed out of private sites"
                    private -> "Private history cleared. Logins stay: choose All time to sign out too"
                    else -> "History cleared"
                })
                done()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
