package com.mchong.webwrapper

import android.content.Context
import android.net.Uri

/**
 * Remembers which website the app shows, and the list of sites you have used before.
 *
 * Which URL is active: the one picked on the "Change site" screen, otherwise the
 * `defaultUrl` baked in at build time (BuildConfig.DEFAULT_URL).
 */
object SiteSettings {
    private const val PREFS_NAME = "site_settings"
    private const val KEY_URL = "url"          // the active site (absent = use the default)
    private const val KEY_SAVED = "saved_urls" // previously used sites, newest first, one per line

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** The URL to load right now. */
    fun currentUrl(context: Context): String =
        prefs(context).getString(KEY_URL, null) ?: BuildConfig.DEFAULT_URL

    /** Sites you have saved before (does not include the build-time default). */
    fun savedSites(context: Context): List<String> =
        prefs(context).getString(KEY_SAVED, null)
            ?.split('\n')?.filter { it.isNotBlank() }
            ?: emptyList()

    /** Makes [url] the active site and remembers it in the list (moved to the top). */
    fun save(context: Context, url: String) {
        val list = listOf(url) + savedSites(context).filter { it != url }
        prefs(context).edit()
            .putString(KEY_URL, url)
            .putString(KEY_SAVED, list.joinToString("\n"))
            .apply()
    }

    /** Removes [url] from the list. If it was the active site, falls back to the default. */
    fun remove(context: Context, url: String) {
        val editor = prefs(context).edit()
            .putString(KEY_SAVED, savedSites(context).filter { it != url }.joinToString("\n"))
        if (prefs(context).getString(KEY_URL, null) == url) editor.remove(KEY_URL)
        editor.apply()
    }

    /** Use the build-time default again (the saved list is kept). */
    fun reset(context: Context) {
        prefs(context).edit().remove(KEY_URL).apply()
    }

    /**
     * Turns what the user typed into a clean http/https URL, or returns null if it can't be.
     * "example.com" is accepted and becomes "https://example.com".
     */
    fun normalize(input: String): String? {
        var text = input.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        if (!text.contains("://")) text = "https://$text"

        val uri = Uri.parse(text)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        return text
    }

    /**
     * True if [uri] belongs to the same site as [siteUrl].
     *
     * "Same site" here means the same host, ignoring a leading "www.", or any subdomain
     * of it. So with a site of https://www.example.com, both example.com and
     * mail.example.com are in-app, but example.org is not.
     * (This is a simple rule, not a full public-suffix check, which is plenty for one site.)
     */
    fun isSameSite(uri: Uri, siteUrl: String): Boolean {
        val host = uri.host?.lowercase() ?: return false
        val siteHost = Uri.parse(siteUrl).host?.lowercase()?.removePrefix("www.") ?: return false
        return host == siteHost || host.endsWith(".$siteHost")
    }
}
