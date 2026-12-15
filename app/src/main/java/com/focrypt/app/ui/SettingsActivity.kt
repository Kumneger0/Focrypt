package com.focrypt.app.ui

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
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.admin.DevicePolicyController
import com.focrypt.app.admin.SystemSecurityStatusHelper
import com.focrypt.app.data.BackupParseResult
import com.focrypt.app.data.ConfigSerializer
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.service.AccessibilityStatusHelper
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.ceil

class SettingsActivity : AppCompatActivity() {

    private lateinit var settingsA11yBadge: TextView
    private lateinit var settingsBatteryBadge: TextView
    private lateinit var tamperBatteryHint: TextView

    private lateinit var tamperAdminBadge: TextView
    private lateinit var tamperBody: TextView
    private lateinit var tamperUsbWarning: TextView
    private lateinit var btnOpenDevOptions: Button
    private lateinit var btnEnableTamper: Button
    private lateinit var btnUnlockTamper: Button
    private lateinit var tamperUnlockedActions: View
    private lateinit var btnLockNow: Button
    private lateinit var btnDisableTamper: Button
    private lateinit var btnClearDeviceOwner: Button

    private lateinit var backupStatusText: TextView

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
        if (uri != null) {
            handleRestoreUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        InsetsHelper.applySystemBarPadding(findViewById(R.id.settingsRoot))

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }

        settingsA11yBadge = findViewById(R.id.settingsA11yBadge)
        settingsBatteryBadge = findViewById(R.id.settingsBatteryBadge)
        tamperBatteryHint = findViewById(R.id.tamperBatteryHint)

        tamperAdminBadge = findViewById(R.id.tamperAdminBadge)
        tamperBody = findViewById(R.id.tamperBody)
        tamperUsbWarning = findViewById(R.id.tamperUsbWarning)
        btnOpenDevOptions = findViewById(R.id.btnOpenDevOptions)
        btnEnableTamper = findViewById(R.id.btnEnableTamper)
        btnUnlockTamper = findViewById(R.id.btnUnlockTamper)
        tamperUnlockedActions = findViewById(R.id.tamperUnlockedActions)
        btnLockNow = findViewById(R.id.btnLockNow)
        btnDisableTamper = findViewById(R.id.btnDisableTamper)
        btnClearDeviceOwner = findViewById(R.id.btnClearDeviceOwner)

        backupStatusText = findViewById(R.id.backupStatusText)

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

        btnUnlockTamper.setOnClickListener {
            showPasscodeVerifyDialog()
        }

        btnLockNow.setOnClickListener {
            val app = application as FocryptApp
            val updated = app.configRepository.lockNow()
            DevicePolicyController.syncDeviceOwnerRestrictions(this, updated.tamperConfig)
        }

        btnDisableTamper.setOnClickListener {
            val app = application as FocryptApp
            val updated = app.configRepository.disableTamperProtection()
            DevicePolicyController.syncDeviceOwnerRestrictions(this, updated.tamperConfig)
            DevicePolicyController.deactivateDeviceAdmin(this)
            renderState()
        }

        btnClearDeviceOwner.setOnClickListener {
            DevicePolicyController.clearDeviceOwner(this)
            renderState()
        }

        findViewById<Button>(R.id.btnExportBackup).setOnClickListener {
            val fileName = "focrypt-backup-${LocalDate.now()}.json"
            exportBackupLauncher.launch(fileName)
        }

        findViewById<Button>(R.id.btnRestoreBackup).setOnClickListener {
            if (!ensureConfigurationEditable()) return@setOnClickListener
            restoreBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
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

    private fun ensureConfigurationEditable(): Boolean {
        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        val editable = app.decisionEngine.canModifyConfiguration(config, ZonedDateTime.now())
        if (!editable) {
            showPasscodeVerifyDialog()
        }
        return editable
    }

    private fun showPasscodeVerifyDialog() {
        if (supportFragmentManager.findFragmentByTag(PasscodeVerifyDialog.TAG) == null) {
            PasscodeVerifyDialog.newInstance()
                .show(supportFragmentManager, PasscodeVerifyDialog.TAG)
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

    private fun handleRestoreUri(uri: Uri) {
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
                    .setMessage(getString(R.string.backup_restore_confirm_body, parsed.schedules.size))
                    .setNegativeButton(R.string.btn_cancel, null)
                    .setPositiveButton(R.string.btn_restore_confirm) { _, _ ->
                        if (!ensureConfigurationEditable()) return@setPositiveButton
                        (application as FocryptApp).configRepository.replaceSchedules(parsed.schedules)
                        showBackupStatus(
                            text = getString(R.string.backup_restore_success, parsed.schedules.size),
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
        val nowEpochMs = System.currentTimeMillis()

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

        renderTamperCard(config, nowEpochMs)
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

    private fun renderTamperCard(config: BlockerConfig, nowEpochMs: Long) {
        val tamper = config.tamperConfig
        val adminActive = DevicePolicyController.isDeviceAdminActive(this)
        val deviceOwnerActive = DevicePolicyController.isDeviceOwnerActive(this)
        val usbDebugOn = SystemSecurityStatusHelper.isUsbDebuggingEnabled(this)

        tamperAdminBadge.text = when {
            deviceOwnerActive -> "Device Owner"
            adminActive -> "Device Admin"
            else -> "No Admin"
        }

        val isConfigured = tamper.isConfigured()
        val isLocked = tamper.isLocked(nowEpochMs)
        val isTempUnlocked = tamper.isTemporarilyUnlocked(nowEpochMs)

        when {
            !isConfigured -> {
                tamperBody.setText(R.string.tamper_status_off)
                btnEnableTamper.visibility = View.VISIBLE
                btnUnlockTamper.visibility = View.GONE
                tamperUnlockedActions.visibility = View.GONE
                btnClearDeviceOwner.visibility = View.GONE
            }

            isLocked -> {
                tamperBody.setText(
                    if (deviceOwnerActive) R.string.tamper_status_locked_owner
                    else R.string.tamper_status_locked,
                )
                btnEnableTamper.visibility = View.GONE
                btnUnlockTamper.visibility = View.VISIBLE
                tamperUnlockedActions.visibility = View.GONE
                btnClearDeviceOwner.visibility = View.GONE
            }

            isTempUnlocked -> {
                val mins = ceil(tamper.remainingUnlockMs(nowEpochMs) / 60_000.0).toInt().coerceAtLeast(1)
                tamperBody.text = getString(R.string.tamper_status_unlocked_format, mins)
                btnEnableTamper.visibility = View.GONE
                btnUnlockTamper.visibility = View.GONE
                tamperUnlockedActions.visibility = View.VISIBLE
                btnClearDeviceOwner.visibility = if (deviceOwnerActive) View.VISIBLE else View.GONE
            }
        }

        if (usbDebugOn) {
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

    companion object {
        private const val MAX_BACKUP_BYTES = 2 * 1024 * 1024
    }
}
