package com.bspblueprint.paalam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import com.bspblueprint.paalam.core.Transfers
import com.bspblueprint.paalam.ui.transferWords

/** Keeps downloads and uploads going while another app is in front or the screen is off, with a notification to pause them. */
class TransferService : Service() {
    private var awake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var network: ConnectivityManager.NetworkCallback? = null
    private val controller get() = (application as PaalamApp).model.transfers

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        awake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "paalam:transfers")
            .apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        @Suppress("DEPRECATION")
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "paalam:transfers")
            .apply { setReferenceCounted(false); acquire() }
        network = object : ConnectivityManager.NetworkCallback() {
            private var used: Network? = null

            override fun onAvailable(network: Network) {
                // The first call only tells which network the phone is on already.
                val moved = used != null && used != network
                used = network
                if (moved) controller.networkChanged() else controller.networkIsBack()
            }
        }.also { (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).registerDefaultNetworkCallback(it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = notification(this, controller.state)
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, n)
        } catch (e: RuntimeException) {
            // Android 15 and later refuse this once the day's hours are used up. The transfers then run only while the app is open.
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == PAUSE) controller.pause()
        // Everything may have finished before the service got going.
        if (!controller.state.isBusy) stopSelf()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        controller.outOfTime()
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        asked = false
        network?.let { (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) }
        wifi?.release()
        awake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "transfers"
        private const val ID = 3
        private const val PAUSE = "com.bspblueprint.paalam.PAUSE_TRANSFERS"
        private var running = false
        private var asked = false
        private var drawnAt = 0L

        /** Starts the service, or brings its notification up to date. */
        fun start(context: Context, now: Transfers) {
            if (running) {
                // Android drops updates that come too fast, and could then miss the last one.
                if (SystemClock.elapsedRealtime() - drawnAt < 500) return
                drawnAt = SystemClock.elapsedRealtime()
                (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(ID, notification(context, now))
            } else if (!asked) {
                // If Android refuses, the transfers still run while Paalam is open.
                asked = runCatching { context.startForegroundService(Intent(context, TransferService::class.java)) }.isSuccess
            }
        }

        fun stop(context: Context) {
            // A service that was asked to start but isn't running yet stops itself in onStartCommand.
            if (running) context.stopService(Intent(context, TransferService::class.java))
        }

        private fun notification(context: Context, now: Transfers): Notification {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads and uploads", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val pause = PendingIntent.getService(context, 3, Intent(context, TransferService::class.java).setAction(PAUSE), PendingIntent.FLAG_IMMUTABLE)
            val (title, detail) = transferWords(now)
            val t = now.running
            val percent = if (t == null || t.size <= 0) 0 else (t.done * 100 / t.size).toInt().coerceIn(0, 100)
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_bridge)
                .setContentTitle(title)
                .setContentText(detail)
                .setProgress(100, percent, t == null || t.error != null)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(Notification.Action.Builder(null, "Pause", pause).build())
                .build()
        }
    }
}
