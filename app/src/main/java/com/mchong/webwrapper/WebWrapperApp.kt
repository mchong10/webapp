package com.mchong.webwrapper

import android.app.Application
import org.mozilla.geckoview.GeckoRuntime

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

    val runtime: GeckoRuntime by lazy { GeckoRuntime.create(this) }

    /** Makes sure uBlock Origin check/install runs only once per app process. */
    var uBlockChecked = false
}
