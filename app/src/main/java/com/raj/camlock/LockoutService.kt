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
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

class LockoutService : Service() {

    companion object {
        private const val CHANNEL_ID = "lockout"
        private const val NOTIF_ID = 2
        const val ACTION_STOP = "com.raj.camlock.LOCKOUT_STOP"

        fun start(c: Context) {
            try {
                c.startForegroundService(Intent(c, LockoutService::class.java))
            } catch (_: Throwable) {
            }
        }

        fun stop(c: Context) {
            try {
                c.stopService(Intent(c, LockoutService::class.java))
            } catch (_: Throwable) {
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var tickCount = 0
    private var registered = false

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val rem = Policy.answerLockLeftMs(this@LockoutService)
            if (rem <= 0L) {
                finish()
            } else {
                updateNotification(rem)
            }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            tickCount++
            val rem = if (tickCount % 15 == 0) {
                Policy.answerLockLeftMs(this@LockoutService)
            } else {
                Policy.peekLockLeftMs(this@LockoutService)
            }
            if (rem <= 0L) {
                Policy.answerLockLeftMs(this@LockoutService)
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

        val rem = Policy.answerLockLeftMs(this)
        if (rem <= 0L) {
            finish()
            return START_NOT_STICKY
        }

        ensureChannel()
        val n = buildNotification(rem)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }

        if (!registered) {
            registerReceiver(screenOnReceiver, IntentFilter(Intent.ACTION_SCREEN_ON))
            registered = true
        }

        handler.removeCallbacksAndMessages(null)
        tickCount = 0
        handler.postDelayed(ticker, 1000L)
        return START_STICKY
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                Lang.t(this, "Security lockout timer", "सुरक्षा लॉकआउट टाइमर"),
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun buildNotification(remMs: Long): Notification {
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val timeText = Lang.formatDuration(this, remMs)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(Lang.t(this, "CamLock: Security Lockout", "CamLock: सुरक्षा लॉकआउट"))
            .setContentText(
                Lang.t(this, "Time remaining: $timeText", "शेष समय: $timeText")
            )
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun updateNotification(remMs: Long) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(remMs))
    }

    private fun finish() {
        handler.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (registered) {
            try {
                unregisterReceiver(screenOnReceiver)
            } catch (_: Throwable) {
            }
            registered = false
        }
        Policy.checkpointLockout(this)
        super.onDestroy()
    }
}
