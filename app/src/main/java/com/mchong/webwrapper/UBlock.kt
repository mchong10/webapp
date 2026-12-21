package com.mchong.webwrapper

import android.util.Log
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/** Installs uBlock Origin the first time the app runs, and never again after that. */
object UBlock {
    private const val TAG = "UBlock"

    // uBlock Origin's permanent extension id (from its manifest).
    private const val EXTENSION_ID = "uBlock0@raymondhill.net"

    // Our own built-in extension (see FoldBridge); never fetched from the internet.
    private const val FOLD_EXTENSION_ID = "fold2@webwrapper"

    // Mozilla's add-on site always redirects "latest" to the newest signed release.
    // GeckoView checks Mozilla's signature on the file before installing it.
    private const val XPI_URL =
        "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"

    fun ensureInstalled(runtime: GeckoRuntime) {
        val controller = runtime.webExtensionController

        // GeckoView asks this delegate "do you accept these permissions?" during install.
        // We say yes ONLY for uBlock Origin (and this app's own built-in fold bridge, in case
        // GeckoView ever asks about it); any other extension is refused.
        controller.promptDelegate = object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>,
            ): GeckoResult<WebExtension.PermissionPromptResponse>? {
                val accept = extension.id == EXTENSION_ID ||
                    (extension.isBuiltIn && extension.id == FOLD_EXTENSION_ID)
                Log.i(TAG, "Install prompt for ${extension.id}: ${if (accept) "accepted" else "denied"}")
                return GeckoResult.fromValue(
                    // (permissions granted, allowed in private tabs, share technical data)
                    WebExtension.PermissionPromptResponse(accept, false, false)
                )
            }
        }

        // list() returns what is already installed (extensions persist across launches).
        controller.list().accept({ installed ->
            if (installed.orEmpty().any { it.id == EXTENSION_ID }) {
                Log.i(TAG, "uBlock Origin already installed; nothing to do")
            } else {
                Log.i(TAG, "Installing uBlock Origin")
                controller.install(XPI_URL).accept(
                    { Log.i(TAG, "uBlock Origin installed") },
                    { error -> Log.e(TAG, "uBlock Origin install failed", error) },
                )
            }
        }, { error -> Log.e(TAG, "Could not list extensions", error) })
    }
}
