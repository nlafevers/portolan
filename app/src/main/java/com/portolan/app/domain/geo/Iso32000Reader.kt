package com.portolan.app.domain.geo

import com.portolan.app.domain.pdf.PdfArray
import com.portolan.app.domain.pdf.PdfDict
import com.portolan.app.domain.pdf.PdfDocument
import com.portolan.app.domain.pdf.PdfName
import com.portolan.app.domain.pdf.PdfObject
import com.portolan.app.domain.pdf.PdfPage
import com.portolan.app.domain.pdf.PdfString
import com.portolan.app.domain.pdf.asNumber
import kotlin.math.abs

/**
 * Reads ISO 32000 geospatial measure dictionaries: a page's `/VP` viewports whose
 * `/Measure` has `/Subtype /GEO` (ISO 32000-2 section 12.10).
 */
object Iso32000Reader {
    private val DEFAULT_BOUNDS = doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 0.0)

    /** The georeferencing of [page] from its largest GEO viewport, or null when there is none. */
    fun read(doc: PdfDocument, page: PdfPage): GeoReference? {
        val viewports = doc.resolve(page.dict["VP"]) as? PdfArray ?: return null
        var best: PdfDict? = null
        var bestBox: DoubleArray? = null
        var bestArea = -1.0
        for (item in viewports.items) {
            val vp = doc.resolve(item) as? PdfDict ?: continue
            val measure = doc.resolve(vp["Measure"]) as? PdfDict ?: continue
            if (nameOf(doc, measure["Subtype"]) != "GEO") continue
            val box = numbers(doc, vp["BBox"])?.takeIf { it.size >= 4 } ?: continue
            val area = abs((box[2] - box[0]) * (box[3] - box[1]))
            if (area > bestArea) {
                best = measure
                bestBox = box
                bestArea = area
            }
        }
        val measure = best ?: return null
        return fromMeasure(doc, measure, bestBox!!)
    }

    /** Convenience overload taking a page index. */
    fun read(doc: PdfDocument, pageIndex: Int): GeoReference? = read(doc, doc.page(pageIndex))

    private fun fromMeasure(doc: PdfDocument, measure: PdfDict, box: DoubleArray): GeoReference? {
        val x0 = box[0]
        val y0 = box[1]
        val x1 = box[2]
        val y1 = box[3]
        fun toPage(lx: Double, ly: Double) = PagePoint(x0 + lx * (x1 - x0), y0 + ly * (y1 - y0))

        val bounds = numbers(doc, measure["Bounds"])?.takeIf { it.size >= 6 && it.size % 2 == 0 } ?: DEFAULT_BOUNDS
        val gpts = numbers(doc, measure["GPTS"]) ?: return null
        val lpts = numbers(doc, measure["LPTS"]) ?: bounds
        val count = minOf(gpts.size, lpts.size) / 2
        if (count < 3) return null

        val crs = gcsCrs(doc, doc.resolve(measure["GCS"]) as? PdfDict)
        val pagePoints = (0 until count).map { toPage(lpts[2 * it], lpts[2 * it + 1]) }
        // GPTS are lat, lon on the GCS's own geographic datum; project them into the GCS itself
        // so the fit is linear in the map's own CRS.
        val crsPoints = (0 until count).map { crs.project(gpts[2 * it + 1], gpts[2 * it]) }
        val neatline = (0 until bounds.size / 2).map { toPage(bounds[2 * it], bounds[2 * it + 1]) }
        return GeoReference.fromCrsPoints(pagePoints, crsPoints, crs, neatline, Encoding.ISO32000)
    }

    /** The CRS of a `/GCS` dictionary (`/EPSG` first, else `/WKT`); WGS 84 when absent. */
    private fun gcsCrs(doc: PdfDocument, gcs: PdfDict?): ResolvedCrs {
        if (gcs == null) return CrsResolver.fromEpsg(4326)
        val epsg = doc.resolve(gcs["EPSG"]).asNumber()?.toInt()
        val wkt = (doc.resolve(gcs["WKT"]) as? PdfString)?.text()?.takeIf { it.isNotBlank() }
        return try {
            epsg?.let { CrsResolver.fromEpsg(it) } ?: wkt?.let { CrsResolver.fromWkt(it) }
        } catch (e: UnsupportedProjectionException) {
            if (epsg != null && wkt != null) CrsResolver.fromWkt(wkt) else throw e
        } ?: CrsResolver.fromEpsg(4326)
    }

    private fun nameOf(doc: PdfDocument, obj: PdfObject?): String? = (doc.resolve(obj) as? PdfName)?.value

    private fun numbers(doc: PdfDocument, obj: PdfObject?): DoubleArray? {
        val array = doc.resolve(obj) as? PdfArray ?: return null
        return DoubleArray(array.items.size) { doc.resolve(array.items[it]).asNumber() ?: return null }
    }
}
