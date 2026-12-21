package com.mchong.webwrapper

import android.graphics.Rect
import android.util.Log
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowLayoutInfo
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Tells web pages about the foldable's hinge.
 *
 * GeckoView has no Device Posture / Viewport Segments support, so pages normally can't see that
 * a Pixel Fold is half-open. This class:
 *  1. installs a tiny built-in extension (app/src/main/assets/fold/) that runs in every page,
 *  2. receives the connection ("port") that extension's fold-bridge.js opens per page, and
 *  3. pushes the current fold state to each page whenever it changes.
 * fold-bridge.js hands the state to fold-page.js, which runs inside the page and recreates the
 * Chromium fold APIs (navigator.devicePosture, matchMedia, @media, visualViewport.segments).
 * See the comment at the top of fold-page.js for exactly what pages get.
 */
class FoldBridge {
    /** What happened, in plain words, so the Settings screen can show it (no adb needed). */
    object Diag {
        @Volatile var install = "not started"
        @Volatile var connects = 0
        @Volatile var lastUrl = "-"
        @Volatile var pageScript = "-"
        @Volatile var fold = "-"
        @Volatile var bgConnects = 0
        @Volatile var bgDisconnects = 0
        @Volatile var angleUpdates = 0
        @Volatile var angleSeen: Float? = null
        @Volatile var lastState = "-"
        @Volatile var sentTo = 0
        @Volatile var content = "no message from any page script"
        @Volatile var background = "no report from the extension's background page"
    }

    private val ports = CopyOnWriteArrayList<WebExtension.Port>()
    private var fold: FoldingFeature? = null
    private var window = Rect()
    private var angle: Float? = null
    private var state: JSONObject = describe(null, Rect(), null)

