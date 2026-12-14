package com.raj.camlock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SHUTDOWN,
            "android.intent.action.QUICKBOOT_POWEROFF" -> {
                // Power off se pehle bacha hua lockout time disk par save karo
                Policy.checkpointLockout(context)
            }
            else -> {
                // Reboot ke baad safe default: camera band + time lock enforce + lockout resume
                Policy.setCamera(context, false)
                Policy.enforceTimeLock(context)
                Policy.onBootLockout(context)
            }
        }
    }
}
