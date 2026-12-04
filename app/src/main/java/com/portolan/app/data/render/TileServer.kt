package com.portolan.app.data.render

import android.util.Log
import com.portolan.app.data.db.MapEntity
import com.portolan.app.data.db.RenderState
import com.portolan.app.domain.tiles.TileMath
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking

/**
 * A loopback HTTP server for Web Mercator tiles of READY maps:
 * `GET /tiles/<mapId>/<crop>/<z>/<x>/<y>.png` (crop is 0 or 1). Bound to `127.0.0.1` on a port
 * the OS picks, so nothing off the device can reach it. Answers 200 with a PNG, 204 when the
 * tile has nothing of the map on it, 404 for an unknown or not-yet-rendered map or any other
 * path. NanoHTTPD serves each request on its own worker thread.
 */
class TileServer(
    private val maker: TileMaker,
    private val lookup: suspend (String) -> MapEntity?,
) : NanoHTTPD("127.0.0.1", 0) {

    /** The port the server listens on; valid only after `start`. */
    val port: Int get() = listeningPort

    /** `http://127.0.0.1:<port>`; valid only after `start`. */
    val baseUrl: String get() = "http://127.0.0.1:$port"

    override fun serve(session: IHTTPSession): Response {
        if (session.method != Method.GET) return notFound()
        val request = parse(session.uri) ?: return notFound()
        val map = runBlocking { lookup(request.mapId) }
        if (map == null || map.renderState != RenderState.READY) {
            maker.clear(request.mapId)
            return notFound()
        }
        return try {
            val bytes = maker.tile(map, request.crop, request.z, request.x, request.y)
                ?: return newFixedLengthResponse(Response.Status.NO_CONTENT, MIME_PLAINTEXT, "")
            newFixedLengthResponse(Response.Status.OK, "image/png", ByteArrayInputStream(bytes), bytes.size.toLong())
        } catch (e: Exception) {
            Log.w(TAG, "Tile ${session.uri} failed", e)
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, e.message ?: "Tile failed")
        }
    }

    private fun notFound(): Response = newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")

    /** One parsed tile request. */
    data class TileRequest(val mapId: String, val crop: Boolean, val z: Int, val x: Int, val y: Int)

    companion object {
        private const val TAG = "TileServer"
        private val PATH = Regex("""^/tiles/([A-Za-z0-9-]+)/([01])/(\d{1,2})/(\d{1,7})/(\d{1,7})\.png$""")

        /** Parses `/tiles/<mapId>/<crop>/<z>/<x>/<y>.png`, or null when the path is not a valid tile. */
        fun parse(uri: String): TileRequest? {
            val m = PATH.matchEntire(uri) ?: return null
            val (id, crop, zs, xs, ys) = m.destructured
            val z = zs.toInt()
            if (z > TileMath.MAX_ZOOM) return null
            val n = 1 shl z
            val x = xs.toInt()
            val y = ys.toInt()
            if (x >= n || y >= n) return null
            return TileRequest(id, crop == "1", z, x, y)
        }
    }
}
