package com.ivinova.palisade.update

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * In-app updates from a GitHub release of ivinova/palisade.
 *
 * CI sets the versionCode to the workflow run number and uploads a small JSON file with that number
 * next to the APKs, so "newer" means a higher run number. Only builds from main count (see [RELEASE_BRANCH]).
 * While the repo is private, downloads need a read-only GitHub token (see [Token]). Once it's public, none is needed.
 *
 * @param releaseTag   the GitHub release the app is published to
 * @param versionAsset the JSON file in that release holding {"versionCode": N}
 * @param pickApk      picks this app's APK from the release's file names
 */
class AppUpdater(
    private val appName: String,
    private val releaseTag: String,
    private val versionAsset: String,
    private val pickApk: (Set<String>) -> String?,
) {
    companion object {
        private const val TAG = "AppUpdater"
        private const val REPO_API = "https://api.github.com/repos/ivinova/palisade/releases/tags/"
        private const val PREFS = "updater"
        private const val KEY_AUTO = "auto"
        private const val KEY_LAST = "last_check"
        private const val CHECK_EVERY_MS = 20L * 60 * 60 * 1000
        /** Only builds from this branch are offered as updates (CI writes the branch into the version JSON). */
        private const val RELEASE_BRANCH = "main"

        /** Called before the updater opens another screen (Android settings / installer). Palisade uses it to skip its app lock. */
        @JvmStatic var leavingHook: (() -> Unit)? = null

        /** Picks "<prefix><abi>-release.apk" for this phone's CPU, else "<prefix>universal-release.apk". */
        fun byAbi(prefix: String): (Set<String>) -> String? = { names ->
            Build.SUPPORTED_ABIS.map { "$prefix$it-release.apk" }.firstOrNull { it in names }
                ?: "${prefix}universal-release.apk".takeIf { it in names }
        }

        fun installedVersion(ctx: Context): Long {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            @Suppress("DEPRECATION")
            return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        }

        fun autoEnabled(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUTO, true)
        fun setAutoEnabled(ctx: Context, on: Boolean) =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO, on).apply()
    }

    class Release(val versionCode: Long, val apkUrl: String, val size: Long)

    /** Quiet check (at most about once a day); only speaks up when there's an update. */
    fun autoCheck(a: Activity) {
        val p = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.getBoolean(KEY_AUTO, true)) return
        if (System.currentTimeMillis() - p.getLong(KEY_LAST, 0) < CHECK_EVERY_MS) return
        check(a, manual = false)
    }

    /** Checks for a newer build and offers to install it. [manual]: also says "up to date" and shows errors. */
    fun check(a: Activity, manual: Boolean = true) {
        if (manual) toast(a, "Checking for updates…")
        thread {
            val result = runCatching { latest(a) }
            a.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                val have = installedVersion(a)
                result.onSuccess { rel ->
                    if (rel.versionCode > have) offer(a, rel, have)
                    else if (manual) toast(a, "$appName is up to date (build $have)")
                }.onFailure { e ->
                    Log.w(TAG, "update check failed", e)
                    if (manual) AlertDialog.Builder(a).setTitle("Couldn't check for updates")
                        .setMessage(e.message ?: e.toString())
                        .setPositiveButton(android.R.string.ok, null)
                        .setNeutralButton("GitHub token…") { _, _ -> tokenDialog(a) }
                        .show()
                }
            }
        }
    }

    /** Lets you paste, change or remove the GitHub token. */
    fun tokenDialog(a: Activity) {
        val dp = a.resources.displayMetrics.density
        val input = EditText(a).apply {
            hint = "github_pat_…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            isSingleLine = true
            setText(Token.local(a))
        }
        val box = LinearLayout(a).apply {
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(a)
            .setTitle("GitHub access token")
            .setMessage("Only needed while the repo is private. On GitHub: Settings → Developer settings → " +
                "Fine-grained tokens (or github.com/settings/personal-access-tokens/new). Only ivinova/palisade, " +
                "Contents: Read-only. Stored only on this phone.")
            .setView(box)
            .setPositiveButton("Save") { _, _ -> Token.set(a, input.text.toString()); toast(a, "Saved") }
            .setNeutralButton("Remove") { _, _ -> Token.set(a, ""); toast(a, "Removed") }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun offer(a: Activity, rel: Release, have: Long) {
        val mb = if (rel.size > 0) " (%.0f MB)".format(rel.size / 1_000_000.0) else ""
        AlertDialog.Builder(a)
            .setTitle("$appName update available")
            .setMessage("Build ${rel.versionCode} is ready (you have build $have).\n\nDownload$mb and install now? Your data and settings are kept.")
            .setPositiveButton("Update") { _, _ -> startUpdate(a, rel) }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun startUpdate(a: Activity, rel: Release) {
        if (Build.VERSION.SDK_INT >= 26 && !a.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(a)
                .setTitle("Allow $appName to install updates")
                .setMessage("Android needs your OK once: turn on \"Allow from this source\" for $appName, then come back and tap Update again.")
                .setPositiveButton("Open settings") { _, _ ->
                    leavingHook?.invoke()
                    a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")))
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        val dp = a.resources.displayMetrics.density
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true }
        val label = TextView(a).apply { text = "Downloading…" }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt(), 0)
            addView(label); addView(bar)
        }
        var cancelled = false
        val dialog = AlertDialog.Builder(a).setTitle("Updating $appName").setView(box).setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> cancelled = true }.show()
        val apk = File(a.cacheDir, "update/update.apk").apply { parentFile?.mkdirs(); delete() }
        thread {
            try {
                download(a, rel.apkUrl, apk) { done, total ->
                    if (cancelled) throw InterruptedException("cancelled")
                    a.runOnUiThread {
                        if (total > 0) {
                            bar.isIndeterminate = false
                            bar.progress = (done * 100 / total).toInt()
                            label.text = "Downloading… %.0f / %.0f MB".format(done / 1_000_000.0, total / 1_000_000.0)
                        }
                    }
                }
                a.runOnUiThread { label.text = "Installing…"; bar.isIndeterminate = true }
                install(a, apk)
                a.runOnUiThread { dialog.dismiss() }
            } catch (e: Exception) {
                apk.delete()
                a.runOnUiThread {
                    dialog.dismiss()
                    if (!cancelled) AlertDialog.Builder(a).setTitle("Update failed")
                        .setMessage(e.message ?: e.toString()).setPositiveButton(android.R.string.ok, null).show()
                }
            }
        }
    }

    // ---------------------------------------------------------------- network

    private fun latest(ctx: Context): Release {
        val token = Token.find(ctx)
        val conn = open(REPO_API + releaseTag, token, "application/vnd.github+json")
        when (conn.responseCode) {
            200 -> {}
            401 -> throw IllegalStateException("GitHub rejected the access token (expired or mistyped). Tap \"GitHub token…\" to set a new one.")
            403 -> throw IllegalStateException("GitHub refused the request (rate limit, or the token has no access). Try again later or check the token.")
            404 -> throw IllegalStateException(
                if (token.isEmpty()) "The repo is private, so updates need a GitHub access token. Tap \"GitHub token…\" to add one."
                else "The token can't see the repo's releases. It needs access to ivinova/palisade with Contents: Read-only."
            )
            else -> throw IllegalStateException("GitHub answered ${conn.responseCode} ${conn.responseMessage}")
        }
        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val assets = json.getJSONArray("assets")
        val byName = (0 until assets.length()).map { assets.getJSONObject(it) }.associateBy { it.getString("name") }

        val versionFile = byName[versionAsset]
            ?: throw IllegalStateException("The latest release doesn't have version info yet. Wait for the next build to finish.")
        val version = fetchConn(versionFile.getString("url"), token).inputStream.bufferedReader()
            .use { JSONObject(it.readText()) }
        // Only builds from main are releases. CI no longer publishes other branches, but an older run may have.
        val branch = version.optString("branch")
        if (branch != RELEASE_BRANCH) throw IllegalStateException(
            "The published build comes from branch \"${branch.ifEmpty { "unknown" }}\", not $RELEASE_BRANCH, so it is skipped. " +
                "The next build from $RELEASE_BRANCH will show up here."
        )
        val versionCode = version.getLong("versionCode")

        val apkName = pickApk(byName.keys) ?: throw IllegalStateException("No $appName APK for this phone in the latest release")
        val apk = byName.getValue(apkName)
        return Release(versionCode, apk.getString("url"), apk.optLong("size", -1))
    }

    private fun open(url: String, token: String, accept: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "palisade-updater")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (token.isNotEmpty()) setRequestProperty("Authorization", "Bearer $token")
        }

    /**
     * Release files are downloaded through the API. GitHub redirects to a signed storage URL, which must be
     * fetched WITHOUT the token (the storage server rejects requests that carry both).
     */
    private fun fetchConn(assetApiUrl: String, token: String): HttpURLConnection {
        val first = open(assetApiUrl, token, "application/octet-stream")
        return when (first.responseCode) {
            200 -> first
            301, 302, 303, 307, 308 -> {
                val loc = first.getHeaderField("Location") ?: throw IllegalStateException("GitHub sent no download link")
                first.disconnect()
                (URL(loc).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000; readTimeout = 60_000
                    setRequestProperty("User-Agent", "palisade-updater")
                }.also { if (it.responseCode != 200) throw IllegalStateException("Download failed: ${it.responseCode}") }
            }
            else -> throw IllegalStateException("Download failed: GitHub answered ${first.responseCode}")
        }
    }

    private fun download(ctx: Context, assetApiUrl: String, dest: File, progress: (Long, Long) -> Unit) {
        val conn = fetchConn(assetApiUrl, Token.find(ctx))
        val total = conn.contentLengthLong
        var done = 0L
        var lastReport = 0L
        conn.inputStream.use { input ->
            dest.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (done - lastReport > 512 * 1024) { lastReport = done; progress(done, total) }
                }
            }
        }
        progress(done, total)
        if (total > 0 && done != total) throw IllegalStateException("Download was incomplete")
    }

    // ---------------------------------------------------------------- install

    /** Hands the APK to Android's installer, which asks you to confirm and then replaces the app (data kept). */
    private fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("update.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java), flags)
            session.commit(pending.intentSender)
        }
        apk.delete()
    }

    private fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
}

/** The GitHub token for downloading from the repo while it's private. Kept only in this app's private storage. */
object Token {
    private const val PREFS = "updater"
    private const val KEY = "gh_token"

    fun local(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
    fun set(ctx: Context, token: String) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, token.trim()).apply()
    fun find(ctx: Context) = local(ctx)
}

/** Receives the installer's answer: shows Android's "Update this app?" screen, or reports a failure. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    AppUpdater.leavingHook?.invoke()
                    ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {} // Android restarts the app
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "error $status"
                Toast.makeText(ctx, "Update not installed: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
