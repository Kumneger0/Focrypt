package com.focrypt.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.ScheduleEvaluator
import java.time.ZonedDateTime

object ScheduleBoundaryScheduler {

    private const val REQUEST_CODE = 4102

    fun scheduleNext(
        context: Context,
        config: BlockerConfig,
        scheduleEvaluator: ScheduleEvaluator = ScheduleEvaluator(),
        now: ZonedDateTime = ZonedDateTime.now(),
    ) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPendingIntent(appContext)

        val nextStart = scheduleEvaluator.nextTransitionInstant(
            schedules = config.schedules,
            quickLock = config.quickLock,
            now = now,
            breakStates = config.breakStates,
        )
        if (nextStart == null) {
            alarmManager.cancel(pendingIntent)
            return
        }

        val triggerAtMs = nextStart.toInstant().toEpochMilli() + BOUNDARY_TRIGGER_BUFFER_MS
        val canUseExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        try {
            if (canUseExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
        }
    }

    private fun buildPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ScheduleBoundaryReceiver::class.java).apply {
            action = ScheduleBoundaryReceiver.ACTION_SCHEDULE_BOUNDARY
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private const val BOUNDARY_TRIGGER_BUFFER_MS = 250L
}
