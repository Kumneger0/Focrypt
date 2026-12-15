package com.focrypt.app

import android.app.Application
import com.focrypt.app.data.ConfigRepository
import com.focrypt.app.domain.BlockingDecisionEngine
import com.focrypt.app.domain.BreakEvaluator
import com.focrypt.app.domain.PasswordTamperPolicy
import com.focrypt.app.domain.ScheduleEvaluator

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

    val decisionEngine: BlockingDecisionEngine by lazy {
        BlockingDecisionEngine(
            selfPackageName = packageName,
            scheduleEvaluator = scheduleEvaluator,
            tamperPolicy = PasswordTamperPolicy(
                selfPackageName = packageName,
                selfAppName = getString(R.string.app_name),
            ),
            breakEvaluator = breakEvaluator,
        )
    }
}
