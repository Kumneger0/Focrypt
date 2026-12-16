package com.focrypt.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.focrypt.app.FocryptApp
import com.focrypt.app.admin.DevicePolicyController

class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? FocryptApp ?: return
        val action = intent?.action
        if (action == Intent.ACTION_SHUTDOWN || action == ACTION_QUICKBOOT_POWEROFF) {
            DevicePolicyController.unsuspendAllManagedPackages(app)
            return
        }
        ServiceWatchdog.checkAndNotify(app)
        app.syncRuntimeEnforcement()
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWEROFF = "android.intent.action.QUICKBOOT_POWEROFF"
    }
}
