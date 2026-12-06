package com.ivinova.palisade

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.addCallback
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsService
import androidx.browser.customtabs.CustomTabsSessionToken
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebResponse

/**
 * Tells apps that Palisade can show Custom Tabs. Apps only use Custom Tabs with a default browser that has
 * this service. Starting it also starts Palisade's engine, which is all "warm up" needs to do.
 */
class CustomTabs : CustomTabsService() {
    override fun warmup(flags: Long) = true
    override fun newSession(sessionToken: CustomTabsSessionToken) = true
    override fun mayLaunchUrl(sessionToken: CustomTabsSessionToken, url: Uri?, extras: Bundle?, otherLikelyBundles: List<Bundle>?) = true
    override fun extraCommand(commandName: String, args: Bundle?): Bundle? = null
    override fun updateVisuals(sessionToken: CustomTabsSessionToken, bundle: Bundle?) = false
    override fun requestPostMessageChannel(sessionToken: CustomTabsSessionToken, postMessageOrigin: Uri) = false
    override fun postMessage(sessionToken: CustomTabsSessionToken, message: String, extras: Bundle?) = RESULT_FAILURE_DISALLOWED
    override fun validateRelationship(sessionToken: CustomTabsSessionToken, relation: Int, origin: Uri, extras: Bundle?) = false
    override fun receiveFile(sessionToken: CustomTabsSessionToken, uri: Uri, purpose: Int, extras: Bundle?) = false
}

/**
 * Every link from another app arrives here first. A Custom Tab opens on top of the app that sent it, so
 * closing it goes straight back there; any other link opens as a normal tab in Palisade.
 */
class IntentReceiverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = if (intent.hasExtra(CustomTabsIntent.EXTRA_SESSION) && intent.data?.scheme in setOf("http", "https"))
            CustomTabActivity::class.java else BrowserActivity::class.java
        val forward = Intent(intent).setClass(this, target)
        if (target == BrowserActivity::class.java) forward.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(forward)
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}

/** A page opened by another app: a slim toolbar in the app's color, a close button, and "Open in Palisade". */
class CustomTabActivity : BaseActivity() {
    private lateinit var geckoView: GeckoView
    private lateinit var toolbar: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var hostView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var session: GeckoSession
    private val prompts = Prompts(this)
    private val sitePermissions = SitePermissions(this)

    private var url = ""
    private var title = ""
    private var canGoBack = false
    private var state: GeckoSession.SessionState? = null
    private var fullScreen = false
    /** The page moved into a normal Palisade tab: its session lives on there. */
    private var moved = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        url = intent.dataString ?: run { finish(); return }

        val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val scheme = if (night) CustomTabsIntent.COLOR_SCHEME_DARK else CustomTabsIntent.COLOR_SCHEME_LIGHT
        val bg = CustomTabsIntent.getColorSchemeParams(intent, scheme).toolbarColor
            ?: ContextCompat.getColor(this, R.color.palisade_surface)
        val light = ColorUtils.calculateLuminance(bg) > 0.5
        val fg = if (light) Color.BLACK else Color.WHITE
        buildUi(bg, fg)
        window.statusBarColor = bg
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = light

        session = GeckoSession(GeckoSessionSettings.Builder().build())
        attach()
        session.open(app.runtime)
        geckoView.setAutofillEnabled(PasswordAutofill.allowed(app.prefs, private = false))
        geckoView.setSession(session)
        session.loadUri(url)
        hostView.text = Uri.parse(url).host.orEmpty()

