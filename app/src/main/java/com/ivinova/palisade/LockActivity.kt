package com.ivinova.palisade

import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

class LockActivity : AppCompatActivity() {
    private val app get() = application as App
    private lateinit var input: EditText
    private lateinit var error: TextView
    private lateinit var unlockBtn: Button
    private var failures = 0
    private var lockedUntil = 0L
    private var checking = false
    /** Opened by the browser before showing a private tab: Back then just cancels instead of leaving the app. */
    private val forPrivateTab get() = intent.getBooleanExtra(EXTRA_PRIVATE_TAB, false)

    companion object {
        const val EXTRA_PRIVATE_TAB = "private_tab"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        app.lockShowing = true
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        val dp = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((32 * dp).toInt(), 0, (32 * dp).toInt(), 0)
            fitsSystemWindows = true
        }
        root.addView(ImageView(this).apply { setImageResource(R.drawable.ic_launcher) },
            LinearLayout.LayoutParams((72 * dp).toInt(), (72 * dp).toInt()))
        root.addView(TextView(this).apply {
            text = if (forPrivateTab) "Private tabs are locked" else "Palisade is locked"; textSize = 22f; gravity = Gravity.CENTER
            setPadding(0, (16 * dp).toInt(), 0, (24 * dp).toInt())
        })
        input = EditText(this).apply {
            hint = "Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            isSingleLine = true
            setOnEditorActionListener { _, id, ev ->
                if (id == EditorInfo.IME_ACTION_DONE || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { check(); true } else false
            }
        }
        root.addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        error = TextView(this).apply {
            setTextColor(0xFFE5484D.toInt()); gravity = Gravity.CENTER; visibility = View.GONE
            setPadding(0, (8 * dp).toInt(), 0, 0)
        }
        root.addView(error)
        unlockBtn = Button(this).apply { text = "Unlock"; setOnClickListener { check() } }
        root.addView(unlockBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (16 * dp).toInt()
        })
        if (biometricUsable()) {
            root.addView(Button(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = "Use fingerprint / face"
                setOnClickListener { showBiometric() }
            })
        }
        setContentView(root)

        // Back from a private-tab lock returns to your normal tabs; otherwise it sends the app to the background.
        onBackPressedDispatcher.addCallback(this) {
            if (forPrivateTab) {
                setResult(RESULT_CANCELED)
                finish()
                @Suppress("DEPRECATION") overridePendingTransition(0, 0)
            } else moveTaskToBack(true)
        }

        if (biometricUsable() && savedInstanceState == null) root.post { showBiometric() }
    }

    override fun onDestroy() {
        super.onDestroy()
        app.lockShowing = false
    }

    private fun biometricUsable() = Lock.biometricEnabled(app.prefs) && Lock.biometricAvailable(this)

    private fun showBiometric() {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = unlock()
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Palisade")
                .setNegativeButtonText("Use password")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                .build()
        )
    }

    private fun check() {
        if (checking) return
        val wait = lockedUntil - SystemClock.elapsedRealtime()
        if (wait > 0) { showError("Too many attempts. Try again in ${wait / 1000 + 1}s"); return }
        val pw = input.text.toString()
        if (pw.isEmpty()) return
        checking = true
        unlockBtn.isEnabled = false
        thread {
            val ok = Lock.verify(app.prefs, pw)
            runOnUiThread {
                checking = false
                unlockBtn.isEnabled = true
                if (ok) unlock() else {
                    failures++
                    input.text.clear()
                    if (failures % 5 == 0) {
                        lockedUntil = SystemClock.elapsedRealtime() + 30_000L * (failures / 5)
                        showError("Too many attempts. Wait ${30 * (failures / 5)} seconds.")
                    } else showError("Wrong password")
                }
            }
        }
    }

    private fun showError(msg: String) { error.text = msg; error.visibility = View.VISIBLE }

    private fun unlock() {
        app.locked = false
        setResult(RESULT_OK)
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
