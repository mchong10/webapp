package com.mchong.webwrapper

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.webkit.URLUtil
import android.widget.Toast
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.OutputStream
import kotlin.concurrent.thread

/**
 * Saves a file that the page asked to download into the public Downloads folder.
 *
 * GeckoView hands us the response with its body as a stream, so we do the download
 * ourselves. That means logins/cookies Gecko already has are used automatically
 * (a plain URL download from Android's DownloadManager would not have them).
 */
class Downloader(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    fun save(response: WebResponse) {
        val body = response.body ?: return
        // Reading a network stream must not happen on the main thread.
        thread(name = "download") {
            try {
                val name = fileNameFor(response)
                val mime = header(response, "Content-Type")?.substringBefore(';')?.trim()
                    ?: "application/octet-stream"
                val target = openOutput(name, mime)
                body.use { input -> target.stream.use { output -> input.copyTo(output) } }
                publish(target)
                toast(appContext.getString(R.string.download_saved, name))
            } catch (e: Exception) {
                Log.e(TAG, "Download failed", e)
                toast(appContext.getString(R.string.download_failed))
            }
        }
    }

    private fun header(response: WebResponse, name: String): String? =
        response.headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    /** Picks a name from the Content-Disposition header, falling back to the URL. */
    private fun fileNameFor(response: WebResponse): String =
        URLUtil.guessFileName(
            response.uri,
            header(response, "Content-Disposition"),
            header(response, "Content-Type")?.substringBefore(';')?.trim(),
        )

    /** Where a download is being written. [pendingUri] is only set on Android 10+. */
    private class Target(val stream: OutputStream, val pendingUri: Uri?)

    /**
     * Android 10+: write through MediaStore, which needs no storage permission.
     * Android 8-9: fall back to the app's own external "Downloads" folder (also
     * permission-free, but not shown in the system Files app's Downloads).
     */
    private fun openOutput(name: String, mime: String): Target {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                // Hidden from other apps until we finish writing.
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = appContext.contentResolver
                .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create download entry")
            val stream = appContext.contentResolver.openOutputStream(uri)
                ?: error("Could not open download for writing")
            return Target(stream, uri)
        }
        val dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: error("No downloads folder")
        return Target(File(dir, name).outputStream(), null)
    }

    /** Makes the finished file visible to other apps (Android 10+ only). */
    private fun publish(target: Target) {
        val uri = target.pendingUri ?: return
        val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        appContext.contentResolver.update(uri, values, null, null)
    }

    private fun toast(message: String) {
        mainHandler.post { Toast.makeText(appContext, message, Toast.LENGTH_LONG).show() }
    }

    private companion object {
        const val TAG = "Downloader"
    }
}
