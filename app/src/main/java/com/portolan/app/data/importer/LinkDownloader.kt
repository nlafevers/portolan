package com.portolan.app.data.importer

import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Downloads a PDF from an HTTPS link into `cacheDir/downloads/`. It never imports: the caller
 * passes the returned file to [MapImporter.importExternal] and deletes it afterwards.
 */
class LinkDownloader(private val cacheDir: File) {

    /** A download failure; [message] is a short sentence for the user. */
    class DownloadException(message: String) : IOException(message)

    /**
     * Downloads [url] and returns the `file://` [Uri] of the downloaded PDF.
     *
     * [onProgress] receives the fraction done (0..1) when the server sends `Content-Length`, or
     * [UNKNOWN_PROGRESS] when it does not. It is called on the IO thread.
     *
     * @throws DownloadException for anything the user should be told; the partial file is
     *   deleted on every failure, cancellation included.
     */
    suspend fun download(url: String, onProgress: (Float) -> Unit): Uri = withContext(Dispatchers.IO) {
        val parsed = parse(url)
        val dir = File(cacheDir, DOWNLOADS_DIR)
        if (!dir.isDirectory && !dir.mkdirs()) throw DownloadException("There is no room to download the map.")
        val file = File(dir, "link-${UUID.randomUUID()}.pdf")
        var connection: HttpURLConnection? = null
        try {
            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/pdf, */*")
            }
            connection = conn
            val code = conn.responseCode
            // HttpURLConnection does not follow a redirect that changes protocol (https to http).
            if (code in 300..399) throw DownloadException(HTTPS_ONLY)
            if (code !in 200..299) throw DownloadException("The link could not be downloaded (error $code).")
            if (conn.url.protocol != "https") throw DownloadException(HTTPS_ONLY)

            val total = conn.contentLengthLong
            onProgress(if (total > 0) 0f else UNKNOWN_PROGRESS)
            conn.inputStream.use { input ->
                file.outputStream().use { output ->
                    val header = readHeader(input)
                    if (!header.contentEquals(PDF_MAGIC)) throw DownloadException(NOT_PDF)
                    output.write(header)
                    var done = header.size.toLong()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            coroutineContext.ensureActive()
            Uri.fromFile(file)
        } catch (e: CancellationException) {
            file.delete()
            throw e
        } catch (e: DownloadException) {
            file.delete()
            throw e
        } catch (e: Exception) {
            file.delete()
            throw DownloadException(messageFor(e))
        } finally {
            connection?.disconnect()
        }
    }

    private fun parse(url: String): URL {
        val trimmed = url.trim()
        val scheme = trimmed.substringBefore(':', "").lowercase()
        if (scheme == "http") throw DownloadException(HTTPS_ONLY)
        if (scheme != "https") throw DownloadException(NOT_A_LINK)
        return try {
            URL(trimmed).also { if (it.host.isNullOrBlank()) throw DownloadException(NOT_A_LINK) }
        } catch (_: MalformedURLException) {
            throw DownloadException(NOT_A_LINK)
        }
    }

    /** Reads up to the length of [PDF_MAGIC]; fewer bytes only at end of stream. */
    private fun readHeader(input: InputStream): ByteArray {
        val header = ByteArray(PDF_MAGIC.size)
        var read = 0
        while (read < header.size) {
            val n = input.read(header, read, header.size - read)
            if (n < 0) break
            read += n
        }
        return header.copyOf(read)
    }

    private fun messageFor(e: Exception): String = when {
        e is java.net.UnknownHostException -> "Couldn't reach that site. Check the link and your connection."
        e is java.net.SocketTimeoutException -> "The download timed out. Try again."
        e is javax.net.ssl.SSLException -> "The site's secure connection could not be checked."
        e.message?.contains("ENOSPC") == true || e.message?.contains("No space left") == true ->
            "There isn't enough free storage to download this map."
        else -> "The map could not be downloaded. Check your connection and try again."
    }

    companion object {
        /** Passed to `onProgress` when the server does not send the file's size. */
        const val UNKNOWN_PROGRESS = -1f

        const val HTTPS_ONLY = "Only https links can be imported."
        const val NOT_PDF = "That link isn't a PDF file (it may be a web page about the file)."
        const val NOT_A_LINK = "That doesn't look like a web link."

        private const val DOWNLOADS_DIR = "downloads"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private val PDF_MAGIC = "%PDF-".toByteArray(Charsets.US_ASCII)
    }
}
