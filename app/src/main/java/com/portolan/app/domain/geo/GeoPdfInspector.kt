package com.portolan.app.domain.geo

import com.portolan.app.domain.pdf.ByteSource
import com.portolan.app.domain.pdf.PdfDocument
import com.portolan.app.domain.pdf.UnsupportedPdfException

/** What [GeoPdfInspector.inspect] found in a PDF. */
sealed interface InspectResult {
    /**
     * The first georeferenced page.
     *
     * @property cropBox `[llx lly urx ury]` of the page in default user space.
     * @property rotate the page's `/Rotate`: 0, 90, 180 or 270.
     * @property title `/Info /Title`, or null when missing or blank.
     */
    class Georeferenced(
        val pageIndex: Int,
        val geo: GeoReference,
        val cropBox: DoubleArray,
        val rotate: Int,
        val title: String?,
    ) : InspectResult {
        override fun toString(): String =
            "Georeferenced(pageIndex=$pageIndex, encoding=${geo.encoding}, crs=${geo.crsName}, " +
                "cropBox=${cropBox.contentToString()}, rotate=$rotate, title=$title)"
    }

    /** A readable PDF without georeferencing on any page. */
    data object NotGeoreferenced : InspectResult

    /** A PDF Portolan cannot use; [reason] is a sentence to show the user. */
    data class Unsupported(val reason: String) : InspectResult
}

/** Finds the georeferenced page of a PDF: ISO 32000 GEO measure first, then OGC/TerraGo LGIDict. */
object GeoPdfInspector {

    /**
     * Opens [source] and returns the first georeferenced page. Malformed PDFs throw
     * [com.portolan.app.domain.pdf.PdfException]. [source] is closed afterwards.
     */
    fun inspect(source: ByteSource): InspectResult = try {
        PdfDocument.open(source).use { doc -> inspect(doc) }
    } catch (e: UnsupportedPdfException) {
        InspectResult.Unsupported(unsupportedPdfReason(e))
    } catch (e: UnsupportedProjectionException) {
        InspectResult.Unsupported("This map uses a projection Portolan can't read yet: ${e.projectionName}.")
    }

    private fun inspect(doc: PdfDocument): InspectResult {
        for (i in 0 until doc.pageCount) {
            val page = doc.page(i)
            val geo = Iso32000Reader.read(doc, page) ?: LgiDictReader.read(doc, page) ?: continue
            val title = doc.info()["Title"]?.trim()?.takeIf { it.isNotEmpty() }
            return InspectResult.Georeferenced(i, geo, page.cropBox.copyOf(), page.rotate, title)
        }
        return InspectResult.NotGeoreferenced
    }

    private fun unsupportedPdfReason(e: UnsupportedPdfException): String {
        val msg = e.message.orEmpty()
        return if (msg.contains("encrypt", ignoreCase = true)) {
            "This PDF is encrypted."
        } else {
            "This PDF uses a feature Portolan can't read yet: $msg."
        }
    }
}
