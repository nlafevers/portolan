package com.portolan.app.data.importer

import android.net.Uri
import com.portolan.app.domain.importer.HtmlPdfLinks
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL
import java.nio.charset.Charset
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Downloads a PDF from an HTTPS link into `cacheDir/downloads/`. It never imports: the caller
 * passes the returned file to [MapImporter.importExternal] and deletes it afterwards.
 */
class LinkDownloader(private val cacheDir: File) {

    /** A download failure; [message] is a short sentence for the user. */
    open class DownloadException(message: String) : IOException(message)

    /**
     * The link opened a web page that links to no PDF that could be downloaded. [pageUrl] is the
     * page's final URL after redirects, so the UI can offer to open it in a browser.
     */
    class NotAPdfException(val pageUrl: String) : DownloadException(WEB_PAGE)

    /**
     * Downloads [url] and returns the `file://` [Uri] of the downloaded PDF.
     *
     * If [url] opens a web page (`text/html` or `application/xhtml+xml`) instead of a PDF, up to
     * 1 MB of the page is read and each [HtmlPdfLinks.find] result is tried in order; the first
     * that is a real PDF is downloaded. Candidates that fail or are not PDFs are skipped, and
     * candidate pages are never followed further.
     *
     * [onProgress] receives the fraction done (0..1) when the server sends `Content-Length`, or
     * [UNKNOWN_PROGRESS] when it does not. It is called on the IO thread.
     *
     * @throws NotAPdfException when the link is a web page and none of its PDF links works.
     * @throws DownloadException for anything else the user should be told; the partial file is
     *   deleted on every failure, cancellation included.
     */
    suspend fun download(url: String, onProgress: (Float) -> Unit): Uri = withContext(Dispatchers.IO) {
        val parsed = parse(url)
        val dir = File(cacheDir, DOWNLOADS_DIR)
        if (!dir.isDirectory && !dir.mkdirs()) throw DownloadException("There is no room to download the map.")
        val file = File(dir, "link-${UUID.randomUUID()}.pdf")
        try {
            downloadWithFallback(parsed, file, onProgress)
            currentCoroutineContext().ensureActive()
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
        }
    }

    private suspend fun downloadWithFallback(url: URL, file: File, onProgress: (Float) -> Unit) {
        val page = fetch(url, file, onProgress, acceptHtml = true) ?: return
        for (candidate in HtmlPdfLinks.find(page.html, page.url)) {
            currentCoroutineContext().ensureActive()
            val candidateUrl = parseCandidate(candidate) ?: continue
            try {
                fetch(candidateUrl, file, onProgress, acceptHtml = false)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Try the next candidate.
            }
        }
        throw NotAPdfException(page.url)
    }

    /** A web page read instead of a PDF: its text and its final URL after redirects. */
    private class Page(val html: String, val url: String)

    /**
     * Downloads [url] into [file] and returns null when it is a PDF. When it is not, returns the
     * page if [acceptHtml] and the response is HTML, or throws [DownloadException] otherwise.
     */
    private suspend fun fetch(url: URL, file: File, onProgress: (Float) -> Unit, acceptHtml: Boolean): Page? {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/pdf, */*")
        }
        try {
            val code = conn.responseCode
            // HttpURLConnection does not follow a redirect that changes protocol (https to http).
            if (code in 300..399) throw DownloadException(HTTPS_ONLY)
            if (code !in 200..299) throw DownloadException(httpMessage(code, url.host))
            if (conn.url.protocol != "https") throw DownloadException(HTTPS_ONLY)

            val total = conn.contentLengthLong
            onProgress(if (total > 0) 0f else UNKNOWN_PROGRESS)
            conn.inputStream.use { input ->
                val header = readHeader(input)
                if (!header.contentEquals(PDF_MAGIC)) {
                    val contentType = conn.contentType
                    if (acceptHtml && isHtml(contentType)) {
                        return Page(readPage(header, input, contentType), conn.url.toString())
                    }
                    throw DownloadException(NOT_PDF)
                }
                file.outputStream().use { output ->
                    output.write(header)
                    var done = header.size.toLong()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            return null
        } finally {
            conn.disconnect()
        }
    }

    private fun isHtml(contentType: String?): Boolean {
        val type = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
        return type.startsWith("text/html") || type == "application/xhtml+xml"
    }

    /** Reads at most [MAX_PAGE_BYTES] of the page, [header] included, in the declared charset. */
    private suspend fun readPage(header: ByteArray, input: InputStream, contentType: String?): String {
        val bytes = ByteArrayOutputStream()
        bytes.write(header)
        val buffer = ByteArray(16 * 1024)
        while (bytes.size() < MAX_PAGE_BYTES) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer, 0, minOf(buffer.size, MAX_PAGE_BYTES - bytes.size()))
            if (n < 0) break
            bytes.write(buffer, 0, n)
        }
        return String(bytes.toByteArray(), charsetOf(contentType))
    }

    private fun charsetOf(contentType: String?): Charset {
        val name = contentType?.split(';')?.drop(1)
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("charset=", ignoreCase = true) }
            ?.substringAfter('=')?.trim()?.trim('"', '\'')
        return name?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
    }

    /** An https [URL] for a candidate link, or null to skip it. */
    private fun parseCandidate(link: String): URL? {
        if (!link.trim().startsWith("https:", ignoreCase = true)) return null
        return try {
            URL(link.trim()).takeIf { !it.host.isNullOrBlank() }
        } catch (_: MalformedURLException) {
            null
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

    /** What a failed HTTP status means for the user; [host] says which site answered. */
    private fun httpMessage(code: Int, host: String): String = when (code) {
        404, 410 -> "$host says there is no file at that link (error $code). Check that the link is complete, " +
            "and that the file is still shared."
        401, 403 -> "$host won't let Portolan download that file (error $code). Make sure it is shared with " +
            "anyone who has the link."
        in 500..599 -> "$host had a problem (error $code). Try again later."
        else -> "The link could not be downloaded (error $code)."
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
        const val WEB_PAGE = "This QR code opens a web page, not a map file"

        private const val DOWNLOADS_DIR = "downloads"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_PAGE_BYTES = 1024 * 1024
        private val PDF_MAGIC = "%PDF-".toByteArray(Charsets.US_ASCII)
    }
}
