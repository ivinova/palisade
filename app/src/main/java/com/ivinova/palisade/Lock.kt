package com.ivinova.palisade

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.biometric.BiometricManager
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Password lock. Only a salted PBKDF2 hash of the password is stored. */
object Lock {
    private const val ITERATIONS = 100_000

    val timeouts = linkedMapOf(
        0L to "Immediately", 30_000L to "After 30 seconds", 60_000L to "After 1 minute",
        300_000L to "After 5 minutes", 900_000L to "After 15 minutes", 3_600_000L to "After 1 hour"
    )

    fun enabled(p: SharedPreferences) = p.getBoolean("lock_enabled", false) && p.contains("lock_hash")

    fun timeoutMs(p: SharedPreferences) = p.getLong("lock_timeout", 300_000L)

    fun biometricEnabled(p: SharedPreferences) = p.getBoolean("lock_biometric", true)

    fun biometricAvailable(ctx: Context) =
        BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
            BiometricManager.BIOMETRIC_SUCCESS

    /** Slow (PBKDF2) — call off the main thread. */
    fun setPassword(p: SharedPreferences, password: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        p.edit()
            .putString("lock_salt", b64(salt))
            .putString("lock_hash", b64(hash(password, salt)))
            .putBoolean("lock_enabled", true)
            .apply()
    }

    /** Slow (PBKDF2) — call off the main thread. */
    fun verify(p: SharedPreferences, password: String): Boolean {
        val salt = p.getString("lock_salt", null) ?: return false
        val stored = p.getString("lock_hash", null) ?: return false
        return MessageDigest.isEqual(hash(password, unb64(salt)), unb64(stored))
    }

    fun disable(p: SharedPreferences) {
        p.edit().remove("lock_hash").remove("lock_salt").putBoolean("lock_enabled", false).apply()
    }

    private fun hash(password: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)).encoded

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String) = Base64.decode(s, Base64.NO_WRAP)
}
