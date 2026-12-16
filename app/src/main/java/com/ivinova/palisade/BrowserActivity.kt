package com.ivinova.palisade

import android.app.PictureInPictureParams
import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AutoCompleteTextView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.Filter
import android.widget.Filterable
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.ContentDelegate
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebResponse
import kotlin.math.abs

class BrowserActivity : BaseActivity() {
    private lateinit var geckoView: PullGeckoView
    private lateinit var swipe: PullRefreshLayout
    private lateinit var urlBar: AutoCompleteTextView
    private lateinit var home: Home
    private lateinit var progress: ProgressBar
    private lateinit var toolbar: LinearLayout
    private lateinit var chrome: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var urlBox: LinearLayout
    private lateinit var tabsBtn: TextView
    private lateinit var shieldBtn: ImageView
    private lateinit var reloadBtn: ImageView
    private lateinit var backBtn: ImageView
    private lateinit var forwardBtn: ImageView
    private lateinit var navButtons: List<ImageView>
    private lateinit var findBar: LinearLayout
    private lateinit var findText: EditText
    private lateinit var findCount: TextView
    private lateinit var findButtons: List<ImageView>
    /** The search engine picker under the address bar, and the engine picked for this one search (null: your default). */
    private lateinit var quickSearch: View
    private lateinit var quickSearchRow: LinearLayout
    private var searchWith: String? = null
    /** What the address bar held when you tapped into it (the page's URL), so a tap on an engine can tell typing from not. */
    private var urlOnFocus = ""

    /** Toolbar at the bottom (default) or top, and whether it hides while scrolling down. */
    private var bottomBar = true
    private var autoHide = true
    private var chromeHidden = false
    private var lastScrollY = 0
    private var chromeHeight = 0
    /** The button row, and the bar along the bottom it moves into when the address bar is at the top. */
    private lateinit var navbar: View
    private lateinit var bottomNav: FrameLayout
    private var bottomNavHeight = 0
    /** Address bar at the top, buttons at the bottom (the default). */
    private var splitBar = false
    private var layoutKey = ""

    private val prompts = Prompts(this)

    private val sitePermissions = SitePermissions(this)
    private val tabs get() = app.tabs
    private var current: Tab? = null
    private var fullScreen = false

