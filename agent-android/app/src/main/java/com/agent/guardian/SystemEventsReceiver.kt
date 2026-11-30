package com.agent.guardian

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Re-applies rules after reboot, app update, or a clock/time-zone change. */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Policy.applyApps(context)
        Policy.scheduleNextBedtimeCheck(context)
    }
}
