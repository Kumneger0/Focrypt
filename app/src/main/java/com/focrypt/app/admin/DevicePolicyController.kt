package com.focrypt.app.admin

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.focrypt.app.R
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.AppSuspensionPlanner
import com.focrypt.app.domain.BlockerConfig
import com.focrypt.app.domain.BreakEvaluator
import com.focrypt.app.domain.PackageUsageToday
import com.focrypt.app.domain.ScheduleEvaluator
import com.focrypt.app.domain.TamperConfig
import com.focrypt.app.domain.UsageLimitEvaluator
import java.time.ZonedDateTime

object DevicePolicyController {

    private const val PREFS_NAME = "focrypt_device_owner"
    private const val KEY_SUSPENDED_PACKAGES = "suspended_packages"

    fun adminComponent(context: Context): ComponentName {
        return ComponentName(context, FocryptDeviceAdminReceiver::class.java)
    }

    fun isDeviceAdminActive(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        return dpm.isAdminActive(adminComponent(context))
    }

    fun isDeviceOwnerActive(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        return dpm.isDeviceOwnerApp(context.packageName)
    }

    fun createActivateAdminIntent(context: Context): Intent {
        return Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent(context))
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                context.getString(R.string.device_admin_explanation),
            )
        }
    }

    fun deactivateDeviceAdmin(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        val admin = adminComponent(context)
        if (!dpm.isAdminActive(admin)) return true
        return try {
            dpm.removeActiveAdmin(admin)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun syncDeviceOwnerRestrictions(
        context: Context,
        tamperConfig: TamperConfig,
        hasActiveBlockingSession: Boolean = false,
    ) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return
        if (!dpm.isDeviceOwnerApp(context.packageName)) return

        val admin = adminComponent(context)
        val locked = tamperConfig.isLocked()
        try {
            dpm.setUninstallBlocked(admin, context.packageName, locked)
            setRestriction(dpm, admin, UserManager.DISALLOW_SAFE_BOOT, locked)
            setRestriction(
                dpm,
                admin,
                UserManager.DISALLOW_DEBUGGING_FEATURES,
                locked && tamperConfig.blockDeveloperOptions,
            )
            setRestriction(
                dpm,
                admin,
                UserManager.DISALLOW_CONFIG_DATE_TIME,
                locked && tamperConfig.blockDateAndTime,
            )
            setRestriction(
                dpm,
                admin,
                UserManager.DISALLOW_INSTALL_APPS,
                locked && tamperConfig.blockAppStores && hasActiveBlockingSession,
            )
        } catch (_: Exception) {
            // Keep app resilient if OEM firmware rejects an optional user restriction.
        }
    }

    fun syncDeviceOwnerAppSuspensions(
        context: Context,
        config: BlockerConfig,
        scheduleEvaluator: ScheduleEvaluator,
        breakEvaluator: BreakEvaluator,
        usageLimitEvaluator: UsageLimitEvaluator,
        usageByPackage: Map<String, PackageUsageToday> = emptyMap(),
        now: ZonedDateTime = ZonedDateTime.now(),
    ) {
        val appContext = context.applicationContext
        val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return
        if (!dpm.isDeviceOwnerApp(appContext.packageName)) return

        val admin = adminComponent(appContext)
        val candidates = if (
            AppSuspensionPlanner.needsLaunchablePackagesList(
                config = config,
                now = now,
                scheduleEvaluator = scheduleEvaluator,
                breakEvaluator = breakEvaluator,
            )
        ) {
            InstalledAppsRepository.loadLaunchablePackageNames(appContext)
        } else {
            emptySet()
        }
        val exempt = InstalledAppsRepository.getSystemExemptPackages(appContext)
        val essential = InstalledAppsRepository.getEssentialUtilityPackages(appContext)
        val desired = AppSuspensionPlanner.computePackagesToSuspend(
            config = config,
            now = now,
            candidateLaunchablePackages = candidates,
            exemptPackages = exempt,
            selfPackageName = appContext.packageName,
            scheduleEvaluator = scheduleEvaluator,
            breakEvaluator = breakEvaluator,
            usageLimitEvaluator = usageLimitEvaluator,
            usageByPackage = usageByPackage,
            essentialPackages = essential,
        )

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val previouslySuspended = prefs.getStringSet(KEY_SUSPENDED_PACKAGES, emptySet())
            ?.toSet()
            .orEmpty()

        val toUnsuspend = previouslySuspended - desired
        if (toUnsuspend.isNotEmpty()) {
            runCatching {
                dpm.setPackagesSuspended(admin, toUnsuspend.toTypedArray(), false)
            }
        }

        val failedToSuspend = if (desired.isNotEmpty()) {
            runCatching {
                dpm.setPackagesSuspended(admin, desired.toTypedArray(), true)
                    .orEmpty()
                    .toSet()
            }.getOrElse { desired }
        } else {
            emptySet()
        }

        val activeSuspended = (desired - failedToSuspend).toSet()
        prefs.edit().putStringSet(KEY_SUSPENDED_PACKAGES, activeSuspended).apply()
    }

    fun unsuspendAllManagedPackages(context: Context) {
        val appContext = context.applicationContext
        val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val previouslySuspended = prefs.getStringSet(KEY_SUSPENDED_PACKAGES, emptySet())
            ?.toSet()
            .orEmpty()
        if (dpm.isDeviceOwnerApp(appContext.packageName) && previouslySuspended.isNotEmpty()) {
            runCatching {
                dpm.setPackagesSuspended(
                    adminComponent(appContext),
                    previouslySuspended.toTypedArray(),
                    false,
                )
            }
        }
        prefs.edit().remove(KEY_SUSPENDED_PACKAGES).apply()
    }

    fun clearDeviceOwner(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        if (!dpm.isDeviceOwnerApp(context.packageName)) return true

        val admin = adminComponent(context)
        return try {
            unsuspendAllManagedPackages(context)
            dpm.setUninstallBlocked(admin, context.packageName, false)
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT)
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_DEBUGGING_FEATURES)
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_DATE_TIME)
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_APPS)
            @Suppress("DEPRECATION")
            dpm.clearDeviceOwnerApp(context.packageName)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun setRestriction(
        dpm: DevicePolicyManager,
        admin: ComponentName,
        restriction: String,
        enabled: Boolean,
    ) {
        if (enabled) {
            dpm.addUserRestriction(admin, restriction)
        } else {
            dpm.clearUserRestriction(admin, restriction)
        }
    }
}
