package com.focrypt.app.domain

import java.time.ZonedDateTime

enum class BlockSource {
    USER_SCHEDULE,
    QUICK_LOCK,
    TAMPER_PROTECTION,
}

enum class AllowReason {
    BLANK_PACKAGE,
    SELF_APP,
    SYSTEM_EXEMPT,
    NO_ACTIVE_SCHEDULE,
    ON_BREAK,
    NOT_BLOCKED,
}

sealed class BlockDecision {
    data class Blocked(
        val packageName: String,
        val activeSchedules: List<BlockSchedule>,
        val source: BlockSource,
        val tamperReason: TamperBlockReason? = null,
        val quickLockEndsAtEpochMs: Long = 0L,
    ) : BlockDecision()

    data class Allowed(val reason: AllowReason) : BlockDecision()
}

class BlockingDecisionEngine(
    private val selfPackageName: String,
    private val scheduleEvaluator: ScheduleEvaluator = ScheduleEvaluator(),
    private val tamperPolicy: TamperPolicy = NoOpTamperPolicy,
    private val breakEvaluator: BreakEvaluator = BreakEvaluator(scheduleEvaluator),
) {
    fun evaluate(
        packageName: String?,
        className: String?,
        config: BlockerConfig,
        now: ZonedDateTime,
        systemExemptPackages: Set<String> = emptySet(),
    ): BlockDecision {
        return evaluate(
            context = ForegroundContext(packageName = packageName, className = className),
            config = config,
            now = now,
            systemExemptPackages = systemExemptPackages,
        )
    }

    fun evaluate(
        context: ForegroundContext,
        config: BlockerConfig,
        now: ZonedDateTime,
        systemExemptPackages: Set<String> = emptySet(),
    ): BlockDecision {
        val packageName = context.packageName
        if (packageName.isNullOrBlank()) {
            return BlockDecision.Allowed(AllowReason.BLANK_PACKAGE)
        }
        if (packageName == selfPackageName) {
            return BlockDecision.Allowed(AllowReason.SELF_APP)
        }
        if (packageName in systemExemptPackages) {
            return BlockDecision.Allowed(AllowReason.SYSTEM_EXEMPT)
        }

        val active = scheduleEvaluator.activeSchedules(config.schedules, now)
        val nowEpochMs = now.toInstant().toEpochMilli()

        tamperPolicy.evaluateTamperBlock(context, config, active, nowEpochMs)?.let { return it }

        val quickLock = config.quickLock
        if (quickLock != null && quickLock.isActive(nowEpochMs)) {
            val isTarget = when (quickLock.blockMode) {
                BlockMode.BLOCKLIST -> packageName in quickLock.blockedPackages
                BlockMode.ALLOWLIST -> packageName !in quickLock.blockedPackages
            }
            if (isTarget) {
                return BlockDecision.Blocked(
                    packageName = packageName,
                    activeSchedules = emptyList(),
                    source = BlockSource.QUICK_LOCK,
                    quickLockEndsAtEpochMs = quickLock.endsAtEpochMs,
                )
            }
        }

        if (active.isEmpty()) {
            return BlockDecision.Allowed(AllowReason.NO_ACTIVE_SCHEDULE)
        }

        val matchingForPackage = active.filter { schedule ->
            when (schedule.blockMode) {
                BlockMode.BLOCKLIST -> packageName in schedule.blockedPackages
                BlockMode.ALLOWLIST -> packageName !in schedule.blockedPackages
            }
        }
        if (matchingForPackage.isEmpty()) {
            return BlockDecision.Allowed(AllowReason.NOT_BLOCKED)
        }

        val enforcingSchedules = matchingForPackage.filterNot { schedule ->
            breakEvaluator.evaluateScheduleBreak(
                schedule = schedule,
                breakState = config.breakStates[schedule.id],
                now = now,
            ) is BreakStatus.OnBreak
        }

        if (enforcingSchedules.isEmpty()) {
            return BlockDecision.Allowed(AllowReason.ON_BREAK)
        }

        return BlockDecision.Blocked(
            packageName = packageName,
            activeSchedules = enforcingSchedules,
            source = BlockSource.USER_SCHEDULE,
        )
    }

    fun evaluateVisibleWindows(
        primaryContext: ForegroundContext,
        visiblePackages: List<String>,
        config: BlockerConfig,
        now: ZonedDateTime,
        systemExemptPackages: Set<String> = emptySet(),
    ): BlockDecision {
        val primaryDecision = evaluate(
            context = primaryContext,
            config = config,
            now = now,
            systemExemptPackages = systemExemptPackages,
        )
        if (primaryDecision is BlockDecision.Blocked) {
            return primaryDecision
        }

        val seen = HashSet<String>()
        primaryContext.packageName?.takeIf { it.isNotBlank() }?.let { seen.add(it) }

        for (pkg in visiblePackages) {
            if (pkg.isBlank() || !seen.add(pkg)) continue
            val secondary = evaluate(
                context = ForegroundContext(packageName = pkg),
                config = config,
                now = now,
                systemExemptPackages = systemExemptPackages,
            )
            if (secondary is BlockDecision.Blocked) {
                return secondary
            }
        }
        return primaryDecision
    }

    fun canModifyConfiguration(config: BlockerConfig, now: ZonedDateTime): Boolean {
        val active = scheduleEvaluator.activeSchedules(config.schedules, now)
        val nowEpochMs = now.toInstant().toEpochMilli()
        return tamperPolicy.canModifyConfiguration(config, active, nowEpochMs)
    }
}
