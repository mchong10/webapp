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
    private const val KEY_URL = "url"                    // the active site (absent = use the default)
    private const val KEY_SAVED = "saved_urls"           // previously used sites, newest first, one per line
    private const val KEY_DEFAULT_HIDDEN = "default_hidden" // the built-in default was removed from the list
    private const val KEY_DESKTOP_SITES = "desktop_sites" // sites shown in their desktop layout, one per line

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * The URL to load right now: the one you picked, otherwise (if you removed the built-in
     * default) your newest saved site, otherwise the build-time default.
     */
    fun currentUrl(context: Context): String {
        prefs(context).getString(KEY_URL, null)?.let { return it }
        if (isDefaultHidden(context)) savedSites(context).firstOrNull()?.let { return it }
        return BuildConfig.DEFAULT_URL
    }

    /** Sites you have saved before (does not include the build-time default). */
    fun savedSites(context: Context): List<String> =
        prefs(context).getString(KEY_SAVED, null)
            ?.split('\n')?.filter { it.isNotBlank() }
            ?: emptyList()

    /** True once the build-time default has been removed from the list. */
    fun isDefaultHidden(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DEFAULT_HIDDEN, false)

    /** Makes [url] the active site and remembers it in the list (moved to the top). */
    fun save(context: Context, url: String) {
        val list = listOf(url) + savedSites(context).filter { it != url }
        prefs(context).edit()
            .putString(KEY_URL, url)
            .putString(KEY_SAVED, list.joinToString("\n"))
            .apply()
    }

    /**
     * Removes [url] from the list. If it was the active site, the next one in line becomes
     * active (see [currentUrl]). If that empties the list while the default is hidden, the
     * default comes back so there is always something to show.
     */
    fun remove(context: Context, url: String) {
        val remaining = savedSites(context).filter { it != url }
        val editor = prefs(context).edit().putString(KEY_SAVED, remaining.joinToString("\n"))
        if (prefs(context).getString(KEY_URL, null) == url) editor.remove(KEY_URL)
        if (remaining.isEmpty()) editor.putBoolean(KEY_DEFAULT_HIDDEN, false)
        editor.apply()
        setDesktop(context, url, false)
        LocalFiles.delete(context, url) // no-op for normal websites
    }

    /**
     * Removes the built-in default (for example example.com) from the list. Only allowed when
     * another site is saved to take its place; returns false otherwise.
     */
    fun hideDefault(context: Context): Boolean {
        val saved = savedSites(context)
        if (saved.isEmpty()) return false
        val editor = prefs(context).edit().putBoolean(KEY_DEFAULT_HIDDEN, true)
        // If the default was the active site, switch to the newest saved one.
        if (prefs(context).getString(KEY_URL, null) == null) editor.putString(KEY_URL, saved.first())
        editor.apply()
        return true
    }

    /** Go back to the build-time default (and show it in the list again). The saved list is kept. */
    fun reset(context: Context) {
        prefs(context).edit().remove(KEY_URL).putBoolean(KEY_DEFAULT_HIDDEN, false).apply()
    }

    private fun desktopSites(context: Context): Set<String> =
        prefs(context).getString(KEY_DESKTOP_SITES, null)
            ?.split('\n')?.filter { it.isNotBlank() }?.toSet()
            ?: emptySet()

    /** Whether [url] should be shown in its desktop layout instead of the mobile one. */
    fun isDesktop(context: Context, url: String): Boolean = url in desktopSites(context)

    /** Turns desktop layout on or off for one site. */
    fun setDesktop(context: Context, url: String, enabled: Boolean) {
        val sites = if (enabled) desktopSites(context) + url else desktopSites(context) - url
        prefs(context).edit().putString(KEY_DESKTOP_SITES, sites.joinToString("\n")).apply()
    }

    /** Desktop layout for the site that is showing right now. */
    fun desktopMode(context: Context): Boolean = isDesktop(context, currentUrl(context))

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
