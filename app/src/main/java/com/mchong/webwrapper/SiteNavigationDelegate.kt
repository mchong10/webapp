package com.mchong.webwrapper

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession

/**
 * Decides what happens when the page navigates somewhere:
 *  - same site        -> stays in the app
 *  - another domain   -> opens in the phone's default browser (or the matching app)
 *  - mailto:/tel:/... -> handed to whichever app handles it
 *
 * Also tells MainActivity whether "back" has history to go back to.
 */
class SiteNavigationDelegate(
    private val context: Context,
    private val onCanGoBackChanged: (Boolean) -> Unit,
) : GeckoSession.NavigationDelegate {

    override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
        onCanGoBackChanged(canGoBack)
    }

    /** Called before every page load. Return ALLOW to load it here, DENY to cancel it. */
    override fun onLoadRequest(
        session: GeckoSession,
        request: GeckoSession.NavigationDelegate.LoadRequest,
    ): GeckoResult<AllowOrDeny>? {
        // Loads we start ourselves with session.loadUri() (start page, "Change site")
        // are always fine, even if the saved URL redirects elsewhere.
        if (request.isDirectNavigation || shouldStayInApp(Uri.parse(request.uri))) {
            return GeckoResult.fromValue(AllowOrDeny.ALLOW)
        }
        openExternally(Uri.parse(request.uri))
        return GeckoResult.fromValue(AllowOrDeny.DENY)
    }

    /**
     * Called for target="_blank" links and window.open(). We don't support extra
     * windows/tabs, so same-site links just load in the current page. Returning null
     * means "don't create a new session".
     * (External links never get here: onLoadRequest already sent them to the browser.)
     */
    override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
        val parsed = Uri.parse(uri)
        if (shouldStayInApp(parsed)) session.loadUri(uri) else openExternally(parsed)
        return null
    }

    private fun shouldStayInApp(uri: Uri): Boolean {
        return when (uri.scheme?.lowercase()) {
            // Pages of our site.
            "http", "https" -> SiteSettings.isSameSite(uri, SiteSettings.currentUrl(context))
            // Internal schemes the page uses for itself (e.g. downloads of generated files).
            "about", "blob", "data", "javascript" -> true
            // Pages imported from the phone (see LocalFiles); no other file:// addresses.
            "file" -> LocalFiles.isLocal(context, uri)
            // mailto:, tel:, market:, intent: ... belong to other apps.
            else -> false
        }
    }

    private fun openExternally(uri: Uri) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No app can open $uri")
        }
    }

    private companion object {
        const val TAG = "SiteNavigation"
    }
}