        onBackPressedDispatcher.addCallback(this) {
            when {
                fullScreen -> session.exitFullScreen()
                canGoBack -> session.goBack()
                else -> finish()
            }
        }
    }

    override fun onDestroy() {
        if (::geckoView.isInitialized) geckoView.releaseSession()
        if (::session.isInitialized && !moved) session.close()
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun button(icon: Int, fg: Int, desc: String, onClick: (View) -> Unit) = ImageView(this).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(fg)
        contentDescription = desc
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless)).run {
            getDrawable(0).also { recycle() }
        }
        setOnClickListener(onClick)
    }

    private fun buildUi(bg: Int, fg: Int) {
        titleView = TextView(this).apply {
            setTextColor(fg); textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        hostView = TextView(this).apply {
            setTextColor(fg); alpha = 0.75f; textSize = 12f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(titleView); addView(hostView)
        }
        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(bg)
            addView(button(R.drawable.ic_close, fg, "Close") { finish() }, LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button(R.drawable.ic_share, fg, "Share") { share() }, LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(button(R.drawable.ic_more, fg, "More") { showMenu(it) }, LinearLayout.LayoutParams(dp(52), dp(52)))
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.palisade_accent))
        }
        geckoView = GeckoView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(toolbar, LinearLayout.LayoutParams(-1, -2))
            addView(progress, LinearLayout.LayoutParams(-1, dp(3)).apply { topMargin = -dp(1); bottomMargin = -dp(1) })
            addView(geckoView, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(root)
    }

    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("Open in Palisade").setOnMenuItemClickListener { openInPalisade(); true }
            menu.add("Copy link").setOnMenuItemClickListener {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link", url))
                true
            }
            menu.add("Reload").setOnMenuItemClickListener { session.reload(); true }
        }.show()
    }

    private fun share() {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), null))
    }

    /** Moves the page, history and all, into a normal tab (no reload), and leaves the other app. */
    private fun openInPalisade() {
        moved = true
        geckoView.releaseSession()
        app.adoptedTab = Tab(session, false).also {
            it.url = url; it.title = title; it.state = state; it.canGoBack = canGoBack
        }
        startActivity(Intent(this, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun setFullScreen(on: Boolean) {
        fullScreen = on
        toolbar.isVisible = !on
        progress.isVisible = !on
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (on) c.hide(WindowInsetsCompat.Type.systemBars()) else c.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun attach() {
        session.promptDelegate = prompts
        session.permissionDelegate = sitePermissions.delegate(private = false)
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession, url: String?,
                perms: List<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean
            ) {
                this@CustomTabActivity.url = url ?: ""
                hostView.text = Uri.parse(url ?: "").host.orEmpty()
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                this@CustomTabActivity.canGoBack = canGoBack
            }

            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
                val scheme = Uri.parse(request.uri).scheme?.lowercase() ?: return null
                if (scheme in setOf("http", "https", "about", "data", "blob")) return null
                openExternal(request.uri, request.hasUserGesture) { session.loadUri(it) }
                return GeckoResult.fromValue(AllowOrDeny.DENY)
            }

            // Links that want a new window open right here: a Custom Tab has no other tabs.
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                session.loadUri(uri)
                return null
            }
        }
        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onProgressChange(session: GeckoSession, p: Int) {
                progress.progress = p
                progress.visibility = if (p in 1..99) View.VISIBLE else View.INVISIBLE
            }

            override fun onSessionStateChange(session: GeckoSession, state: GeckoSession.SessionState) {
                this@CustomTabActivity.state = state
            }
        }
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                this@CustomTabActivity.title = title.orEmpty()
                titleView.text = title.orEmpty()
                if (url.startsWith("http") && !title.isNullOrEmpty()) app.db.setTitle(url, title)
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) = setFullScreen(fullScreen)
            override fun onCloseRequest(session: GeckoSession) = finish()
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                Downloads.save(this@CustomTabActivity, response)
            }
            override fun onCrash(session: GeckoSession) = finish()
            override fun onKill(session: GeckoSession) = finish()
        }
        session.historyDelegate = object : GeckoSession.HistoryDelegate {
            override fun onVisited(session: GeckoSession, url: String, lastVisitedURL: String?, flags: Int): GeckoResult<Boolean> {
                val top = flags and GeckoSession.HistoryDelegate.VISIT_TOP_LEVEL != 0
                val redirect = flags and GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE != 0
                if (!top || redirect || !url.startsWith("http")) return GeckoResult.fromValue(false)
                app.db.addVisit(url)
                return GeckoResult.fromValue(true)
            }
        }
    }
}
