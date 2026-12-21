package com.focrypt.app.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.AllowReason
import com.focrypt.app.domain.BlockDecision
import com.focrypt.app.domain.BlockMode
import com.focrypt.app.domain.BlockSource
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.BreakStatus
import com.focrypt.app.domain.ForegroundContext
import com.focrypt.app.domain.PackageUsageToday
import com.focrypt.app.domain.PasswordTamperPolicy
import com.focrypt.app.domain.TamperBlockReason
import com.focrypt.app.domain.WebsiteMatcher
import com.focrypt.app.domain.formatMinutesCeil
import com.focrypt.app.ui.BlockedActivity
import java.time.ZonedDateTime

class AppBlockerAccessibilityService : AccessibilityService() {

    private var systemExemptPackages: Set<String> = DEFAULT_EXEMPT_PACKAGES
    private var essentialPackages: Set<String> = emptySet()
    private var lastBlockedPackage: String? = null
    private var lastBlockElapsedMs: Long = 0L

    private var lastSettingsPackage: String? = null
    private var lastSettingsActivityClass: String? = null
    private var lastContentScanElapsedMs: Long = 0L
    private var lastWindowsScanElapsedMs: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastForegroundPackage: String? = null
    private var scheduledBreakRecheck: Runnable? = null
    private var scheduledBoundaryRecheck: Runnable? = null
    private var scheduledUsageRecheck: Runnable? = null

    private val configChangeListener: (BlockerConfig) -> Unit = { updatedConfig ->
        mainHandler.post {
            val app = application as FocryptApp
            DndController.sync(
                context = this,
                config = updatedConfig,
                scheduleEvaluator = app.scheduleEvaluator,
                breakEvaluator = app.breakEvaluator,
            )
            FocryptNotificationListenerService.syncNow()
            scheduleBoundaryTracking(updatedConfig)
            recheckCurrentForeground(resetDebounce = true)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isConnected = true
        activeInstance = this
        systemExemptPackages = InstalledAppsRepository.getSystemExemptPackages(this)
        essentialPackages = InstalledAppsRepository.getEssentialUtilityPackages(this)
        // Warm in-memory config cache right after boot or service bind.
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        app.configRepository.addListener(configChangeListener)
        app.syncRuntimeEnforcement(config)
        scheduleBoundaryTracking(config)
        ServiceWatchdog.cancelNotification(this)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isConnected = false
        if (activeInstance === this) {
            activeInstance = null
        }
        (application as FocryptApp).configRepository.removeListener(configChangeListener)
        cancelScheduledBreakRecheck()
        cancelScheduledBoundaryRecheck()
        cancelScheduledUsageRecheck()
        ServiceWatchdog.checkAndNotify(this, forceUnbound = true)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isConnected = false
        if (activeInstance === this) {
            activeInstance = null
        }
        (application as FocryptApp).configRepository.removeListener(configChangeListener)
        cancelScheduledBreakRecheck()
        cancelScheduledBoundaryRecheck()
        cancelScheduledUsageRecheck()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val eventType = event.eventType
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            return
        }

        val pkg = event.packageName?.toString()
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        val now = ZonedDateTime.now()
        val isGuardedPackage = pkg != null && pkg in GUARDED_TAMPER_PACKAGES
        val guardActive = shouldScanGuardedPackages(app, config, now)
        val isWebsiteScanTarget = pkg != null &&
            pkg in WebsiteMatcher.KNOWN_BROWSER_PACKAGES &&
            hasActiveWebsiteRules(app, config, now)

        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            val shouldScanContent =
                ((isGuardedPackage || hasVisibleGuardedWindow()) && guardActive) || isWebsiteScanTarget
            if (!shouldScanContent) {
                return
            }
            val nowElapsed = SystemClock.elapsedRealtime()
            if (nowElapsed - lastContentScanElapsedMs < CONTENT_SCAN_THROTTLE_MS) {
                return
            }
            lastContentScanElapsedMs = nowElapsed
        }

