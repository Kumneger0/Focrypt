package com.focrypt.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.os.Build
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import java.util.concurrent.ConcurrentHashMap

data class InstalledApp(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
)

object InstalledAppsRepository {
    private val labelCache = ConcurrentHashMap<String, String>()

    fun loadLaunchableApps(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val launcherPkgs = getDefaultLauncherPackages(context)

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = queryActivities(pm, launcherIntent)

        val byPackage = LinkedHashMap<String, InstalledApp>()
        for (info in resolveInfos) {
            val activityInfo = info.activityInfo ?: continue
            val pkg = activityInfo.packageName ?: continue
            if (pkg == selfPkg || pkg in launcherPkgs) continue
            if (byPackage.containsKey(pkg)) continue

            val label = activityInfo.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            val icon = try {
                activityInfo.loadIcon(pm)
            } catch (_: Exception) {
                null
            }
            labelCache[pkg] = label
            byPackage[pkg] = InstalledApp(
                packageName = pkg,
                label = label,
                icon = icon,
            )
        }

        return byPackage.values.sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER) { it.label },
        )
    }

    fun loadLaunchablePackageNames(context: Context): Set<String> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val launcherPkgs = getDefaultLauncherPackages(context)
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = queryActivities(pm, launcherIntent)
        val packages = LinkedHashSet<String>()
        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == selfPkg || pkg in launcherPkgs) continue
            packages.add(pkg)
        }
        return packages
    }

    fun getSystemExemptPackages(context: Context): Set<String> {
        val exempt = LinkedHashSet<String>()
        exempt.add("com.android.systemui")
        exempt.add("android")
        exempt.addAll(getDefaultLauncherPackages(context))
        exempt.addAll(getDialerAndEmergencyPackages(context))
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (imm != null) {
            for (ime in imm.inputMethodList) {
                val imePkg = ime.packageName
                if (!imePkg.isNullOrBlank()) {
                    exempt.add(imePkg)
                }
            }
        }
        return exempt
    }

    fun getDefaultLauncherPackages(context: Context): Set<String> {
        val pm = context.packageManager
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val result = LinkedHashSet<String>()
        for (info in queryActivities(pm, homeIntent)) {
            val pkg = info.activityInfo?.packageName
            // Exclude Android's direct-boot FallbackHome in com.android.settings so Settings is never treated as a launcher.
            if (!pkg.isNullOrBlank() && pkg != "android" && pkg != "com.android.settings") {
                result.add(pkg)
            }
        }
        return result
    }

    fun getDialerAndEmergencyPackages(context: Context): Set<String> {
        val pm = context.packageManager
        val result = LinkedHashSet<String>(CORE_TELECOM_AND_EMERGENCY_PACKAGES)
        val dialIntent = Intent(Intent.ACTION_DIAL)
        val emergencyIntent = Intent("android.intent.action.DIAL_EMERGENCY")
        for (info in queryActivities(pm, dialIntent) + queryActivities(pm, emergencyIntent)) {
            val pkg = info.activityInfo?.packageName
            if (!pkg.isNullOrBlank()) {
                result.add(pkg)
            }
        }
        runCatching {
            val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            telecom?.defaultDialerPackage?.takeIf { it.isNotBlank() }?.let { result.add(it) }
        }
        return result
    }

    fun getAppLabel(context: Context, packageName: String): String {
        labelCache[packageName]?.let { return it }
        val pm = context.packageManager
        val resolved = try {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() } ?: packageName
        } catch (_: Exception) {
            packageName
        }
        labelCache[packageName] = resolved
        return resolved
    }

    private fun queryActivities(pm: PackageManager, intent: Intent): List<ResolveInfo> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private val CORE_TELECOM_AND_EMERGENCY_PACKAGES = setOf(
        "com.android.server.telecom",
        "com.android.phone",
        "com.android.incallui",
        "com.samsung.android.incallui",
        "com.google.android.dialer",
        "com.android.emergency",
        "com.samsung.android.emergency",
    )
}
