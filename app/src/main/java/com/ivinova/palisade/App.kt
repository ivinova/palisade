package com.ivinova.palisade

import android.app.Application
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import java.lang.reflect.Method
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Proxy
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

class Tab(var session: GeckoSession, val private: Boolean) {
    var title = ""
    var url = ""
    var canGoBack = false
    var canGoForward = false
    var progress = 100
    var pendingUrl: String? = null
    /** Back/forward history, scroll positions and form text, as Gecko last reported them. Saved with the tabs. */
    var state: GeckoSession.SessionState? = null
    /** A saved state to restore when the tab is first shown (restored tabs load lazily). */
    var pendingState: GeckoSession.SessionState? = null
    var desktop = false
    var fromLink = false
    /** How far the page is scrolled down; pull-to-refresh only works at the very top. */
    var scrollY = 0
    /** A small picture of the page for the tab switcher. Only kept in memory, never saved. */
    var thumb: android.graphics.Bitmap? = null
}

class App : Application(), DefaultLifecycleObserver {
    companion object {
        const val UBLOCK_ID = "uBlock0@raymondhill.net"
        const val TAG = "Palisade"
        const val UBLOCK_AMO = "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"
        const val SPONSORBLOCK_ID = "sponsorBlocker@ajay.app"
        const val SPONSORBLOCK_AMO = "https://addons.mozilla.org/firefox/downloads/latest/sponsorblock/latest.xpi"
        // Unhook's licence forbids redistribution, so it's never bundled: it's installed from AMO only
        // when the user switches it on in Settings → YouTube.
        const val UNHOOK_ID = "myallychou@gmail.com"
        const val UNHOOK_AMO = "https://addons.mozilla.org/firefox/downloads/latest/youtube-recommended-videos/latest.xpi"
    }

    lateinit var prefs: SharedPreferences
    lateinit var db: Db

    val runtime: GeckoRuntime by lazy {
        GeckoRuntime.create(this, privacySettings()).also { installUBlock(it) }
    }
    var uBlock: WebExtension? = null
    var sponsorBlock: WebExtension? = null
    /** Why SponsorBlock isn't running yet, if something went wrong. */
    var sponsorBlockError: String? = null
    var unhook: WebExtension? = null
    /** Why Unhook isn't running yet (still installing, or the install failed). */
    var unhookError: String? = null

    val tabs = mutableListOf<Tab>()
    var currentIndex = 0
    /** A Custom Tab's page moving into the browser ("Open in Palisade"); the browser picks it up and clears it. */
    var adoptedTab: Tab? = null

    /** True while the app is waiting for the password / biometrics. */
    var locked = false
    var lockShowing = false
    /** Set before opening a file picker etc. so coming back doesn't re-lock. */
    var skipLockOnce = false

    override fun onCreate() {
        super<Application>.onCreate()
        // GeckoView content processes also create the Application; only set up in the main process.
        if (getProcessName() != packageName) return
        prefs = getSharedPreferences("settings", MODE_PRIVATE)
        db = Db(this)
        Updater.init(this)
        // Survives the app being swiped away: lock only if we were away longer than the timeout.
        locked = Lock.enabled(prefs) && awayTooLong()
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
    }

    fun needsUnlock() = locked && Lock.enabled(prefs)

    /** Set by the browser screen: runs when the whole app goes to the background. */
    var onBackground: (() -> Unit)? = null

    override fun onStop(owner: LifecycleOwner) {
        prefs.edit().putLong("left_at", SystemClock.elapsedRealtime()).apply()
        onBackground?.invoke()
    }

    /** Time since the app last went to the background (elapsedRealtime resets on reboot → lock). */
    private fun awayTooLong(): Boolean {
        val leftAt = prefs.getLong("left_at", -1L)
        val now = SystemClock.elapsedRealtime()
        if (leftAt < 0 || leftAt > now) return true
        return now - leftAt >= Lock.timeoutMs(prefs)
    }

    override fun onStart(owner: LifecycleOwner) {
        if (skipLockOnce) { skipLockOnce = false; return }
        if (Lock.enabled(prefs) && awayTooLong()) locked = true
    }

