package com.focrypt.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.admin.DevicePolicyController
import com.focrypt.app.admin.SystemSecurityStatusHelper
import com.focrypt.app.data.BackupParseResult
import com.focrypt.app.data.ConfigSerializer
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.ScheduleChangePolicy
import com.focrypt.app.domain.ScheduleLockState
import com.focrypt.app.domain.ScheduleTighteningChecker
import com.focrypt.app.domain.formatMinutesCeil
import com.focrypt.app.service.AccessibilityStatusHelper
import com.focrypt.app.service.DndController
import com.focrypt.app.service.FocryptNotificationListenerService
import com.focrypt.app.service.ServiceWatchdog
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZonedDateTime

class SettingsActivity : AppCompatActivity() {

    private lateinit var settingsA11yBadge: TextView
    private lateinit var settingsBatteryBadge: TextView
    private lateinit var tamperBatteryHint: TextView
    private lateinit var exactAlarmDivider: View
    private lateinit var exactAlarmRow: View
    private lateinit var settingsExactAlarmBadge: TextView
    private lateinit var btnExactAlarmSettings: Button
    private lateinit var settingsUsageAccessBadge: TextView
    private lateinit var btnUsageAccessSettings: Button
    private lateinit var settingsNotifAccessBadge: TextView
    private lateinit var btnNotifAccessSettings: Button
    private lateinit var switchHideBlockedNotifications: SwitchCompat
    private lateinit var switchDndDuringLock: SwitchCompat
    private lateinit var switchWatchdogAlerts: SwitchCompat
    private lateinit var btnLockBufferOff: Button
    private lateinit var btnLockBuffer15m: Button
    private lateinit var btnLockBuffer30m: Button
    private lateinit var btnLockBuffer60m: Button
    private lateinit var switchActiveTamperGuard: SwitchCompat

    private lateinit var tamperAdminBadge: TextView
    private lateinit var tamperBody: TextView
    private lateinit var tamperUsbWarning: TextView
    private lateinit var btnOpenDevOptions: Button
    private lateinit var btnEnableTamper: Button
    private lateinit var btnDisableTamper: Button
    private lateinit var btnClearDeviceOwner: Button
    private lateinit var appGroupsEmptyText: TextView
    private lateinit var appGroupsListContainer: LinearLayout

    private lateinit var backupStatusText: TextView

