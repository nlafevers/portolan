package com.portolan.app.data.track

import android.content.Context
import android.location.Location
import android.net.Uri
import android.util.Log
import com.portolan.app.data.db.TrackDao
import com.portolan.app.data.db.TrackEntity
import com.portolan.app.data.db.TrackPointEntity
import com.portolan.app.data.storage.PortolanFolder
import com.portolan.app.domain.geo.LatLon
import com.portolan.app.domain.gpx.Gpx
import com.portolan.app.domain.gpx.GpxPoint
import com.portolan.app.domain.nav.Geodesy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The track being recorded, for the notification and the live line on the map. */
data class ActiveTrack(
    val id: Long,
    val name: String,
    val startedMs: Long,
    val distanceM: Double,
    /** Kept points, in order. */
    val points: List<LatLon>,
)

/**
 * Records one track at a time into Room (`tracks`, `track_points`) and writes it to
 * `Tracks/<name>.gpx` in the Portolan folder ([flush] while recording, and on [stop]).
 *
 * Driven by [TrackingService]; the UI observes [active]. All methods are safe to call from any
 * coroutine.
 */
class TrackRecorder(
    private val context: Context,
    private val dao: TrackDao,
    private val folder: suspend () -> PortolanFolder?,
) {
    private val mutex = Mutex()
    private val _active = MutableStateFlow<ActiveTrack?>(null)

    /** The track being recorded, or null when none is. */
    val active: StateFlow<ActiveTrack?> = _active.asStateFlow()

    private var last: TrackPointEntity? = null
    private var nextSeq = 0

    /**
     * Starts a new track named [name] (default `Track YYYY-MM-DD HH:mm`) and returns its id. Any
     * track left unfinished by a crash is finished first. When a track is already being recorded,
     * returns its id instead.
     */
    suspend fun start(name: String? = null, nowMs: Long = System.currentTimeMillis()): Long =
        mutex.withLock {
            _active.value?.let { return@withLock it.id }
            finishOrphans()
            val trackName = name ?: defaultName(nowMs)
            val id = dao.insertTrack(TrackEntity(name = trackName, startedMs = nowMs))
            last = null
            nextSeq = 0
            _active.value = ActiveTrack(id, trackName, nowMs, 0.0, emptyList())
            id
        }

    /**
     * Continues the newest unfinished track (after the system restarted the service) and returns
     * true, or returns false when there is none.
     */
    suspend fun resume(): Boolean = mutex.withLock {
        if (_active.value != null) return@withLock true
        val track = unfinished().maxByOrNull { it.startedMs } ?: return@withLock false
        val points = dao.getPoints(track.id)
        last = points.lastOrNull()
        nextSeq = (points.lastOrNull()?.seq ?: -1) + 1
        _active.value = ActiveTrack(
            track.id, track.name, track.startedMs, track.distanceM,
            points.map { LatLon(it.lat, it.lon) },
        )
        true
    }

    /** Offers a fix; keeps it when [shouldKeep] says so. Returns true when it was kept. */
    suspend fun add(fix: Location): Boolean = mutex.withLock {
        val track = _active.value ?: return@withLock false
        val accuracy = if (fix.hasAccuracy()) fix.accuracy else Float.MAX_VALUE
        val prev = last
        if (!shouldKeep(prev, fix.latitude, fix.longitude, accuracy, fix.time)) return@withLock false
        val point = TrackPointEntity(
            trackId = track.id,
            seq = nextSeq,
            lat = fix.latitude,
            lon = fix.longitude,
            ele = if (fix.hasAltitude()) fix.altitude else null,
            timeMs = fix.time,
            accuracyM = accuracy,
        )
        dao.insertPoints(listOf(point))
        val step = prev?.let {
            Geodesy.distanceM(LatLon(it.lat, it.lon), LatLon(point.lat, point.lon))
        } ?: 0.0
        val distance = track.distanceM + step
        dao.getTrack(track.id)?.let { dao.updateTrack(it.copy(distanceM = distance)) }
        last = point
        nextSeq++
        _active.value = track.copy(distanceM = distance, points = track.points + LatLon(point.lat, point.lon))
        true
    }

    /** Rewrites the active track's GPX file (creating it the first time). */
    suspend fun flush() = mutex.withLock {
        val track = _active.value ?: return@withLock
        dao.getTrack(track.id)?.let { writeGpx(it) }
    }

    /** Ends the active track, writes its GPX file and stores the file's URI. */
    suspend fun stop(nowMs: Long = System.currentTimeMillis()) = mutex.withLock {
        val track = _active.value ?: return@withLock
        _active.value = null
        last = null
        nextSeq = 0
        val row = dao.getTrack(track.id) ?: return@withLock
        val ended = row.copy(endedMs = nowMs)
        dao.updateTrack(ended)
        writeGpx(ended)
    }

    private suspend fun unfinished(): List<TrackEntity> =
        dao.observeTracks().first().filter { it.endedMs == null }

    /** Ends tracks left recording by a crash at their last point, and writes their files. */
    private suspend fun finishOrphans() {
        for (track in unfinished()) {
            val endedMs = dao.getPoints(track.id).lastOrNull()?.timeMs ?: track.startedMs
            val ended = track.copy(endedMs = endedMs)
            dao.updateTrack(ended)
            writeGpx(ended)
        }
    }

    /**
     * Writes [track] to its GPX file in `Tracks/`, creating the file when the row has none (or
     * its file is gone) and storing the new URI on the row. Skipped, with a log line, when there
     * is no usable Portolan folder; the points stay in Room.
     */
    private suspend fun writeGpx(track: TrackEntity) = withContext(Dispatchers.IO) {
        val result = runCatching {
            val dir = folder() ?: run {
                Log.w(TAG, "No Portolan folder; track ${track.id} kept in the database only.")
                return@runCatching
            }
            val points = dao.getPoints(track.id).map { GpxPoint(it.lat, it.lon, it.ele, it.timeMs) }
            val text = Gpx.write(track.name, points)
            var uri = track.documentUri?.let(Uri::parse)?.takeIf { dir.exists(it) }
            if (uri == null) {
                val fileName = PortolanFolder.safeFileName(track.name) + ".gpx"
                // octet-stream keeps the ".gpx" name as given; providers append an extension
                // for MIME types they map to another one.
                uri = dir.createFile(PortolanFolder.TRACKS, fileName, "application/octet-stream")
            }
            context.contentResolver.openOutputStream(uri, "wt")?.use {
                it.write(text.toByteArray(Charsets.UTF_8))
            } ?: error("Could not open $uri for writing")
            if (track.documentUri != uri.toString()) {
                val fresh = dao.getTrack(track.id) ?: track
                dao.updateTrack(fresh.copy(documentUri = uri.toString()))
            }
        }
        result.exceptionOrNull()?.let { Log.e(TAG, "Writing the GPX of track ${track.id} failed", it) }
    }

    companion object {
        private const val TAG = "TrackRecorder"

        /** A fix must be more accurate than this to be kept. */
        const val MAX_ACCURACY_M = 50f

        /** Keep a fix this far from the last kept point… */
        const val MIN_STEP_M = 5.0

        /** …or this long after it. */
        const val MAX_GAP_MS = 30_000L

        /**
         * Whether a fix at ([lat], [lon]) with [accuracyM] at [timeMs] is kept after [last]: its
         * accuracy is under 50 m, and it is at least 5 m from [last] or at least 30 s after it.
         */
        fun shouldKeep(last: TrackPointEntity?, lat: Double, lon: Double, accuracyM: Float, timeMs: Long): Boolean {
            if (!(accuracyM < MAX_ACCURACY_M)) return false
            if (last == null) return true
            if (timeMs - last.timeMs >= MAX_GAP_MS) return true
            return Geodesy.distanceM(LatLon(last.lat, last.lon), LatLon(lat, lon)) >= MIN_STEP_M
        }

        /** `Track YYYY-MM-DD HH:mm`, in local time. */
        fun defaultName(timeMs: Long): String =
            "Track " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(timeMs))
    }
}
