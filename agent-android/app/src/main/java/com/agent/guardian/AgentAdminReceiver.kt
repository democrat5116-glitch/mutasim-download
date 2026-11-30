package com.agent.guardian

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent

class AgentAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        Policy.onBecameOwner(context)
    }

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        Policy.onBecameOwner(context)
    }

    companion object {
        fun component(context: Context) = ComponentName(context, AgentAdminReceiver::class.java)
    }
}
