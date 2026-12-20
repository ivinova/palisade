package com.ivinova.palisade

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.text.InputType
import android.widget.EditText
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import java.io.File
import kotlin.concurrent.thread

/** Web page dialogs: alert/confirm/prompt, <select> dropdowns, file uploads, popups. */
class Prompts(private val act: BaseActivity) : PromptDelegate {
    private var pendingFile: PromptDelegate.FilePrompt? = null
    private var pendingFileResult: GeckoResult<PromptResponse>? = null

    private val fileLauncher = act.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val prompt = pendingFile ?: return@registerForActivityResult
        val result = pendingFileResult ?: return@registerForActivityResult
        pendingFile = null; pendingFileResult = null
        val data = r.data
        if (r.resultCode != Activity.RESULT_OK || data == null) { result.complete(prompt.dismiss()); return@registerForActivityResult }
        val clip = data.clipData
        val picked = if (clip != null && prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE) {
            List(clip.itemCount) { clip.getItemAt(it).uri }
        } else {
            listOfNotNull(data.data ?: clip?.getItemAt(0)?.uri)
        }
        if (picked.isEmpty()) { result.complete(prompt.dismiss()); return@registerForActivityResult }
        // Gecko turns a content:// URI into a path on shared storage, which Palisade has no permission to read,
        // so the upload silently comes up empty. Copy the files into the app's cache and hand Gecko those.
        thread(name = "upload-copy") {
            val files = picked.mapNotNull { copyForUpload(it) }.toTypedArray()
            act.runOnUiThread {
                result.complete(if (files.isEmpty()) prompt.dismiss() else prompt.confirm(act, files))
            }
        }
    }

    /** Copies a picked file to cache/uploads/<time>/<its name>, returning a file:// URI, or null if it can't be read. */
    private fun copyForUpload(uri: Uri): Uri? = runCatching {
        if (uri.scheme == "file") return@runCatching uri
        val resolver = act.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }?.substringAfterLast('/')?.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "upload"
        val root = File(act.cacheDir, "uploads")
        // A page may keep a picked file until its form is sent, so only older uploads are cleared.
        val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000
        root.listFiles()?.filter { it.lastModified() < dayAgo }?.forEach { it.deleteRecursively() }
        val dir = File(root, System.nanoTime().toString()).apply { mkdirs() }
        val out = File(dir, name)
        resolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it, 64 * 1024) } }
        Uri.fromFile(out)
    }.getOrNull()

    /**
     * Answers a prompt only once, no matter how the dialog was closed. The answer is built only if it's the first:
     * GeckoView throws if a prompt is confirmed and then dismissed (a button's click is followed by the dialog's
     * dismiss listener), which crashed Palisade on OK in every confirm() and prompt() dialog.
     */
    private class Once(val result: GeckoResult<PromptResponse>) {
        var done = false
        fun complete(r: () -> PromptResponse) { if (!done) { done = true; result.complete(r()) } }
    }

    override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt): GeckoResult<PromptResponse> {
        val o = Once(GeckoResult())
        AlertDialog.Builder(act)
            .setTitle(prompt.title)
            .setMessage(prompt.message)
            .setPositiveButton(android.R.string.ok, null)
            .setOnDismissListener { o.complete { prompt.dismiss() } }
            .show()
        return o.result
    }

    override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt): GeckoResult<PromptResponse> {
        val o = Once(GeckoResult())
        AlertDialog.Builder(act)
            .setTitle(prompt.title)
            .setMessage(prompt.message)
            .setPositiveButton(android.R.string.ok) { _, _ -> o.complete { prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE) } }
            .setNegativeButton(android.R.string.cancel) { _, _ -> o.complete { prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE) } }
            .setOnDismissListener { o.complete { prompt.dismiss() } }
            .show()
        return o.result
    }

    override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt): GeckoResult<PromptResponse> {
        val o = Once(GeckoResult())
        val input = EditText(act).apply { setText(prompt.defaultValue ?: ""); inputType = InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(act)
            .setTitle(prompt.title)
            .setMessage(prompt.message)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ -> o.complete { prompt.confirm(input.text.toString()) } }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { o.complete { prompt.dismiss() } }
            .show()
        return o.result
    }

    override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt): GeckoResult<PromptResponse> {
        val o = Once(GeckoResult())
        // Flatten <optgroup>s into one list.
        val flat = mutableListOf<PromptDelegate.ChoicePrompt.Choice>()
        fun add(cs: Array<PromptDelegate.ChoicePrompt.Choice>) {
            for (c in cs) {
                val items = c.items
                if (items != null) add(items) else if (!c.separator && !c.disabled) flat += c
            }
        }
        add(prompt.choices)
        val labels = flat.map { it.label }.toTypedArray()
        val b = AlertDialog.Builder(act).setTitle(prompt.title)
        if (prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE) {
            val checked = flat.map { it.selected }.toBooleanArray()
            b.setMultiChoiceItems(labels, checked) { _, i, on -> checked[i] = on }
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    o.complete { prompt.confirm(flat.filterIndexed { i, _ -> checked[i] }.map { it.id }.toTypedArray()) }
                }
                .setNegativeButton(android.R.string.cancel, null)
        } else {
            val sel = flat.indexOfFirst { it.selected }
            b.setSingleChoiceItems(labels, sel) { d, i -> o.complete { prompt.confirm(flat[i]) }; d.dismiss() }
        }
        b.setOnDismissListener { o.complete { prompt.dismiss() } }.show()
        return o.result
    }

    override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
        val result = GeckoResult<PromptResponse>()
        pendingFileResult?.let { old -> pendingFile?.let { old.complete(it.dismiss()) } }
        pendingFile = prompt
        pendingFileResult = result
        val mimes = prompt.mimeTypes?.filter { it.contains('/') }.orEmpty()
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (mimes.size == 1) mimes[0] else "*/*"
            if (mimes.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, mimes.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE)
        }
        act.app.skipLockOnce = true
        try {
            fileLauncher.launch(intent)
        } catch (e: Exception) {
            act.app.skipLockOnce = false
            pendingFile = null; pendingFileResult = null
            result.complete(prompt.dismiss())
        }
        return result
    }

    private fun isPrivate(session: GeckoSession) = act.app.tabs.any { it.session === session && it.private }

    /**
     * You signed in somewhere: offer to keep the password in Palisade. Never from a private tab, whose logins
     * must not outlast it, and not for sites where you chose "Never for this site".
     */
    override fun onLoginSave(
        session: GeckoSession, request: PromptDelegate.AutocompleteRequest<Autocomplete.LoginSaveOption>,
    ): GeckoResult<PromptResponse> {
        val option = request.options.firstOrNull()
        val login = option?.value
        val logins = act.app.logins
        if (login == null || isPrivate(session) || !SavedLogins.enabled(act.app.prefs) || login.password.isNullOrEmpty())
            return GeckoResult.fromValue(request.dismiss())
        val host = Uri.parse(login.origin).host ?: login.origin
        if (logins.isNever(host)) return GeckoResult.fromValue(request.dismiss())
        val saved = logins.forOrigin(login.origin).firstOrNull { it.username == (login.username ?: "") }
        if (saved != null && saved.password == login.password) return GeckoResult.fromValue(request.dismiss())
        val o = Once(GeckoResult())
        val who = login.username?.takeIf { it.isNotEmpty() }?.let { " for $it" } ?: ""
        AlertDialog.Builder(act)
            .setTitle(if (saved != null) "Update password$who?" else "Save password$who?")
            .setMessage("$host\n\nIt's kept on this phone, encrypted, and filled in next time you sign in.")
            .setPositiveButton(if (saved != null) "Update" else "Save") { _, _ -> o.complete { request.confirm(option) } }
            .setNegativeButton("Not now", null)
            .apply { if (saved == null) setNeutralButton("Never for this site") { _, _ -> logins.setNever(host) } }
            .setOnDismissListener { o.complete { request.dismiss() } }
            .show()
        return o.result
    }

    /** A login field got focus and Palisade has passwords for this site: pick which account to fill in. */
    override fun onLoginSelect(
        session: GeckoSession, request: PromptDelegate.AutocompleteRequest<Autocomplete.LoginSelectOption>,
    ): GeckoResult<PromptResponse> {
        val options = request.options
        if (options.isEmpty() || !SavedLogins.enabled(act.app.prefs)) return GeckoResult.fromValue(request.dismiss())
        val o = Once(GeckoResult())
        val labels = options.map { it.value.username?.takeIf { u -> u.isNotEmpty() } ?: "(no username)" }.toTypedArray()
        AlertDialog.Builder(act)
            .setTitle("Fill in a saved login?")
            .setItems(labels) { _, i -> o.complete { request.confirm(options[i]) } }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { o.complete { request.dismiss() } }
            .show()
        return o.result
    }

    override fun onPopupPrompt(session: GeckoSession, prompt: PromptDelegate.PopupPrompt): GeckoResult<PromptResponse> =
        GeckoResult.fromValue(prompt.confirm(AllowOrDeny.ALLOW))

    override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt): GeckoResult<PromptResponse> {
        val o = Once(GeckoResult())
        AlertDialog.Builder(act)
            .setTitle("Leave this page?")
            .setMessage("Changes you made may not be saved.")
            .setPositiveButton("Leave") { _, _ -> o.complete { prompt.confirm(AllowOrDeny.ALLOW) } }
            .setNegativeButton("Stay") { _, _ -> o.complete { prompt.confirm(AllowOrDeny.DENY) } }
            .setOnDismissListener { o.complete { prompt.dismiss() } }
            .show()
        return o.result
    }
}
