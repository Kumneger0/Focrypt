package com.focrypt.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.admin.SystemSecurityStatusHelper
import com.focrypt.app.domain.BlockSchedule
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.BreakStatus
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

    private lateinit var btnAddSchedule: Button
    private lateinit var schedulesEmptyCard: LinearLayout
    private lateinit var schedulesRecyclerView: RecyclerView
    private lateinit var scheduleAdapter: ScheduleAdapter

    private var accessibilityManager: AccessibilityManager? = null
    private val accessibilityStateListener = AccessibilityManager.AccessibilityStateChangeListener {
        renderState()
    }
    private val configListener: (BlockerConfig) -> Unit = {
        runOnUiThread { renderState() }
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

        btnAddSchedule = findViewById(R.id.btnAddSchedule)
        schedulesEmptyCard = findViewById(R.id.schedulesEmptyCard)
        schedulesRecyclerView = findViewById(R.id.schedulesRecyclerView)

        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        homeUsbWarningBanner.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        scheduleAdapter = ScheduleAdapter(
            onClick = { schedule ->
                if (!ensureConfigurationEditable()) return@ScheduleAdapter
                if (supportFragmentManager.findFragmentByTag(ScheduleEditorDialog.TAG) == null) {
                    ScheduleEditorDialog.newInstance(schedule)
                        .show(supportFragmentManager, ScheduleEditorDialog.TAG)
                }
            },
            onToggleEnabled = { schedule, enabled ->
                if (!ensureConfigurationEditable()) {
                    renderState()
                    return@ScheduleAdapter
                }
                (application as FocryptApp).configRepository
                    .setScheduleEnabled(schedule.id, enabled)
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

        btnEnableAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnAppInfo.setOnClickListener {
            startActivity(SystemSecurityStatusHelper.createAppInfoIntent(this))
        }

        btnEndBreakMain.setOnClickListener {
            (application as FocryptApp).configRepository.endAllActiveBreaks()
        }

        btnAddSchedule.setOnClickListener {
            if (!ensureConfigurationEditable()) return@setOnClickListener
            if (supportFragmentManager.findFragmentByTag(ScheduleEditorDialog.TAG) == null) {
                ScheduleEditorDialog.newInstance(null)
                    .show(supportFragmentManager, ScheduleEditorDialog.TAG)
            }
        }

        accessibilityManager = getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }

    override fun onStart() {
        super.onStart()
        (application as FocryptApp).configRepository.addListener(configListener)
        accessibilityManager?.addAccessibilityStateChangeListener(accessibilityStateListener)
        renderState()
    }

    override fun onResume() {
        super.onResume()
        renderState()
    }

    override fun onStop() {
        (application as FocryptApp).configRepository.removeListener(configListener)
        accessibilityManager?.removeAccessibilityStateChangeListener(accessibilityStateListener)
        super.onStop()
    }

    private fun ensureConfigurationEditable(): Boolean {
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        val editable = app.decisionEngine.canModifyConfiguration(config, ZonedDateTime.now())
        if (!editable) {
            if (supportFragmentManager.findFragmentByTag(PasscodeVerifyDialog.TAG) == null) {
                PasscodeVerifyDialog.newInstance()
                    .show(supportFragmentManager, PasscodeVerifyDialog.TAG)
            }
        }
        return editable
    }

    private fun renderState() {
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        val now = ZonedDateTime.now()
        val activeSchedules = app.scheduleEvaluator.activeSchedules(config.schedules, now)
        val activeIds = activeSchedules.mapTo(HashSet()) { it.id }

        val breakStatuses = LinkedHashMap<String, BreakStatus>(config.schedules.size)
        for (schedule in config.schedules) {
            breakStatuses[schedule.id] = app.breakEvaluator.evaluateScheduleBreak(
                schedule = schedule,
                breakState = config.breakStates[schedule.id],
                now = now,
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
            SystemSecurityStatusHelper.isUsbDebuggingEnabled(this)
        homeUsbWarningBanner.visibility = if (showUsbBanner) View.VISIBLE else View.GONE

        if (config.schedules.isEmpty()) {
            schedulesEmptyCard.visibility = View.VISIBLE
            schedulesRecyclerView.visibility = View.GONE
        } else {
            schedulesEmptyCard.visibility = View.GONE
            schedulesRecyclerView.visibility = View.VISIBLE
            scheduleAdapter.submitList(config.schedules, activeIds, breakStatuses)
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

        val readySchedules = config.schedules.filter { it.enabled && it.blockedPackages.isNotEmpty() }
        val activeWithApps = activeSchedules.filter { it.blockedPackages.isNotEmpty() }

        when {
            !serviceEnabled -> {
                applyStatusStyle(
                    bgRes = R.color.status_disabled_bg,
                    borderRes = R.color.status_disabled_border,
                    textRes = R.color.status_disabled_text,
                )
                statusTitle.setText(R.string.status_disabled_title)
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
                statusBody.setText(R.string.status_connecting_body)
                statusActions.visibility = View.VISIBLE
            }

            readySchedules.isEmpty() -> {
                applyStatusStyle(
                    bgRes = R.color.status_setup_bg,
                    borderRes = R.color.status_setup_border,
                    textRes = R.color.status_setup_text,
                )
                statusTitle.setText(R.string.status_setup_title)
                statusBody.text = if (config.schedules.isEmpty()) {
                    "Add a schedule and select apps inside it to begin blocking."
                } else {
                    "Enable a schedule and select apps inside it to begin blocking."
                }
                statusActions.visibility = View.GONE
            }

            activeWithApps.isNotEmpty() -> {
                statusActions.visibility = View.GONE
                val enforcing = activeWithApps.filterNot { breakStatuses[it.id] is BreakStatus.OnBreak }
                val onBreakSchedules = activeWithApps.filter { breakStatuses[it.id] is BreakStatus.OnBreak }

                if (enforcing.isEmpty()) {
                    val minRemainingMs = onBreakSchedules
                        .mapNotNull { (breakStatuses[it.id] as? BreakStatus.OnBreak)?.remainingMs }
                        .minOrNull() ?: 0L
                    applyStatusStyle(
                        bgRes = R.color.status_armed_bg,
                        borderRes = R.color.status_armed_border,
                        textRes = R.color.status_armed_text,
                    )
                    statusTitle.setText(R.string.status_on_break_title)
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
                val blockedAppsCount = enforcing.flatMapTo(HashSet()) { it.blockedPackages }.size
                val appWord = if (blockedAppsCount == 1) "app" else "apps"
                val names = enforcing.joinToString(", ") {
                    it.name.ifBlank { getString(R.string.editor_default_name) }
                }
                val base = "Blocking $blockedAppsCount $appWord under: $names."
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
                val totalUniqueApps = readySchedules.flatMapTo(HashSet()) { it.blockedPackages }.size
                val appWord = if (totalUniqueApps == 1) "app" else "apps"
                val schedWord = if (readySchedules.size == 1) "schedule" else "schedules"
                statusBody.text = "Watching $totalUniqueApps $appWord across ${readySchedules.size} enabled $schedWord. No schedule is active right now."
                statusActions.visibility = View.GONE
            }
        }
    }

    private fun applyStatusStyle(bgRes: Int, borderRes: Int, textRes: Int) {
        val density = resources.displayMetrics.density
        val shape = GradientDrawable().apply {
            this.shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * density
            setColor(ContextCompat.getColor(this@MainActivity, bgRes))
            setStroke((1 * density).toInt().coerceAtLeast(1), ContextCompat.getColor(this@MainActivity, borderRes))
        }
        statusCard.background = shape
        val textColor = ContextCompat.getColor(this, textRes)
        statusTitle.setTextColor(textColor)
        statusBody.setTextColor(textColor)
    }
}
