package com.raj.camlock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock

class CamService : Service() {

    companion object {
        private const val CHANNEL_ID = "cam"
        private const val NOTIF_ID = 1
        const val ACTION_STOP = "com.raj.camlock.STOP"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var registered = false
    private var endElapsed = 0L

    private val sysReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    Policy.log(c, Lang.t(c, "Screen off -> Auto OFF", "स्क्रीन ऑफ -> अपने आप बंद"))
                    finish()
                }
                Intent.ACTION_SHUTDOWN -> {
                    Policy.log(c, Lang.t(c, "Power off -> Auto OFF", "पावर ऑफ -> अपने आप बंद"))
                    finish()
                }
            }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            val rem = endElapsed - SystemClock.elapsedRealtime()
            if (rem <= 0L) {
                Policy.log(
                    this@CamService,
                    Lang.t(this@CamService, "Timer ended -> Auto OFF", "टाइमर पूरा -> अपने आप बंद")
                )
                finish()
                return
            }
            updateNotification(rem)
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finish()
            return START_NOT_STICKY
        }
        val durationMs = intent?.getLongExtra("durationMs", -1L) ?: -1L
        val left = if (durationMs > 0L) durationMs else Policy.cameraSessionLeftMs(this)
        if (left <= 0L) {
            finish()
            return START_NOT_STICKY
        }

        endElapsed = SystemClock.elapsedRealtime() + left
        Policy.startCameraSession(this, left)

        ensureChannel()
        val n = buildNotification(left)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }

        if (!registered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SHUTDOWN)
            }
            registerReceiver(sysReceiver, filter)
            registered = true
        }

        handler.removeCallbacksAndMessages(null)
        handler.postDelayed(ticker, 1000L)
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                Lang.t(this, "Camera session", "कैमरा सेशन"),
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun buildNotification(remMs: Long): Notification {
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, CamService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val action = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            Lang.t(this, "Turn OFF", "अभी बंद करें"), stop
        ).build()

        val timeText = Lang.formatDuration(this, remMs)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(Lang.t(this, "Camera is ON", "कैमरा चालू है"))
            .setContentText(
                Lang.t(
                    this,
                    "Auto OFF in: $timeText",
                    "अपने आप बंद होने में: $timeText"
                )
            )
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(action)
            .build()
    }

    private fun updateNotification(remMs: Long) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(remMs))
    }

    private fun finish() {
        handler.removeCallbacksAndMessages(null)
        Policy.clearCameraSession(this)
        if (Policy.isOn(this)) {
            Policy.setCamera(this, false)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (registered) {
            try {
                unregisterReceiver(sysReceiver)
            } catch (_: Throwable) {
            }
            registered = false
        }
        Policy.clearCameraSession(this)
        if (Policy.isOn(this)) Policy.setCamera(this, false)
        super.onDestroy()
    }
}
