package com.mchong.webwrapper

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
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
import com.google.android.material.chip.Chip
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

    // The system file picker. We ask for several files at once so a page can bring its CSS/JS/images.
    private val localFilePicker =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) importLocalFiles(uris)
        }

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
        findViewById<MaterialButton>(R.id.open_local_button).setOnClickListener {
            Toast.makeText(this, R.string.local_pick_html, Toast.LENGTH_LONG).show()
            localFilePicker.launch(arrayOf("*/*"))
        }
        showSites()
    }

    private val hinge by lazy { HingeAngle(this) {
        (application as WebWrapperApp).foldBridge.onAngle(it)
        runOnUiThread { showDiagnostics() }
    } }

    override fun onPause() {
        super.onPause()
        hinge.stop()
    }

    override fun onResume() {
        super.onResume()
        hinge.start()
        showDiagnostics()
        findViewById<TextView>(R.id.fold_diag).setOnClickListener { showDiagnostics() }
    }

    /** Shows how the half-fold extension is doing, so problems can be reported without adb. */
    private fun showDiagnostics() {
        val view = findViewById<TextView>(R.id.fold_diag)
        val d = FoldBridge.Diag
        fun render(extensions: String) {
            view.text = "Hinge angle sensor: " + (if (!hinge.available) "not available" else
                HingeAngle.last?.let { "%.0f°".format(it) } ?: "waiting…") + "\n" +
                "Fold bridge: ${d.install}\nExtensions: $extensions\n" +
                "Pages connected: ${d.connects}, last: ${d.lastUrl}\n" +
                "In-page script running: ${d.pageScript}\nFold state the page was last told: ${d.fold} (updates only while the page is on screen; live reading above)\nAngle seen by the page view: ${d.angleSeen} (${d.angleUpdates} updates)\nBackground line: ${d.bgConnects} connects, ${d.bgDisconnects} drops\nLast state sent to ${d.sentTo} ports: ${d.lastState}\nPage script says (newest first):\n${d.content}\nBackground: ${d.background}"
        }
        render("…")
        (application as WebWrapperApp).runtime.webExtensionController.list().accept({ list ->
            render(list.orEmpty().joinToString { "${it.id} v${it.metaData?.version} on=${it.metaData?.enabled}" })
        }, { render("error $it") })
    }

    /** Rebuilds the list: the built-in default (unless removed), then the saved sites. */
    private fun showSites() {
        sitesContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val saved = SiteSettings.savedSites(this)

        if (!SiteSettings.isDefaultHidden(this)) {
            // The default can only be removed once another site is saved to replace it.
            addRow(inflater, BuildConfig.DEFAULT_URL,
                getString(R.string.settings_default_site, BuildConfig.DEFAULT_URL),
                deletable = saved.isNotEmpty(),
                onDelete = { SiteSettings.hideDefault(this) }) { reset() }
        }
        for (url in saved) {
            addRow(inflater, url, LocalFiles.label(url), deletable = true,
                onDelete = { SiteSettings.remove(this, url) }) { switchTo(url) }
        }
    }

    private fun addRow(
        inflater: LayoutInflater,
        url: String,
        label: String,
        deletable: Boolean,
        onDelete: () -> Unit,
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

        // Per-site "Desktop site" checkbox. It takes effect when you return to the page.
        row.findViewById<Chip>(R.id.site_desktop).apply {
            isChecked = SiteSettings.isDesktop(this@SettingsActivity, url)
            setOnCheckedChangeListener { _, checked ->
                SiteSettings.setDesktop(this@SettingsActivity, url, checked)
            }
        }

        val delete = row.findViewById<MaterialButton>(R.id.site_delete)
        if (deletable) {
            delete.setOnClickListener {
                onDelete()
                showSites() // MainActivity notices a changed active site when you go back to it
            }
        } else {
            delete.visibility = View.GONE
        }
        sitesContainer.addView(row)
    }

    /** Copies the picked files into the app (off the main thread), then switches to the page. */
    private fun importLocalFiles(uris: List<android.net.Uri>) {
        Thread {
            val url = try { LocalFiles.import(this, uris) } catch (e: Exception) { null }
            runOnUiThread {
                if (url == null) Toast.makeText(this, R.string.local_open_failed, Toast.LENGTH_LONG).show()
                else switchTo(url)
            }
        }.start()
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

    /** Go back to the web view; it loads whatever site is now active when it resumes. */
    private fun openMainAndLoad() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }
}
