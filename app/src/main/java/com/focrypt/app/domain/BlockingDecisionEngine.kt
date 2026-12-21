package com.focrypt.app.domain

import java.time.ZonedDateTime

enum class BlockSource {
    USER_SCHEDULE,
    QUICK_LOCK,
    USAGE_LIMIT,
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
        val blockedWebsite: String? = null,
        val exceededUsageRules: List<UsageLimitRule> = emptyList(),
    ) : BlockDecision()

    data class Allowed(val reason: AllowReason) : BlockDecision()
}

class BlockingDecisionEngine(
    private val selfPackageName: String,
    private val scheduleEvaluator: ScheduleEvaluator = ScheduleEvaluator(),
    private val tamperPolicy: TamperPolicy = NoOpTamperPolicy,
    private val breakEvaluator: BreakEvaluator = BreakEvaluator(scheduleEvaluator),
    private val usageLimitEvaluator: UsageLimitEvaluator = UsageLimitEvaluator(),
) {
    fun evaluate(
        packageName: String?,
        className: String?,
        config: BlockerConfig,
        now: ZonedDateTime,
        systemExemptPackages: Set<String> = emptySet(),
        usageByPackage: Map<String, PackageUsageToday> = emptyMap(),
        essentialPackages: Set<String> = emptySet(),
        isLaunchablePackage: ((String) -> Boolean)? = null,
    ): BlockDecision {
        return evaluate(
            context = ForegroundContext(packageName = packageName, className = className),
            config = config,
            now = now,
            systemExemptPackages = systemExemptPackages,
            usageByPackage = usageByPackage,
            essentialPackages = essentialPackages,
            isLaunchablePackage = isLaunchablePackage,
        )
    }

    fun evaluate(
        context: ForegroundContext,
        config: BlockerConfig,
        now: ZonedDateTime,
        systemExemptPackages: Set<String> = emptySet(),
        usageByPackage: Map<String, PackageUsageToday> = emptyMap(),
        essentialPackages: Set<String> = emptySet(),
        isLaunchablePackage: ((String) -> Boolean)? = null,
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
        val hasExceededUsageLimit = config.usageLimits.any { rule ->
            rule.enabled && rule.hasLimitConfigured &&
                usageLimitEvaluator.evaluateRule(rule, usageByPackage).isLimitReached
        }

        tamperPolicy.evaluateTamperBlock(
            context = context,
            config = config,
            activeSchedules = active,
            nowEpochMs = nowEpochMs,
            hasExceededUsageLimit = hasExceededUsageLimit,
        )?.let { return it }

        val quickLock = config.quickLock
        if (quickLock != null && quickLock.isActive(nowEpochMs)) {
            val isPackageTarget = when (quickLock.blockMode) {
                BlockMode.BLOCKLIST -> packageName in quickLock.blockedPackages
                BlockMode.ALLOWLIST -> isAllowlistPackageBlocked(
                    packageName = packageName,
                    allowedPackages = quickLock.blockedPackages,
                    allowEssentialApps = quickLock.allowEssentialApps,
                    essentialPackages = essentialPackages,
                    isLaunchablePackage = isLaunchablePackage,
                )
            }
            val matchedWebsite = if (!isPackageTarget && context.currentUrl != null) {
                WebsiteMatcher.findMatchingWebsite(context.currentUrl, quickLock.blockedWebsites)
            } else {
                null
            }
            if (isPackageTarget || matchedWebsite != null) {
                return BlockDecision.Blocked(
                    packageName = packageName,
                    activeSchedules = emptyList(),
                    source = BlockSource.QUICK_LOCK,
                    quickLockEndsAtEpochMs = quickLock.endsAtEpochMs,
                    blockedWebsite = matchedWebsite,
                )
            }
        }

        var hasActiveOrUsageLimitResult: BlockDecision = if (active.isEmpty()) {
            BlockDecision.Allowed(AllowReason.NO_ACTIVE_SCHEDULE)
        } else {
            val matchedBySchedule = LinkedHashMap<String, String?>()
            val matchingForTarget = active.filter { schedule ->
                val isPackageMatch = when (schedule.blockMode) {
                    BlockMode.BLOCKLIST -> packageName in schedule.blockedPackages
                    BlockMode.ALLOWLIST -> isAllowlistPackageBlocked(
                        packageName = packageName,
                        allowedPackages = schedule.blockedPackages,
                        allowEssentialApps = schedule.allowEssentialApps,
                        essentialPackages = essentialPackages,
                        isLaunchablePackage = isLaunchablePackage,
                    )
                }
                if (isPackageMatch) {
                    matchedBySchedule[schedule.id] = null
                    true
                } else {
                    val websiteMatch = WebsiteMatcher.findMatchingWebsite(
                        context.currentUrl,
                        schedule.blockedWebsites,
                    )
                    if (websiteMatch != null) {
                        matchedBySchedule[schedule.id] = websiteMatch
                        true
                    } else {
                        false
                    }
                }
            }
            if (matchingForTarget.isEmpty()) {
                BlockDecision.Allowed(AllowReason.NOT_BLOCKED)
            } else {
                val enforcingSchedules = matchingForTarget.filterNot { schedule ->
                    breakEvaluator.evaluateScheduleBreak(
                        schedule = schedule,
                        breakState = config.breakStates[schedule.id],
                        now = now,
                    ) is BreakStatus.OnBreak
                }
                if (enforcingSchedules.isEmpty()) {
                    BlockDecision.Allowed(AllowReason.ON_BREAK)
                } else {
                    val allWebsiteOnly = enforcingSchedules.all { matchedBySchedule[it.id] != null }
                    val blockedSite = if (allWebsiteOnly) {
                        enforcingSchedules.firstNotNullOfOrNull { matchedBySchedule[it.id] }
                    } else {
                        null
                    }
                    return BlockDecision.Blocked(
                        packageName = packageName,
                        activeSchedules = enforcingSchedules,
                        source = BlockSource.USER_SCHEDULE,
                        blockedWebsite = blockedSite,
                    )
                }
            }
        }

        if (config.usageLimits.isNotEmpty()) {
            val exceeded = usageLimitEvaluator.exceededRulesForPackage(
                rules = config.usageLimits,
                packageName = packageName,
                usageByPackage = usageByPackage,
            )
            if (exceeded.isNotEmpty()) {
                return BlockDecision.Blocked(
                    packageName = packageName,
                    activeSchedules = emptyList(),
                    source = BlockSource.USAGE_LIMIT,
                    exceededUsageRules = exceeded,
                )
            }
        }

        return hasActiveOrUsageLimitResult
    }

    fun evaluateVisibleWindows(
        primaryContext: ForegroundContext,
        visiblePackages: List<String>,
        config: BlockerConfig,
        now: ZonedDateTime,
        systemExemptPackages: Set<String> = emptySet(),
        usageByPackage: Map<String, PackageUsageToday> = emptyMap(),
        essentialPackages: Set<String> = emptySet(),
        isLaunchablePackage: ((String) -> Boolean)? = null,
        secondaryContexts: List<ForegroundContext> = emptyList(),
    ): BlockDecision {
        val primaryDecision = evaluate(
            context = primaryContext,
            config = config,
            now = now,
            systemExemptPackages = systemExemptPackages,
            usageByPackage = usageByPackage,
            essentialPackages = essentialPackages,
            isLaunchablePackage = isLaunchablePackage,
        )
        if (primaryDecision is BlockDecision.Blocked) {
            return primaryDecision
        }

        val seen = HashSet<String>()
        primaryContext.packageName?.takeIf { it.isNotBlank() }?.let { seen.add(it) }

        for (secCtx in secondaryContexts) {
            val secPkg = secCtx.packageName?.takeIf { it.isNotBlank() } ?: continue
            seen.add(secPkg)
            val secondary = evaluate(
                context = secCtx,
                config = config,
                now = now,
                systemExemptPackages = systemExemptPackages,
                usageByPackage = usageByPackage,
                essentialPackages = essentialPackages,
                isLaunchablePackage = isLaunchablePackage,
            )
            if (secondary is BlockDecision.Blocked) {
                return secondary
            }
        }

        for (pkg in visiblePackages) {
            if (pkg.isBlank() || !seen.add(pkg)) continue
            val secondary = evaluate(
                context = ForegroundContext(packageName = pkg),
                config = config,
                now = now,
                systemExemptPackages = systemExemptPackages,
                usageByPackage = usageByPackage,
                essentialPackages = essentialPackages,
                isLaunchablePackage = isLaunchablePackage,
            )
            if (secondary is BlockDecision.Blocked) {
                return secondary
            }
        }
        return primaryDecision
    }

    private fun isAllowlistPackageBlocked(
        packageName: String,
        allowedPackages: Set<String>,
        allowEssentialApps: Boolean,
        essentialPackages: Set<String>,
        isLaunchablePackage: ((String) -> Boolean)?,
    ): Boolean {
        if (packageName in allowedPackages) return false
        if (allowEssentialApps && packageName in essentialPackages) return false
        if (isLaunchablePackage != null && !isLaunchablePackage(packageName)) return false
        return true
    }

    fun canModifyConfiguration(config: BlockerConfig, now: ZonedDateTime): Boolean {
        val active = scheduleEvaluator.activeSchedules(config.schedules, now)
        val nowEpochMs = now.toInstant().toEpochMilli()
        return tamperPolicy.canModifyConfiguration(config, active, nowEpochMs)
    }
}
