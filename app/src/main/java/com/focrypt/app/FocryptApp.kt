package com.focrypt.app

import android.app.Application
import com.focrypt.app.admin.DevicePolicyController
import com.focrypt.app.data.ConfigRepository
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.BlockingDecisionEngine
import com.focrypt.app.domain.BreakEvaluator
import com.focrypt.app.domain.PasswordTamperPolicy
import com.focrypt.app.domain.ScheduleEvaluator
import com.focrypt.app.domain.UsageLimitEvaluator
import com.focrypt.app.service.AppUsageTracker
import com.focrypt.app.service.DndController
import com.focrypt.app.service.FocryptNotificationListenerService
import com.focrypt.app.service.ScheduleBoundaryScheduler
import java.time.ZonedDateTime

class FocryptApp : Application() {
    val configRepository: ConfigRepository by lazy {
        ConfigRepository(this)
    }

    val scheduleEvaluator: ScheduleEvaluator by lazy {
        ScheduleEvaluator()
    }

    val breakEvaluator: BreakEvaluator by lazy {
        BreakEvaluator(scheduleEvaluator)
    }

    val usageLimitEvaluator: UsageLimitEvaluator by lazy {
        UsageLimitEvaluator()
    }

    val usageTracker: AppUsageTracker by lazy {
        AppUsageTracker(this)
    }

    val decisionEngine: BlockingDecisionEngine by lazy {
        BlockingDecisionEngine(
            selfPackageName = packageName,
            scheduleEvaluator = scheduleEvaluator,
            tamperPolicy = PasswordTamperPolicy(
                selfPackageName = packageName,
                selfAppName = getString(R.string.app_name),
            ),
            breakEvaluator = breakEvaluator,
            usageLimitEvaluator = usageLimitEvaluator,
        )
    }

    override fun onCreate() {
        super.onCreate()
        configRepository.addListener { updated ->
            syncRuntimeEnforcement(updated)
        }
        syncRuntimeEnforcement()
    }

    fun syncRuntimeEnforcement(
        config: BlockerConfig = configRepository.getConfig(),
        now: ZonedDateTime = ZonedDateTime.now(),
    ) {
        val usage = if (config.usageLimits.any { it.enabled && it.hasLimitConfigured }) {
            usageTracker.getTodayUsage(now)
        } else {
            emptyMap()
        }
        val nowMs = now.toInstant().toEpochMilli()
        val hasActiveSchedule = scheduleEvaluator.activeSchedules(config.schedules, now)
            .any { it.hasBlockingEffect }
        val hasActiveQuickLock = config.quickLock?.isActive(nowMs) == true
        val hasExceededUsageLimit = config.usageLimits.any { rule ->
            rule.enabled && rule.hasLimitConfigured &&
                usageLimitEvaluator.evaluateRule(rule, usage).isLimitReached
        }
        val hasActiveBlockingSession = hasActiveSchedule || hasActiveQuickLock || hasExceededUsageLimit
        DevicePolicyController.syncDeviceOwnerRestrictions(
            context = this,
            tamperConfig = config.tamperConfig,
            hasActiveBlockingSession = hasActiveBlockingSession,
        )
        DevicePolicyController.syncDeviceOwnerAppSuspensions(
            context = this,
            config = config,
            scheduleEvaluator = scheduleEvaluator,
            breakEvaluator = breakEvaluator,
            usageLimitEvaluator = usageLimitEvaluator,
            usageByPackage = usage,
            now = now,
        )
        DndController.sync(
            context = this,
            config = config,
            scheduleEvaluator = scheduleEvaluator,
            breakEvaluator = breakEvaluator,
            now = now,
        )
        FocryptNotificationListenerService.syncNow()
        ScheduleBoundaryScheduler.scheduleNext(
            context = this,
            config = config,
            scheduleEvaluator = scheduleEvaluator,
            now = now,
        )
    }
}
