package com.mchong.webwrapper

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * The "Change site" screen: a site switcher.
 * Reached from the launcher icon's long-press shortcut and from the small button in the
 * corner of the main screen.
 *
 *  - Type an address and press Save to add it and switch to it.
 *  - Tap a site in the list to switch to it, or the X to remove it.
 *  - "Reset to default" goes back to the address built into the app.
 */
class SettingsActivity : ComponentActivity() {

    private lateinit var urlLayout: TextInputLayout
    private lateinit var urlInput: TextInputEditText
    private lateinit var sitesContainer: LinearLayout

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

        urlLayout = findViewById(R.id.url_layout)
        urlInput = findViewById(R.id.url_input)
        urlInput.setText(SiteSettings.currentUrl(this))
        urlInput.doAfterTextChanged { urlLayout.error = null } // clear the error once they edit
        sitesContainer = findViewById(R.id.sites_container)

        findViewById<MaterialButton>(R.id.save_button).setOnClickListener { save() }
        findViewById<MaterialButton>(R.id.reset_button).setOnClickListener { reset() }
        showSites()
    }

    /** Rebuilds the list: the default site first, then the saved ones. */
    private fun showSites() {
        sitesContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)

        // The built-in default can be switched to but not deleted.
        addRow(inflater, BuildConfig.DEFAULT_URL, getString(R.string.settings_default_site, BuildConfig.DEFAULT_URL),
            deletable = false) { reset() }

        for (url in SiteSettings.savedSites(this)) {
            addRow(inflater, url, url, deletable = true) { switchTo(url) }
        }
    }

    private fun addRow(
        inflater: LayoutInflater,
        url: String,
        label: String,
        deletable: Boolean,
        onPick: () -> Unit,
    ) {
        val row = inflater.inflate(R.layout.site_row, sitesContainer, false)
        val card = row as MaterialCardView
        val text = row.findViewById<TextView>(R.id.site_url)
        text.text = label

        // Make the active site stand out with the theme's "secondary container" colours.
        if (url == SiteSettings.currentUrl(this)) {
            card.setCardBackgroundColor(
                MaterialColors.getColor(card, com.google.android.material.R.attr.colorSecondaryContainer))
            text.setTextColor(
                MaterialColors.getColor(card, com.google.android.material.R.attr.colorOnSecondaryContainer))
            text.setTypeface(text.typeface, android.graphics.Typeface.BOLD)
        }
        card.setOnClickListener { onPick() }

        val delete = row.findViewById<MaterialButton>(R.id.site_delete)
        if (deletable) {
            delete.setOnClickListener {
                SiteSettings.remove(this, url)
                showSites()
            }
        } else {
            delete.visibility = View.GONE
        }
        sitesContainer.addView(row)
    }

    private fun save() {
        val url = SiteSettings.normalize(urlInput.text.toString())
        if (url == null) {
            urlLayout.error = getString(R.string.settings_invalid_url)
            return
        }
        switchTo(url)
    }

    private fun switchTo(url: String) {
        SiteSettings.save(this, url)
        openMainAndLoad()
    }

    private fun reset() {
        SiteSettings.reset(this)
        openMainAndLoad()
    }

    /** Go back to the web view and make it load whatever URL is now active. */
    private fun openMainAndLoad() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_LOAD_SAVED_URL, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }
}
