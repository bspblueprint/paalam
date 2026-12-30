package com.bspblueprint.paalam.media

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
import android.os.PowerManager
import com.bspblueprint.paalam.MainActivity
import com.bspblueprint.paalam.PaalamApp
import com.bspblueprint.paalam.R
import com.bspblueprint.paalam.ui.JobState

/** Keeps the phone working on a video while another app is in front, with a notification that shows how far it is. */
class ShrinkService : Service() {
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        awake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "paalam:shrink")
            .apply { setReferenceCounted(false); acquire(3 * 60 * 60 * 1000L) }
        foreground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        foreground()
        val shrinker = (application as PaalamApp).model.shrinker
        if (intent?.action == STOP) shrinker.stop()
        // Everything may have finished before the service got going.
        if (shrinker.job == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun foreground() {
        val n = notification(this, (application as PaalamApp).model.shrinker.job)
        when {
            Build.VERSION.SDK_INT >= 35 -> startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= 29 -> startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> startForeground(ID, n)
        }
    }

    /** Android allows only so many hours of this in a day. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        (application as PaalamApp).model.shrinker.stop()
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        awake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "shrink"
        private const val ID = 2
        private const val STOP = "com.bspblueprint.paalam.STOP_SHRINKING"
        private var running = false

        private fun notification(context: Context, job: JobState?): Notification {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Making videos smaller", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(context, 2, Intent(context, ShrinkService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_bridge)
                .setContentTitle(job?.title ?: "Making smaller")
                .setContentText(job?.name.orEmpty())
                .setProgress(100, job?.percent ?: 0, job == null)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(Notification.Action.Builder(null, "Stop", stop).build())
                .build()
        }

        fun show(context: Context, job: JobState?) {
            if (running) (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(ID, notification(context, job))
        }

        fun stop(context: Context) {
            // A service that was asked to start but isn't running yet stops itself in onStartCommand.
            if (running) context.stopService(Intent(context, ShrinkService::class.java))
        }
    }
}
