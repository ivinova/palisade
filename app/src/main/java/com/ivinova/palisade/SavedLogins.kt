package com.ivinova.palisade

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.GeckoResult
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Palisade's own password store, for people without a password manager app. Gecko finds login forms, asks
 * here for a site's logins to fill them in, and offers to save what you sign in with (Prompts.onLoginSave).
 *
 * Passwords are encrypted with an AES key that lives in the Android Keystore and never leaves it, so the
 * database file alone is useless. Like everything else they stay out of cloud backup (allowBackup=false).
 */
class SavedLogins(ctx: Context, private val prefs: SharedPreferences) :
    SQLiteOpenHelper(ctx, "logins.db", null, 1), Autocomplete.StorageDelegate {

    class Login(val guid: String, val origin: String, val formActionOrigin: String?, val httpRealm: String?,
                val username: String, val password: String, val lastUsed: Long) {
        val host: String get() = Uri.parse(origin).host ?: origin
        fun toEntry(): Autocomplete.LoginEntry = Autocomplete.LoginEntry.Builder()
            .guid(guid).origin(origin).formActionOrigin(formActionOrigin).httpRealm(httpRealm)
            .username(username).password(password).build()
    }

    companion object {
        private const val KEY_ALIAS = "palisade_logins"

        /** Settings → Passwords → "Save passwords in Palisade". */
        fun enabled(p: SharedPreferences) = p.getBoolean("save_logins", true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE logins(guid TEXT PRIMARY KEY, origin TEXT NOT NULL, form_action TEXT, realm TEXT, " +
            "username TEXT NOT NULL, password TEXT NOT NULL, created INTEGER, last_used INTEGER)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    // ---- the list (Settings → Saved passwords)

    fun all(): List<Login> = query(null, null)

    fun forOrigin(origin: String): List<Login> = query("origin=?", arrayOf(origin))

    fun delete(guid: String) { writableDatabase.delete("logins", "guid=?", arrayOf(guid)) }

    /** Sites where you chose "Never for this site". */
    fun isNever(host: String) = host in prefs.getStringSet("logins_never", emptySet())!!
    fun setNever(host: String) {
        val set = prefs.getStringSet("logins_never", emptySet())!!.toMutableSet().apply { add(host) }
        prefs.edit().putStringSet("logins_never", set).apply()
    }

    private fun query(where: String?, args: Array<String>?): List<Login> =
        readableDatabase.query("logins", arrayOf("guid", "origin", "form_action", "realm", "username", "password", "last_used"),
            where, args, null, null, "origin, username").use { c ->
            buildList {
                while (c.moveToNext()) {
                    // A password that no longer decrypts (the key was lost, e.g. after a device restore) is skipped.
                    val pw = runCatching { decrypt(c.getString(5)) }.getOrNull() ?: continue
                    add(Login(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), pw, c.getLong(6)))
                }
            }
        }

    // ---- what Gecko calls

    /** [domain] is the site's base domain (example.com), so logins for its subdomains match too. */
    override fun onLoginFetch(domain: String): GeckoResult<Array<Autocomplete.LoginEntry>> {
        if (!enabled(prefs)) return GeckoResult.fromValue(emptyArray())
        val matches = all().filter { it.host == domain || it.host.endsWith(".$domain") }
        return GeckoResult.fromValue(matches.map { it.toEntry() }.toTypedArray())
    }

    override fun onLoginFetch(): GeckoResult<Array<Autocomplete.LoginEntry>> =
        GeckoResult.fromValue(if (enabled(prefs)) all().map { it.toEntry() }.toTypedArray() else emptyArray())

    /** You chose Save in the prompt. Updates the login it replaces (same guid, or same site and username). */
    override fun onLoginSave(login: Autocomplete.LoginEntry) {
        val origin = login.origin
        val username = login.username ?: ""
        val password = login.password ?: return
        val existing = login.guid?.takeIf { g -> forOrigin(origin).any { it.guid == g } }
            ?: forOrigin(origin).firstOrNull { it.username == username }?.guid
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("origin", origin); put("form_action", login.formActionOrigin); put("realm", login.httpRealm)
            put("username", username); put("password", encrypt(password)); put("last_used", now)
        }
        if (existing != null) writableDatabase.update("logins", cv, "guid=?", arrayOf(existing))
        else writableDatabase.insert("logins", null, cv.apply { put("guid", UUID.randomUUID().toString()); put("created", now) })
    }

    override fun onLoginUsed(login: Autocomplete.LoginEntry, usedFields: Int) {
        val guid = login.guid ?: return
        writableDatabase.update("logins", ContentValues().apply { put("last_used", System.currentTimeMillis()) }, "guid=?", arrayOf(guid))
    }

    // ---- encryption: base64(iv + AES-GCM ciphertext), key in the Android Keystore

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
        }.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(c.doFinal(bytes, 12, bytes.size - 12))
    }
}
