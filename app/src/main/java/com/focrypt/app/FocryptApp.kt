package com.focrypt.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.focrypt.app.admin.DevicePolicyController
import com.focrypt.app.data.ConfigRepository
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.BlockingDecisionEngine
import com.focrypt.app.domain.BreakEvaluator
import com.focrypt.app.domain.PasscodeSessionManager
import com.focrypt.app.domain.PasswordTamperPolicy
import com.focrypt.app.domain.ScheduleEvaluator
import com.focrypt.app.domain.UsageLimitEvaluator
import com.focrypt.app.service.AppUsageTracker
import com.focrypt.app.service.DndController
import com.focrypt.app.service.FocryptNotificationListenerService
import com.focrypt.app.service.ScheduleBoundaryScheduler
import com.focrypt.app.ui.BlockedActivity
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

    val passcodeSession: PasscodeSessionManager = PasscodeSessionManager()

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) {
                    passcodeSession.onActivityStarted(isExcludedActivity = activity is BlockedActivity)
                }
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) {
                    passcodeSession.onActivityStopped(
                        isChangingConfigurations = activity.isChangingConfigurations,
                        isExcludedActivity = activity is BlockedActivity,
                    )
                }
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
        configRepository.addListener { updated ->
            if (!updated.tamperConfig.isLocked()) {
                passcodeSession.lock()
            }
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
