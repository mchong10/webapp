package com.mchong.webwrapper

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import android.widget.Toast
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowMetricsCalculator
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebResponse

/**
 * The only screen: a full-screen GeckoView showing the site, edge to edge (status bar, navigation
 * bar and camera cutout included). A three-finger touch opens the site switcher.
 *
 * Rotation / fold / unfold: this Activity declares `configChanges` in the manifest, so
 * Android does NOT recreate it when the screen changes. The GeckoSession simply keeps
 * running and GeckoView resizes to the new window. That is why there is no state saving
 * code here. (FoldBridge separately tells the web page when the hinge is half-open.)
 */
class MainActivity : ComponentActivity() {

    private lateinit var geckoView: GeckoView
    private lateinit var session: GeckoSession
    private lateinit var downloader: Downloader
    private val foldBridge by lazy { (application as WebWrapperApp).foldBridge }

    // What the page was last loaded with, so onResume can tell when the switcher changed something.
    // The first page waits until the fold extension is registered (see FoldBridge.install).
    private var engineReady = false
    private val handler = Handler(Looper.getMainLooper())

    private var loadedUrl: String? = null
    private var loadedDesktop = false

    // True after a three-finger touch opened the switcher, until all fingers are lifted.
    private var swallowingTouches = false

    // State used to decide whether the system Back button is ours to handle.
    private var canGoBack = false
    private var isFullScreen = false
    private var controlsHidden = false // the user tapped "Hide controls" in tabletop mode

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
        drawIntoCameraCutout()
        setContentView(R.layout.activity_main)
        geckoView = findViewById(R.id.gecko_view)
        applyWindowInsets(findViewById(R.id.root))
        downloader = Downloader(this)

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

        // No white flash: until the first page is painted, show black instead of Gecko's default white.
        geckoView.coverUntilFirstPaint(Color.BLACK)
        session.compositorController.clearColor = Color.BLACK

        onBackPressedDispatcher.addCallback(this, backCallback)

        openSharedHtml(intent)

