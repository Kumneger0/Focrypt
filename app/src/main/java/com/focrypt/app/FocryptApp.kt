package com.focrypt.app

import android.app.Application
import com.focrypt.app.data.ConfigRepository
import com.focrypt.app.domain.BlockingDecisionEngine
import com.focrypt.app.domain.BreakEvaluator
import com.focrypt.app.domain.PasswordTamperPolicy
import com.focrypt.app.domain.ScheduleEvaluator
import com.focrypt.app.domain.UsageLimitEvaluator
import com.focrypt.app.service.AppUsageTracker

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
}
