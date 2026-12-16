package com.focrypt.app.admin

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.util.Log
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

    private const val TAG = "FocryptDPC"
    private const val PREFS_NAME = "focrypt_device_owner"
    private const val KEY_SUSPENDED_PACKAGES = "suspended_packages"
    private const val KEY_UNSUSPENDABLE_PACKAGES = "unsuspendable_packages"
    private val suspensionLock = Any()

    private data class UnsuspendResult(
        val stillSuspended: Set<String>,
        val hitUnsupportedOperation: Boolean,
    )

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

        synchronized(suspensionLock) {
            val admin = adminComponent(appContext)
            val allLaunchable = InstalledAppsRepository.loadLaunchablePackageNames(appContext)
            val candidates = if (
                AppSuspensionPlanner.needsLaunchablePackagesList(
                    config = config,
                    now = now,
                    scheduleEvaluator = scheduleEvaluator,
                    breakEvaluator = breakEvaluator,
                )
            ) {
                allLaunchable
            } else {
                emptySet()
            }
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val exempt = InstalledAppsRepository.getSystemExemptPackages(appContext)
            val essential = InstalledAppsRepository.getEssentialUtilityPackages(appContext)
            val rememberedUnsuspendable = prefs.getStringSet(KEY_UNSUSPENDABLE_PACKAGES, emptySet())
                ?.toSet()
                .orEmpty()
            val nonSuspendable =
                InstalledAppsRepository.getNonSuspendablePackages(appContext) + rememberedUnsuspendable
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
                nonSuspendablePackages = nonSuspendable,
            )

            val previouslySuspended = prefs.getStringSet(KEY_SUSPENDED_PACKAGES, emptySet())
                ?.toSet()
                .orEmpty()
            val probeSet = (allLaunchable + previouslySuspended).filterTo(LinkedHashSet()) { pkg ->
                pkg.isNotBlank() && pkg != appContext.packageName
            }
            val actuallySuspended = probeSet.filterTo(LinkedHashSet()) { pkg ->
                isPackageSuspendedSafe(dpm, admin, pkg)
            }

            val toUnsuspend = (previouslySuspended + actuallySuspended) - desired
            val unsuspendResult = if (toUnsuspend.isNotEmpty()) {
                unsuspendPackagesResilient(dpm, admin, toUnsuspend)
            } else {
                UnsuspendResult(emptySet(), hitUnsupportedOperation = false)
            }
            if (unsuspendResult.hitUnsupportedOperation) {
                val remaining = (actuallySuspended - (toUnsuspend - unsuspendResult.stillSuspended)) +
                    unsuspendResult.stillSuspended
                if (remaining.isEmpty()) {
                    prefs.edit().remove(KEY_SUSPENDED_PACKAGES).commit()
                } else {
                    prefs.edit().putStringSet(KEY_SUSPENDED_PACKAGES, remaining).commit()
                }
                return@synchronized
            }

            val toSuspend = desired - actuallySuspended
            val failedToSuspend: Set<String> = if (toSuspend.isNotEmpty()) {
                try {
                    val rejected = dpm.setPackagesSuspended(admin, toSuspend.toTypedArray(), true)
                        .orEmpty()
                        .toSet()
                    if (rejected.isNotEmpty()) {
                        prefs.edit()
                            .putStringSet(KEY_UNSUSPENDABLE_PACKAGES, rememberedUnsuspendable + rejected)
                            .commit()
                        // Immediately strip un-suspendable packages so Android's DevicePolicyEngine
                        // does not retain stale entries in packagesSuspended.
                        runCatching {
                            dpm.setPackagesSuspended(admin, rejected.toTypedArray(), false)
                        }
                    }
                    rejected
                } catch (err: UnsupportedOperationException) {
                    Log.w(TAG, "setPackagesSuspended(true) unsupported by OS", err)
                    toSuspend
                } catch (_: Exception) {
                    toSuspend
                }
            } else {
                emptySet()
            }

            val tracked = ((desired - failedToSuspend) + unsuspendResult.stillSuspended).toSet()
            if (tracked.isEmpty()) {
                prefs.edit().remove(KEY_SUSPENDED_PACKAGES).commit()
            } else {
                prefs.edit().putStringSet(KEY_SUSPENDED_PACKAGES, tracked).commit()
            }
        }
    }

    fun unsuspendAllManagedPackages(context: Context) {
        val appContext = context.applicationContext
        val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return
        synchronized(suspensionLock) {
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val previouslySuspended = prefs.getStringSet(KEY_SUSPENDED_PACKAGES, emptySet())
                ?.toSet()
                .orEmpty()
            if (dpm.isDeviceOwnerApp(appContext.packageName)) {
                val admin = adminComponent(appContext)
                val allLaunchable = InstalledAppsRepository.loadLaunchablePackageNames(appContext)
                val probeSet = (allLaunchable + previouslySuspended).filterTo(LinkedHashSet()) { pkg ->
                    pkg.isNotBlank() && pkg != appContext.packageName
                }
                val actuallySuspended = probeSet.filterTo(LinkedHashSet()) { pkg ->
                    isPackageSuspendedSafe(dpm, admin, pkg)
                }
                val toUnsuspend = previouslySuspended + actuallySuspended
                val stillSuspended = if (toUnsuspend.isNotEmpty()) {
                    unsuspendPackagesResilient(dpm, admin, toUnsuspend).stillSuspended
                } else {
                    emptySet()
                }
                if (stillSuspended.isEmpty()) {
                    prefs.edit().remove(KEY_SUSPENDED_PACKAGES).commit()
                } else {
                    prefs.edit().putStringSet(KEY_SUSPENDED_PACKAGES, stillSuspended).commit()
                }
            } else {
                prefs.edit().remove(KEY_SUSPENDED_PACKAGES).commit()
            }
        }
    }

    private fun isPackageSuspendedSafe(
        dpm: DevicePolicyManager,
        admin: ComponentName,
        pkg: String,
    ): Boolean {
        return runCatching { dpm.isPackageSuspended(admin, pkg) }.getOrDefault(false)
    }

    private fun unsuspendPackagesResilient(
        dpm: DevicePolicyManager,
        admin: ComponentName,
        packages: Set<String>,
    ): UnsuspendResult {
        if (packages.isEmpty()) return UnsuspendResult(emptySet(), hitUnsupportedOperation = false)

        fun collectStillSuspended(): Set<String> = packages.filterTo(LinkedHashSet()) { pkg ->
            isPackageSuspendedSafe(dpm, admin, pkg)
        }

        val bulkFailed: Set<String> = try {
            dpm.setPackagesSuspended(admin, packages.toTypedArray(), false).orEmpty().toSet()
        } catch (err: UnsupportedOperationException) {
            Log.w(TAG, "setPackagesSuspended(false) unsupported by OS", err)
            return UnsuspendResult(collectStillSuspended(), hitUnsupportedOperation = true)
        } catch (_: Exception) {
            packages
        }

        for (pkg in bulkFailed) {
            try {
                dpm.setPackagesSuspended(admin, arrayOf(pkg), false)
            } catch (err: UnsupportedOperationException) {
                Log.w(TAG, "setPackagesSuspended(false) unsupported by OS", err)
                return UnsuspendResult(collectStillSuspended(), hitUnsupportedOperation = true)
            } catch (_: Exception) {
                // Continue trying remaining packages.
            }
        }

        val stuck = collectStillSuspended()
        if (stuck.isNotEmpty()) {
            // Android 14+ DevicePolicyEngine treats setPackagesSuspended(false) as a no-op if its
            // internal policy set drifted from PackageManager. Re-adding and immediately removing
            // forces PackageSuspender to compute a non-empty diff and clear PackageManager.
            try {
                dpm.setPackagesSuspended(admin, stuck.toTypedArray(), true)
                val retryFailed = dpm.setPackagesSuspended(admin, stuck.toTypedArray(), false)
                    .orEmpty()
                    .toSet()
                for (pkg in retryFailed) {
                    dpm.setPackagesSuspended(admin, arrayOf(pkg), true)
                    dpm.setPackagesSuspended(admin, arrayOf(pkg), false)
                }
            } catch (err: UnsupportedOperationException) {
                Log.w(TAG, "setPackagesSuspended drift recovery unsupported by OS", err)
                return UnsuspendResult(collectStillSuspended(), hitUnsupportedOperation = true)
            } catch (_: Exception) {
                // Fall through to final state check.
            }
        }

        return UnsuspendResult(collectStillSuspended(), hitUnsupportedOperation = false)
    }

    fun clearDeviceOwner(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        if (!dpm.isDeviceOwnerApp(context.packageName)) return true

        val admin = adminComponent(context)
        return try {
            unsuspendAllManagedPackages(context)
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_UNSUSPENDABLE_PACKAGES)
                .commit()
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
