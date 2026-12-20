package com.mchong.webwrapper

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebResponse

/**
 * The only screen: a full-screen GeckoView showing the site.
 *
 * Rotation / fold / unfold: this Activity declares `configChanges` in the manifest, so
 * Android does NOT recreate it when the screen changes. The GeckoSession simply keeps
 * running and GeckoView resizes to the new window. That is why there is no state saving
 * code here.
 */
class MainActivity : ComponentActivity() {

    private lateinit var geckoView: GeckoView
    private lateinit var session: GeckoSession
    private lateinit var downloader: Downloader
    private lateinit var switchSiteButton: View

    // State used to decide whether the system Back button is ours to handle.
    private var canGoBack = false
    private var isFullScreen = false

    /** The file-upload request currently waiting for the user to pick a file. */
    private var pendingFilePrompt: GeckoSession.PromptDelegate.FilePrompt? = null
    private var pendingFileResult: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? = null

    // Back handling. While enabled, Back goes to the previous page (or leaves fullscreen
    // video). When disabled, the system's normal Back runs, which closes the app.
    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (isFullScreen) session.exitFullScreen() else session.goBack()
        }
    }

    // Receives the result of the system file picker (see onFilePrompt below).
    private val filePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        finishFilePrompt(it.resultCode, it.data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        geckoView = findViewById(R.id.gecko_view)
        applyWindowInsets(findViewById(R.id.root))
        downloader = Downloader(this)
        switchSiteButton = findViewById(R.id.switch_site_button)
        switchSiteButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        val app = application as WebWrapperApp
        val runtime = app.runtime
        if (!app.uBlockChecked) {
            app.uBlockChecked = true
            UBlock.ensureInstalled(runtime)
        }

        session = GeckoSession().apply {
            navigationDelegate = SiteNavigationDelegate(this@MainActivity) { canGoBack ->
                this@MainActivity.canGoBack = canGoBack
                updateBackCallback()
            }
            contentDelegate = pageContentDelegate
            promptDelegate = filePromptDelegate
            open(runtime)
        }
        geckoView.setSession(session)

        onBackPressedDispatcher.addCallback(this, backCallback)
        session.loadUri(SiteSettings.currentUrl(this))
    }

    /**
     * singleTask means that when the settings screen presses "Save" it starts MainActivity
     * again, and Android delivers that here instead of creating a second copy.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_LOAD_SAVED_URL, false)) {
            session.loadUri(SiteSettings.currentUrl(this))
        }
    }

    override fun onDestroy() {
        // Only reached when the app really closes (Back with no history, or Android reclaiming
        // it) because configChanges keeps rotation/fold from destroying the Activity.
        geckoView.releaseSession()
        session.close()
        super.onDestroy()
    }

    private fun updateBackCallback() {
        backCallback.isEnabled = canGoBack || isFullScreen
    }

    /**
     * Since Android 15 the app draws behind the status bar and navigation bar. Pad the
     * root view by those bars (plus the camera cutout and the keyboard), so the page
     * isn't covered. This runs again automatically when the fold state changes.
     * In fullscreen video the bars are hidden, so the padding disappears too.
     */
    private fun applyWindowInsets(root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val types = WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime()
            val bars = insets.getInsets(types)
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    /** Hide/show the system bars for fullscreen video. */
    private fun setSystemBarsVisible(visible: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    // ---- Page content: fullscreen video and downloads ----------------------------------

    private val pageContentDelegate = object : GeckoSession.ContentDelegate {
        override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
            isFullScreen = fullScreen
            switchSiteButton.visibility = if (fullScreen) View.GONE else View.VISIBLE
            setSystemBarsVisible(!fullScreen)
            updateBackCallback()
        }

        /** The page served a file that isn't a web page (a PDF, zip, ...): save it. */
        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            downloader.save(response)
        }
    }

    // ---- File uploads (<input type="file">) --------------------------------------------

    private val filePromptDelegate = object : GeckoSession.PromptDelegate {
        override fun onFilePrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.FilePrompt,
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            pendingFilePrompt = prompt
            pendingFileResult = result

            // The page may restrict file types; keep only real MIME types like "image/png".
            val mimeTypes = prompt.mimeTypes.orEmpty().filter { it.contains('/') }
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = if (mimeTypes.size == 1) mimeTypes[0] else "*/*"
                if (mimeTypes.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
                putExtra(
                    Intent.EXTRA_ALLOW_MULTIPLE,
                    prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE,
                )
            }
            filePicker.launch(Intent.createChooser(intent, null))
            return result
        }
    }

    /** Gives the picked file(s) back to the page, or cancels the prompt. */
    private fun finishFilePrompt(resultCode: Int, data: Intent?) {
        val prompt = pendingFilePrompt ?: return
        val result = pendingFileResult ?: return
        pendingFilePrompt = null
        pendingFileResult = null

        val uris = mutableListOf<Uri>()
        if (resultCode == Activity.RESULT_OK && data != null) {
            data.data?.let { uris.add(it) }
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
            }
        }

        val response = when {
            uris.isEmpty() -> prompt.dismiss()
            prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE ->
                prompt.confirm(this, uris.distinct().toTypedArray())
            else -> prompt.confirm(this, uris.first())
        }
        result.complete(response)
    }

    companion object {
        /** Sent by SettingsActivity so we load the newly saved URL. */
        const val EXTRA_LOAD_SAVED_URL = "load_saved_url"
    }
}
