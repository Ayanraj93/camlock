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
                Policy.lockCameraOnPowerEvent(
                    context,
                    Lang.t(context, "Power off -> Auto OFF", "पावर ऑफ -> अपने आप बंद")
                )
                Policy.checkpointLockout(context)
            }
            else -> {
                Policy.lockCameraOnPowerEvent(
                    context,
                    Lang.t(context, "Device restarted -> Auto OFF", "फोन रीस्टार्ट -> अपने आप बंद")
                )
                Policy.releaseTimeLock(context)
                Policy.onBootLockout(context)
            }
        }
    }
}
