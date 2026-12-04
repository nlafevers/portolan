package com.portolan.app.data.track

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.portolan.app.MainActivity
import com.portolan.app.PortolanApplication
import com.portolan.app.data.location.LocationRepository
import com.portolan.app.domain.nav.UnitsFormat
import com.portolan.app.ui.map.unitSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service (`foregroundServiceType="location"`) that keeps [TrackRecorder] fed with
 * fixes while a track is on, with the screen off and after the app is swiped away, until Stop.
 *
 * Start it with [start] (the caller asks for `POST_NOTIFICATIONS` on Android 13+ first, and must
 * hold a location permission) and end it with [stop] or the notification's Stop action.
 */
class TrackingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var recordJob: Job? = null
    private var stopping = false

    private val container get() = (application as PortolanApplication).container
    private val recorder get() = container.trackRecorder

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopRecording()
            ACTION_START -> begin(resume = false)
            // A null intent is the system restarting the service after killing the process.
            null -> begin(resume = true)
        }
        return START_STICKY
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun begin(resume: Boolean) {
        if (recordJob != null || stopping) return
        ensureChannel()
        val started = runCatching {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(TrackRecorder.defaultName(System.currentTimeMillis()), null),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        }
        if (started.isFailure || !LocationRepository.hasPermission(this)) {
            Log.w(TAG, "Cannot record a track", started.exceptionOrNull())
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        recordJob = scope.launch {
            if (resume) {
                if (!recorder.resume()) {
                    ServiceCompat.stopForeground(this@TrackingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@launch
                }
            } else {
                recorder.start()
            }
            launch { updateNotification() }
            launch {
                while (true) {
                    delay(FLUSH_INTERVAL_MS)
                    recorder.flush()
                }
            }
            // Follows the GPS interval setting: a change restarts the location request.
            val locations = LocationRepository(this@TrackingService)
            container.settingsRepository.settings
                .map { LocationRepository.intervalMs(it.gpsIntervalS) }
                .distinctUntilChanged()
                .flatMapLatest { intervalMs -> locations.locations(intervalMs) }
                .collect { fix -> recorder.add(fix) }
        }
    }

    /** Keeps the notification's distance current, posting only when its text changes. */
    private suspend fun updateNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        combine(recorder.active, container.settingsRepository.settings) { track, settings ->
            track?.let { it.name to UnitsFormat.distance(it.distanceM, settings.unitSystem()) }
        }
            .distinctUntilChanged()
            .collect { pair ->
                if (pair != null && !stopping) {
                    manager.notify(NOTIFICATION_ID, notification(pair.first, pair.second))
                }
            }
    }

    private fun stopRecording() {
        if (stopping) return
        stopping = true
        val job = recordJob
        // Finish on the app scope so the GPX is written even as the service goes away.
        container.applicationScope.launch {
            job?.cancelAndJoin()
            runCatching { recorder.stop() }.exceptionOrNull()?.let { Log.e(TAG, "Stopping the track failed", it) }
            ServiceCompat.stopForeground(this@TrackingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        // Killed without Stop: keep the track open (it resumes on restart) but save what we have.
        if (!stopping && recordJob != null) {
            val recorder = recorder
            container.applicationScope.launch { recorder.flush() }
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, "Track recording", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while a track is being recorded"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    /** "Recording track · 2.4 mi" with the track name below and a Stop action. */
    private fun notification(trackName: String, distance: String?): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, TrackingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = if (distance == null) "Recording track" else "Recording track · $distance"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText(trackName)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val TAG = "TrackingService"
        private const val CHANNEL_ID = "track_recording"
        private const val NOTIFICATION_ID = 7
        private const val FLUSH_INTERVAL_MS = 5 * 60 * 1000L

        const val ACTION_START = "com.portolan.app.action.START_TRACK"
        const val ACTION_STOP = "com.portolan.app.action.STOP_TRACK"

        /**
         * Starts recording a new track. Call from the foreground with a location permission
         * granted, after asking for `POST_NOTIFICATIONS` on Android 13+.
         */
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, TrackingService::class.java).setAction(ACTION_START),
            )
        }

        /** Ends the track being recorded and writes its GPX file. */
        fun stop(context: Context) {
            context.startService(Intent(context, TrackingService::class.java).setAction(ACTION_STOP))
        }
    }
}
