package com.agent.guardian

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Fires at each bedtime boundary (start / end). */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Policy.applyApps(context)
        Policy.scheduleNextBedtimeCheck(context)
    }
}
