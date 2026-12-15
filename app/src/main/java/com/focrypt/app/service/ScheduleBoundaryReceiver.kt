package com.focrypt.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.focrypt.app.FocryptApp

class ScheduleBoundaryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? FocryptApp ?: return
        AppBlockerAccessibilityService.recheckForegroundNow()
        ScheduleBoundaryScheduler.scheduleNext(
            context = app,
            config = app.configRepository.getConfig(),
            scheduleEvaluator = app.scheduleEvaluator,
        )
    }

    companion object {
        const val ACTION_SCHEDULE_BOUNDARY = "com.focrypt.app.action.SCHEDULE_BOUNDARY"
    }
}
