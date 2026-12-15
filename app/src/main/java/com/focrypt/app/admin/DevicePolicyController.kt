package com.focrypt.app.admin

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.focrypt.app.R
import com.focrypt.app.domain.TamperConfig

object DevicePolicyController {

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
        nowEpochMs: Long = System.currentTimeMillis(),
    ) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return
        if (!dpm.isDeviceOwnerApp(context.packageName)) return

        val admin = adminComponent(context)
        val locked = tamperConfig.isLocked(nowEpochMs)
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
        } catch (_: Exception) {
            // Keep app resilient if OEM firmware rejects an optional user restriction.
        }
    }

    fun clearDeviceOwner(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        if (!dpm.isDeviceOwnerApp(context.packageName)) return true

        val admin = adminComponent(context)
        return try {
            dpm.setUninstallBlocked(admin, context.packageName, false)
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT)
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_DEBUGGING_FEATURES)
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_DATE_TIME)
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
