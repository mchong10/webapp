package com.mchong.webwrapper

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Lets the app show an HTML file from your phone.
 *
 * Android's file picker hands us a `content://` address that the web engine can't open. So we copy
 * the picked file(s) into the app's own private storage and load them from there as a normal
 * `file://` address. Pick the .html file together with any .css/.js/images it uses (they are copied
 * side by side, so relative links keep working).
 */
object LocalFiles {
    private const val MAX_BYTES = 25L * 1024 * 1024 // per file, to avoid filling the phone by accident

    private fun root(context: Context) = File(context.filesDir, "local")

    /**
     * Copies [uris] into private storage and returns the `file://` address of the first HTML file
     * among them, or null if none of them is an HTML file. Importing a page again with the same
     * name replaces the earlier copy. Blocking: call from a background thread.
     */
    fun import(context: Context, uris: List<Uri>): String? {
        val resolver = context.contentResolver
        val named = uris.map { it to displayName(context, it) }
        val page = named.firstOrNull { (_, name) ->
            name.lowercase().let { it.endsWith(".html") || it.endsWith(".htm") || it.endsWith(".xhtml") }
        } ?: return null

        val folder = File(root(context), safeName(page.second.substringBeforeLast('.')).take(60))
        folder.deleteRecursively()
        folder.mkdirs()
        for ((uri, name) in named) {
            val input = resolver.openInputStream(uri) ?: throw IOException("Cannot read $name")
            input.use { File(folder, safeName(name)).outputStream().use { out -> copyLimited(input, out) } }
        }
        return Uri.fromFile(File(folder, safeName(page.second))).toString()
    }

    /** True for `file://` addresses inside our private "local" folder, and nowhere else. */
    fun isLocal(context: Context, uri: Uri): Boolean {
        if (uri.scheme != "file") return false
        val path = uri.path ?: return false
        return try {
            File(path).canonicalPath.startsWith(root(context).canonicalPath + File.separator)
        } catch (e: IOException) {
            false
        }
    }

    /** Deletes the copy of an imported page (called when it is removed from the site list). */
    fun delete(context: Context, url: String) {
        val uri = Uri.parse(url)
        if (isLocal(context, uri)) uri.path?.let { File(it).parentFile?.deleteRecursively() }
    }

    /** What to show in the site list: the file name for local pages, the address for websites. */
    fun label(url: String): String =
        if (url.startsWith("file:")) "Local file: " + (Uri.parse(url).lastPathSegment ?: url) else url

    private fun displayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.let { name -> return name }
        }
        return uri.lastPathSegment ?: "page.html"
    }

    /** Keeps a name usable as a file name without changing normal names like "my page.html". */
    private fun safeName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim()
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "page" else cleaned
    }

    private fun copyLimited(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_BYTES) throw IOException("File is larger than 25 MB")
            output.write(buffer, 0, read)
        }
    }
}