    private var restoreAuthorizedForNextPick: Boolean = false
    private var isUpdatingWatchdogSwitch: Boolean = false
    private var isUpdatingActiveGuardSwitch: Boolean = false
    private var isUpdatingHideNotifsSwitch: Boolean = false
    private var isUpdatingDndSwitch: Boolean = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val app = application as FocryptApp
        app.configRepository.setWatchdogAlertsEnabled(granted)
        if (!granted && ::switchWatchdogAlerts.isInitialized) {
            isUpdatingWatchdogSwitch = true
            switchWatchdogAlerts.isChecked = false
            isUpdatingWatchdogSwitch = false
        }
    }

    private var accessibilityManager: AccessibilityManager? = null
    private val accessibilityStateListener = AccessibilityManager.AccessibilityStateChangeListener {
        renderState()
    }
    private val configListener: (BlockerConfig) -> Unit = {
        runOnUiThread { renderState() }
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            exportBackupToUri(uri)
        }
    }

    private val restoreBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val preAuthorized = restoreAuthorizedForNextPick
        restoreAuthorizedForNextPick = false
        if (uri != null) {
            handleRestoreUri(uri, preAuthorized)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            restoreAuthorizedForNextPick = savedInstanceState.getBoolean(STATE_RESTORE_AUTHORIZED, false)
        }
        setContentView(R.layout.activity_settings)
        InsetsHelper.applySystemBarPadding(findViewById(R.id.settingsRoot))

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }

        settingsA11yBadge = findViewById(R.id.settingsA11yBadge)
        settingsBatteryBadge = findViewById(R.id.settingsBatteryBadge)
        tamperBatteryHint = findViewById(R.id.tamperBatteryHint)
        exactAlarmDivider = findViewById(R.id.exactAlarmDivider)
        exactAlarmRow = findViewById(R.id.exactAlarmRow)
        settingsExactAlarmBadge = findViewById(R.id.settingsExactAlarmBadge)
        btnExactAlarmSettings = findViewById(R.id.btnExactAlarmSettings)
        settingsUsageAccessBadge = findViewById(R.id.settingsUsageAccessBadge)
        btnUsageAccessSettings = findViewById(R.id.btnUsageAccessSettings)
        settingsNotifAccessBadge = findViewById(R.id.settingsNotifAccessBadge)
        btnNotifAccessSettings = findViewById(R.id.btnNotifAccessSettings)
        switchHideBlockedNotifications = findViewById(R.id.switchHideBlockedNotifications)
        switchDndDuringLock = findViewById(R.id.switchDndDuringLock)
        switchWatchdogAlerts = findViewById(R.id.switchWatchdogAlerts)

        btnExactAlarmSettings.setOnClickListener {
            runCatching {
                startActivity(SystemSecurityStatusHelper.createExactAlarmSettingsIntent(this))
            }
        }

        btnUsageAccessSettings.setOnClickListener {
            runCatching {
                startActivity(SystemSecurityStatusHelper.createUsageAccessSettingsIntent())
            }
        }

        btnNotifAccessSettings.setOnClickListener {
            runCatching {
                startActivity(SystemSecurityStatusHelper.createNotificationListenerSettingsIntent())
            }
        }

        switchHideBlockedNotifications.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingHideNotifsSwitch) return@setOnCheckedChangeListener
            val app = application as FocryptApp
            if (isChecked && !SystemSecurityStatusHelper.isNotificationListenerEnabled(this)) {
                app.configRepository.setHideBlockedNotifications(true)
                runCatching {
                    startActivity(SystemSecurityStatusHelper.createNotificationListenerSettingsIntent())
                }
            } else {
                app.configRepository.setHideBlockedNotifications(isChecked)
                FocryptNotificationListenerService.syncNow()
            }
        }

        switchDndDuringLock.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingDndSwitch) return@setOnCheckedChangeListener
            val app = application as FocryptApp
            if (isChecked && !SystemSecurityStatusHelper.hasDndPolicyAccess(this)) {
                app.configRepository.setEnableDndDuringLock(true)
                runCatching {
                    startActivity(SystemSecurityStatusHelper.createDndPolicyAccessSettingsIntent())
                }
            } else {
                val updated = app.configRepository.setEnableDndDuringLock(isChecked)
                DndController.sync(
                    context = this,
                    config = updated,
                    scheduleEvaluator = app.scheduleEvaluator,
                    breakEvaluator = app.breakEvaluator,
                )
            }
        }
        btnLockBufferOff = findViewById(R.id.btnLockBufferOff)
        btnLockBuffer15m = findViewById(R.id.btnLockBuffer15m)
        btnLockBuffer30m = findViewById(R.id.btnLockBuffer30m)
        btnLockBuffer60m = findViewById(R.id.btnLockBuffer60m)
        switchActiveTamperGuard = findViewById(R.id.switchActiveTamperGuard)

        btnLockBufferOff.setOnClickListener { handlePreStartLockChange(0) }
        btnLockBuffer15m.setOnClickListener { handlePreStartLockChange(15) }
        btnLockBuffer30m.setOnClickListener { handlePreStartLockChange(30) }
        btnLockBuffer60m.setOnClickListener { handlePreStartLockChange(60) }

        switchActiveTamperGuard.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingActiveGuardSwitch) return@setOnCheckedChangeListener
            val app = application as FocryptApp
            val config = app.configRepository.getConfig()
            when (ScheduleTighteningChecker.evaluateActiveTamperGuardChangePolicy(
                config = config,
                targetEnabled = isChecked,
                now = ZonedDateTime.now(),
                evaluator = app.scheduleEvaluator,
            )) {
                ScheduleChangePolicy.Allowed -> {
                    app.configRepository.setGuardDuringActiveLock(isChecked)
                }

                is ScheduleChangePolicy.BlockedByScheduleLock -> {
                    renderState()
                    Toast.makeText(this, R.string.settings_lock_change_blocked, Toast.LENGTH_LONG).show()
                }

                ScheduleChangePolicy.RequiresPasscode -> {
                    if (app.passcodeSession.isUnlocked(config.tamperConfig)) {
                        app.configRepository.setGuardDuringActiveLock(isChecked)
                    } else {
                        renderState()
                        showPasscodeVerifyDialog(
                            requestKey = REQ_CHANGE_ACTIVE_GUARD,
                            subtitleRes = R.string.tamper_verify_weaken_settings,
                            confirmLabelRes = R.string.btn_continue,
                            isDestructive = false,
                        )
                    }
                }
            }
        }

        switchWatchdogAlerts.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingWatchdogSwitch) return@setOnCheckedChangeListener
            val app = application as FocryptApp
            if (!isChecked) {
                app.configRepository.setWatchdogAlertsEnabled(false)
                ServiceWatchdog.cancelNotification(this)
                return@setOnCheckedChangeListener
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                app.configRepository.setWatchdogAlertsEnabled(true)
            }
        }

        tamperAdminBadge = findViewById(R.id.tamperAdminBadge)
        tamperBody = findViewById(R.id.tamperBody)
        tamperUsbWarning = findViewById(R.id.tamperUsbWarning)
        btnOpenDevOptions = findViewById(R.id.btnOpenDevOptions)
        btnEnableTamper = findViewById(R.id.btnEnableTamper)
        btnDisableTamper = findViewById(R.id.btnDisableTamper)
        btnClearDeviceOwner = findViewById(R.id.btnClearDeviceOwner)
        appGroupsEmptyText = findViewById(R.id.appGroupsEmptyText)
        appGroupsListContainer = findViewById(R.id.appGroupsListContainer)

        findViewById<Button>(R.id.btnAddAppGroup).setOnClickListener {
            if (supportFragmentManager.findFragmentByTag(AppGroupEditorDialog.TAG) == null) {
                AppGroupEditorDialog.newInstance()
                    .show(supportFragmentManager, AppGroupEditorDialog.TAG)
            }
        }

        backupStatusText = findViewById(R.id.backupStatusText)

        registerPasscodeResultListeners()

        findViewById<Button>(R.id.btnSettingsEnableA11y).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnSettingsAppInfo).setOnClickListener {
            startActivity(SystemSecurityStatusHelper.createAppInfoIntent(this))
        }

        findViewById<Button>(R.id.btnBatterySettings).setOnClickListener {
            runCatching {
                startActivity(SystemSecurityStatusHelper.createBatterySettingsIntent())
            }.onFailure {
                startActivity(SystemSecurityStatusHelper.createAppInfoIntent(this))
            }
        }

        btnOpenDevOptions.setOnClickListener {
            runCatching {
                startActivity(SystemSecurityStatusHelper.createDeveloperOptionsIntent())
            }
        }

        btnEnableTamper.setOnClickListener {
            if (supportFragmentManager.findFragmentByTag(TamperSetupDialog.TAG) == null) {
                TamperSetupDialog.newInstance()
                    .show(supportFragmentManager, TamperSetupDialog.TAG)
            }
        }

        btnDisableTamper.setOnClickListener {
            showPasscodeVerifyDialog(
                requestKey = REQ_DISABLE_TAMPER,
                subtitleRes = R.string.tamper_verify_disable,
                confirmLabelRes = R.string.btn_disable_protection,
                isDestructive = true,
            )
        }

        btnClearDeviceOwner.setOnClickListener {
            if (isConfigurationEditable()) {
                DevicePolicyController.clearDeviceOwner(this)
                renderState()
            } else {
                showPasscodeVerifyDialog(
                    requestKey = REQ_CLEAR_DEVICE_OWNER,
                    subtitleRes = R.string.tamper_verify_clear_owner,
                    confirmLabelRes = R.string.btn_clear_device_owner,
                    isDestructive = true,
                )
            }
        }

        findViewById<Button>(R.id.btnExportBackup).setOnClickListener {
            val fileName = "focrypt-backup-${LocalDate.now()}.json"
            exportBackupLauncher.launch(fileName)
        }

        findViewById<Button>(R.id.btnRestoreBackup).setOnClickListener {
            if (isConfigurationEditableOrSessionUnlocked()) {
                restoreAuthorizedForNextPick = true
                restoreBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            } else {
                showPasscodeVerifyDialog(
                    requestKey = REQ_RESTORE_BACKUP,
                    subtitleRes = R.string.tamper_verify_restore_backup,
                    confirmLabelRes = R.string.btn_continue,
                    isDestructive = false,
                )
            }
        }

        accessibilityManager = getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager

        val versionName = runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0)
            }
            info.versionName
        }.getOrNull().orEmpty().ifBlank { "0.1.0" }
        findViewById<TextView>(R.id.settingsFooter).text = getString(R.string.settings_footer, versionName)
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_RESTORE_AUTHORIZED, restoreAuthorizedForNextPick)
    }

    private fun registerPasscodeResultListeners() {
        supportFragmentManager.setFragmentResultListener(REQ_DISABLE_TAMPER, this) { _, _ ->
            val app = application as FocryptApp
            app.passcodeSession.lock()
            val updated = app.configRepository.disableTamperProtection()
            DevicePolicyController.syncDeviceOwnerRestrictions(this, updated.tamperConfig)
            DevicePolicyController.deactivateDeviceAdmin(this)
            renderState()
        }
        supportFragmentManager.setFragmentResultListener(REQ_CLEAR_DEVICE_OWNER, this) { _, _ ->
            val app = application as FocryptApp
            app.passcodeSession.lock()
            val updated = app.configRepository.disableTamperProtection()
            DevicePolicyController.syncDeviceOwnerRestrictions(this, updated.tamperConfig)
            DevicePolicyController.clearDeviceOwner(this)
            renderState()
        }
        supportFragmentManager.setFragmentResultListener(REQ_RESTORE_BACKUP, this) { _, _ ->
            restoreAuthorizedForNextPick = true
            restoreBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
        supportFragmentManager.setFragmentResultListener(REQ_CHANGE_LOCK_BUFFER, this) { _, result ->
            val targetMinutes = result.getInt(EXTRA_TARGET_MINUTES, BlockerConfig.DEFAULT_PRE_START_LOCK_MINUTES)
            (application as FocryptApp).configRepository.setPreStartLockMinutes(targetMinutes)
        }
        supportFragmentManager.setFragmentResultListener(REQ_CHANGE_ACTIVE_GUARD, this) { _, _ ->
            (application as FocryptApp).configRepository.setGuardDuringActiveLock(false)
        }
    }

    private fun handlePreStartLockChange(targetMinutes: Int) {
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        if (config.preStartLockMinutes == targetMinutes) return
        when (ScheduleTighteningChecker.evaluatePreStartLockChangePolicy(
            config = config,
            targetMinutes = targetMinutes,
            now = ZonedDateTime.now(),
            evaluator = app.scheduleEvaluator,
        )) {
            ScheduleChangePolicy.Allowed -> {
                app.configRepository.setPreStartLockMinutes(targetMinutes)
            }

            is ScheduleChangePolicy.BlockedByScheduleLock -> {
                Toast.makeText(this, R.string.settings_lock_change_blocked, Toast.LENGTH_LONG).show()
            }

            ScheduleChangePolicy.RequiresPasscode -> {
                if (app.passcodeSession.isUnlocked(config.tamperConfig)) {
                    app.configRepository.setPreStartLockMinutes(targetMinutes)
                } else {
                    val payload = Bundle().apply { putInt(EXTRA_TARGET_MINUTES, targetMinutes) }
                    showPasscodeVerifyDialog(
                        requestKey = REQ_CHANGE_LOCK_BUFFER,
                        subtitleRes = R.string.tamper_verify_weaken_settings,
                        confirmLabelRes = R.string.btn_continue,
                        isDestructive = false,
                        payload = payload,
                    )
                }
            }
        }
    }

    private fun isConfigurationEditable(): Boolean {
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        return app.decisionEngine.canModifyConfiguration(config, ZonedDateTime.now())
    }

    private fun isConfigurationEditableOrSessionUnlocked(): Boolean {
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        return app.decisionEngine.canModifyConfiguration(config, ZonedDateTime.now()) ||
            app.passcodeSession.isUnlocked(config.tamperConfig)
    }

    private fun showPasscodeVerifyDialog(
        requestKey: String,
        subtitleRes: Int,
        confirmLabelRes: Int,
        isDestructive: Boolean,
        payload: Bundle = Bundle(),
    ) {
        if (supportFragmentManager.findFragmentByTag(PasscodeVerifyDialog.TAG) == null) {
            PasscodeVerifyDialog.newInstance(
                requestKey = requestKey,
                subtitle = getString(subtitleRes),
                confirmLabel = getString(confirmLabelRes),
                isDestructive = isDestructive,
                payload = payload,
            ).show(supportFragmentManager, PasscodeVerifyDialog.TAG)
        }
    }

    private fun exportBackupToUri(uri: Uri) {
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        val json = ConfigSerializer.serializeBackup(config)
        val ok = try {
            contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(json.toByteArray(StandardCharsets.UTF_8))
                stream.flush()
                true
            } ?: false
        } catch (_: Exception) {
            false
        }
        if (ok) {
            showBackupStatus(
                text = getString(R.string.backup_export_success, config.schedules.size),
                isError = false,
            )
        } else {
            showBackupStatus(
                text = getString(R.string.backup_export_failed),
                isError = true,
            )
        }
    }

    private fun handleRestoreUri(uri: Uri, preAuthorized: Boolean) {
        val raw = try {
            contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(8192)
                val out = ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_BACKUP_BYTES) {
                        return@use null
                    }
                    out.write(buffer, 0, read)
                }
                out.toString(StandardCharsets.UTF_8.name())
            }
        } catch (_: Exception) {
            null
        }

        when (val parsed = ConfigSerializer.deserializeBackup(raw)) {
            BackupParseResult.Invalid -> {
                showBackupStatus(getString(R.string.backup_restore_invalid), isError = true)
            }

            is BackupParseResult.Success -> {
                AlertDialog.Builder(this)
                    .setTitle(R.string.backup_restore_confirm_title)
                    .setMessage(
                        getString(
                            R.string.backup_restore_confirm_body,
                            parsed.schedules.size,
                            parsed.usageLimits.size,
                        ),
                    )
                    .setNegativeButton(R.string.btn_cancel, null)
                    .setPositiveButton(R.string.btn_restore_confirm) { _, _ ->
                        val app = application as FocryptApp
                        val config = app.configRepository.getConfig()
                        val now = ZonedDateTime.now()
                        if (!config.tamperConfig.isLocked()) {
                            val blockingLock = ScheduleTighteningChecker.findBlockingLockForRestore(
                                currentSchedules = config.schedules,
                                replacementSchedules = parsed.schedules,
                                now = now,
                                evaluator = app.scheduleEvaluator,
                                preStartLockMinutes = config.preStartLockMinutes,
                            )
                            if (blockingLock != null) {
                                val msg = when (val lockState = blockingLock.second) {
                                    ScheduleLockState.Active -> getString(R.string.backup_restore_blocked_active)
                                    is ScheduleLockState.StartingSoon -> getString(
                                        R.string.backup_restore_blocked_soon_format,
                                        formatMinutesCeil(lockState.remainingMs),
                                        config.preStartLockMinutes,
                                    )
                                    ScheduleLockState.Unlocked -> ""
                                }
                                if (msg.isNotEmpty()) {
                                    showBackupStatus(msg, isError = true)
                                }
                                return@setPositiveButton
                            }
                            if (config.usageLimits.isNotEmpty()) {
                                val usage = app.usageTracker.getTodayUsage(now, forceRefresh = true)
                                val blockingRule = ScheduleTighteningChecker.findBlockingUsageRuleLockForRestore(
                                    currentRules = config.usageLimits,
                                    replacementRules = parsed.usageLimits,
                                    usageByPackage = usage,
                                    evaluator = app.usageLimitEvaluator,
                                )
                                if (blockingRule != null) {
                                    showBackupStatus(
                                        getString(
                                            R.string.backup_restore_blocked_usage_limit,
                                            blockingRule.name.ifBlank { blockingRule.formatRuleSummary() },
                                        ),
                                        isError = true,
                                    )
                                    return@setPositiveButton
                                }
                            }
                        }
                        if (!preAuthorized && !isConfigurationEditableOrSessionUnlocked()) {
                            showPasscodeVerifyDialog(
                                requestKey = REQ_RESTORE_BACKUP,
                                subtitleRes = R.string.tamper_verify_restore_backup,
                                confirmLabelRes = R.string.btn_continue,
                                isDestructive = false,
                            )
                            return@setPositiveButton
                        }
                        app.configRepository.replaceSchedulesAndUsageLimits(
                            schedules = parsed.schedules,
                            usageLimits = parsed.usageLimits,
                            appGroups = parsed.appGroups,
                        )
                        showBackupStatus(
                            text = getString(
                                R.string.backup_restore_success,
                                parsed.schedules.size,
                                parsed.usageLimits.size,
                            ),
                            isError = false,
                        )
                    }
                    .show()
            }
        }
    }

    private fun showBackupStatus(text: String, isError: Boolean) {
        backupStatusText.text = text
        backupStatusText.setTextColor(
            ContextCompat.getColor(
                this,
                if (isError) R.color.danger_text else R.color.status_active_text,
            ),
        )
        backupStatusText.visibility = View.VISIBLE
    }

    private fun renderState() {
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()

        val a11yEnabled = AccessibilityStatusHelper.isServiceEnabled(this)
        if (a11yEnabled) {
            styleBadge(settingsA11yBadge, R.color.status_active_bg, R.color.status_active_text)
            settingsA11yBadge.setText(R.string.settings_status_enabled)
        } else {
            styleBadge(settingsA11yBadge, R.color.status_disabled_bg, R.color.status_disabled_text)
            settingsA11yBadge.setText(R.string.settings_status_disabled)
        }

        val batteryUnrestricted = SystemSecurityStatusHelper.isIgnoringBatteryOptimizations(this)
        if (batteryUnrestricted) {
            styleBadge(settingsBatteryBadge, R.color.status_active_bg, R.color.status_active_text)
            settingsBatteryBadge.setText(R.string.settings_battery_unrestricted)
            tamperBatteryHint.visibility = View.GONE
        } else {
            styleBadge(settingsBatteryBadge, R.color.status_setup_bg, R.color.status_setup_text)
            settingsBatteryBadge.setText(R.string.settings_battery_optimized)
            tamperBatteryHint.visibility = View.VISIBLE
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            exactAlarmDivider.visibility = View.VISIBLE
            exactAlarmRow.visibility = View.VISIBLE
            val exactAllowed = SystemSecurityStatusHelper.canScheduleExactAlarms(this)
            if (exactAllowed) {
                styleBadge(settingsExactAlarmBadge, R.color.status_active_bg, R.color.status_active_text)
                settingsExactAlarmBadge.setText(R.string.settings_exact_alarm_granted)
                btnExactAlarmSettings.visibility = View.GONE
            } else {
                styleBadge(settingsExactAlarmBadge, R.color.status_setup_bg, R.color.status_setup_text)
                settingsExactAlarmBadge.setText(R.string.settings_exact_alarm_denied)
                btnExactAlarmSettings.visibility = View.VISIBLE
            }
        } else {
            exactAlarmDivider.visibility = View.GONE
            exactAlarmRow.visibility = View.GONE
            btnExactAlarmSettings.visibility = View.GONE
        }

        val usageGranted = SystemSecurityStatusHelper.hasUsageStatsPermission(this)
        if (usageGranted) {
            styleBadge(settingsUsageAccessBadge, R.color.status_active_bg, R.color.status_active_text)
            settingsUsageAccessBadge.setText(R.string.settings_status_granted)
            btnUsageAccessSettings.visibility = View.GONE
        } else {
            styleBadge(settingsUsageAccessBadge, R.color.status_setup_bg, R.color.status_setup_text)
            settingsUsageAccessBadge.setText(R.string.settings_status_missing)
            btnUsageAccessSettings.visibility = View.VISIBLE
        }

        val notifGranted = SystemSecurityStatusHelper.isNotificationListenerEnabled(this)
        if (notifGranted) {
            styleBadge(settingsNotifAccessBadge, R.color.status_active_bg, R.color.status_active_text)
            settingsNotifAccessBadge.setText(R.string.settings_status_granted)
            btnNotifAccessSettings.visibility = View.GONE
        } else {
            styleBadge(settingsNotifAccessBadge, R.color.status_setup_bg, R.color.status_setup_text)
            settingsNotifAccessBadge.setText(R.string.settings_status_missing)
            btnNotifAccessSettings.visibility = View.VISIBLE
        }

        isUpdatingHideNotifsSwitch = true
        switchHideBlockedNotifications.isChecked = config.hideBlockedNotifications
        isUpdatingHideNotifsSwitch = false

        isUpdatingDndSwitch = true
        switchDndDuringLock.isChecked = config.enableDndDuringLock
        isUpdatingDndSwitch = false

        renderTamperCard(config)
        renderAppGroupsCard(config)

        isUpdatingWatchdogSwitch = true
        switchWatchdogAlerts.isChecked = config.watchdogAlertsEnabled
        isUpdatingWatchdogSwitch = false

        renderLockBufferButtons(config.preStartLockMinutes)

        isUpdatingActiveGuardSwitch = true
        switchActiveTamperGuard.isChecked = config.tamperConfig.guardDuringActiveLock
        isUpdatingActiveGuardSwitch = false
    }

    private fun renderLockBufferButtons(selectedMinutes: Int) {
        val options = listOf(
            0 to btnLockBufferOff,
            15 to btnLockBuffer15m,
            30 to btnLockBuffer30m,
            60 to btnLockBuffer60m,
        )
        for ((minutes, button) in options) {
            val selected = selectedMinutes == minutes
            button.setBackgroundResource(
                if (selected) R.drawable.bg_btn_primary else R.drawable.bg_btn_secondary,
            )
            button.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (selected) R.color.text_on_accent else R.color.text_primary,
                ),
            )
        }
    }

    private fun styleBadge(badge: TextView, bgRes: Int, textRes: Int) {
        val density = resources.displayMetrics.density
        badge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(ContextCompat.getColor(this@SettingsActivity, bgRes))
        }
        badge.setTextColor(ContextCompat.getColor(this, textRes))
    }

    private fun renderTamperCard(config: BlockerConfig) {
        val tamper = config.tamperConfig
        val adminActive = DevicePolicyController.isDeviceAdminActive(this)
        val deviceOwnerActive = DevicePolicyController.isDeviceOwnerActive(this)
        val usbDebugOn = SystemSecurityStatusHelper.isUsbDebuggingEnabled(this)

        tamperAdminBadge.text = when {
            deviceOwnerActive -> "Device Owner"
            adminActive -> "Device Admin"
            else -> "No Admin"
        }

        val isLocked = tamper.isLocked()

        if (!isLocked) {
            tamperBody.setText(R.string.tamper_status_off)
            btnEnableTamper.visibility = View.VISIBLE
            btnDisableTamper.visibility = View.GONE
        } else {
            tamperBody.setText(
                if (deviceOwnerActive) R.string.tamper_status_locked_owner
                else R.string.tamper_status_locked,
            )
            btnEnableTamper.visibility = View.GONE
            btnDisableTamper.visibility = View.VISIBLE
        }
        btnClearDeviceOwner.visibility = if (deviceOwnerActive) View.VISIBLE else View.GONE

        if (usbDebugOn && (!isLocked || tamper.blockDeveloperOptions)) {
            tamperUsbWarning.visibility = View.VISIBLE
            tamperUsbWarning.setText(
                if (isLocked) R.string.tamper_usb_warning_locked
                else R.string.tamper_usb_warning_unlocked,
            )
        } else {
            tamperUsbWarning.visibility = View.GONE
        }

        btnOpenDevOptions.visibility = if (usbDebugOn && !isLocked) View.VISIBLE else View.GONE
    }

    private fun renderAppGroupsCard(config: BlockerConfig) {
        val groups = config.appGroups
        appGroupsListContainer.removeAllViews()
        if (groups.isEmpty()) {
            appGroupsEmptyText.visibility = View.VISIBLE
            appGroupsListContainer.visibility = View.GONE
            return
        }
        appGroupsEmptyText.visibility = View.GONE
        appGroupsListContainer.visibility = View.VISIBLE

        val density = resources.displayMetrics.density
        val padHorizontal = (12 * density).toInt()
        val padVertical = (10 * density).toInt()
        val topGap = (8 * density).toInt()

        for ((index, group) in groups.withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_btn_secondary)
                setPadding(padHorizontal, padVertical, padHorizontal, padVertical)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) topMargin = topGap
                }
                setOnClickListener {
                    if (supportFragmentManager.findFragmentByTag(AppGroupEditorDialog.TAG) == null) {
                        AppGroupEditorDialog.newInstance(groupId = group.id)
                            .show(supportFragmentManager, AppGroupEditorDialog.TAG)
                    }
                }
            }

            val nameView = TextView(this).apply {
                text = group.name
                setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.text_primary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
            }

            val labels = group.packages.take(3).map { InstalledAppsRepository.getAppLabel(this, it) }
            val preview = if (group.packages.size > 3) {
                "${labels.joinToString(", ")}, +${group.packages.size - 3}"
            } else {
                labels.joinToString(", ")
            }
            val summaryView = TextView(this).apply {
                text = if (group.packages.size == 1) {
                    getString(R.string.app_group_summary_single_format, preview)
                } else {
                    getString(R.string.app_group_summary_format, group.packages.size, preview)
                }
                setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = (2 * density).toInt()
                }
            }

            row.addView(nameView)
            row.addView(summaryView)
            appGroupsListContainer.addView(row)
        }
    }

    companion object {
        private const val MAX_BACKUP_BYTES = 2 * 1024 * 1024
        private const val STATE_RESTORE_AUTHORIZED = "state_restore_authorized"

        private const val REQ_DISABLE_TAMPER = "req_disable_tamper"
        private const val REQ_CLEAR_DEVICE_OWNER = "req_clear_device_owner"
        private const val REQ_RESTORE_BACKUP = "req_restore_backup"
        private const val REQ_CHANGE_LOCK_BUFFER = "req_change_lock_buffer"
        private const val REQ_CHANGE_ACTIVE_GUARD = "req_change_active_guard"

        private const val EXTRA_TARGET_MINUTES = "extra_target_minutes"
    }
}
