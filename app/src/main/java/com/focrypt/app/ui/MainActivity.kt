package com.focrypt.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.admin.DevicePolicyController
import com.focrypt.app.admin.SystemSecurityStatusHelper
import com.focrypt.app.domain.BlockMode
import com.focrypt.app.domain.BlockSchedule
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.BreakStatus
import com.focrypt.app.domain.ScheduleChangePolicy
import com.focrypt.app.domain.ScheduleLockState
import com.focrypt.app.domain.ScheduleTighteningChecker
import com.focrypt.app.domain.UsageLimitRule
import com.focrypt.app.domain.UsageRuleStatus
import com.focrypt.app.domain.formatMinutesCeil
import com.focrypt.app.service.AccessibilityStatusHelper
import java.time.ZonedDateTime

class MainActivity : AppCompatActivity() {

    private lateinit var statusCard: LinearLayout
    private lateinit var statusTitle: TextView
    private lateinit var statusBody: TextView
    private lateinit var statusActions: LinearLayout
    private lateinit var btnEnableAccessibility: Button
    private lateinit var btnAppInfo: Button
    private lateinit var breakActions: LinearLayout
    private lateinit var btnEndBreakMain: Button
    private lateinit var homeUsbWarningBanner: LinearLayout
    private lateinit var quickLockStatusText: TextView
    private lateinit var btnStartQuickLock: Button
    private lateinit var btnStopQuickLock: Button
    private lateinit var headerStatusDot: View
    private lateinit var headerStatusSummary: TextView
    private lateinit var schedulesCountText: TextView

    private lateinit var btnAddSchedule: Button
    private lateinit var schedulesEmptyCard: LinearLayout
    private lateinit var schedulesRecyclerView: RecyclerView
    private lateinit var scheduleAdapter: ScheduleAdapter

    private lateinit var btnAddUsageLimit: Button
    private lateinit var usageAccessWarningBanner: LinearLayout
    private lateinit var usageLimitsEmptyText: TextView
    private lateinit var usageLimitsRecyclerView: RecyclerView
    private lateinit var usageLimitAdapter: UsageLimitAdapter

