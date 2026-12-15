package com.focrypt.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.focrypt.app.FocryptApp

class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? FocryptApp ?: return
        ServiceWatchdog.checkAndNotify(app)
        ScheduleBoundaryScheduler.scheduleNext(
            context = app,
            config = app.configRepository.getConfig(),
            scheduleEvaluator = app.scheduleEvaluator,
        )
    }
}
