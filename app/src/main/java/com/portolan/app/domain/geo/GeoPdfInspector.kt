package com.portolan.app.domain.geo

import com.portolan.app.domain.pdf.ByteSource
import com.portolan.app.domain.pdf.PdfDocument
import com.portolan.app.domain.pdf.PdfException
import com.portolan.app.domain.pdf.UnsupportedPdfException
import java.io.IOException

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

    /** A damaged file or not a PDF at all; [reason] is a sentence to show the user. */
    data class Unreadable(val reason: String) : InspectResult
}

/** Finds the georeferenced page of a PDF: ISO 32000 GEO measure first, then OGC/TerraGo LGIDict. */
object GeoPdfInspector {

    /**
     * Opens [source] and returns the first georeferenced page. Malformed or unreadable files
     * return [InspectResult.Unreadable] rather than throwing [PdfException] or [IOException];
     * any other exception is a bug and propagates. [source] is closed in every case.
     */
    fun inspect(source: ByteSource): InspectResult = try {
        source.use { PdfDocument.open(it).use { doc -> inspect(doc) } }
    } catch (e: UnsupportedPdfException) {
        InspectResult.Unsupported(unsupportedPdfReason(e))
    } catch (e: UnsupportedProjectionException) {
        InspectResult.Unsupported("This map uses a projection Portolan can't read yet: ${e.projectionName}.")
    } catch (_: PdfException) {
        InspectResult.Unreadable(UNREADABLE)
    } catch (_: IOException) {
        InspectResult.Unreadable(UNREADABLE)
    }

    private const val UNREADABLE = "This file isn't a readable PDF."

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