    private var accessibilityManager: AccessibilityManager? = null
    private val accessibilityStateListener = AccessibilityManager.AccessibilityStateChangeListener {
        renderState()
    }
    private val configListener: (BlockerConfig) -> Unit = {
        runOnUiThread { renderState() }
    }
    private val uiHandler = Handler(Looper.getMainLooper())
    private val refreshTicker = object : Runnable {
        override fun run() {
            renderState()
            uiHandler.postDelayed(this, UI_REFRESH_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        InsetsHelper.applySystemBarPadding(findViewById(R.id.mainRoot))

        statusCard = findViewById(R.id.statusCard)
        statusTitle = findViewById(R.id.statusTitle)
        statusBody = findViewById(R.id.statusBody)
        statusActions = findViewById(R.id.statusActions)
        btnEnableAccessibility = findViewById(R.id.btnEnableAccessibility)
        btnAppInfo = findViewById(R.id.btnAppInfo)
        breakActions = findViewById(R.id.breakActions)
        btnEndBreakMain = findViewById(R.id.btnEndBreakMain)
        homeUsbWarningBanner = findViewById(R.id.homeUsbWarningBanner)
        quickLockStatusText = findViewById(R.id.quickLockStatusText)
        btnStartQuickLock = findViewById(R.id.btnStartQuickLock)
        btnStopQuickLock = findViewById(R.id.btnStopQuickLock)
        headerStatusDot = findViewById(R.id.headerStatusDot)
        headerStatusSummary = findViewById(R.id.headerStatusSummary)
        schedulesCountText = findViewById(R.id.schedulesCountText)

        btnAddSchedule = findViewById(R.id.btnAddSchedule)
        schedulesEmptyCard = findViewById(R.id.schedulesEmptyCard)
        schedulesRecyclerView = findViewById(R.id.schedulesRecyclerView)

        btnAddUsageLimit = findViewById(R.id.btnAddUsageLimit)
        usageAccessWarningBanner = findViewById(R.id.usageAccessWarningBanner)
        usageLimitsEmptyText = findViewById(R.id.usageLimitsEmptyText)
        usageLimitsRecyclerView = findViewById(R.id.usageLimitsRecyclerView)

        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        homeUsbWarningBanner.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        registerPasscodeResultListeners()

        scheduleAdapter = ScheduleAdapter(
            onClick = { schedule ->
                openScheduleEditor(schedule)
            },
            onToggleEnabled = { schedule, enabled ->
                val app = application as FocryptApp
                val config = app.configRepository.getConfig()
                val now = ZonedDateTime.now()
                when (val policy = ScheduleTighteningChecker.evaluateTogglePolicy(
                    config = config,
                    schedule = schedule,
                    targetEnabled = enabled,
                    now = now,
                    evaluator = app.scheduleEvaluator,
                )) {
                    ScheduleChangePolicy.Allowed -> {
                        app.configRepository.setScheduleEnabled(schedule.id, enabled)
                    }

                    is ScheduleChangePolicy.BlockedByScheduleLock -> {
                        renderState()
                        showScheduleLockToast(policy.lockState, config.preStartLockMinutes)
                    }

                    ScheduleChangePolicy.RequiresPasscode -> {
                        val payload = Bundle().apply {
                            putString(EXTRA_SCHEDULE_ID, schedule.id)
                            putBoolean(EXTRA_ENABLED, enabled)
                        }
                        val immediate = runWithPasscodeGuard(
                            requestKey = REQ_TOGGLE_SCHEDULE,
                            subtitleRes = R.string.tamper_verify_toggle_schedule,
                            payload = payload,
                        ) {
                            app.configRepository.setScheduleEnabled(schedule.id, enabled)
                        }
                        if (!immediate) {
                            renderState()
                        }
                    }
                }
            },
            onStartBreak = { schedule, durationMinutes ->
                (application as FocryptApp).configRepository
                    .startBreak(listOf(schedule.id), durationMinutes)
            },
            onEndBreak = { schedule ->
                (application as FocryptApp).configRepository
                    .endBreak(schedule.id)
            },
        )
        schedulesRecyclerView.layoutManager = LinearLayoutManager(this)
        schedulesRecyclerView.adapter = scheduleAdapter

        usageLimitAdapter = UsageLimitAdapter(
            onClick = { rule ->
                openUsageLimitEditor(rule)
            },
            onToggleEnabled = { rule, enabled ->
                val app = application as FocryptApp
                val config = app.configRepository.getConfig()
                val usage = app.usageTracker.getTodayUsage(ZonedDateTime.now(), forceRefresh = true)
                val reached = app.usageLimitEvaluator.evaluateRule(rule, usage).isLimitReached
                when (ScheduleTighteningChecker.evaluateUsageRuleTogglePolicy(
                    config = config,
                    rule = rule,
                    targetEnabled = enabled,
                    isLimitReachedToday = reached,
                )) {
                    ScheduleChangePolicy.Allowed -> {
                        app.configRepository.setUsageLimitEnabled(rule.id, enabled)
                    }

                    is ScheduleChangePolicy.BlockedByScheduleLock -> {
                        renderState()
                        Toast.makeText(this, R.string.usage_limit_toggle_locked, Toast.LENGTH_LONG).show()
                    }

                    ScheduleChangePolicy.RequiresPasscode -> {
                        val payload = Bundle().apply {
                            putString(EXTRA_USAGE_RULE_ID, rule.id)
                            putBoolean(EXTRA_ENABLED, enabled)
                        }
                        val immediate = runWithPasscodeGuard(
                            requestKey = REQ_TOGGLE_USAGE_LIMIT,
                            subtitleRes = R.string.tamper_verify_toggle_usage_limit,
                            payload = payload,
                        ) {
                            app.configRepository.setUsageLimitEnabled(rule.id, enabled)
                        }
                        if (!immediate) {
                            renderState()
                        }
                    }
                }
            },
        )
        usageLimitsRecyclerView.layoutManager = LinearLayoutManager(this)
        usageLimitsRecyclerView.adapter = usageLimitAdapter

        usageAccessWarningBanner.setOnClickListener {
            runCatching {
                startActivity(SystemSecurityStatusHelper.createUsageAccessSettingsIntent())
            }
        }

        btnAddUsageLimit.setOnClickListener {
            openUsageLimitEditor(null)
        }

        btnEnableAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnAppInfo.setOnClickListener {
            startActivity(SystemSecurityStatusHelper.createAppInfoIntent(this))
        }

        btnEndBreakMain.setOnClickListener {
            (application as FocryptApp).configRepository.endAllActiveBreaks()
        }

        btnStartQuickLock.setOnClickListener {
            if (supportFragmentManager.findFragmentByTag(QuickLockDialog.TAG) == null) {
                QuickLockDialog.newInstance()
                    .show(supportFragmentManager, QuickLockDialog.TAG)
            }
        }

        btnStopQuickLock.setOnClickListener {
            val config = (application as FocryptApp).configRepository.getConfig()
            when (ScheduleTighteningChecker.evaluateStopQuickLockPolicy(config)) {
                ScheduleChangePolicy.RequiresPasscode -> {
                    runWithPasscodeGuard(
                        requestKey = REQ_STOP_QUICK_LOCK,
                        subtitleRes = R.string.tamper_verify_stop_quick_lock,
                        isDestructive = true,
                    ) {
                        (application as FocryptApp).configRepository.stopQuickLock()
                    }
                }

                else -> {
                    renderState()
                }
            }
        }

        btnAddSchedule.setOnClickListener {
            openScheduleEditor(null)
        }

        accessibilityManager = getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }

    override fun onStart() {
        super.onStart()
        val app = application as FocryptApp
        app.configRepository.addListener(configListener)
        accessibilityManager?.addAccessibilityStateChangeListener(accessibilityStateListener)
        if (DevicePolicyController.isDeviceOwnerActive(this)) {
            app.syncRuntimeEnforcement()
        }
        renderState()
        uiHandler.removeCallbacks(refreshTicker)
        uiHandler.postDelayed(refreshTicker, UI_REFRESH_INTERVAL_MS)
    }

    override fun onResume() {
        super.onResume()
        renderState()
    }

    override fun onStop() {
        uiHandler.removeCallbacks(refreshTicker)
        (application as FocryptApp).configRepository.removeListener(configListener)
        accessibilityManager?.removeAccessibilityStateChangeListener(accessibilityStateListener)
        super.onStop()
    }

    private fun registerPasscodeResultListeners() {
        supportFragmentManager.setFragmentResultListener(REQ_TOGGLE_SCHEDULE, this) { _, result ->
            val id = result.getString(EXTRA_SCHEDULE_ID) ?: return@setFragmentResultListener
            val enabled = result.getBoolean(EXTRA_ENABLED, true)
            (application as FocryptApp).configRepository.setScheduleEnabled(id, enabled)
        }
        supportFragmentManager.setFragmentResultListener(REQ_TOGGLE_USAGE_LIMIT, this) { _, result ->
            val id = result.getString(EXTRA_USAGE_RULE_ID) ?: return@setFragmentResultListener
            val enabled = result.getBoolean(EXTRA_ENABLED, true)
            (application as FocryptApp).configRepository.setUsageLimitEnabled(id, enabled)
        }
        supportFragmentManager.setFragmentResultListener(REQ_STOP_QUICK_LOCK, this) { _, _ ->
            (application as FocryptApp).configRepository.stopQuickLock()
        }
    }

    private fun openScheduleEditor(schedule: BlockSchedule?) {
        if (supportFragmentManager.findFragmentByTag(ScheduleEditorDialog.TAG) == null) {
            ScheduleEditorDialog.newInstance(schedule)
                .show(supportFragmentManager, ScheduleEditorDialog.TAG)
        }
    }

    private fun openUsageLimitEditor(rule: UsageLimitRule?) {
        if (supportFragmentManager.findFragmentByTag(UsageLimitEditorDialog.TAG) == null) {
            UsageLimitEditorDialog.newInstance(rule)
                .show(supportFragmentManager, UsageLimitEditorDialog.TAG)
        }
    }

    private fun showScheduleLockToast(lockState: ScheduleLockState, preStartLockMinutes: Int) {
        val message = when (lockState) {
            ScheduleLockState.Active -> getString(R.string.schedule_lock_toggle_active)
            is ScheduleLockState.StartingSoon -> getString(
                R.string.schedule_lock_toggle_soon_format,
                formatMinutesCeil(lockState.remainingMs),
                preStartLockMinutes,
            )
            ScheduleLockState.Unlocked -> return
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun runWithPasscodeGuard(
        requestKey: String,
        subtitleRes: Int,
        payload: Bundle = Bundle(),
        isDestructive: Boolean = false,
        action: () -> Unit,
    ): Boolean {
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        val editable = app.decisionEngine.canModifyConfiguration(config, ZonedDateTime.now()) ||
            app.passcodeSession.isUnlocked(config.tamperConfig)
        if (editable) {
            action()
            return true
        }
        if (supportFragmentManager.findFragmentByTag(PasscodeVerifyDialog.TAG) == null) {
            PasscodeVerifyDialog.newInstance(
                requestKey = requestKey,
                subtitle = getString(subtitleRes),
                confirmLabel = if (isDestructive) getString(R.string.btn_stop_quick_lock) else getString(R.string.btn_continue),
                isDestructive = isDestructive,
                payload = payload,
            ).show(supportFragmentManager, PasscodeVerifyDialog.TAG)
        }
        return false
    }

    private fun renderState() {
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        val now = ZonedDateTime.now()
        val activeSchedules = app.scheduleEvaluator.activeSchedules(config.schedules, now)
        val activeIds = activeSchedules.mapTo(HashSet()) { it.id }

        val breakStatuses = LinkedHashMap<String, BreakStatus>(config.schedules.size)
        val lockStates = LinkedHashMap<String, ScheduleLockState>(config.schedules.size)
        for (schedule in config.schedules) {
            breakStatuses[schedule.id] = app.breakEvaluator.evaluateScheduleBreak(
                schedule = schedule,
                breakState = config.breakStates[schedule.id],
                now = now,
            )
            lockStates[schedule.id] = ScheduleTighteningChecker.evaluateLockState(
                schedule = schedule,
                now = now,
                evaluator = app.scheduleEvaluator,
                preStartLockMinutes = config.preStartLockMinutes,
            )
        }

        val serviceEnabled = AccessibilityStatusHelper.isServiceEnabled(this)
        val serviceRunning = AccessibilityStatusHelper.isServiceRunning()

        renderStatusCard(
            config = config,
            serviceEnabled = serviceEnabled,
            serviceRunning = serviceRunning,
            activeSchedules = activeSchedules,
            breakStatuses = breakStatuses,
        )

        val showUsbBanner = config.tamperConfig.isConfigured() &&
            config.tamperConfig.blockDeveloperOptions &&
            SystemSecurityStatusHelper.isUsbDebuggingEnabled(this)
        homeUsbWarningBanner.visibility = if (showUsbBanner) View.VISIBLE else View.GONE

        renderQuickLockCard(config)

        schedulesCountText.text = when (config.schedules.size) {
            0 -> ""
            1 -> "1 configured"
            else -> "${config.schedules.size} configured"
        }

        if (config.schedules.isEmpty()) {
            schedulesEmptyCard.visibility = View.VISIBLE
            schedulesRecyclerView.visibility = View.GONE
        } else {
            schedulesEmptyCard.visibility = View.GONE
            schedulesRecyclerView.visibility = View.VISIBLE
            scheduleAdapter.submitList(config.schedules, activeIds, breakStatuses, lockStates)
        }

        val hasEnabledUsageLimits = config.usageLimits.any { it.enabled && it.hasLimitConfigured }
        val hasUsageAccess = SystemSecurityStatusHelper.hasUsageStatsPermission(this)
        usageAccessWarningBanner.visibility = if (hasEnabledUsageLimits && !hasUsageAccess) {
            View.VISIBLE
        } else {
            View.GONE
        }

        if (config.usageLimits.isEmpty()) {
            usageLimitsEmptyText.visibility = View.VISIBLE
            usageLimitsRecyclerView.visibility = View.GONE
        } else {
            usageLimitsEmptyText.visibility = View.GONE
            usageLimitsRecyclerView.visibility = View.VISIBLE
            val usageByPackage = if (hasUsageAccess) {
                app.usageTracker.getTodayUsage(now)
            } else {
                emptyMap()
            }
            val usageStatuses = LinkedHashMap<String, UsageRuleStatus>(config.usageLimits.size)
            for (rule in config.usageLimits) {
                usageStatuses[rule.id] = app.usageLimitEvaluator.evaluateRule(rule, usageByPackage)
            }
            usageLimitAdapter.submitList(config.usageLimits, usageStatuses)
        }
    }

    private fun renderStatusCard(
        config: BlockerConfig,
        serviceEnabled: Boolean,
        serviceRunning: Boolean,
        activeSchedules: List<BlockSchedule>,
        breakStatuses: Map<String, BreakStatus>,
    ) {
        breakActions.visibility = View.GONE
        btnEndBreakMain.visibility = View.GONE
        statusCard.visibility = View.VISIBLE
        setHeaderStatus(getString(R.string.app_subtitle), R.color.text_muted)
        val readySchedules = config.schedules.filter { schedule ->
            schedule.enabled && schedule.hasBlockingEffect
        }
        val activeWithApps = activeSchedules.filter { schedule ->
            schedule.hasBlockingEffect
        }
        val nowMs = System.currentTimeMillis()
        val activeQuickLock = config.quickLock?.takeIf { it.isActive(nowMs) }

        when {
            !serviceEnabled -> {
                applyStatusStyle(
                    bgRes = R.color.status_disabled_bg,
                    borderRes = R.color.status_disabled_border,
                    textRes = R.color.status_disabled_text,
                )
                statusTitle.setText(R.string.status_disabled_title)
                setHeaderStatus("Protection off — Accessibility disabled", R.color.danger_text)
                statusBody.setText(R.string.status_disabled_body)
                statusActions.visibility = View.VISIBLE
            }

            !serviceRunning -> {
                applyStatusStyle(
                    bgRes = R.color.status_setup_bg,
                    borderRes = R.color.status_setup_border,
                    textRes = R.color.status_setup_text,
                )
                statusTitle.setText(R.string.status_connecting_title)
                setHeaderStatus("Waiting for service", R.color.status_setup_text)
                statusBody.setText(R.string.status_connecting_body)
                statusActions.visibility = View.VISIBLE
            }

            readySchedules.isEmpty() && activeQuickLock == null -> {
                applyStatusStyle(
                    bgRes = R.color.status_setup_bg,
                    borderRes = R.color.status_setup_border,
                    textRes = R.color.status_setup_text,
                )
                statusTitle.setText(R.string.status_setup_title)
                setHeaderStatus("Setup needed", R.color.status_setup_text)
                statusBody.text = if (config.schedules.isEmpty()) {
                    "Add a schedule or start Quick Focus Lock to begin blocking."
                } else {
                    "Enable a schedule and select apps inside it to begin blocking."
                }
                statusActions.visibility = View.GONE
            }

            activeWithApps.isNotEmpty() || activeQuickLock != null -> {
                statusActions.visibility = View.GONE
                val enforcing = activeWithApps.filterNot { breakStatuses[it.id] is BreakStatus.OnBreak }
                val onBreakSchedules = activeWithApps.filter { breakStatuses[it.id] is BreakStatus.OnBreak }

                if (enforcing.isEmpty() && activeQuickLock == null) {
                    val minRemainingMs = onBreakSchedules
                        .mapNotNull { (breakStatuses[it.id] as? BreakStatus.OnBreak)?.remainingMs }
                        .minOrNull() ?: 0L
                    applyStatusStyle(
                        bgRes = R.color.status_armed_bg,
                        borderRes = R.color.status_armed_border,
                        textRes = R.color.status_armed_text,
                    )
                    statusTitle.setText(R.string.status_on_break_title)
                    setHeaderStatus("On break", R.color.status_armed_text)
                    statusBody.text = getString(
                        R.string.status_on_break_body_format,
                        formatMinutesCeil(minRemainingMs),
                    )
                    breakActions.visibility = View.VISIBLE
                    btnEndBreakMain.visibility = View.VISIBLE
                    return
                }

                applyStatusStyle(
                    bgRes = R.color.status_active_bg,
                    borderRes = R.color.status_active_border,
                    textRes = R.color.status_active_text,
                )
                statusTitle.setText(R.string.status_active_title)
                statusCard.visibility = View.GONE
                val hasAllowlistSource = enforcing.any { it.blockMode == BlockMode.ALLOWLIST } ||
                    activeQuickLock?.blockMode == BlockMode.ALLOWLIST
                val sources = ArrayList<String>(enforcing.size + 1)
                if (activeQuickLock != null) {
                    sources.add(getString(R.string.quick_lock_title))
                }
                for (sched in enforcing) {
                    sources.add(sched.name.ifBlank { getString(R.string.editor_default_name) })
                }
                val base = if (hasAllowlistSource) {
                    setHeaderStatus("Protected · Allowlist active", R.color.status_active_text)
                    "Allowlist active under: ${sources.joinToString(", ")}."
                } else {
                    val blockedSet = enforcing.flatMapTo(HashSet()) { it.blockedPackages }
                    activeQuickLock?.let { blockedSet.addAll(it.blockedPackages) }
                    val blockedAppsCount = blockedSet.size
                    val appWord = if (blockedAppsCount == 1) "app" else "apps"
                    setHeaderStatus("Protected · $blockedAppsCount $appWord blocked", R.color.status_active_text)
                    "Blocking $blockedAppsCount $appWord under: ${sources.joinToString(", ")}."
                }
                statusBody.text = if (onBreakSchedules.isNotEmpty()) {
                    "$base (${onBreakSchedules.size} other schedule on break.)"
                } else {
                    base
                }
            }

            else -> {
                applyStatusStyle(
                    bgRes = R.color.status_armed_bg,
                    borderRes = R.color.status_armed_border,
                    textRes = R.color.status_armed_text,
                )
                statusTitle.setText(R.string.status_armed_title)
                statusCard.visibility = View.GONE
                setHeaderStatus("Protection armed", R.color.status_active_text)
                val totalUniqueApps = readySchedules.flatMapTo(HashSet()) { it.blockedPackages }.size
                val appWord = if (totalUniqueApps == 1) "app" else "apps"
                val schedWord = if (readySchedules.size == 1) "schedule" else "schedules"
                statusBody.text = "Watching $totalUniqueApps $appWord across ${readySchedules.size} enabled $schedWord. No schedule is active right now."
                statusActions.visibility = View.GONE
            }
        }
    }

    private fun setHeaderStatus(text: String, colorRes: Int) {
        headerStatusSummary.text = text
        val color = ContextCompat.getColor(this, colorRes)
        headerStatusSummary.setTextColor(color)
        headerStatusDot.backgroundTintList = android.content.res.ColorStateList.valueOf(color)
    }

    private fun renderQuickLockCard(config: BlockerConfig) {
        val nowMs = System.currentTimeMillis()
        val activeQuickLock = config.quickLock?.takeIf { it.isActive(nowMs) }
        if (activeQuickLock != null) {
            val remainingText = formatMinutesCeil(activeQuickLock.remainingMs(nowMs))
            quickLockStatusText.text = if (
                activeQuickLock.blockMode == BlockMode.ALLOWLIST &&
                activeQuickLock.blockedPackages.isEmpty()
            ) {
                getString(R.string.quick_lock_active_allowlist_all_format, remainingText)
            } else {
                val modeLabel = when (activeQuickLock.blockMode) {
                    BlockMode.BLOCKLIST -> getString(R.string.quick_lock_mode_block)
                    BlockMode.ALLOWLIST -> getString(R.string.quick_lock_mode_allow)
                }
                val targetCount = activeQuickLock.blockedPackages.size + activeQuickLock.blockedWebsites.size
                getString(
                    R.string.quick_lock_active_format_with_mode,
                    modeLabel,
                    targetCount,
                    remainingText,
                )
            }
            quickLockStatusText.setTextColor(ContextCompat.getColor(this, R.color.status_active_text))
            btnStartQuickLock.visibility = View.VISIBLE
            btnStartQuickLock.setText(R.string.btn_tighten_quick_lock)
            btnStopQuickLock.visibility = if (config.tamperConfig.isLocked()) View.VISIBLE else View.GONE
        } else {
            quickLockStatusText.setText(R.string.quick_lock_idle)
            quickLockStatusText.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
            btnStartQuickLock.visibility = View.VISIBLE
            btnStartQuickLock.setText(R.string.btn_start_quick_lock)
            btnStopQuickLock.visibility = View.GONE
        }
    }

    private fun applyStatusStyle(bgRes: Int, borderRes: Int, textRes: Int) {
        val density = resources.displayMetrics.density
        val shape = GradientDrawable().apply {
            this.shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f * density
            setColor(ContextCompat.getColor(this@MainActivity, bgRes))
            setStroke((1 * density).toInt().coerceAtLeast(1), ContextCompat.getColor(this@MainActivity, borderRes))
        }
        statusCard.background = shape
        val textColor = ContextCompat.getColor(this, textRes)
        statusTitle.setTextColor(textColor)
        statusBody.setTextColor(textColor)
    }

    companion object {
        private const val UI_REFRESH_INTERVAL_MS = 15_000L
        private const val REQ_TOGGLE_SCHEDULE = "req_toggle_schedule"
        private const val REQ_TOGGLE_USAGE_LIMIT = "req_toggle_usage_limit"
        private const val REQ_STOP_QUICK_LOCK = "req_stop_quick_lock"

        private const val EXTRA_SCHEDULE_ID = "extra_schedule_id"
        private const val EXTRA_USAGE_RULE_ID = "extra_usage_rule_id"
        private const val EXTRA_ENABLED = "extra_enabled"
    }
}