        if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val nowElapsed = SystemClock.elapsedRealtime()
            if (nowElapsed - lastWindowsScanElapsedMs < WINDOWS_SCAN_THROTTLE_MS) {
                return
            }
            lastWindowsScanElapsedMs = nowElapsed
        }

        val rawClass = event.className?.toString()
        val effectiveClass = if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (pkg != null && pkg != packageName && pkg !in TRANSIENT_UI_PACKAGES) {
                lastForegroundPackage = pkg
            }
            if (isGuardedPackage && !rawClass.isNullOrBlank()) {
                lastSettingsPackage = pkg
                lastSettingsActivityClass = rawClass
            } else if (!isGuardedPackage &&
                pkg != packageName &&
                pkg !in TRANSIENT_UI_PACKAGES &&
                !hasVisibleGuardedWindow()
            ) {
                lastSettingsPackage = null
                lastSettingsActivityClass = null
            }
            rawClass
        } else {
            if (pkg == lastSettingsPackage) lastSettingsActivityClass else null
        }

        val currentUrl = if (isWebsiteScanTarget) {
            extractBrowserUrl(pkg!!)
        } else {
            null
        }
        val context = if (isGuardedPackage && guardActive) {
            buildGuardedContext(pkg!!, effectiveClass, event, currentUrl)
        } else {
            ForegroundContext(
                packageName = pkg,
                className = effectiveClass,
                currentUrl = currentUrl,
            )
        }
        val secondaryGuardedContexts = if (guardActive) {
            buildGuardedContextsForVisibleWindows(excludePackage = if (isGuardedPackage) pkg else null)
        } else {
            emptyList()
        }

        val usageByPackage = queryUsageIfNeeded(app, config, now, forceRefresh = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        val decision = if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            if (secondaryGuardedContexts.isNotEmpty()) {
                app.decisionEngine.evaluateVisibleWindows(
                    primaryContext = context,
                    visiblePackages = emptyList(),
                    config = config,
                    now = now,
                    systemExemptPackages = systemExemptPackages,
                    usageByPackage = usageByPackage,
                    essentialPackages = essentialPackages,
                    isLaunchablePackage = { InstalledAppsRepository.hasLauncherActivity(this, it) },
                    secondaryContexts = secondaryGuardedContexts,
                )
            } else {
                app.decisionEngine.evaluate(
                    context = context,
                    config = config,
                    now = now,
                    systemExemptPackages = systemExemptPackages,
                    usageByPackage = usageByPackage,
                    essentialPackages = essentialPackages,
                    isLaunchablePackage = { InstalledAppsRepository.hasLauncherActivity(this, it) },
                )
            }
        } else {
            val visibleApps = collectVisibleAppPackages()
            if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
                visibleApps.firstOrNull { it != packageName && it !in TRANSIENT_UI_PACKAGES }
                    ?.let { lastForegroundPackage = it }
            }
            app.decisionEngine.evaluateVisibleWindows(
                primaryContext = context,
                visiblePackages = visibleApps,
                config = config,
                now = now,
                systemExemptPackages = systemExemptPackages,
                usageByPackage = usageByPackage,
                essentialPackages = essentialPackages,
                isLaunchablePackage = { InstalledAppsRepository.hasLauncherActivity(this, it) },
                secondaryContexts = secondaryGuardedContexts,
            )
        }

        when (decision) {
            is BlockDecision.Allowed -> {
                if (pkg != null &&
                    pkg != lastBlockedPackage &&
                    decision.reason != AllowReason.SELF_APP &&
                    pkg !in TRANSIENT_UI_PACKAGES
                ) {
                    lastBlockedPackage = null
                }

                if (decision.reason == AllowReason.ON_BREAK) {
                    val onBreakPkg = pkg?.takeIf { it.isNotBlank() } ?: collectVisibleAppPackages().firstOrNull()
                    if (onBreakPkg != null) {
                        scheduleBreakExpiryRecheck(app, onBreakPkg, now)
                    }
                } else if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                    pkg != null &&
                    pkg != packageName &&
                    pkg !in TRANSIENT_UI_PACKAGES
                ) {
                    cancelScheduledBreakRecheck()
                }

                val trackedPkg = pkg?.takeIf { it != packageName && it !in TRANSIENT_UI_PACKAGES }
                if (trackedPkg != null && usageByPackage.isNotEmpty()) {
                    scheduleUsageLimitExpiryRecheck(app, config, trackedPkg, usageByPackage)
                } else if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                    cancelScheduledUsageRecheck()
                }
            }

            is BlockDecision.Blocked -> {
                cancelScheduledBreakRecheck()
                cancelScheduledUsageRecheck()
                if (decision.source == BlockSource.USAGE_LIMIT) {
                    app.syncRuntimeEnforcement(config, now)
                }
                launchBlockedScreen(decision)
            }
        }
    }

    override fun onInterrupt() {
        // No continuous feedback stream to interrupt.
    }

    private fun launchBlockedScreen(decision: BlockDecision.Blocked) {
        val nowElapsed = SystemClock.elapsedRealtime()
        val dedupeKey = if (decision.blockedWebsite != null) {
            "${decision.packageName}:${decision.blockedWebsite}"
        } else {
            decision.packageName
        }
        if (dedupeKey == lastBlockedPackage &&
            nowElapsed - lastBlockElapsedMs < BLOCK_DEBOUNCE_MS
        ) {
            return
        }
        lastBlockedPackage = dedupeKey
        lastBlockElapsedMs = nowElapsed

        val blockIntent = when (decision.source) {
            BlockSource.TAMPER_PROTECTION -> {
                BlockedActivity.createTamperIntent(
                    context = this,
                    blockedPackage = decision.packageName,
                    tamperReasonText = formatTamperReason(decision.tamperReason),
                )
            }

            BlockSource.QUICK_LOCK -> {
                val label = decision.blockedWebsite
                    ?: InstalledAppsRepository.getAppLabel(this, decision.packageName)
                val remainingMs = (decision.quickLockEndsAtEpochMs - System.currentTimeMillis()).coerceAtLeast(0L)
                val summary = getString(
                    R.string.quick_lock_blocked_summary_format,
                    formatMinutesCeil(remainingMs),
                )
                BlockedActivity.createIntent(
                    context = this,
                    blockedPackage = decision.packageName,
                    blockedLabel = label,
                    scheduleSummary = summary,
                    scheduleIds = arrayListOf(),
                )
            }

            BlockSource.USER_SCHEDULE -> {
                val label = decision.blockedWebsite
                    ?: InstalledAppsRepository.getAppLabel(this, decision.packageName)
                val scheduleSummary = decision.activeSchedules.joinToString(", ") { schedule ->
                    schedule.name.ifBlank { schedule.formatRange() }
                }
                val scheduleIds = ArrayList(decision.activeSchedules.map { it.id })
                BlockedActivity.createIntent(
                    context = this,
                    blockedPackage = decision.packageName,
                    blockedLabel = label,
                    scheduleSummary = scheduleSummary,
                    scheduleIds = scheduleIds,
                )
            }

            BlockSource.USAGE_LIMIT -> {
                val label = InstalledAppsRepository.getAppLabel(this, decision.packageName)
                val ruleNames = decision.exceededUsageRules.joinToString(", ") { rule ->
                    rule.name.ifBlank { rule.formatRuleSummary() }
                }
                val summary = getString(R.string.usage_limit_blocked_summary_format, ruleNames)
                BlockedActivity.createIntent(
                    context = this,
                    blockedPackage = decision.packageName,
                    blockedLabel = label,
                    scheduleSummary = summary,
                    scheduleIds = arrayListOf(),
                )
            }
        }

        val collapseToHome = decision.source == BlockSource.TAMPER_PROTECTION || isInMultiWindowMode()
        if (decision.source == BlockSource.TAMPER_PROTECTION &&
            decision.tamperReason == TamperBlockReason.SYSTEM_BYPASS_SETTINGS
        ) {
            // Dismiss the reset dialog or popup menu, collapse split-screen, then show the block screen.
            performGlobalAction(GLOBAL_ACTION_BACK)
            mainHandler.postDelayed(
                {
                    if (isConnected) {
                        performGlobalAction(GLOBAL_ACTION_HOME)
                    }
                },
                50L,
            )
            mainHandler.postDelayed(
                {
                    if (isConnected) {
                        runCatching { startActivity(blockIntent) }
                    }
                },
                DISMISS_BEFORE_BLOCK_DELAY_MS,
            )
            return
        }

        if (collapseToHome) {
            // Collapse Samsung Split Screen & Pop-up View at the WindowManager level first.
            performGlobalAction(GLOBAL_ACTION_HOME)
            mainHandler.postDelayed(
                {
                    if (isConnected) {
                        runCatching { startActivity(blockIntent) }
                    }
                },
                DISMISS_BEFORE_BLOCK_DELAY_MS,
            )
            return
        }

        try {
            startActivity(blockIntent)
        } catch (_: Exception) {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    private fun scheduleBreakExpiryRecheck(app: FocryptApp, pkg: String, now: ZonedDateTime) {
        val config = app.configRepository.getConfig()
        val active = app.scheduleEvaluator.activeSchedules(config.schedules, now)
        val earliestRemainingMs = active
            .asSequence()
            .filter { schedule ->
                when (schedule.blockMode) {
                    BlockMode.BLOCKLIST -> pkg in schedule.blockedPackages
                    BlockMode.ALLOWLIST ->
                        pkg !in schedule.blockedPackages &&
                            !(schedule.allowEssentialApps && pkg in essentialPackages) &&
                            InstalledAppsRepository.hasLauncherActivity(this, pkg)
                }
            }
            .map { schedule ->
                app.breakEvaluator.evaluateScheduleBreak(
                    schedule = schedule,
                    breakState = config.breakStates[schedule.id],
                    now = now,
                )
            }
            .filterIsInstance<BreakStatus.OnBreak>()
            .minOfOrNull { it.remainingMs }
            ?: return

        cancelScheduledBreakRecheck()
        val runnable = Runnable {
            scheduledBreakRecheck = null
            val foregroundPkg = lastForegroundPackage ?: return@Runnable
            val latestConfig = app.configRepository.getConfig()
            val checkNow = ZonedDateTime.now()
            val usage = queryUsageIfNeeded(app, latestConfig, checkNow, forceRefresh = false)
            val decision = app.decisionEngine.evaluate(
                context = ForegroundContext(
                    packageName = foregroundPkg,
                    currentUrl = if (foregroundPkg in WebsiteMatcher.KNOWN_BROWSER_PACKAGES) {
                        extractBrowserUrl(foregroundPkg)
                    } else {
                        null
                    },
                ),
                config = latestConfig,
                now = checkNow,
                systemExemptPackages = systemExemptPackages,
                usageByPackage = usage,
                essentialPackages = essentialPackages,
                isLaunchablePackage = { InstalledAppsRepository.hasLauncherActivity(this@AppBlockerAccessibilityService, it) },
            )
            if (decision is BlockDecision.Blocked) {
                lastBlockedPackage = null
                launchBlockedScreen(decision)
            }
        }
        scheduledBreakRecheck = runnable
        mainHandler.postDelayed(runnable, earliestRemainingMs + BREAK_RECHECK_BUFFER_MS)
    }

    private fun cancelScheduledBreakRecheck() {
        scheduledBreakRecheck?.let { mainHandler.removeCallbacks(it) }
        scheduledBreakRecheck = null
    }

    private fun scheduleUsageLimitExpiryRecheck(
        app: FocryptApp,
        config: BlockerConfig,
        pkg: String,
        usageByPackage: Map<String, PackageUsageToday>,
    ) {
        val remainingMs = app.usageLimitEvaluator.remainingMsForActivePackage(
            rules = config.usageLimits,
            packageName = pkg,
            usageByPackage = usageByPackage,
        ) ?: return
        if (remainingMs > MAX_IN_PROCESS_BOUNDARY_DELAY_MS) return

        cancelScheduledUsageRecheck()
        val runnable = Runnable {
            scheduledUsageRecheck = null
            recheckCurrentForeground(resetDebounce = true)
        }
        scheduledUsageRecheck = runnable
        mainHandler.postDelayed(runnable, remainingMs + BREAK_RECHECK_BUFFER_MS)
    }

    private fun cancelScheduledUsageRecheck() {
        scheduledUsageRecheck?.let { mainHandler.removeCallbacks(it) }
        scheduledUsageRecheck = null
    }

    private fun scheduleBoundaryTracking(config: BlockerConfig) {
        val app = application as FocryptApp
        val now = ZonedDateTime.now()
        ScheduleBoundaryScheduler.scheduleNext(
            context = this,
            config = config,
            scheduleEvaluator = app.scheduleEvaluator,
            now = now,
        )

        cancelScheduledBoundaryRecheck()
        val nextTransition = app.scheduleEvaluator.nextTransitionInstant(
            schedules = config.schedules,
            quickLock = config.quickLock,
            now = now,
            breakStates = config.breakStates,
        ) ?: return
        val delayMs = nextTransition.toInstant().toEpochMilli() - now.toInstant().toEpochMilli()
        if (delayMs in 0L..MAX_IN_PROCESS_BOUNDARY_DELAY_MS) {
            val runnable = Runnable {
                scheduledBoundaryRecheck = null
                val latest = app.configRepository.getConfig()
                app.syncRuntimeEnforcement(latest)
                scheduleBoundaryTracking(latest)
                recheckCurrentForeground(resetDebounce = true)
            }
            scheduledBoundaryRecheck = runnable
            mainHandler.postDelayed(runnable, delayMs + BREAK_RECHECK_BUFFER_MS)
        }
    }

    private fun cancelScheduledBoundaryRecheck() {
        scheduledBoundaryRecheck?.let { mainHandler.removeCallbacks(it) }
        scheduledBoundaryRecheck = null
    }

    private fun recheckCurrentForeground(resetDebounce: Boolean = false) {
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        val visible = collectVisibleAppPackages()
        val primaryPkg = visible.firstOrNull() ?: lastForegroundPackage ?: return
        val now = ZonedDateTime.now()
        val currentUrl = if (primaryPkg in WebsiteMatcher.KNOWN_BROWSER_PACKAGES &&
            hasActiveWebsiteRules(app, config, now)
        ) {
            extractBrowserUrl(primaryPkg)
        } else {
            null
        }
        val usage = queryUsageIfNeeded(app, config, now, forceRefresh = true)
        val secondaryGuardedContexts = if (shouldScanGuardedPackages(app, config, now)) {
            buildGuardedContextsForVisibleWindows()
        } else {
            emptyList()
        }
        val decision = app.decisionEngine.evaluateVisibleWindows(
            primaryContext = ForegroundContext(packageName = primaryPkg, currentUrl = currentUrl),
            visiblePackages = visible,
            config = config,
            now = now,
            systemExemptPackages = systemExemptPackages,
            usageByPackage = usage,
            essentialPackages = essentialPackages,
            isLaunchablePackage = { InstalledAppsRepository.hasLauncherActivity(this, it) },
            secondaryContexts = secondaryGuardedContexts,
        )
        if (decision is BlockDecision.Blocked) {
            if (resetDebounce) {
                lastBlockedPackage = null
            }
            launchBlockedScreen(decision)
        }
    }

    private fun collectVisibleAppPackages(): List<String> {
        val currentWindows = runCatching { windows }.getOrNull() ?: return emptyList()
        val packages = ArrayList<String>(currentWindows.size)
        for (window in currentWindows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val rootPkg = runCatching { window.root?.packageName?.toString() }.getOrNull()
            if (!rootPkg.isNullOrBlank() && rootPkg !in packages) {
                packages.add(rootPkg)
            }
        }
        return packages
    }

    private fun hasVisibleGuardedWindow(): Boolean {
        val currentWindows = runCatching { windows }.getOrNull() ?: return false
        for (window in currentWindows) {
            val rootPkg = runCatching { window.root?.packageName?.toString() }.getOrNull()
            if (rootPkg != null && rootPkg in GUARDED_TAMPER_PACKAGES) {
                return true
            }
        }
        return false
    }

    private fun isInMultiWindowMode(): Boolean {
        val currentWindows = runCatching { windows }.getOrNull() ?: return false
        val metrics = resources.displayMetrics
        val minFullWidth = (metrics.widthPixels * 0.75f).toInt()
        val minFullHeight = (metrics.heightPixels * 0.75f).toInt()
        val distinctPackages = HashSet<String>()
        val bounds = Rect()
        for (window in currentWindows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val rootPkg = runCatching { window.root?.packageName?.toString() }.getOrNull()
            if (!rootPkg.isNullOrBlank() && rootPkg !in TRANSIENT_UI_PACKAGES) {
                distinctPackages.add(rootPkg)
                if (distinctPackages.size >= 2) {
                    return true
                }
            }
            window.getBoundsInScreen(bounds)
            if (bounds.width() in 1 until minFullWidth || bounds.height() in 1 until minFullHeight) {
                return true
            }
        }
        return false
    }

    private fun buildGuardedContextsForVisibleWindows(
        excludePackage: String? = null,
    ): List<ForegroundContext> {
        val currentWindows = runCatching { windows }.getOrNull().orEmpty()
        if (currentWindows.isEmpty()) return emptyList()

        val grouped = LinkedHashMap<String, MutableList<AccessibilityWindowInfo>>()
        for (window in currentWindows) {
            val rootPkg = runCatching { window.root?.packageName?.toString() }.getOrNull() ?: continue
            if (rootPkg !in GUARDED_TAMPER_PACKAGES || rootPkg == excludePackage) continue
            grouped.getOrPut(rootPkg) { ArrayList(2) }.add(window)
        }
        if (grouped.isEmpty()) return emptyList()

        val contexts = ArrayList<ForegroundContext>(grouped.size)
        for ((pkg, pkgWindows) in grouped) {
            val texts = ArrayList<String>(MAX_COLLECTED_TEXTS)
            val seenTexts = HashSet<String>(MAX_COLLECTED_TEXTS)
            var windowTitle: String? = null
            for (window in pkgWindows) {
                val cleanTitle = window.title?.toString()?.trim()
                if (windowTitle == null && !cleanTitle.isNullOrEmpty()) {
                    windowTitle = cleanTitle.take(MAX_TEXT_LENGTH)
                }
                val root = runCatching { window.root }.getOrNull() ?: continue
                collectBoundedNodeTexts(root, texts, seenTexts)
                if (texts.size >= MAX_COLLECTED_TEXTS) break
            }
            contexts.add(
                ForegroundContext(
                    packageName = pkg,
                    className = if (pkg == lastSettingsPackage) lastSettingsActivityClass else null,
                    windowTitle = windowTitle,
                    visibleTexts = texts,
                ),
            )
        }
        return contexts
    }

    private fun buildGuardedContext(
        pkg: String,
        effectiveClass: String?,
        event: AccessibilityEvent,
        currentUrl: String? = null,
    ): ForegroundContext {
        val texts = ArrayList<String>(MAX_COLLECTED_TEXTS)
        val seenTexts = HashSet<String>(MAX_COLLECTED_TEXTS)

        fun addText(raw: CharSequence?) {
            val s = raw?.toString()?.trim()
            if (s.isNullOrEmpty()) return
            val clipped = s.take(MAX_TEXT_LENGTH)
            if (seenTexts.add(clipped) && texts.size < MAX_COLLECTED_TEXTS) {
                texts.add(clipped)
            }
        }

        for (item in event.text) addText(item)

        var windowTitle: String? = null
        fun collectWindow(root: AccessibilityNodeInfo, title: CharSequence?) {
            val cleanTitle = title?.toString()?.trim()
            if (windowTitle == null && !cleanTitle.isNullOrEmpty()) {
                windowTitle = cleanTitle.take(MAX_TEXT_LENGTH)
            }
            collectBoundedNodeTexts(root, texts, seenTexts)
        }

        // Read the active window first, then every other visible window of the same package.
        // A dialog can be a separate window that rootInActiveWindow does not point at.
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        val currentWindows = runCatching { windows }.getOrNull().orEmpty()
        val activeRootPkg = runCatching { activeRoot?.packageName?.toString() }.getOrNull()
        var activeRootProcessed = false
        if (activeRoot != null && (activeRootPkg == null || activeRootPkg == pkg)) {
            val activeTitle = runCatching { activeRoot.window?.title }.getOrNull()
            collectWindow(activeRoot, activeTitle)
            activeRootProcessed = true
        }

        val orderedWindows = currentWindows.sortedByDescending { it.isActive }
        for (window in orderedWindows) {
            // Popup menus are separate windows, so match on package instead of window type.
            val root = runCatching { window.root }.getOrNull() ?: continue
            val rootPkg = runCatching { root.packageName?.toString() }.getOrNull()
            if (rootPkg != pkg) continue
            if (window.isActive && activeRootProcessed) continue
            collectWindow(root, window.title)
            if (texts.size >= MAX_COLLECTED_TEXTS) break
        }

        return ForegroundContext(
            packageName = pkg,
            className = effectiveClass,
            windowTitle = windowTitle,
            visibleTexts = texts,
            currentUrl = currentUrl,
        )
    }

    private fun queryUsageIfNeeded(
        app: FocryptApp,
        config: BlockerConfig,
        now: ZonedDateTime,
        forceRefresh: Boolean,
    ): Map<String, PackageUsageToday> {
        if (config.usageLimits.none { it.enabled && it.hasLimitConfigured }) {
            return emptyMap()
        }
        return app.usageTracker.getTodayUsage(now, forceRefresh = forceRefresh)
    }

    private fun hasActiveWebsiteRules(
        app: FocryptApp,
        config: BlockerConfig,
        now: ZonedDateTime,
    ): Boolean {
        val nowMs = now.toInstant().toEpochMilli()
        val quickLock = config.quickLock
        if (quickLock != null && quickLock.isActive(nowMs) && quickLock.blockedWebsites.isNotEmpty()) {
            return true
        }
        return app.scheduleEvaluator.activeSchedules(config.schedules, now)
            .any { it.blockedWebsites.isNotEmpty() }
    }

    private fun extractBrowserUrl(pkg: String): String? {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val knownIds = WebsiteMatcher.KNOWN_BROWSER_URL_BAR_IDS[pkg].orEmpty()
        for (viewId in knownIds) {
            val nodes = runCatching { root.findAccessibilityNodeInfosByViewId(viewId) }.getOrNull()
                ?: continue
            for (node in nodes) {
                if (node.isFocused) continue
                val text = node.text?.toString()?.trim()
                if (!text.isNullOrEmpty()) return text
            }
        }
        // Fallback: bounded search for an unfocused address-bar node by resource id name.
        val queue = ArrayDeque<AccessibilityNodeInfo>(MAX_NODES_VISITED)
        queue.addLast(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES_VISITED) {
            val node = queue.removeFirst()
            visited++
            val resId = node.viewIdResourceName?.lowercase().orEmpty()
            if (!node.isFocused &&
                ("url" in resId || "location_bar" in resId || "omnibar" in resId || "address" in resId)
            ) {
                val text = node.text?.toString()?.trim()
                if (!text.isNullOrEmpty() && '.' in text && !text.any { it.isWhitespace() }) {
                    return text
                }
            }
            val count = node.childCount
            for (i in 0 until count) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun collectBoundedNodeTexts(
        root: AccessibilityNodeInfo,
        out: MutableList<String>,
        seenTexts: MutableSet<String>,
    ) {
        val queue = ArrayDeque<AccessibilityNodeInfo>(MAX_NODES_VISITED)
        queue.addLast(root)
        var visited = 0
        var addedFromWindow = 0

        while (queue.isNotEmpty() && visited < MAX_NODES_VISITED &&
            out.size < MAX_COLLECTED_TEXTS && addedFromWindow < MAX_TEXTS_PER_WINDOW
        ) {
            val node = queue.removeFirst()
            visited++

            val text = node.text?.toString()?.trim()
            val candidate = if (!text.isNullOrEmpty()) {
                text
            } else {
                node.contentDescription?.toString()?.trim()
            }
            if (!candidate.isNullOrEmpty()) {
                val clipped = candidate.take(MAX_TEXT_LENGTH)
                if (seenTexts.add(clipped) && out.size < MAX_COLLECTED_TEXTS) {
                    out.add(clipped)
                    addedFromWindow++
                }
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = node.getChild(i) ?: continue
                queue.addLast(child)
            }
        }
    }

    private fun formatTamperReason(reason: TamperBlockReason?): String {
        return when (reason) {
            TamperBlockReason.DEVELOPER_OPTIONS -> getString(R.string.tamper_block_developer_options)
            TamperBlockReason.DEVICE_ADMIN -> getString(R.string.tamper_block_device_admin)
            TamperBlockReason.ACCESSIBILITY_SETTINGS -> getString(R.string.tamper_block_accessibility)
            TamperBlockReason.APP_INFO_SELF -> getString(R.string.tamper_block_app_info)
            TamperBlockReason.UNINSTALL_SELF -> getString(R.string.tamper_block_uninstall)
            TamperBlockReason.DATE_AND_TIME -> getString(R.string.tamper_block_date_time)
            TamperBlockReason.LANGUAGE_SETTINGS -> getString(R.string.tamper_block_language)
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS -> getString(R.string.tamper_block_system_bypass)
            TamperBlockReason.APP_STORES -> getString(R.string.tamper_block_app_stores)
            null -> getString(R.string.tamper_block_generic)
        }
    }

    private fun shouldScanGuardedPackages(
        app: FocryptApp,
        config: BlockerConfig,
        now: ZonedDateTime,
    ): Boolean {
        if (config.tamperConfig.isLocked()) return true
        if (!config.tamperConfig.guardDuringActiveLock) return false
        if (config.quickLock?.isActive(now.toInstant().toEpochMilli()) == true) return true
        return app.scheduleEvaluator.activeSchedules(config.schedules, now).any { it.hasBlockingEffect }
    }

    companion object {
        private const val BLOCK_DEBOUNCE_MS = 350L
        private const val BREAK_RECHECK_BUFFER_MS = 150L
        private const val MAX_IN_PROCESS_BOUNDARY_DELAY_MS = 24L * 60L * 60L * 1000L
        private const val DISMISS_BEFORE_BLOCK_DELAY_MS = 100L
        private const val CONTENT_SCAN_THROTTLE_MS = 50L
        private const val WINDOWS_SCAN_THROTTLE_MS = 50L
        private const val MAX_NODES_VISITED = 150
        private const val MAX_COLLECTED_TEXTS = 160
        private const val MAX_TEXTS_PER_WINDOW = 60
        private const val MAX_TEXT_LENGTH = 260

        private val GUARDED_TAMPER_PACKAGES: Set<String> = buildSet {
            add(PasswordTamperPolicy.SETTINGS_PACKAGE)
            addAll(PasswordTamperPolicy.INSTALLER_PACKAGES)
        }

        private val DEFAULT_EXEMPT_PACKAGES = setOf(
            "com.android.systemui",
            "android",
        )

        private val TRANSIENT_UI_PACKAGES = setOf(
            "com.android.systemui",
            "android",
        )

        @Volatile
        var isConnected: Boolean = false
            private set

        @Volatile
        private var activeInstance: AppBlockerAccessibilityService? = null

        fun recheckForegroundNow() {
            val instance = activeInstance ?: return
            instance.mainHandler.post {
                val current = activeInstance ?: return@post
                val app = current.application as FocryptApp
                val config = app.configRepository.getConfig()
                DndController.sync(
                    context = current,
                    config = config,
                    scheduleEvaluator = app.scheduleEvaluator,
                    breakEvaluator = app.breakEvaluator,
                )
                FocryptNotificationListenerService.syncNow()
                current.scheduleBoundaryTracking(config)
                current.recheckCurrentForeground(resetDebounce = true)
            }
        }
    }
}
