package com.focrypt.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.focrypt.app.FocryptApp

class ScheduleBoundaryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? FocryptApp ?: return
        val config = app.configRepository.getConfig()
        DndController.sync(
            context = app,
            config = config,
            scheduleEvaluator = app.scheduleEvaluator,
            breakEvaluator = app.breakEvaluator,
        )
        FocryptNotificationListenerService.syncNow()
        AppBlockerAccessibilityService.recheckForegroundNow()
        ScheduleBoundaryScheduler.scheduleNext(
            context = app,
            config = config,
            scheduleEvaluator = app.scheduleEvaluator,
        )
    }

    companion object {
        const val ACTION_SCHEDULE_BOUNDARY = "com.focrypt.app.action.SCHEDULE_BOUNDARY"
    }
}
