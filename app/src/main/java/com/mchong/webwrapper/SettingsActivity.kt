package com.mchong.webwrapper

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * The "Change site" screen, opened from the launcher icon's long-press shortcut.
 * One text field, Save and Reset to default.
 */
class SettingsActivity : ComponentActivity() {

    private lateinit var urlInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_settings)

        // Keep the form clear of the status bar, navigation bar and keyboard.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.settings_root)) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            val extra = (24 * resources.displayMetrics.density).toInt()
            view.setPadding(bars.left + extra, bars.top + extra, bars.right + extra, bars.bottom + extra)
            WindowInsetsCompat.CONSUMED
        }

        urlInput = findViewById(R.id.url_input)
        urlInput.setText(SiteSettings.currentUrl(this))
        findViewById<TextView>(R.id.default_url_label).text =
            getString(R.string.settings_current_default, BuildConfig.DEFAULT_URL)

        findViewById<Button>(R.id.save_button).setOnClickListener { save() }
        findViewById<Button>(R.id.reset_button).setOnClickListener { reset() }
    }

    private fun save() {
        val url = SiteSettings.normalize(urlInput.text.toString())
        if (url == null) {
            urlInput.error = getString(R.string.settings_invalid_url)
            return
        }
        SiteSettings.save(this, url)
        openMainAndLoad()
    }

    private fun reset() {
        SiteSettings.reset(this)
        openMainAndLoad()
    }

    /** Go back to the web view and make it load whatever URL is now saved. */
    private fun openMainAndLoad() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_LOAD_SAVED_URL, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }
}
