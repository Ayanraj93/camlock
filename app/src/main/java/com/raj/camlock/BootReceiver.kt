package com.raj.camlock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SHUTDOWN,
            "android.intent.action.QUICKBOOT_POWEROFF",
            "com.htc.intent.action.QUICKBOOT_POWEROFF" -> {
                // Power off hote hi camera auto-lock karo + lockout timer save karo
                Policy.lockCameraOnPowerEvent(context, "Power off -> auto OFF")
                Policy.checkpointLockout(context)
            }
            else -> {
                // Phone ON (boot) hone par: camera locked rahe, Date/Time free rahe, lockout resume ho
                Policy.lockCameraOnPowerEvent(context, "Phone restart -> auto OFF")
                Policy.releaseTimeLock(context)
                Policy.onBootLockout(context)
            }
        }
    }
}
