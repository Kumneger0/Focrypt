package com.focrypt.app.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.admin.DevicePolicyController
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.AllowReason
import com.focrypt.app.domain.BlockDecision
import com.focrypt.app.domain.BlockMode
import com.focrypt.app.domain.BlockSource
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.BreakStatus
import com.focrypt.app.domain.ForegroundContext
import com.focrypt.app.domain.PasswordTamperPolicy
import com.focrypt.app.domain.TamperBlockReason
import com.focrypt.app.domain.formatMinutesCeil
import com.focrypt.app.ui.BlockedActivity
import java.time.ZonedDateTime

class AppBlockerAccessibilityService : AccessibilityService() {

    private var systemExemptPackages: Set<String> = DEFAULT_EXEMPT_PACKAGES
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

    private val configChangeListener: (BlockerConfig) -> Unit = { updatedConfig ->
        mainHandler.post {
            scheduleBoundaryTracking(updatedConfig)
            recheckCurrentForeground(resetDebounce = true)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isConnected = true
        activeInstance = this
        systemExemptPackages = buildExemptPackages()
        // Warm in-memory config cache right after boot or service bind.
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        app.configRepository.addListener(configChangeListener)
        DevicePolicyController.syncDeviceOwnerRestrictions(this, config.tamperConfig)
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

        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            if (!isGuardedPackage || !guardActive) {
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
            } else if (!isGuardedPackage && pkg != packageName && pkg !in TRANSIENT_UI_PACKAGES) {
                lastSettingsPackage = null
                lastSettingsActivityClass = null
            }
            rawClass
        } else {
            if (pkg == lastSettingsPackage) lastSettingsActivityClass else null
        }

        val context = if (isGuardedPackage && guardActive) {
            buildGuardedContext(pkg!!, effectiveClass, event)
        } else {
            ForegroundContext(packageName = pkg, className = effectiveClass)
        }

        val decision = if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            app.decisionEngine.evaluate(
                context = context,
                config = config,
                now = now,
                systemExemptPackages = systemExemptPackages,
            )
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
            }

            is BlockDecision.Blocked -> {
                cancelScheduledBreakRecheck()
                launchBlockedScreen(decision)
            }
        }
    }

    override fun onInterrupt() {
        // No continuous feedback stream to interrupt.
    }

    private fun launchBlockedScreen(decision: BlockDecision.Blocked) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (decision.packageName == lastBlockedPackage &&
            nowElapsed - lastBlockElapsedMs < BLOCK_DEBOUNCE_MS
        ) {
            return
        }
        lastBlockedPackage = decision.packageName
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
                val label = InstalledAppsRepository.getAppLabel(this, decision.packageName)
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
                val label = InstalledAppsRepository.getAppLabel(this, decision.packageName)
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
                    BlockMode.ALLOWLIST -> pkg !in schedule.blockedPackages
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
            val decision = app.decisionEngine.evaluate(
                context = ForegroundContext(packageName = foregroundPkg),
                config = latestConfig,
                now = ZonedDateTime.now(),
                systemExemptPackages = systemExemptPackages,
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
        val nextStart = app.scheduleEvaluator.nextBoundaryInstant(config.schedules, now) ?: return
        val delayMs = nextStart.toInstant().toEpochMilli() - now.toInstant().toEpochMilli()
        if (delayMs in 0L..MAX_IN_PROCESS_BOUNDARY_DELAY_MS) {
            val runnable = Runnable {
                scheduledBoundaryRecheck = null
                val latest = app.configRepository.getConfig()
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
        val decision = app.decisionEngine.evaluateVisibleWindows(
            primaryContext = ForegroundContext(packageName = primaryPkg),
            visiblePackages = visible,
            config = config,
            now = ZonedDateTime.now(),
            systemExemptPackages = systemExemptPackages,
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

    private fun buildGuardedContext(
        pkg: String,
        effectiveClass: String?,
        event: AccessibilityEvent,
    ): ForegroundContext {
        val texts = ArrayList<String>(MAX_COLLECTED_TEXTS)
        for (item in event.text) {
            val s = item?.toString()?.trim()
            if (!s.isNullOrEmpty() && texts.size < MAX_COLLECTED_TEXTS) {
                texts.add(s.take(MAX_TEXT_LENGTH))
            }
        }

        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        }
        val windowTitle = try {
            root?.window?.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }

        if (root != null) {
            collectBoundedNodeTexts(root, texts)
        }

        return ForegroundContext(
            packageName = pkg,
            className = effectiveClass,
            windowTitle = windowTitle,
            visibleTexts = texts,
        )
    }

    private fun collectBoundedNodeTexts(root: AccessibilityNodeInfo, out: MutableList<String>) {
        val queue = ArrayDeque<AccessibilityNodeInfo>(MAX_NODES_VISITED)
        queue.addLast(root)
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_NODES_VISITED && out.size < MAX_COLLECTED_TEXTS) {
            val node = queue.removeFirst()
            visited++

            val text = node.text?.toString()?.trim()
            if (!text.isNullOrEmpty()) {
                out.add(text.take(MAX_TEXT_LENGTH))
            } else {
                val desc = node.contentDescription?.toString()?.trim()
                if (!desc.isNullOrEmpty() && out.size < MAX_COLLECTED_TEXTS) {
                    out.add(desc.take(MAX_TEXT_LENGTH))
                }
            }

            if (out.size >= MAX_COLLECTED_TEXTS) break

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

    private fun buildExemptPackages(): Set<String> {
        val exempt = LinkedHashSet<String>(DEFAULT_EXEMPT_PACKAGES)
        exempt.addAll(InstalledAppsRepository.getDefaultLauncherPackages(this))
        exempt.addAll(InstalledAppsRepository.getDialerAndEmergencyPackages(this))
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (imm != null) {
            for (ime in imm.inputMethodList) {
                if (!ime.packageName.isNullOrBlank()) {
                    exempt.add(ime.packageName)
                }
            }
        }
        return exempt.toSet()
    }

    companion object {
        private const val BLOCK_DEBOUNCE_MS = 350L
        private const val BREAK_RECHECK_BUFFER_MS = 150L
        private const val MAX_IN_PROCESS_BOUNDARY_DELAY_MS = 24L * 60L * 60L * 1000L
        private const val CONTENT_SCAN_THROTTLE_MS = 150L
        private const val WINDOWS_SCAN_THROTTLE_MS = 150L
        private const val MAX_NODES_VISITED = 40
        private const val MAX_COLLECTED_TEXTS = 25
        private const val MAX_TEXT_LENGTH = 80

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
                val config = (current.application as FocryptApp).configRepository.getConfig()
                current.scheduleBoundaryTracking(config)
                current.recheckCurrentForeground(resetDebounce = true)
            }
        }
    }
}
