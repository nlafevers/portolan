package com.portolan.app.domain.importer

import java.net.URI

/** Finds links to PDF files in an HTML page. */
object HtmlPdfLinks {
    private const val MAX_LINKS = 5

    private val HREF = Regex(
        """href\s*=\s*(?:"([^"]*)"|'([^']*)')""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Returns the absolute URLs of `href` values whose path ends in `.pdf`
     * (case-insensitive, query and fragment ignored), resolved against
     * [baseUrl]. Links on the same host as [baseUrl] come first, then the
     * rest, each in page order; no duplicates, at most five.
     */
    fun find(html: String, baseUrl: String): List<String> {
        val base = runCatching { URI(baseUrl) }.getOrNull() ?: return emptyList()
        val baseHost = base.host
        val found = LinkedHashSet<String>()
        for (match in HREF.findAll(html)) {
            val raw = (match.groups[1] ?: match.groups[2])?.value ?: continue
            val href = raw.trim().replace("&amp;", "&")
            if (href.isEmpty()) continue
            val path = href.substringBefore('#').substringBefore('?')
            if (!path.endsWith(".pdf", ignoreCase = true)) continue
            val resolved = runCatching { base.resolve(href) }.getOrNull() ?: continue
            val scheme = resolved.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") continue
            found.add(resolved.toString())
        }
        val (same, other) = found.partition { link ->
            val host = runCatching { URI(link).host }.getOrNull()
            host != null && baseHost != null && host.equals(baseHost, ignoreCase = true)
        }
        return (same + other).take(MAX_LINKS)
    }
}