        // Fold support for web pages. The first page loads once the extension is ready, with a
        // timeout so a problem there can never leave you on a blank screen.
        foldBridge.install(runtime) { markEngineReady() }
        setUpTabletopControls()
        foldBridge.onStateChanged = { runOnUiThread { applyTabletop() } }
        handler.postDelayed({ markEngineReady() }, 4000)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WindowInfoTracker.getOrCreate(this@MainActivity)
                    .windowLayoutInfo(this@MainActivity)
                    .collect { info ->
                        val window = WindowMetricsCalculator.getOrCreate()
                            .computeCurrentWindowMetrics(this@MainActivity).bounds
                        foldBridge.onLayoutInfo(info, window)
                    }
            }
        }
    }

    /** "Open with" from another app (for example the Files app) on a local .html file. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openSharedHtml(intent)
    }

    /**
     * If we were started by "open this HTML file": copy it into the app (see LocalFiles), make it
     * the active site and show it.
     */
    private fun openSharedHtml(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        Thread {
            val url = try { LocalFiles.import(this, listOf(uri)) } catch (e: Exception) { null }
            runOnUiThread {
                if (url == null) {
                    Toast.makeText(this, R.string.local_open_failed, Toast.LENGTH_LONG).show()
                } else {
                    SiteSettings.save(this, url)
                    applySiteSettings()
                }
            }
        }.start()
    }

    /**
     * Coming back from the site switcher (or starting up): load the active site, in mobile or
     * desktop mode, if either differs from what is showing. Does nothing otherwise, so returning
     * from the file picker never reloads the page.
     */
    private val hingeAngle by lazy { HingeAngle(this) { foldBridge.onAngle(it) } }

    override fun onResume() {
        super.onResume()
        hingeAngle.start()
        applySiteSettings()
    }

    override fun onPause() {
        super.onPause()
        hingeAngle.stop()
    }

    /**
     * Tabletop mode, like Chromium browsers: while a video is fullscreen and the phone is
     * half-open with a horizontal hinge, squeeze the page into the upright (top) half so the
     * video sits above the hinge. The lower half stays black. Back to full size otherwise.
     */
    private fun applyTabletop() {
        val top = if (isFullScreen) foldBridge.tabletopTopPx() else null
        val rootHeight = findViewById<View>(R.id.root).height
        val bottom = if (top != null) (rootHeight - top).coerceAtLeast(0) else 0

        val params = geckoView.layoutParams as FrameLayout.LayoutParams
        if (params.bottomMargin != bottom) {
            params.bottomMargin = bottom
            geckoView.layoutParams = params
        }

        // Controls fill the lower half; "Controls" brings them back after "Hide controls".
        val controls = findViewById<View>(R.id.tabletop_controls)
        val inTabletop = top != null
        controls.visibility = if (inTabletop && !controlsHidden) View.VISIBLE else View.GONE
        findViewById<View>(R.id.tt_show).visibility =
            if (inTabletop && controlsHidden) View.VISIBLE else View.GONE
        if (controls.layoutParams.height != bottom) {
            controls.layoutParams = controls.layoutParams.apply { height = bottom }
        }
    }

    /** Wires up the buttons of the tabletop controls (see activity_main.xml). */
    private fun setUpTabletopControls() {
        findViewById<View>(R.id.tt_back).setOnClickListener { foldBridge.sendVideoCommand("seek:-10") }
        findViewById<View>(R.id.tt_forward).setOnClickListener { foldBridge.sendVideoCommand("seek:10") }
        findViewById<View>(R.id.tt_play).setOnClickListener { foldBridge.sendVideoCommand("toggle") }
        findViewById<View>(R.id.tt_hide).setOnClickListener { controlsHidden = true; applyTabletop() }
        findViewById<View>(R.id.tt_show).setOnClickListener { controlsHidden = false; applyTabletop() }
    }

    private fun markEngineReady() {
        if (engineReady) return
        engineReady = true
        applySiteSettings()
    }

    private fun applySiteSettings() {
        if (!engineReady) return
        val url = SiteSettings.currentUrl(this)
        val desktop = SiteSettings.desktopMode(this)
        if (url == loadedUrl && desktop == loadedDesktop) return

        val sameSite = url == loadedUrl
        loadedUrl = url
        loadedDesktop = desktop
        // "Desktop mode" = ask for the desktop version of the site AND lay it out like a desktop window.
        session.settings.userAgentMode =
            if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        session.settings.viewportMode =
            if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        if (sameSite) session.reload() else session.loadUri(url)
    }

    override fun onDestroy() {
        // Only reached when the app really closes (Back with no history, or Android reclaiming
        // it) because configChanges keeps rotation/fold from destroying the Activity.
        handler.removeCallbacksAndMessages(null)
        geckoView.releaseSession()
        session.close()
        super.onDestroy()
    }

    private fun updateBackCallback() {
        backCallback.isEnabled = canGoBack || isFullScreen
    }

    /**
     * Let the page draw into the camera cutout area too (in every orientation), so there is no
     * black band around the camera hole.
     */
    private fun drawIntoCameraCutout() {
        val mode = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            else -> return
        }
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = mode }
    }

    /**
     * The page fills the whole screen. The only inset we respect is the on-screen keyboard,
     * so it doesn't cover the text field you are typing in.
     */
    private fun applyWindowInsets(root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(0, 0, 0, keyboard.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    /**
     * Hides the status bar and navigation bar (swipe from the screen edge to show them
     * briefly). Set HIDE_SYSTEM_BARS to false to keep them visible. They are always hidden
     * during fullscreen video.
     */
    private fun updateSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (HIDE_SYSTEM_BARS || isFullScreen) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // Android can show the bars again (after the keyboard, a dialog, ...), so hide them again
    // whenever the window regains focus.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateSystemBars()
    }

    /**
     * Hidden site switcher: touch the screen with THREE fingers at once.
     * We look at touches before GeckoView does. When the third finger lands we cancel the
     * touch for the page (so it doesn't start a pinch-zoom) and open the switcher.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> if (ev.pointerCount == 3 && !swallowingTouches) {
                swallowingTouches = true
                val cancel = MotionEvent.obtain(ev)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancel) // tell the page the gesture was aborted
                cancel.recycle()
                window.decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                startActivity(Intent(this, SettingsActivity::class.java))
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasSwallowing = swallowingTouches
                swallowingTouches = false
                if (wasSwallowing) return true
            }
        }
        // Keep hiding the rest of that gesture from the page until every finger is lifted.
        return if (swallowingTouches) true else super.dispatchTouchEvent(ev)
    }

    // ---- Page content: fullscreen video and downloads ----------------------------------

    private val pageContentDelegate = object : GeckoSession.ContentDelegate {
        override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
            isFullScreen = fullScreen
            updateSystemBars()
            applyTabletop()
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
        /** Set to false to keep the status and navigation bars visible. */
        private const val HIDE_SYSTEM_BARS = true

    }
}