    /** History, bookmarks, downloads and settings can send back a URL to open. */
    private val pick = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val url = r.data?.getStringExtra(LibraryActivity.EXTRA_URL) ?: return@registerForActivityResult
        if (r.data?.getBooleanExtra(LibraryActivity.EXTRA_NEW_TAB, false) == true) newTab(url, current?.private ?: false)
        else load(url)
    }

    // ---------------------------------------------------------------- private-tab lock

    private var afterUnlock: (() -> Unit)? = null
    private var onUnlockCancel: (() -> Unit)? = null
    private val unlockLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val action = if (r.resultCode == RESULT_OK) afterUnlock else onUnlockCancel
        afterUnlock = null
        onUnlockCancel = null
        action?.invoke()
    }

    override val showsPrivate get() = current?.private == true

    /** Runs [action] now, or after the password when the app lock is on and private tabs are locked. */
    private fun unlockThen(cancel: () -> Unit = {}, action: () -> Unit) {
        if (!app.needsUnlock()) { action(); return }
        if (app.lockShowing) return
        app.lockShowing = true
        afterUnlock = action
        onUnlockCancel = cancel
        unlockLauncher.launch(Intent(this, LockActivity::class.java).putExtra(LockActivity.EXTRA_PRIVATE_TAB, true))
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    /** Coming back to Palisade on a private tab after the lock timeout: password, or Back to your normal tabs. */
    override fun checkLock() {
        if (showsPrivate) unlockThen(cancel = { leavePrivate() }) {}
    }

    /** Switches to a normal tab (or a new one), hiding the private tabs. */
    private fun leavePrivate() {
        val normal = tabs.lastOrNull { !it.private }
        if (normal != null) select(normal) else newTab(null, false)
    }

    private fun openPrivateTab(url: String?) = unlockThen { newTab(url, true) }

    /** ⋮ → Lock private tabs: hides them now; they need the password again. */
    private fun lockNow() {
        app.locked = true
        if (current?.private == true) leavePrivate()
        toast("Private tabs locked")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        setContentView(R.layout.activity_browser)
        geckoView = findViewById(R.id.gecko)
        swipe = findViewById(R.id.swipe)
        urlBar = findViewById(R.id.url)
        progress = findViewById(R.id.progress)
        toolbar = findViewById(R.id.toolbar)
        chrome = findViewById(R.id.chrome)
        navbar = findViewById(R.id.navbar)
        bottomNav = findViewById(R.id.bottomNav)
        content = findViewById(R.id.content)
        urlBox = findViewById(R.id.urlBox)
        tabsBtn = findViewById(R.id.tabs)
        shieldBtn = findViewById(R.id.shield)
        reloadBtn = findViewById(R.id.reload)
        backBtn = findViewById(R.id.back)
        forwardBtn = findViewById(R.id.forward)
        navButtons = listOf(backBtn, forwardBtn, findViewById(R.id.newTab), findViewById(R.id.menu))
        findBar = findViewById(R.id.findBar)
        findText = findViewById(R.id.findText)
        findCount = findViewById(R.id.findCount)
        findButtons = listOf(findViewById(R.id.findPrev), findViewById(R.id.findNext), findViewById(R.id.findClose))
        quickSearch = findViewById(R.id.quickSearch)
        quickSearchRow = findViewById(R.id.quickSearchRow)

        setupUrlBar()
        setupFind()
        setupTabSwipe()
        app.onBackground = { onAppBackground() }
        findViewById<View>(R.id.tabsButton).setOnClickListener { showTabs() }
        findViewById<View>(R.id.menu).setOnClickListener { showMenu() }
        findViewById<View>(R.id.newTab).setOnClickListener { newTab(null, current?.private ?: false); focusUrlBar() }
        backBtn.setOnClickListener { current?.takeIf { it.canGoBack }?.session?.goBack() }
        forwardBtn.setOnClickListener { current?.takeIf { it.canGoForward }?.session?.goForward() }
        reloadBtn.setOnClickListener {
            val t = current ?: return@setOnClickListener
            if (t.progress in 1..99) t.session.stop() else t.session.reload()
        }
        shieldBtn.setOnClickListener { showShield() }
        setupPullToRefresh()
        home = Home(this, app.db, onSearch = { focusUrlBar() },
            onOpen = { load(it.url) }, onLongPress = { bookmarkOptions(it) })
        chrome.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            if (bottom - top != chromeHeight) { chromeHeight = bottom - top; chrome.post { layoutForChrome() } }
        }
        bottomNav.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            if (bottom - top != bottomNavHeight) { bottomNavHeight = bottom - top; bottomNav.post { layoutForChrome() } }
        }
        onBackPressedDispatcher.addCallback(this) { handleBack() }

        if (savedInstanceState == null && !TabStore.reopen(app.prefs)) {
            // A fresh launch with "Reopen your tabs" off: start clean on the bookmarks page. Tabs can still be
            // in memory if a background video kept the app running.
            tabs.forEach { runCatching { it.session.close() } }
            tabs.clear()
            TabStore.clear(this)
        }
        if (tabs.isNotEmpty()) {
            // Still in memory (a background video kept Palisade running, or a Custom Tab was moved here).
            tabs.forEach { attach(it) }
            select(tabs.getOrElse(app.currentIndex) { tabs.last() })
        } else restoreTabs() // after closing Palisade, or after Android stopped it to free memory
        val fromIntent = if (savedInstanceState == null) intentUrl(intent) else null
        if (adoptTab()) Unit
        else if (fromIntent != null) newTab(fromIntent, false)
        else if (tabs.isEmpty()) newTab(null, false)
        if (savedInstanceState == null) Updater.autoCheck(this)
    }

    override fun onResume() {
        super.onResume()
        applyToolbarPosition() // may have changed in Settings
        current?.let { geckoView.setAutofillEnabled(PasswordAutofill.allowed(app.prefs, it.private)) } // likewise
        home.refresh() // bookmarks may have changed in the Bookmarks screen
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!adoptTab()) intentUrl(intent)?.let { newTab(it, false) }
    }

    /** "Open in Palisade" from a Custom Tab: its page becomes a tab here, already loaded. */
    private fun adoptTab(): Boolean {
        val tab = app.adoptedTab ?: return false
        app.adoptedTab = null
        attach(tab)
        tabs.add(tab)
        select(tab)
        return true
    }

    override fun onStop() {
        super.onStop()
        saveTabs()
    }

    override fun onDestroy() {
        app.onBackground = null
        geckoView.releaseSession()
        if (isFinishing) {
            // Palisade was exited (swiped away, or Back from the last page). Private tabs end here even if a
            // background video keeps the process alive; they're never saved, so a full restart drops them too.
            tabs.filter { it.private }.forEach { runCatching { it.session.close() }; tabs.remove(it) }
            SitePermissions.forgetPrivate()
            current = null
        }
        super.onDestroy()
    }

    /** Palisade went to the background (home button, app switcher, screen off). */
    private fun onAppBackground() {
        if (!app.prefs.getBoolean("private_close_on_leave", false)) return
        if (app.skipLockOnce) return // just picking a file or installing an update: you're coming right back
        if (isInPictureInPictureMode) return // a private video still playing in its little window
        val private = tabs.filter { it.private }
        if (private.isEmpty()) return
        closeFind()
        private.forEach { closeTab(it) }
    }

    // ---------------------------------------------------------------- picture-in-picture

    /** A fullscreen video that's playing shrinks into a floating window when you leave Palisade. */
    private fun pipWanted() = fullScreen && MediaService.playing && app.prefs.getBoolean("pip", true) &&
        packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun pipParams(): PictureInPictureParams {
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(pipWanted()).setSeamlessResizeEnabled(true)
        return b.build()
    }

    /** Android 12+ enters PiP by itself (smooth animation) when this says so. */
    private fun updatePip() {
        if (Build.VERSION.SDK_INT >= 31) runCatching { setPictureInPictureParams(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && pipWanted()) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        // Closing the little window (rather than tapping it to go back to Palisade) stops the video.
        if (!inPip && lifecycle.currentState == Lifecycle.State.CREATED) MediaService.media?.pause()
    }

    // ---------------------------------------------------------------- tabs

    /** Private tabs share one container: logged in there means logged in in every private tab, and nowhere else. */
    private fun createSession(private: Boolean) = GeckoSession(
        GeckoSessionSettings.Builder().apply { if (private) contextId(App.PRIVATE_CONTEXT) }.build()
    )

    private fun newTab(
        url: String?, private: Boolean, select: Boolean = true, lazy: Boolean = false, index: Int = tabs.size,
        state: GeckoSession.SessionState? = null,
    ): Tab {
        val tab = Tab(createSession(private), private)
        attach(tab)
        tab.session.open(app.runtime)
        tabs.add(index.coerceIn(0, tabs.size), tab)
        if (url != null) {
            tab.url = url
            when {
                lazy && state != null -> tab.pendingState = state
                lazy -> tab.pendingUrl = url
                state != null -> tab.session.restoreState(state)
                else -> tab.session.loadUri(url)
            }
        }
        if (select) {
            select(tab)
            // Empty tab shows the bookmarks start page; only pop up the keyboard if there's nothing to show.
            if (url == null && !home.hasBookmarks(private)) focusUrlBar()
        } else updateUi()
        return tab
    }

    private fun select(tab: Tab) {
        if (tab.private && current?.private != true && app.needsUnlock()) {
            // Private tabs stay hidden until you enter the password.
            unlockThen(cancel = { if (current == null) leavePrivate() }) { if (tab in tabs) select(tab) }
            return
        }
        if (current !== tab) { closeFind(); current?.session?.setActive(false) }
        current = tab
        app.currentIndex = tabs.indexOf(tab)
        geckoView.releaseSession()
        // Before setSession: GeckoView connects the session to Android autofill only if this is on.
        geckoView.setAutofillEnabled(PasswordAutofill.allowed(app.prefs, tab.private))
        geckoView.setSession(tab.session)
        tab.session.setActive(true)
        tab.pendingState?.let { tab.pendingState = null; tab.state = it; tab.session.restoreState(it) }
        tab.pendingUrl?.let { tab.pendingUrl = null; tab.session.loadUri(it) }
        if (fullScreen) setFullScreen(false)
        swipe.isRefreshing = false
        lastScrollY = tab.scrollY
        showChrome()
        updateUi()
    }

    /** A normal tab you closed, with its back/forward history, so ⋮ → Reopen closed tab or Undo can bring it back. */
    private class ClosedTab(val url: String, val title: String, val state: GeckoSession.SessionState?, val index: Int)

    /** Newest last. Only in memory, and never private tabs: closing one of those still leaves no trace. */
    private val closedTabs = ArrayDeque<ClosedTab>()

    private fun closeTab(tab: Tab) {
        val idx = tabs.indexOf(tab)
        if (idx < 0) return
        if (!tab.private && tab.url.isNotEmpty() && !tab.url.startsWith("about:")) {
            closedTabs.addLast(ClosedTab(tab.url, tab.title, tab.state ?: tab.pendingState, idx))
            if (closedTabs.size > 20) closedTabs.removeFirst()
        }
        tabs.removeAt(idx)
        if (tab === current) { geckoView.releaseSession(); current = null }
        tab.session.close()
        if (tab.private && tabs.none { it.private }) SitePermissions.forgetPrivate()
        when {
            tabs.isEmpty() -> newTab(null, false)
            current == null -> select(tabs[minOf(idx, tabs.size - 1)])
            else -> { app.currentIndex = tabs.indexOf(current!!); updateUi() }
        }
    }

    /** Brings back the tab closed last, where it was, and switches to it. False if there's none. */
    private fun reopenClosedTab(): Boolean {
        val c = closedTabs.removeLastOrNull() ?: return false
        // The empty tab Palisade opens after you close the last one is just a stand-in: replace it.
        val placeholder = tabs.singleOrNull()?.takeIf { !it.private && it.url.isEmpty() }
        newTab(c.url, false, index = c.index, state = c.state).title = c.title
        placeholder?.let { closeTab(it) }
        return true
    }

    private fun closePrivateTabs() {
        tabs.filter { it.private }.forEach { closeTab(it) }
        toast("Private tabs closed")
    }

    /** Normal tabs only: private tabs are never written to disk. */
    private fun saveTabs() {
        val normal = tabs.filter { !it.private && it.url.isNotEmpty() && !it.url.startsWith("about:") }
        TabStore.save(this, normal, normal.indexOf(current))
    }

    private fun restoreTabs() {
        val (saved, cur) = TabStore.load(this)
        if (saved.isEmpty()) return
        // Only the selected tab loads now; the others load when you switch to them.
        saved.forEach { s -> newTab(s.url, false, select = false, lazy = true, state = s.state).title = s.title }
        select(tabs[cur.coerceIn(0, tabs.size - 1)])
    }

    // ---------------------------------------------------------------- Gecko delegates

    private fun attach(tab: Tab) {
        val s = tab.session
        s.promptDelegate = prompts
        s.permissionDelegate = sitePermissions.delegate(tab.private)

        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession, url: String?,
                perms: List<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean
            ) {
                tab.url = url ?: ""
                if (tab === current) updateUi()
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                tab.canGoBack = canGoBack
                if (tab === current) updateNav()
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                tab.canGoForward = canGoForward
                if (tab === current) updateNav()
            }

            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
                val scheme = Uri.parse(request.uri).scheme?.lowercase() ?: return null
                if (scheme in webSchemes) return null
                openExternal(request.uri, request.hasUserGesture)
                return GeckoResult.fromValue(AllowOrDeny.DENY)
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                // Links with target=_blank / window.open: Gecko opens the session we return.
                val t = Tab(createSession(tab.private), tab.private).apply { fromLink = true; url = uri }
                attach(t)
                tabs.add(tabs.indexOf(tab) + 1, t)
                geckoView.post { if (t in tabs) select(t) }
                return GeckoResult.fromValue(t.session)
            }
        }

        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                tab.progress = 5
                tab.scrollY = 0
                if (tab === current) { lastScrollY = 0; showChrome(); updateUi() }
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                tab.progress = 100
                if (tab === current) { swipe.isRefreshing = false; updateUi(); refreshThumbSoon() }
            }

            override fun onProgressChange(session: GeckoSession, p: Int) {
                tab.progress = p
                if (tab === current) updateProgress()
            }

            override fun onSessionStateChange(session: GeckoSession, state: GeckoSession.SessionState) {
                tab.state = state
            }
        }

        s.contentDelegate = object : ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                tab.title = title ?: ""
                if (tab.url.startsWith("http") && tab.title.isNotEmpty()) app.db.setTitle(tab.url, tab.title, tab.private)
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (tab === current) setFullScreen(fullScreen)
            }

            override fun onCloseRequest(session: GeckoSession) = closeTab(tab)

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                Downloads.save(this@BrowserActivity, response)
            }

            override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: ContentDelegate.ContextElement) {
                showContextMenu(tab, element)
            }

            override fun onCrash(session: GeckoSession) = recover(tab)
            override fun onKill(session: GeckoSession) = recover(tab)
        }

        s.mediaSessionDelegate = object : MediaSession.Delegate {
            override fun onActivated(session: GeckoSession, mediaSession: MediaSession) {
                MediaService.media = mediaSession
                MediaService.title = tab.title
                MediaService.artist = ""
                askNotificationPermission()
            }

            override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
                if (MediaService.media === mediaSession) {
                    MediaService.media = null
                    MediaService.playing = false
                    MediaService.update(this@BrowserActivity)
                }
            }

            override fun onMetadata(session: GeckoSession, mediaSession: MediaSession, meta: MediaSession.Metadata) {
                if (MediaService.media !== mediaSession) return
                MediaService.title = meta.title?.takeIf { it.isNotBlank() } ?: tab.title
                MediaService.artist = meta.artist ?: ""
                MediaService.update(this@BrowserActivity)
            }

            override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
                MediaService.media = mediaSession
                if (MediaService.title.isEmpty()) MediaService.title = tab.title
                MediaService.playing = true
                updatePip()
                MediaService.update(this@BrowserActivity)
            }

            override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
                if (MediaService.media !== mediaSession) return
                MediaService.playing = false
                updatePip()
                MediaService.update(this@BrowserActivity)
            }

            override fun onStop(session: GeckoSession, mediaSession: MediaSession) = onPause(session, mediaSession)
        }

        s.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                tab.scrollY = scrollY
                if (tab === current) { onPageScroll(scrollY); refreshThumbSoon() }
            }
        }

        s.historyDelegate = object : GeckoSession.HistoryDelegate {
            override fun onVisited(session: GeckoSession, url: String, lastVisitedURL: String?, flags: Int): GeckoResult<Boolean> {
                val top = flags and GeckoSession.HistoryDelegate.VISIT_TOP_LEVEL != 0
                val redirect = flags and GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE != 0
                if (!top || redirect || !url.startsWith("http")) return GeckoResult.fromValue(false)
                app.db.addVisit(url, tab.private)
                return GeckoResult.fromValue(true)
            }
        }
    }

    private var askedNotifications = false

    /** Android 13+ needs permission to show the "now playing" notification. */
    private fun askNotificationPermission() {
        if (askedNotifications || android.os.Build.VERSION.SDK_INT < 33) return
        askedNotifications = true
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    /** The tab's content process died: give it a fresh session and reload. */
    private fun recover(tab: Tab) {
        val wasCurrent = tab === current
        if (wasCurrent) geckoView.releaseSession()
        runCatching { tab.session.close() }
        tab.session = createSession(tab.private)
        attach(tab)
        tab.session.open(app.runtime)
        val state = tab.state
        when {
            state != null -> if (wasCurrent) tab.session.restoreState(state) else tab.pendingState = state // keeps Back working
            tab.url.isNotEmpty() -> if (wasCurrent) tab.session.loadUri(tab.url) else tab.pendingUrl = tab.url
        }
        if (wasCurrent) select(tab)
    }

    // ---------------------------------------------------------------- UI

    private fun updateUi() {
        val t = current ?: return
        applyToolbarPosition() // follows the page: top on YouTube, your setting everywhere else
        home.show(t.url.isEmpty() || t.url == "about:blank", t.private)
        if (!urlBar.hasFocus()) urlBar.setText(displayUrl(t.url), false)
        updateProgress()
        updateNav()
        tabsBtn.text = if (tabs.size > 99) ":D" else tabs.size.toString()
        urlBar.imeOptions = if (t.private) urlBar.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            else urlBar.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING.inv()
        val c = { id: Int -> ContextCompat.getColor(this, id) }
        val surface = if (t.private) c(R.color.palisade_private_surface) else c(R.color.palisade_surface)
        val fg = if (t.private) Color.WHITE else c(R.color.palisade_on)
        chrome.setBackgroundColor(surface)
        bottomNav.setBackgroundColor(surface)
        urlBox.background.mutate().setTint(if (t.private) c(R.color.palisade_private_field) else c(R.color.palisade_field))
        urlBar.setTextColor(fg)
        urlBar.setHintTextColor(if (t.private) 0xB3FFFFFF.toInt() else c(R.color.palisade_muted))
        tabsBtn.setTextColor(fg)
        // An outlined rounded square with the number of tabs inside. Drawn here rather than tinted,
        // because tinting the outline drawable filled it in and hid the number.
        tabsBtn.background = GradientDrawable().apply {
            cornerRadius = dp(5).toFloat()
            setStroke(dp(2), fg)
        }
        navButtons.forEach { it.imageTintList = ColorStateList.valueOf(fg) }
        reloadBtn.imageTintList = ColorStateList.valueOf(fg)
        findButtons.forEach { it.imageTintList = ColorStateList.valueOf(fg) }
        findText.background.mutate().setTint(if (t.private) c(R.color.palisade_private_field) else c(R.color.palisade_field))
        findText.setTextColor(fg)
        findText.setHintTextColor(if (t.private) 0xB3FFFFFF.toInt() else c(R.color.palisade_muted))
        findCount.setTextColor(if (t.private) 0xB3FFFFFF.toInt() else c(R.color.palisade_muted))
        // The Palisade logo in its own colors; in private tabs the private icon in white.
        shieldBtn.setImageResource(if (t.private) R.drawable.ic_private else R.drawable.ic_logo_mark)
        shieldBtn.imageTintList = if (t.private) ColorStateList.valueOf(Color.WHITE) else null
        window.statusBarColor = surface
        window.navigationBarColor = surface
        WindowCompat.getInsetsController(window, window.decorView).apply {
            val light = !t.private && resources.getBoolean(R.bool.palisade_light)
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }

    private fun updateNav() {
        val t = current ?: return
        backBtn.alpha = if (t.canGoBack) 1f else 0.35f
        forwardBtn.alpha = if (t.canGoForward) 1f else 0.35f
    }

    // ---------------------------------------------------------------- toolbar position & auto-hide

    /** Pull down at the top of a page to reload it. */
    private fun setupPullToRefresh() {
        swipe.setColorSchemeColors(ContextCompat.getColor(this, R.color.palisade_accent))
        swipe.setProgressBackgroundColorSchemeColor(ContextCompat.getColor(this, R.color.palisade_surface))
        // The library default (64dp) fires on almost any downward flick at the top; require a deliberate pull.
        swipe.setDistanceToTriggerSync((150 * resources.displayMetrics.density).toInt())
        // "true" keeps the swipe for the page. Gecko decides each touch (see PullGeckoView): the pull only
        // starts where the page would overscroll at its top, so scrolling boxes, maps and swipeable panels work.
        swipe.setOnChildScrollUpCallback { _, _ ->
            val t = current
            when {
                t == null || t.scrollY > 0 || fullScreen || urlBar.hasFocus() || t.url.isEmpty() || t.url == "about:blank" -> true
                swipe.touchStarting -> false
                else -> geckoView.pullAllowed != true
            }
        }
        swipe.setOnRefreshListener {
            val t = current
            if (t == null) swipe.isRefreshing = false else t.session.reload()
        }
    }

    /**
     * YouTube's mobile site has its own menu bar along the bottom, which would sit right on top of ours.
     * On YouTube the whole toolbar, buttons included, moves to the top instead.
     */
    private fun hasOwnBottomBar(url: String?): Boolean {
        val host = url?.let { Uri.parse(it).host } ?: return false
        return host == "youtube.com" || host.endsWith(".youtube.com")
    }

    /**
     * Places the toolbar (Settings → Appearance):
     * - default: address bar at the top, buttons in their own bar along the bottom;
     * - "Address bar at the bottom": both at the bottom;
     * - on YouTube: both at the top, clear of YouTube's own bottom bar.
     */
    private fun applyToolbarPosition() {
        val youtube = hasOwnBottomBar(current?.url)
        bottomBar = app.prefs.getBoolean("toolbar_bottom", false) && !youtube
        splitBar = !bottomBar && !youtube
        autoHide = app.prefs.getBoolean("toolbar_autohide", true)
        val key = "$bottomBar/$splitBar/$autoHide"
        if (key == layoutKey) return
        layoutKey = key
        (chrome.layoutParams as FrameLayout.LayoutParams).gravity = if (bottomBar) Gravity.BOTTOM else Gravity.TOP
        // Rebuild the toolbar's rows. The find bar stays in place; the progress bar sits on the edge next to the page.
        // The search engine picker sits on the side of the address row that faces the page.
        chrome.removeView(progress)
        chrome.removeView(toolbar)
        chrome.removeView(quickSearch)
        (navbar.parent as? ViewGroup)?.removeView(navbar)
        if (bottomBar) {
            chrome.addView(progress, 0)
            chrome.addView(quickSearch, 1)
            chrome.addView(toolbar, 2)
            chrome.addView(navbar)
        } else {
            chrome.addView(toolbar, 0)
            chrome.addView(quickSearch, 1)
            if (splitBar) bottomNav.addView(navbar) else chrome.addView(navbar)
            chrome.addView(progress)
        }
        chrome.requestLayout()
        updateBottomNav()
        chromeHidden = false
        chrome.animate().cancel()
        chrome.translationY = 0f
        layoutForChrome()
    }

    /** Sizes the page around the toolbar. A bottom toolbar that hides floats over the page. */
    private fun layoutForChrome() {
        // The engine picker only shows while typing: it overlaps the page instead of pushing it around.
        val h = chromeHeight - (if (quickSearch.isVisible) quickSearch.height else 0)
        val floating = bottomBar && autoHide
        val lp = content.layoutParams as FrameLayout.LayoutParams
        lp.topMargin = if (bottomBar || fullScreen) 0 else h
        lp.bottomMargin = when {
            fullScreen -> 0
            bottomBar -> if (floating) 0 else h
            bottomNav.isVisible -> bottomNavHeight
            else -> 0
        }
        content.layoutParams = lp
        geckoView.setDynamicToolbarMaxHeight(if (floating) h else 0)
        home.setBottomInset(if (floating) h else 0)
        updateClipping()
    }

    /**
     * Shows the bottom button bar in the default layout. It steps aside while you type in the address bar or
     * the find bar (so it doesn't ride up on top of the keyboard) and in fullscreen video.
     */
    private fun updateBottomNav() {
        val show = splitBar && !fullScreen && !urlBar.hasFocus() && !findBar.isVisible
        if (bottomNav.isVisible != show) bottomNav.isVisible = show
        layoutForChrome()
    }

    /** Tells Gecko how much of the page the bottom toolbar covers right now. */
    private fun updateClipping() {
        val covered = if (bottomBar && autoHide && chrome.isVisible) (chromeHeight - chrome.translationY.toInt()).coerceAtLeast(0) else 0
        geckoView.setVerticalClipping(-covered)
    }

    private fun onPageScroll(y: Int) {
        val d = y - lastScrollY
        lastScrollY = y
        if (!bottomBar || !autoHide || fullScreen || urlBar.hasFocus() || findBar.isVisible) return
        when {
            y <= 0 || d < -SCROLL_SLOP -> showChrome()
            d > SCROLL_SLOP -> hideChrome()
        }
    }

    private fun hideChrome() {
        if (chromeHidden) return
        chromeHidden = true
        chrome.animate().translationY(chromeHeight.toFloat()).setDuration(180).setUpdateListener { updateClipping() }.start()
    }

    private fun showChrome() {
        if (!chromeHidden) return
        chromeHidden = false
        chrome.animate().translationY(0f).setDuration(180).setUpdateListener { updateClipping() }.start()
    }

    private fun updateProgress() {
        val p = current?.progress ?: 100
        progress.progress = p
        progress.visibility = if (p in 1..99) View.VISIBLE else View.INVISIBLE
        reloadBtn.setImageResource(if (p in 1..99) R.drawable.ic_close else R.drawable.ic_refresh)
        reloadBtn.contentDescription = if (p in 1..99) "Stop" else "Reload"
    }

    private fun displayUrl(url: String) = when {
        url == "about:blank" -> ""
        url.startsWith("https://") -> url.removePrefix("https://")
        else -> url
    }

    private fun setupUrlBar() {
        urlBar.setAdapter(SuggestAdapter(this, app.db, { home.icons }) { current?.private == true })
        urlBar.dropDownAnchor = R.id.chrome
        urlBar.dropDownWidth = ViewGroup.LayoutParams.MATCH_PARENT
        urlBar.setOnItemClickListener { parent, _, pos, _ -> go((parent.getItemAtPosition(pos) as Db.Entry).url) }
        urlBar.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { go(urlBar.text.toString()); true } else false
        }
        urlBar.setOnFocusChangeListener { _, has ->
            updateBottomNav()
            if (has) {
                showChrome()
                urlOnFocus = current?.url?.takeIf { it != "about:blank" } ?: ""
                urlBar.setText(urlOnFocus, false)
                urlBar.selectAll()
                showEngines()
            } else {
                hideEngines()
                updateUi()
            }
        }
    }

    // ---------------------------------------------------------------- search engine picker

    /**
     * Search engine picker while you type in the address bar. Tap an engine to search with it this
     * once (or, before you've typed anything, to pick it for this search); long-press to make it the default.
     * Plain text chips on purpose: loading the engines' logos would contact every one of them each time.
     */
    private fun showEngines() {
        searchWith = null
        renderEngines()
        quickSearch.isVisible = true
        quickSearch.scrollTo(0, 0)
        layoutForChrome()
    }

    private fun hideEngines() {
        searchWith = null
        urlBar.hint = "Search or enter address"
        if (quickSearch.isVisible) { quickSearch.isVisible = false; layoutForChrome() }
    }

    private fun renderEngines() {
        val private = current?.private == true
        val c = { id: Int -> ContextCompat.getColor(this, id) }
        val fg = if (private) Color.WHITE else c(R.color.palisade_on)
        val muted = if (private) 0xB3FFFFFF.toInt() else c(R.color.palisade_muted)
        val field = if (private) c(R.color.palisade_private_field) else c(R.color.palisade_field)
        val default = Search.engine(app.prefs)
        val picked = searchWith ?: default
        quickSearchRow.removeAllViews()
        quickSearchRow.addView(TextView(this).apply {
            text = "Search with"
            textSize = 13f
            setTextColor(muted)
            setPadding(0, 0, dp(4), 0)
        })
        Search.engines.keys.forEach { name ->
            val on = name == picked
            quickSearchRow.addView(TextView(this).apply {
                text = if (name == default) "$name ★" else name
                contentDescription = if (name == default) "$name, your default" else name
                textSize = 13f
                typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(fg)
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(field)
                    if (on) setStroke(dp(2), c(R.color.palisade_accent))
                }
                foreground = android.graphics.drawable.RippleDrawable(
                    ColorStateList.valueOf(0x33000000), null, GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(Color.BLACK) })
                setOnClickListener { pickEngine(name) }
                setOnLongClickListener {
                    app.prefs.edit().putString("engine", name).apply()
                    searchWith = null
                    toast("$name is now your default search engine")
                    renderEngines()
                    true
                }
            }, LinearLayout.LayoutParams(-2, dp(32)).apply { marginStart = dp(6) })
        }
    }

    private fun pickEngine(name: String) {
        val typed = urlBar.text.toString().trim()
        if (typed.isEmpty() || typed == urlOnFocus) {
            // Nothing typed yet: this engine is used when you press Go.
            searchWith = name
            urlBar.setText("", false)
            urlBar.hint = "Search with $name"
            renderEngines()
        } else load(Search.search(name, typed))
    }

    // ---------------------------------------------------------------- find in page

    private fun setupFind() {
        findText.doAfterTextChanged { s ->
            val f = current?.session?.finder ?: return@doAfterTextChanged
            if (s.isNullOrEmpty()) { f.clear(); findCount.text = "" } else find(s.toString())
        }
        findText.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_SEARCH || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { find(null); true } else false
        }
        findButtons[0].setOnClickListener { find(null, backwards = true) }
        findButtons[1].setOnClickListener { find(null) }
        findButtons[2].setOnClickListener { closeFind() }
    }

    private fun showFind() {
        current ?: return
        showChrome()
        toolbar.isVisible = false
        findBar.isVisible = true
        updateBottomNav()
        findText.setText("")
        findCount.text = ""
        findText.requestFocus()
        findText.post { getSystemService(InputMethodManager::class.java).showSoftInput(findText, InputMethodManager.SHOW_IMPLICIT) }
    }

    /** [text] = a new search; null = the next (or previous) match of the current one. */
    private fun find(text: String?, backwards: Boolean = false) {
        val f = current?.session?.finder ?: return
        if (findText.text.isEmpty()) return
        f.displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL or GeckoSession.FINDER_DISPLAY_DIM_PAGE or
            GeckoSession.FINDER_DISPLAY_DRAW_LINK_OUTLINE
        f.find(text, if (backwards) GeckoSession.FINDER_FIND_BACKWARDS else 0).accept { r ->
            findCount.text = if (r == null || !r.found) "0/0" else "${r.current}/${r.total}"
        }
    }

    private fun closeFind() {
        if (!findBar.isVisible) return
        current?.session?.finder?.clear()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(findText.windowToken, 0)
        findText.clearFocus()
        findBar.isVisible = false
        toolbar.isVisible = true
        updateBottomNav()
    }

    // ---------------------------------------------------------------- swipe the address bar to switch tabs

    /** Swipe left on the address bar for the next tab, right for the previous one (normal and private kept apart). */
    private fun setupTabSwipe() {
        var swiped = false
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = e2.x - (e1?.x ?: return false)
                if (abs(dx) < dp(40) || abs(vx) < abs(vy) * 1.5f) return false
                swiped = switchTab(if (dx < 0) 1 else -1)
                return swiped
            }
        })
        urlBar.setOnTouchListener { v, ev ->
            if (urlBar.hasFocus()) return@setOnTouchListener false // editing: let the text field have the swipe
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) swiped = false
            detector.onTouchEvent(ev)
            if (swiped && ev.actionMasked == MotionEvent.ACTION_UP) {
                // Don't let the swipe also count as a tap that opens the keyboard.
                val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                v.onTouchEvent(cancel)
                cancel.recycle()
                true
            } else false
        }
    }

    private fun switchTab(dir: Int): Boolean {
        val t = current ?: return false
        val same = tabs.filter { it.private == t.private }
        val next = same.getOrNull(same.indexOf(t) + dir) ?: return false
        select(next)
        urlBox.translationX = -dir * dp(48).toFloat()
        urlBox.alpha = 0.3f
        urlBox.animate().translationX(0f).alpha(1f).setDuration(160).start()
        return true
    }

    private fun focusUrlBar() {
        urlBar.requestFocus()
        urlBar.post {
            getSystemService(InputMethodManager::class.java).showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun clearUrlFocus() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(urlBar.windowToken, 0)
        urlBar.dismissDropDown()
        urlBar.clearFocus()
        geckoView.requestFocus()
    }

    private fun go(input: String) {
        if (input.isBlank()) return
        load(Search.toUrl(app.prefs, input, searchWith ?: Search.engine(app.prefs)))
    }

    private fun load(url: String) {
        val t = current ?: newTab(null, false)
        clearUrlFocus()
        t.url = url
        t.session.loadUri(url)
        updateUi()
    }

    private fun setFullScreen(on: Boolean) {
        fullScreen = on
        updatePip()
        chrome.isVisible = !on
        if (on) progress.visibility = View.INVISIBLE else updateProgress()
        updateBottomNav()
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else c.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun handleBack() {
        val t = current
        when {
            fullScreen -> t?.session?.exitFullScreen()
            urlBar.hasFocus() -> clearUrlFocus()
            findBar.isVisible -> closeFind()
            t != null && t.canGoBack -> t.session.goBack()
            t != null && t.fromLink && tabs.size > 1 -> closeTab(t)
            else -> moveTaskToBack(true)
        }
    }

    private fun openExternal(uri: String, userTapped: Boolean) = openExternal(uri, userTapped) { current?.session?.loadUri(it) }

    /**
     * A link or text from another app. Only web addresses open: other apps can't make Palisade load file:,
     * resource:, extension or other internal pages (text that looks like one is searched for instead).
     */
    private fun intentUrl(i: Intent?): String? = when (i?.action) {
        Intent.ACTION_VIEW -> i.dataString?.takeIf { Search.isWeb(it) }
        Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { Search.extractUrl(it) ?: Search.toWebUrl(app.prefs, it) }
        Intent.ACTION_WEB_SEARCH -> i.getStringExtra(SearchManager.QUERY)?.let { Search.toWebUrl(app.prefs, it) }
        else -> null
    }

    // ---------------------------------------------------------------- menus

    /** The ⋮ menu: a sheet with quick actions on top and a short list below. */
    private fun showMenu() {
        val t = current ?: return
        val pageUrl = t.url.takeIf { it.startsWith("http") }
        val bookmarked = pageUrl != null && app.db.isBookmarked(pageUrl, t.private)
        val (sheet, box) = sheet()

        val quick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), 0, dp(8)) }
        fun addQuick(icon: Int, label: String, enabled: Boolean = true, action: () -> Unit) {
            quick.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(10), 0, dp(10))
                setRippleBackground()
                isEnabled = enabled
                alpha = if (enabled) 1f else 0.4f
                setOnClickListener { sheet.dismiss(); action() }
                addView(ImageView(context).apply {
                    setImageResource(icon)
                    imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, if (icon == R.drawable.ic_star) R.color.palisade_accent else R.color.palisade_on))
                }, LinearLayout.LayoutParams(dp(24), dp(24)))
                addView(TextView(context).apply {
                    text = label; textSize = 12f; gravity = Gravity.CENTER; maxLines = 1
                    setTextColor(ContextCompat.getColor(context, R.color.palisade_on))
                    setPadding(dp(2), dp(6), dp(2), 0)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        addQuick(if (bookmarked) R.drawable.ic_star else R.drawable.ic_star_border, if (bookmarked) "Saved" else "Bookmark", pageUrl != null) {
            if (bookmarked) { app.db.removeBookmark(pageUrl!!); toast("Bookmark removed") }
            else {
                // Bookmarks made in a private tab are private: they only show up in private tabs.
                app.db.addBookmark(pageUrl!!, t.title.ifEmpty { pageUrl }, private = t.private)
                toast(if (t.private) "Private bookmark added (only shown in private tabs)" else "Bookmarked")
            }
            home.refresh()
        }
        addQuick(R.drawable.ic_bookmarks, "Bookmarks") { openLibrary(LibraryActivity.BOOKMARKS) }
        addQuick(R.drawable.ic_history, "History") { openLibrary(LibraryActivity.HISTORY) }
        addQuick(R.drawable.ic_download, "Downloads") { openLibrary(LibraryActivity.DOWNLOADS) }
        addQuick(R.drawable.ic_share, "Share", pageUrl != null) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, pageUrl), null))
        }
        box.addView(quick)
        box.addView(divider())

        sheetRow(sheet, box, R.drawable.ic_add, "New tab") { newTab(null, false) }
        sheetRow(sheet, box, R.drawable.ic_private, "New private tab") { openPrivateTab(null) }
        sheetRow(sheet, box, R.drawable.ic_home, "Home") { load("about:blank") }
        if (closedTabs.isNotEmpty()) sheetRow(sheet, box, R.drawable.ic_history, "Reopen closed tab") { reopenClosedTab() }
        sheetRow(sheet, box, R.drawable.ic_search, "Find in page", pageUrl != null) { showFind() }
        sheetRow(sheet, box, R.drawable.ic_desktop, "Desktop site", trailing = if (t.desktop) "On" else "Off") { toggleDesktop(t) }
        if (vidGrabInstalled()) sheetRow(sheet, box, R.drawable.ic_video, "Save video with VidGrab", pageUrl != null) { saveVideo(pageUrl!!) }
        if (tabs.any { it.private }) sheetRow(sheet, box, R.drawable.ic_close, "Close private tabs") { closePrivateTabs() }
        sheetRow(sheet, box, R.drawable.ic_settings, "Settings") { pick.launch(Intent(this, SettingsActivity::class.java)) }
        if (Lock.enabled(app.prefs)) sheetRow(sheet, box, R.drawable.ic_lock, "Lock private tabs") { lockNow() }
        sheet.show()
    }

    /** The shield in the address bar: what's protecting this page, with links to the settings. */
    private fun showShield() {
        val t = current ?: return
        val host = Uri.parse(t.url).host?.removePrefix("www.")
        val (sheet, box) = sheet()
        box.addView(TextView(this).apply {
            text = host ?: "New tab"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.palisade_on))
            setPadding(dp(20), dp(4), dp(20), dp(8))
        })
        val on = app.uBlock != null
        info(box, R.drawable.ic_shield, if (on) "Ads and trackers blocked" else "Ad blocking is not running",
            if (on) "uBlock Origin is on for every site" else app.uBlockError ?: "uBlock Origin is still starting…",
            if (on) R.color.palisade_accent else R.color.palisade_muted)
        if (host != null && (host.endsWith("youtube.com") || host == "youtu.be") && app.sponsorBlock != null) {
            info(box, R.drawable.ic_video, "Sponsors skipped", "SponsorBlock skips sponsor segments in videos", R.color.palisade_accent)
        }
        if (t.private) info(box, R.drawable.ic_private, "Private tab", "History and logins stay in private tabs, kept apart from your normal ones", R.color.palisade_muted)
        box.addView(divider())
        if (host != null && on) {
            sheetRow(sheet, box, R.drawable.ic_shield, "Allow ads on this site…") {
                copy(host)
                toast("Site name copied: paste it into the list and press Apply")
                openUBlock("#whitelist.html")
            }
        }
        sheetRow(sheet, box, R.drawable.ic_settings, "Ad blocking settings") { openUBlock() }
        sheet.show()
    }

    // ---- sheet building blocks

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun sheet(): Pair<BottomSheetDialog, LinearLayout> {
        val d = BottomSheetDialog(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(16)) }
        box.addView(View(this).apply { // drag handle
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(2).toFloat(); setColor(ContextCompat.getColor(context, R.color.palisade_muted))
            }
            alpha = 0.5f
        }, LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(12) })
        d.setContentView(box)
        return d to box
    }

    private fun sheetRow(sheet: BottomSheetDialog, box: LinearLayout, icon: Int, label: String, enabled: Boolean = true,
                         trailing: String? = null, action: () -> Unit) {
        val fg = ContextCompat.getColor(this, R.color.palisade_on)
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), 0, dp(20), 0)
            setRippleBackground()
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.4f
            setOnClickListener { sheet.dismiss(); action() }
            addView(ImageView(context).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(fg) },
                LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(TextView(context).apply { text = label; textSize = 15f; setTextColor(fg); setPadding(dp(20), 0, 0, 0) },
                LinearLayout.LayoutParams(0, -2, 1f))
            if (trailing != null) addView(TextView(context).apply {
                text = trailing; textSize = 13f; setTextColor(ContextCompat.getColor(context, R.color.palisade_muted))
            })
        }, LinearLayout.LayoutParams(-1, dp(50)))
    }

    private fun info(box: LinearLayout, icon: Int, title: String, subtitle: String, tint: Int) {
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
            addView(ImageView(context).apply {
                setImageResource(icon); imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, tint))
            }, LinearLayout.LayoutParams(dp(28), dp(28)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), 0, 0, 0)
                addView(TextView(context).apply { text = title; textSize = 15f; setTextColor(ContextCompat.getColor(context, R.color.palisade_on)) })
                addView(TextView(context).apply { text = subtitle; textSize = 13f; setTextColor(ContextCompat.getColor(context, R.color.palisade_muted)) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(ContextCompat.getColor(context, R.color.palisade_divider))
        layoutParams = LinearLayout.LayoutParams(-1, 1).apply { setMargins(0, dp(6), 0, dp(6)) }
    }

    /** VidGrab is a separate video downloader. Its menu entries only show when it is installed. */
    private fun vidGrabInstalled() = runCatching { packageManager.getPackageInfo(VIDGRAB, 0) }.isSuccess

    /** Sends the page to VidGrab, which downloads the video (YouTube, TikTok, Instagram, …). */
    private fun saveVideo(url: String) {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, url).setPackage(VIDGRAB)
            .putExtra(EXTRA_AUTOSTART, true) // VidGrab starts downloading right away
        try {
            startActivity(intent)
        } catch (e: Exception) {
            AlertDialog.Builder(this)
                .setTitle("Couldn't open VidGrab")
                .setMessage("VidGrab may have been uninstalled. Reinstall it and try again.")
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    private fun bookmarkOptions(e: Db.Entry) {
        val private = current?.private ?: false
        val names = arrayOf("Open in new tab", "Open in private tab", "Remove bookmark",
            if (e.private) "Make normal bookmark" else "Make private (only in private tabs)")
        AlertDialog.Builder(this)
            .setTitle(e.title.ifBlank { e.url })
            .setItems(names) { _, i ->
                when (i) {
                    0 -> newTab(e.url, private)
                    1 -> openPrivateTab(e.url)
                    2 -> { app.db.removeBookmark(e.url); home.refresh(); toast("Bookmark removed") }
                    3 -> {
                        app.db.setBookmarkPrivate(e.id, !e.private); home.refresh()
                        toast(if (e.private) "Now a normal bookmark" else "Now private: only shown in private tabs")
                    }
                }
            }.show()
    }

    private fun toggleDesktop(t: Tab) {
        t.desktop = !t.desktop
        t.session.settings.userAgentMode =
            if (t.desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        t.session.settings.viewportMode =
            if (t.desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        t.session.reload()
    }

    private fun openLibrary(mode: String) =
        pick.launch(Intent(this, LibraryActivity::class.java).putExtra(LibraryActivity.EXTRA_MODE, mode)
            .putExtra(LibraryActivity.EXTRA_PRIVATE, current?.private == true))

    /** Opens uBlock Origin's dashboard, optionally at one pane (e.g. "#whitelist.html" = trusted sites). */
    private fun openUBlock(pane: String = "") {
        val url = app.uBlockDashboard()
        if (url == null) { toast(app.uBlockError ?: "uBlock Origin is still starting…"); return }
        newTab(if (url.endsWith("dashboard.html")) url + pane else url, false)
    }

    private fun showContextMenu(tab: Tab, el: ContentDelegate.ContextElement) {
        val link = el.linkUri
        val src = el.srcUri
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (link != null) {
            items += "Open in new tab" to { newTab(link, tab.private, select = false, index = tabs.indexOf(tab) + 1); toast("Opened in background") }
            if (!tab.private) items += "Open in private tab" to { newTab(link, true, select = false); toast("Opened in private tab") }
            items += "Copy link" to { copy(link) }
            items += "Share link" to {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), null))
            }
            items += "Download link" to { Downloads.fetch(this, link, tab.private, tab.url) }
            if (vidGrabInstalled()) items += "Download video with VidGrab" to { saveVideo(link) }
        }
        if (src != null && vidGrabInstalled() && (el.type == ContentDelegate.ContextElement.TYPE_VIDEO || el.type == ContentDelegate.ContextElement.TYPE_AUDIO)) {
            // blob:/MSE streams can't be fetched outside the page, so hand VidGrab the page instead.
            val target = src.takeIf { it.startsWith("http") } ?: tab.url
            if (target.startsWith("http")) items += "Download video with VidGrab" to { saveVideo(target) }
        }
        if (src != null && el.type == ContentDelegate.ContextElement.TYPE_IMAGE) {
            items += "Open image in new tab" to { newTab(src, tab.private, select = false, index = tabs.indexOf(tab) + 1); toast("Opened in background") }
            items += "Download image" to { Downloads.fetch(this, src, tab.private, tab.url) }
            items += "Copy image address" to { copy(src) }
        }
        if (items.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(link ?: src)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .show()
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", text))
        toast("Copied")
    }

    private fun showTabs() = captureThumb {
        TabSwitcher(this, tabs = { tabs }, current = { current },
            onSelect = { select(it) },
            onClose = { closeTab(it) },
            onReopen = { reopenClosedTab() },
            onNew = { private -> if (private) openPrivateTab(null) else newTab(null, false) },
            unlockPrivate = { then -> unlockThen(action = then) },
            icons = home.icons,
        ).show()
    }

    /**
     * Takes a small picture of the page in the current tab for its card in the tab switcher,
     * then runs [then]. Waits at most a moment, so the switcher never feels slow.
     */
    private fun captureThumb(then: () -> Unit) {
        val t = current
        if (t == null || home.view.isVisible || t.url.isEmpty() || t.url == "about:blank") {
            t?.thumb = null
            then(); return
        }
        var finished = false
        val finish = { if (!finished) { finished = true; then() } }
        geckoView.postDelayed({ finish() }, 400)
        runCatching {
            geckoView.capturePixels().accept(
                // Only keep it if that tab is still on screen; otherwise the picture is of another tab.
                { bmp -> if (bmp != null && current === t) t.thumb = thumbnail(bmp); finish() },
                { finish() },
            )
        }.onFailure { finish() }
    }

    /**
     * Keeps the current tab's picture fresh: a second after its page finishes loading or you stop scrolling,
     * so when you leave the tab (any way: switcher, swipe, a link opening a new tab) its card shows it as you left it.
     */
    private val refreshThumb = Runnable { if (!isFinishing && !fullScreen) captureThumb {} }
    private fun refreshThumbSoon() {
        geckoView.removeCallbacks(refreshThumb)
        geckoView.postDelayed(refreshThumb, 1000)
    }

    /** Scales the page down to card size, keeping its top part (where the content starts). */
    private fun thumbnail(full: Bitmap): Bitmap {
        val width = 360
        val scale = width.toFloat() / full.width
        val keep = minOf(full.height, (width * 0.9f / scale).toInt())
        val m = Matrix().apply { setScale(scale, scale) }
        return Bitmap.createBitmap(full, 0, 0, full.width, keep, m, true)
    }

    companion object {
        private const val VIDGRAB = "com.personal.vidgrab"
        private const val EXTRA_AUTOSTART = "com.personal.vidgrab.AUTOSTART"
        private const val SCROLL_SLOP = 12
        private val webSchemes = setOf(
            "http", "https", "about", "data", "blob", "file", "resource", "moz-extension", "javascript", "view-source", "chrome"
        )
    }
}

/** Address bar suggestions from bookmarks and history. */
class SuggestAdapter(
    private val ctx: Context, private val db: Db, private val icons: () -> Favicons, private val inPrivateTab: () -> Boolean,
) : BaseAdapter(), Filterable {
    private var items: List<Db.Entry> = emptyList()
    override fun getCount() = items.size
    override fun getItem(p: Int) = items[p]
    override fun getItemId(p: Int) = p.toLong()

    override fun getView(p: Int, convertView: View?, parent: ViewGroup): View {
        val v = convertView as? LinearLayout ?: LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            val d = ctx.resources.displayMetrics.density
            setPaddingRelative((16 * d).toInt(), 0, 0, 0)
            addView(ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER },
                LinearLayout.LayoutParams((20 * d).toInt(), (20 * d).toInt()))
            addView(LayoutInflater.from(ctx).inflate(android.R.layout.simple_list_item_2, this, false),
                LinearLayout.LayoutParams(0, -2, 1f))
        }
        val e = items[p]
        val icon = v.getChildAt(0) as ImageView
        icon.tag = e.url
        icon.setImageResource(R.drawable.ic_history) // until the site's own icon is ready (or if it has none)
        icon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.palisade_muted))
        // In a private tab, only show icons already on the phone: no new requests while you type.
        icons().load(e.url, cachedOnly = inPrivateTab()) { bmp ->
            if (icon.tag == e.url) { icon.imageTintList = null; icon.setImageBitmap(bmp) } // row not reused meanwhile
        }
        v.findViewById<TextView>(android.R.id.text1).apply { text = e.title.ifEmpty { e.url }; maxLines = 1 }
        v.findViewById<TextView>(android.R.id.text2).apply { text = e.url; maxLines = 1 }
        return v
    }

    override fun getFilter() = object : Filter() {
        override fun performFiltering(c: CharSequence?): FilterResults {
            val list = if (c.isNullOrBlank()) emptyList() else db.suggest(c.toString().trim(), inPrivateTab())
            return FilterResults().apply { values = list; count = list.size }
        }

        override fun publishResults(c: CharSequence?, r: FilterResults?) {
            @Suppress("UNCHECKED_CAST")
            items = (r?.values as? List<Db.Entry>) ?: emptyList()
            notifyDataSetChanged()
        }

        override fun convertResultToString(v: Any?): CharSequence = (v as? Db.Entry)?.url ?: ""
    }
}
