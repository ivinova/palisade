package com.ivinova.palisade

import com.ivinova.palisade.update.AppUpdater

/** Palisade's in-app updates from the GitHub releases of ivinova/palisade (see update/AppUpdater.kt). */
object Updater {
    val palisade = AppUpdater(
        appName = "Palisade",
        releaseTag = "latest",
        versionAsset = "version.json",
        pickApk = AppUpdater.byAbi("palisade-"),
    )

    /** Called once from App: lets the updater skip the app lock while Android's installer is open. */
    fun init(app: App) {
        AppUpdater.leavingHook = { app.skipLockOnce = true }
    }

    fun autoCheck(a: BaseActivity) = palisade.autoCheck(a)
}
