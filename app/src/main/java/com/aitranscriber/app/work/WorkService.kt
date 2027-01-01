package com.aitranscriber.app.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.aitranscriber.app.App
import com.aitranscriber.app.MainActivity
import com.aitranscriber.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** What the app is busy with. */
data class Work(
    val recordingSince: Long? = null,
    val live: Boolean = false,
    val transcribing: Boolean = false,
    val percent: Int? = null,
) {
    val capturing get() = recordingSince != null || live
    val active get() = capturing || transcribing

    val serviceTypes: Int
        get() = (if (capturing) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) or
            (if (transcribing) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
}

/**
 * Keeps the app running while it records or transcribes with the screen off or another app in front. It only shows
 * [App.work] and holds the phone awake; the work itself belongs to [App].
 */
class WorkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as App
    private lateinit var wakeLock: PowerManager.WakeLock
    private var types = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Recording and transcription", NotificationManager.IMPORTANCE_LOW),
        )
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AITranscriber:work")
        @Suppress("WakelockTimeout") // ends with the work, however long the recording is
        wakeLock.acquire()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) app.stopCapture()
        val first = types == 0
        show(app.work.value)
        if (first) scope.launch { app.work.collect(::show) }
        return START_NOT_STICKY
    }

    private fun show(work: Work) {
        val notification = notification(work)
        val wanted = work.serviceTypes
        // the type is only widened: asking again for the microphone is refused while the app is in the background
        if (types == 0 || wanted and types.inv() != 0) {
            try {
                // a start that finds its work already done still has to show a notification once
                val type = if (wanted == 0) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else wanted
                ServiceCompat.startForeground(this, NOTIFICATION, notification, type)
                types = type
            } catch (e: RuntimeException) {
                Log.w("WorkService", "Could not run in the foreground", e)
            }
        } else {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification)
        }
        if (!work.active) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun notification(work: Work): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (work.capturing) {
            val stop = PendingIntent.getService(
                this, 1, Intent(this, WorkService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentTitle(if (work.live) "Live transcription" else "Recording").addAction(0, "Stop", stop)
            work.recordingSince?.let {
                builder.setUsesChronometer(true).setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - it))
            }
        } else {
            builder.setContentTitle("Transcribing")
                .setContentText(work.percent?.let { "$it%" })
                .setProgress(100, work.percent ?: 0, work.percent == null)
        }
        return builder.build()
    }

    /** Android 15 limits background transcription to 6 hours a day. The queue goes on when the app is next opened. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        wakeLock.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "work"
        private const val NOTIFICATION = 1
        private const val ACTION_STOP = "stop"

        fun start(context: Context) = try {
            ContextCompat.startForegroundService(context, Intent(context, WorkService::class.java))
        } catch (e: IllegalStateException) {
            // not allowed while the app is in the background; MainActivity tries again when it is opened
            Log.w("WorkService", "Could not start", e)
        }
    }
}
