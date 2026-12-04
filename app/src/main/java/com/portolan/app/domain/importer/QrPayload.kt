package com.portolan.app.domain.importer

import java.net.URI
import java.net.URLDecoder

/** What a scanned QR code holds: a map link to import, or plain text to show. */
sealed interface QrPayload {
    data class MapUrl(val url: String) : QrPayload

    data class Text(val text: String) : QrPayload

    companion object {
        /**
         * Reads a raw QR string. An `https://` URL is kept, an `http://` URL is
         * upgraded to `https://`, and `portolan://import?url=<URL>` or
         * `qfield://local?import=<URL>` is unwrapped to its decoded URL.
         * Anything else is [Text].
         */
        fun parse(raw: String): QrPayload {
            val text = raw.trim()
            val wrapped = unwrap(text)
            if (wrapped != null) {
                return webUrl(wrapped)?.let { MapUrl(it) } ?: Text(text)
            }
            return webUrl(text)?.let { MapUrl(it) } ?: Text(text)
        }

        private fun webUrl(value: String): String? {
            val trimmed = value.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
            val upgraded = when {
                trimmed.startsWith("https://", ignoreCase = true) ->
                    "https://" + trimmed.substring("https://".length)
                trimmed.startsWith("http://", ignoreCase = true) ->
                    "https://" + trimmed.substring("http://".length)
                else -> return null
            }
            val host = runCatching { URI(upgraded).host }.getOrNull()
            return if (host.isNullOrEmpty()) null else upgraded
        }

        /** The decoded inner URL of a portolan:// or qfield:// wrapper, or null. */
        private fun unwrap(text: String): String? {
            val param = when {
                text.startsWith("portolan://import?", ignoreCase = true) -> "url"
                text.startsWith("qfield://local?", ignoreCase = true) -> "import"
                else -> return null
            }
            val query = text.substringAfter('?').substringBefore('#')
            for (pair in query.split('&')) {
                val name = pair.substringBefore('=')
                if (name == param && pair.contains('=')) {
                    return runCatching {
                        URLDecoder.decode(pair.substringAfter('='), Charsets.UTF_8.name())
                    }.getOrNull()
                }
            }
            return ""
        }
    }
}
