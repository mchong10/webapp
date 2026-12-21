package com.mchong.webwrapper

import android.app.Application
import android.content.res.Configuration
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import java.io.File

/**
 * Holds the one GeckoRuntime for the whole app.
 *
 * A GeckoRuntime is the "browser engine". It is heavy, and you may only create one per
 * process, so it lives here (in the Application) instead of in the Activity. That way it
 * outlives the Activity, which also makes later features (a media notification service,
 * picture-in-picture) able to share the same engine.
 *
 * It is `lazy` on purpose: GeckoView starts extra Android processes for web content, and
 * Android runs Application.onCreate in each of them. Those processes must not create
 * their own runtime, so we only create it when MainActivity first asks for it.
 */
class WebWrapperApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // Start the browser engine right away (in the main process only) so it warms up while
        // the Activity is still being created, instead of after it.
        if (isMainProcess()) runtime
        // Android 12+: take accent colours from the wallpaper ("dynamic color"). In dark mode,
        // put the pure-black OLED surfaces back on top, since dynamic color would otherwise
        // replace them with dark greys.
        DynamicColors.applyToActivitiesIfAvailable(
            this,
            DynamicColorsOptions.Builder()
                .setOnAppliedCallback { activity ->
                    val night = activity.resources.configuration.uiMode and
                        Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                    if (night) activity.theme.applyStyle(R.style.ThemeOverlay_WebWrapper_Oled, true)
                }
                .build(),
        )
    }

    /** GeckoView's helper processes also run this class; only the app's own process has no ":" suffix. */
    private fun isMainProcess(): Boolean =
        try {
            File("/proc/self/cmdline").readText().trimEnd('\u0000') == packageName
        } catch (e: Exception) {
            true
        }

    val runtime: GeckoRuntime by lazy {
        GeckoRuntime.create(this).also { runtime ->
            // Cookies and site data are stored on disk in the engine's profile, so logins and site
            // options survive closing the app. Two settings protect that:
            //  - "Cookie purging" (Firefox's periodic deletion of tracker cookies) is off.
            //  - Normal cookies are accepted; only known trackers' cookies are refused (uBlock
            //    already blocks most of them anyway).
            // Note: a "session cookie" (one the site gives no expiry date) is dropped when the
            // engine shuts down, as in any browser. "Remember me" cookies are kept.
            runtime.settings.contentBlocking
                .setCookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_NON_TRACKERS)
                .setCookiePurging(false)
        }
    }

    /** One fold bridge for the whole app, so every screen can feed it the hinge angle. */
    val foldBridge = FoldBridge()

    /** Makes sure uBlock Origin check/install runs only once per app process. */
    var uBlockChecked = false
}