    private val delegate = object : WebExtension.MessageDelegate {
        /** A page's script just connected: remember it and tell it the current state. */
        override fun onConnect(port: WebExtension.Port) {
            ports.add(port)
            Diag.connects++
            Diag.lastUrl = port.sender.url
            Log.i(TAG, "Page connected: ${port.sender.url} (${ports.size} open)")
            port.setDelegate(object : WebExtension.PortDelegate {
                // fold-bridge.js reports whether the in-page script (fold-page.js) is running.
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    Diag.pageScript = message.toString()
                }

                override fun onDisconnect(port: WebExtension.Port) {
                    ports.remove(port)
                    Log.i(TAG, "Page disconnected (${ports.size} open)")
                }
            })
            port.postMessage(state)
        }
    }

    /**
     * Installs the built-in extension (if needed) and listens for its pages on [session].
     * [onReady] runs once that is done, or if it failed. MainActivity waits for it before loading
     * the first page, so even that page gets the fold script.
     */
    fun install(runtime: GeckoRuntime, session: GeckoSession, onReady: () -> Unit) {
        val controller = runtime.webExtensionController
        // Remove the first-generation extension (old id) if an earlier app version installed it.
        controller.list().accept({ list ->
            list?.firstOrNull { it.id == OLD_EXTENSION_ID }?.let { controller.uninstall(it) }
        }, { })
        controller.ensureBuiltIn(EXTENSION_URI, EXTENSION_ID).accept(
            { extension ->
                if (extension != null) {
                    session.webExtensionController.setMessageDelegate(extension, delegate, APP_NAME)
                    // The extension's background page reports its permissions here (diagnostics).
                    extension.setMessageDelegate(object : WebExtension.MessageDelegate {
                        override fun onConnect(port: WebExtension.Port) {
                            // This connection is the app's reliable line to the extension's
                            // background page, which forwards the fold state to every page.
                            ports.add(port)
                            Diag.bgConnects++
                            port.postMessage(state)
                            port.setDelegate(object : WebExtension.PortDelegate {
                                override fun onDisconnect(port: WebExtension.Port) {
                                    ports.remove(port)
                                    Diag.bgDisconnects++
                                }
                                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                                    val json = message as? JSONObject
                                    if (json?.has("content") == true) Diag.content = (json.get("content").toString() + "\n" + Diag.content.take(700))
                                    else Diag.background = message.toString()
                                }
                            })
                        }
                    }, "webwrapperBg")
                    Log.i(TAG, "Fold bridge ready")
                    Diag.install = "installed ${extension.id} v${extension.metaData?.version} " +
                        "enabled=${extension.metaData?.enabled} flags=${extension.flags} " +
                        "origins=${extension.metaData?.requiredOrigins?.toList()} " +
                        "perms=${extension.metaData?.requiredPermissions?.toList()} " +
                        "disabledFlags=${extension.metaData?.disabledFlags}"
                } else {
                    Diag.install = "ensureBuiltIn returned nothing"
                }
                onReady()
            },
            { error ->
                Log.e(TAG, "Could not install the fold bridge", error)
                Diag.install = "FAILED: $error"
                onReady()
            },
        )
    }

    /** Call whenever the window's fold information changes. [window] is the window's size. */
    fun onLayoutInfo(info: WindowLayoutInfo, window: Rect) {
        fold = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
        this.window = window
        publish()
    }

    /** Call with the hinge sensor's angle in degrees (0 = closed, 180 = flat). */
    fun onAngle(degrees: Float) {
        angle = degrees
        Diag.angleUpdates++
        Diag.angleSeen = degrees
        publish()
    }

    /** Called (on any thread) after every fold state change. */
    var onStateChanged: (() -> Unit)? = null

    /**
     * In "tabletop" posture (half-open with the hinge running left-right) this is the hinge's
     * top edge in window pixels: everything above it is the upright half of the screen. Null in
     * any other posture.
     */
    fun tabletopTopPx(): Int? {
        val f = fold ?: return null
        if (state.optString("posture") != "tabletop") return null
        return (f.bounds.top - window.top).takeIf { it > 0 }
    }

    private fun publish() {
        state = describe(fold, window, angle)
        onStateChanged?.invoke()
        Diag.lastState = state.toString()
        Diag.sentTo = ports.size
        Diag.fold = "${state.optString("type")}/${state.optString("posture")}"
        Log.i(TAG, "Fold state -> $state (${ports.size} pages)")
        for (port in ports) {
            try {
                port.postMessage(state)
            } catch (e: Exception) {
                Log.w(TAG, "Could not reach a page", e)
            }
        }
    }

    private companion object {
        const val TAG = "FoldBridge"
        const val HALF_FOLD_MIN = 80f
        const val HALF_FOLD_MAX = 120f
        const val EXTENSION_URI = "resource://android/assets/fold/"
        const val EXTENSION_ID = "fold2@webwrapper"
        const val OLD_EXTENSION_ID = "fold@webwrapper"
        // Must match APP_NAME in fold-bridge.js.
        const val APP_NAME = "webwrapperFold"

        /**
         * Builds the message sent to pages. The hinge is given as fractions (0..1) of the window
         * so the page can multiply by its own CSS-pixel size, whatever zoom or desktop mode.
         */
        fun describe(fold: FoldingFeature?, window: Rect, angle: Float?): JSONObject {
            // Half-folded = hinge angle between 80 and 120 degrees. Without the sensor, fall back
            // to what Android's window manager says.
            val halfOpened = if (angle != null) angle in HALF_FOLD_MIN..HALF_FOLD_MAX
                else fold?.state == FoldingFeature.State.HALF_OPENED
            val horizontal = fold?.orientation == FoldingFeature.Orientation.HORIZONTAL
            val posture = when {
                !halfOpened -> if (fold == null && angle == null) "none" else "flat"
                horizontal -> "tabletop" // hinge runs left-right: top half / bottom half
                else -> "book"           // hinge runs top-bottom: left half / right half
            }
            val json = JSONObject()
                .put("type", if (halfOpened) "folded" else "continuous")
                .put("posture", posture)
                .put("orientation", when {
                    fold == null -> "none"
                    horizontal -> "horizontal"
                    else -> "vertical"
                })
                .put("angle", angle?.toDouble() ?: JSONObject.NULL)
                .put("separating", fold?.isSeparating == true || (halfOpened && angle != null))
            if (fold != null && window.width() > 0 && window.height() > 0) {
                val b = fold.bounds
                json.put("hinge", JSONObject()
                    .put("left", (b.left - window.left).toDouble() / window.width())
                    .put("top", (b.top - window.top).toDouble() / window.height())
                    .put("right", (b.right - window.left).toDouble() / window.width())
                    .put("bottom", (b.bottom - window.top).toDouble() / window.height()))
            } else {
                json.put("hinge", JSONObject.NULL)
            }
            return json
        }
    }
}
