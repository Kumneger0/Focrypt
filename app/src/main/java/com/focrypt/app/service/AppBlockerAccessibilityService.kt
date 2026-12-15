package com.focrypt.app.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.admin.DevicePolicyController
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.AllowReason
import com.focrypt.app.domain.BlockDecision
import com.focrypt.app.domain.BlockSource
import com.focrypt.app.domain.BreakStatus
import com.focrypt.app.domain.ForegroundContext
import com.focrypt.app.domain.PasswordTamperPolicy
import com.focrypt.app.domain.TamperBlockReason
import com.focrypt.app.ui.BlockedActivity
import java.time.ZonedDateTime

class AppBlockerAccessibilityService : AccessibilityService() {

    private var systemExemptPackages: Set<String> = DEFAULT_EXEMPT_PACKAGES
    private var lastBlockedPackage: String? = null
    private var lastBlockElapsedMs: Long = 0L

    private var lastSettingsPackage: String? = null
    private var lastSettingsActivityClass: String? = null
    private var lastContentScanElapsedMs: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastForegroundPackage: String? = null
    private var scheduledBreakRecheck: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        isConnected = true
        systemExemptPackages = buildExemptPackages()
        // Warm in-memory config cache right after boot or service bind.
        val config = (application as FocryptApp).configRepository.getConfig()
        DevicePolicyController.syncDeviceOwnerRestrictions(this, config.tamperConfig)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isConnected = false
        cancelScheduledBreakRecheck()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isConnected = false
        cancelScheduledBreakRecheck()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val eventType = event.eventType
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }

        val pkg = event.packageName?.toString()
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        val isGuardedPackage = pkg != null && pkg in GUARDED_TAMPER_PACKAGES

        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            if (!isGuardedPackage || !config.tamperConfig.isLocked(System.currentTimeMillis())) {
                return
            }
            val nowElapsed = SystemClock.elapsedRealtime()
            if (nowElapsed - lastContentScanElapsedMs < CONTENT_SCAN_THROTTLE_MS) {
                return
            }
            lastContentScanElapsedMs = nowElapsed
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

        val context = if (isGuardedPackage && config.tamperConfig.isLocked(System.currentTimeMillis())) {
            buildGuardedContext(pkg!!, effectiveClass, event)
        } else {
            ForegroundContext(packageName = pkg, className = effectiveClass)
        }

        val now = ZonedDateTime.now()
        val decision = app.decisionEngine.evaluate(
            context = context,
            config = config,
            now = now,
            systemExemptPackages = systemExemptPackages,
        )

        when (decision) {
            is BlockDecision.Allowed -> {
                if (pkg != null &&
                    pkg != lastBlockedPackage &&
                    decision.reason != AllowReason.SELF_APP &&
                    pkg !in TRANSIENT_UI_PACKAGES
                ) {
                    lastBlockedPackage = null
                }

                if (decision.reason == AllowReason.ON_BREAK && pkg != null) {
                    scheduleBreakExpiryRecheck(app, pkg, now)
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

        val blockIntent = if (decision.source == BlockSource.TAMPER_PROTECTION) {
            BlockedActivity.createTamperIntent(
                context = this,
                blockedPackage = decision.packageName,
                tamperReasonText = formatTamperReason(decision.tamperReason),
            )
        } else {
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
            .filter { pkg in it.blockedPackages }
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
            null -> getString(R.string.tamper_block_generic)
        }
    }

    private fun buildExemptPackages(): Set<String> {
        val exempt = LinkedHashSet<String>(DEFAULT_EXEMPT_PACKAGES)
        exempt.addAll(InstalledAppsRepository.getDefaultLauncherPackages(this))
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
        private const val CONTENT_SCAN_THROTTLE_MS = 150L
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
    }
}
