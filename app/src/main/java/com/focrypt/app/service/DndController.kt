package com.focrypt.app.service

import android.app.NotificationManager
import android.content.Context
import com.focrypt.app.admin.SystemSecurityStatusHelper
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.BreakEvaluator
import com.focrypt.app.domain.BreakStatus
import com.focrypt.app.domain.ScheduleEvaluator
import java.time.ZonedDateTime

object DndController {

    private const val PREFS_NAME = "focrypt_dnd_state"
    private const val KEY_MANAGED_DND = "managed_dnd"

    fun sync(
        context: Context,
        config: BlockerConfig,
        scheduleEvaluator: ScheduleEvaluator,
        breakEvaluator: BreakEvaluator,
        now: ZonedDateTime = ZonedDateTime.now(),
    ) {
        val appContext = context.applicationContext
        if (!SystemSecurityStatusHelper.hasDndPolicyAccess(appContext)) return
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isManagedByFocrypt = prefs.getBoolean(KEY_MANAGED_DND, false)

        val nowMs = now.toInstant().toEpochMilli()
        val activeQuickLock = config.quickLock?.isActive(nowMs) == true
        val activeEnforcingSchedule = scheduleEvaluator.activeSchedules(config.schedules, now).any { schedule ->
            schedule.hasBlockingEffect &&
                breakEvaluator.evaluateScheduleBreak(
                    schedule = schedule,
                    breakState = config.breakStates[schedule.id],
                    now = now,
                ) !is BreakStatus.OnBreak
        }
        val shouldEnableDnd = config.enableDndDuringLock && (activeQuickLock || activeEnforcingSchedule)

        runCatching {
            if (shouldEnableDnd) {
                if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL) {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                    prefs.edit().putBoolean(KEY_MANAGED_DND, true).apply()
                }
            } else if (isManagedByFocrypt) {
                if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                }
                prefs.edit().putBoolean(KEY_MANAGED_DND, false).apply()
            }
        }
    }
}
