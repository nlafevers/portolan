package com.portolan.app.domain.geo

import com.portolan.app.domain.pdf.PdfArray
import com.portolan.app.domain.pdf.PdfDict
import com.portolan.app.domain.pdf.PdfDocument
import com.portolan.app.domain.pdf.PdfInt
import com.portolan.app.domain.pdf.PdfName
import com.portolan.app.domain.pdf.PdfObject
import com.portolan.app.domain.pdf.PdfPage
import com.portolan.app.domain.pdf.PdfReal
import com.portolan.app.domain.pdf.PdfString
import kotlin.math.abs

/**
 * Reads OGC best practice / TerraGo georeferencing: a page's `/LGIDict` (a dictionary or an
 * array of them) with `/CTM` (or `/Registration`), `/Neatline` and `/Projection`.
 */
object LgiDictReader {

    /**
     * The georeferencing of [page] from the `/LGIDict` whose neatline has the largest area, or
     * null when the page has no usable LGIDict. Throws [UnsupportedProjectionException] when
     * the chosen dictionary's projection cannot be resolved.
     */
    fun read(doc: PdfDocument, page: PdfPage): GeoReference? {
        val candidates = when (val lgi = doc.resolve(page.dict["LGIDict"])) {
            is PdfDict -> listOf(lgi)
            is PdfArray -> lgi.items.mapNotNull { doc.resolve(it) as? PdfDict }
            else -> return null
        }
        var best: Candidate? = null
        var bestArea = -1.0
        for (dict in candidates) {
            val candidate = candidate(doc, page, dict) ?: continue
            val area = polygonArea(candidate.neatline)
            if (area > bestArea) {
                best = candidate
                bestArea = area
            }
        }
        val chosen = best ?: return null
        val crs = CrsResolver.fromLgiProjection(chosen.projection)
        return GeoReference.fromTransform(chosen.transform, crs, chosen.neatline, Encoding.OGC_BP)
    }

    /** Convenience overload taking a page index. */
    fun read(doc: PdfDocument, pageIndex: Int): GeoReference? = read(doc, doc.page(pageIndex))

    private class Candidate(val transform: Homography, val neatline: List<PagePoint>, val projection: PdfDict)

    private fun candidate(doc: PdfDocument, page: PdfPage, dict: PdfDict): Candidate? {
        val projectionDict = doc.resolve(dict["Projection"]) as? PdfDict ?: return null
        // CrsResolver does not resolve references, so hand it a dictionary of direct values.
        val projection = PdfDict(projectionDict.map.mapValues { (_, v) -> doc.resolve(v) })
        val transform = transform(doc, dict) ?: return null
        val neatline = neatline(doc, dict) ?: cropBoxPolygon(page.cropBox)
        return Candidate(transform, neatline, projection)
    }

    private fun transform(doc: PdfDocument, dict: PdfDict): Homography? {
        val ctm = numbers(doc, dict["CTM"])
        if (ctm != null && ctm.size >= 6) {
            return Homography.affine(ctm[0], ctm[1], ctm[2], ctm[3], ctm[4], ctm[5])
        }
        val registration = registration(doc, dict["Registration"]) ?: return null
        if (registration.size < 3) return null
        return try {
            Homography.fitAffine(
                registration.map { it[0] to it[1] },
                registration.map { it[2] to it[3] },
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** `[pageX pageY X Y]` quadruples, given as nested arrays or as one flat array. */
    private fun registration(doc: PdfDocument, obj: PdfObject?): List<DoubleArray>? {
        val array = doc.resolve(obj) as? PdfArray ?: return null
        val nested = array.items.map { doc.resolve(it) }
        if (nested.isNotEmpty() && nested.all { it is PdfArray }) {
            return nested.mapNotNull { item -> numbers(doc, item)?.takeIf { it.size >= 4 } }
        }
        val flat = numbers(doc, array) ?: return null
        return (0 until flat.size / 4).map { flat.copyOfRange(4 * it, 4 * it + 4) }
    }

    private fun neatline(doc: PdfDocument, dict: PdfDict): List<PagePoint>? {
        val values = numbers(doc, dict["Neatline"])?.takeIf { it.size >= 6 } ?: return null
        return (0 until values.size / 2).map { PagePoint(values[2 * it], values[2 * it + 1]) }
    }

    private fun cropBoxPolygon(box: DoubleArray): List<PagePoint> = listOf(
        PagePoint(box[0], box[1]),
        PagePoint(box[0], box[3]),
        PagePoint(box[2], box[3]),
        PagePoint(box[2], box[1]),
    )

    /** Shoelace area (absolute). */
    private fun polygonArea(points: List<PagePoint>): Double {
        var sum = 0.0
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            sum += a.x * b.y - b.x * a.y
        }
        return abs(sum) / 2
    }

    /** An array of numbers; entries may be numbers or numeric strings (common in LGIDicts). */
    private fun numbers(doc: PdfDocument, obj: PdfObject?): DoubleArray? {
        val array = doc.resolve(obj) as? PdfArray ?: return null
        return DoubleArray(array.items.size) { number(doc.resolve(array.items[it])) ?: return null }
    }

    private fun number(obj: PdfObject?): Double? = when (obj) {
        is PdfInt -> obj.value.toDouble()
        is PdfReal -> obj.value
        is PdfString -> obj.text().trim().toDoubleOrNull()
        is PdfName -> obj.value.trim().toDoubleOrNull()
        else -> null
    }
}