    /**
     * Privacy-first engine settings. No crash handler and no telemetry delegate are registered, so the
     * engine has nowhere to send crash reports or usage data.
     */
    private fun privacySettings(): GeckoRuntimeSettings {
        val blocking = ContentBlocking.Settings.Builder()
            // Safe Browsing would regularly contact Google; uBlock Origin's malware lists cover this instead.
            .safeBrowsing(ContentBlocking.SafeBrowsing.NONE)
            .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.STRICT)
            .antiTracking(ContentBlocking.AntiTracking.DEFAULT or ContentBlocking.AntiTracking.STP)
            .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            .cookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            .build()
        return GeckoRuntimeSettings.Builder()
            .contentBlocking(blocking)
            .remoteDebuggingEnabled(false)
            .consoleOutput(false)
            .globalPrivacyControlEnabled(true)
            .configFilePath(enginePrefsFile())
            .build()
    }

    /**
     * Engine preferences GeckoView has no setting for, in the YAML config file it reads at startup.
     *
     * Passkeys (WebAuthn) are off: on Android GeckoView handles them through Google's FIDO library, which
     * Palisade leaves out (app/build.gradle.kts). With the API off, sites offer their other sign-in methods
     * instead of calling into code that isn't there.
     */
    private fun enginePrefsFile(): String {
        val file = java.io.File(filesDir, "geckoview-config.yaml")
        file.writeText("prefs:\n  security.webauth.webauthn: false\n")
        return file.absolutePath
    }

    /** Why uBlock Origin isn't running yet, if something went wrong. */
    var uBlockError: String? = null

    private fun installUBlock(rt: GeckoRuntime) {
        val ctl = rt.webExtensionController
        // Allow the (one-time) install of uBlock Origin from addons.mozilla.org without asking.
        ctl.promptDelegate = autoApprove()
        installBgPlay(ctl)
        installSponsorBlock(ctl)
        if (prefs.getBoolean("unhook", false)) setUnhook(true, ctl)
        setHidePosts(prefs.getBoolean("hide_posts", false), ctl)
        ctl.list().accept({ list ->
            val existing = list?.firstOrNull { it.id == UBLOCK_ID }
            if (existing != null && !existing.isBuiltIn) ready(ctl, existing)  // already installed from AMO
            else installBuiltIn(ctl)
        }, { installBuiltIn(ctl) })
    }

    /**
     * The install-prompt API differs between GeckoView versions (onInstallPrompt / onInstallPromptRequest),
     * so answer "allow" through a dynamic proxy that works with whichever one exists.
     */
    private fun autoApprove(): WebExtensionController.PromptDelegate {
        val iface = WebExtensionController.PromptDelegate::class.java
        return Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { proxy, method, args ->
            when {
                method.name == "toString" -> "PalisadePromptDelegate"
                method.name == "hashCode" -> System.identityHashCode(proxy)
                method.name == "equals" -> proxy === args?.getOrNull(0)
                method.name.startsWith("onInstallPrompt") -> GeckoResult.fromValue(allowValue(method))
                else -> null
            }
        } as WebExtensionController.PromptDelegate
    }

    private fun allowValue(m: Method): Any? {
        val t = m.genericReturnType as? ParameterizedType ?: return AllowOrDeny.ALLOW
        val cls = t.actualTypeArguments.firstOrNull() as? Class<*> ?: return AllowOrDeny.ALLOW
        if (cls == AllowOrDeny::class.java) return AllowOrDeny.ALLOW
        // e.g. WebExtension.PermissionPromptResponse(Boolean granted, Boolean privateMode, ...): all true.
        val ctor = cls.constructors.maxByOrNull { it.parameterCount } ?: return null
        val values = ctor.parameterTypes.map { p ->
            when (p) {
                java.lang.Boolean::class.java, java.lang.Boolean.TYPE -> true
                else -> null
            }
        }
        return runCatching { ctor.newInstance(*values.toTypedArray()) }.getOrNull()
    }

    /** Small built-in helper that keeps YouTube/Vimeo playing in the background. */
    private fun installBgPlay(ctl: WebExtensionController) {
        ctl.ensureBuiltIn("resource://android/assets/extensions/bgplay/", "bgplay@palisade.ivinova").accept({ ext ->
            if (ext != null && !ext.metaData.allowedInPrivateBrowsing) ctl.setAllowedInPrivateBrowsing(ext, true)
        }, { t -> Log.e(TAG, "background play helper failed", t) })
        // Extra hiding rules for YouTube layouts Unhook misses. Does nothing unless Unhook's switches are on.
        ctl.ensureBuiltIn("resource://android/assets/extensions/unhookfix/", "unhookfix@palisade.ivinova").accept({ ext ->
            if (ext != null && !ext.metaData.allowedInPrivateBrowsing) ctl.setAllowedInPrivateBrowsing(ext, true)
        }, { t -> Log.e(TAG, "Unhook fixes failed", t) })
    }

    /** SponsorBlock: skips sponsor segments, intros, self-promo etc. in YouTube videos. Bundled like uBlock. */
    private fun installSponsorBlock(ctl: WebExtensionController) {
        fun ready(ext: WebExtension) {
            sponsorBlock = ext
            sponsorBlockError = null
            if (!ext.metaData.allowedInPrivateBrowsing) {
                ctl.setAllowedInPrivateBrowsing(ext, true).accept({ e -> if (e != null) sponsorBlock = e },
                    { t -> Log.w(TAG, "SponsorBlock private mode", t) })
            }
        }
        fun fromAmo(why: String) {
            sponsorBlockError = "Installing from addons.mozilla.org… (built-in failed: $why)"
            ctl.install(SPONSORBLOCK_AMO).accept({ ext ->
                if (ext != null) ready(ext) else sponsorBlockError = "Install from addons.mozilla.org returned nothing"
            }, { t ->
                Log.e(TAG, "SponsorBlock AMO install failed", t)
                sponsorBlockError = "Couldn't install SponsorBlock: ${t?.message ?: t}. Built-in error: $why"
            })
        }
        ctl.list().accept({ list ->
            val existing = list?.firstOrNull { it.id == SPONSORBLOCK_ID }
            if (existing != null && !existing.isBuiltIn) { ready(existing); return@accept }
            ctl.ensureBuiltIn("resource://android/assets/extensions/sponsorblock/", SPONSORBLOCK_ID).accept({ ext ->
                if (ext != null) ready(ext) else fromAmo("built-in returned nothing")
            }, { t ->
                Log.e(TAG, "SponsorBlock built-in failed", t)
                fromAmo(t?.message ?: t.toString())
            })
        }, { t -> Log.e(TAG, "SponsorBlock: listing extensions failed", t) })
    }

    fun sponsorBlockOptions(): String? {
        val meta = sponsorBlock?.metaData ?: return null
        return meta.optionsPageUrl ?: (meta.baseUrl + "options/options.html")
    }

    /**
     * Unhook: hides YouTube recommendations, Shorts, comments etc. Switching it off only disables the
     * add-on, so its own settings survive switching it back on later.
     */
    fun setUnhook(on: Boolean, ctl: WebExtensionController = runtime.webExtensionController) {
        prefs.edit().putBoolean("unhook", on).apply()
        ctl.list().accept({ list ->
            val existing = list?.firstOrNull { it.id == UNHOOK_ID }
            when {
                !on -> {
                    unhook = null
                    if (existing != null && existing.metaData.enabled)
                        ctl.disable(existing, WebExtensionController.EnableSource.USER)
                }
                existing == null -> {
                    unhookError = "Installing Unhook from addons.mozilla.org…"
                    ctl.install(UNHOOK_AMO).accept({ ext ->
                        if (ext != null) unhookReady(ctl, ext) else unhookError = "Install from addons.mozilla.org returned nothing"
                    }, { t ->
                        Log.e(TAG, "Unhook install failed", t)
                        unhookError = "Couldn't install Unhook: ${t?.message ?: t}"
                    })
                }
                !existing.metaData.enabled -> ctl.enable(existing, WebExtensionController.EnableSource.USER)
                    .accept({ ext -> unhookReady(ctl, ext ?: existing) }, { t -> Log.e(TAG, "Unhook enable failed", t) })
                else -> unhookReady(ctl, existing)
            }
        }, { t -> Log.e(TAG, "Unhook: listing extensions failed", t) })
    }

    private fun unhookReady(ctl: WebExtensionController, ext: WebExtension) {
        unhook = ext
        unhookError = null
        if (!ext.metaData.allowedInPrivateBrowsing) {
            ctl.setAllowedInPrivateBrowsing(ext, true).accept({ e -> if (e != null) unhook = e },
                { t -> Log.w(TAG, "Unhook private mode", t) })
        }
    }

    /**
     * Hides YouTube community posts (Unhook has no switch for them). A tiny built-in add-on of CSS rules,
     * enabled or disabled to follow the setting; works with or without Unhook.
     */
    fun setHidePosts(on: Boolean, ctl: WebExtensionController = runtime.webExtensionController) {
        prefs.edit().putBoolean("hide_posts", on).apply()
        ctl.ensureBuiltIn("resource://android/assets/extensions/hideposts/", "hideposts@palisade.ivinova").accept({ ext ->
            if (ext == null) return@accept
            if (!ext.metaData.allowedInPrivateBrowsing) ctl.setAllowedInPrivateBrowsing(ext, true)
            if (on && !ext.metaData.enabled) ctl.enable(ext, WebExtensionController.EnableSource.USER)
            if (!on && ext.metaData.enabled) ctl.disable(ext, WebExtensionController.EnableSource.USER)
        }, { t -> Log.e(TAG, "hide posts add-on failed", t) })
    }

    /**
     * Unhook has no options page; its toolbar popup holds all the switches, and works fine as a tab.
     * The add-on object handed back by install/enable can still have an empty baseUrl, so look it up fresh.
     */
    fun unhookOptions(done: (String?) -> Unit) {
        runtime.webExtensionController.list().accept({ list ->
            val meta = list?.firstOrNull { it.id == UNHOOK_ID && it.metaData.enabled }?.metaData
            val base = meta?.baseUrl?.takeIf { it.startsWith("moz-extension://") }
            done(meta?.optionsPageUrl ?: base?.let { it.trimEnd('/') + "/popup.html" })
        }, { done(null) })
    }

    private fun installBuiltIn(ctl: WebExtensionController) {
        ctl.ensureBuiltIn("resource://android/assets/extensions/ublock/", UBLOCK_ID).accept({ ext ->
            if (ext != null) ready(ctl, ext) else installFromAmo(ctl, "built-in returned nothing")
        }, { t ->
            Log.e(TAG, "uBlock built-in failed", t)
            installFromAmo(ctl, t?.message ?: t.toString())
        })
    }

    private fun installFromAmo(ctl: WebExtensionController, why: String) {
        uBlockError = "Installing from addons.mozilla.org… (built-in failed: $why)"
        ctl.install(UBLOCK_AMO).accept({ ext ->
            if (ext != null) ready(ctl, ext) else uBlockError = "Install from addons.mozilla.org returned nothing"
        }, { t ->
            Log.e(TAG, "uBlock AMO install failed", t)
            uBlockError = "Couldn't install uBlock Origin: ${t?.message ?: t}. Built-in error: $why"
        })
    }

    private fun ready(ctl: WebExtensionController, ext: WebExtension) {
        uBlock = ext
        uBlockError = null
        if (!ext.metaData.allowedInPrivateBrowsing) {
            ctl.setAllowedInPrivateBrowsing(ext, true).accept({ e -> if (e != null) uBlock = e },
                { t -> Log.w(TAG, "uBlock private mode", t) })
        }
    }

    fun uBlockDashboard(): String? {
        val meta = uBlock?.metaData ?: return null
        return meta.optionsPageUrl ?: (meta.baseUrl + "dashboard.html")
    }
}
