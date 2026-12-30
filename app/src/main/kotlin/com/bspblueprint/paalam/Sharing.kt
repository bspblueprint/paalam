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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.bspblueprint.paalam.core.LanAddress

/** Keeps the phone awake and the servers running while another app is in front. It shows a notification with a Stop button. */
class SharingService : Service() {
    private var multicast: WifiManager.MulticastLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var awake: PowerManager.WakeLock? = null
    private var network: ConnectivityManager.NetworkCallback? = null
    private val handler = Handler(Looper.getMainLooper())

    private val check = Runnable { (application as PaalamApp).model.networkChanged(LanAddress.find()) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val w = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        // Without this, many phones drop the TV's "is anyone there?" messages.
        multicast = w.createMulticastLock("paalam:dlna").apply { setReferenceCounted(false); acquire() }
        @Suppress("DEPRECATION")
        wifi = w.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "paalam:wifi").apply { setReferenceCounted(false); acquire() }
        awake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "paalam:sharing")
            .apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        network = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = later()
            override fun onLost(network: Network) = later()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) = later()
        }.also { connectivity.registerDefaultNetworkCallback(it) }
    }

    private fun later() {
        handler.removeCallbacks(check)
        handler.postDelayed(check, 1500)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Sharing", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, SharingService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_bridge)
            .setContentTitle(intent?.getStringExtra(TEXT) ?: "Sharing is on")
            .setContentText("Others on this Wi-Fi can reach the phone.")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop sharing", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, notification)
        if (intent == null || intent.action == STOP) {
            (application as PaalamApp).model.stopSharing()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(check)
        network?.let { (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) }
        multicast?.release()
        wifi?.release()
        awake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "sharing"
        const val TEXT = "text"
        const val STOP = "com.bspblueprint.paalam.STOP"
    }
}
