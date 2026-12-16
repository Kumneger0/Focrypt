package com.focrypt.app.service

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.focrypt.app.FocryptApp
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.BlockDecision
import com.focrypt.app.domain.BlockSource
import java.time.ZonedDateTime

class FocryptNotificationListenerService : NotificationListenerService() {

    private var exemptPackages: Set<String> = DEFAULT_EXEMPT_PACKAGES
    private var essentialPackages: Set<String> = emptySet()

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
        exemptPackages = InstalledAppsRepository.getSystemExemptPackages(this)
        essentialPackages = InstalledAppsRepository.getEssentialUtilityPackages(this)
        sweepActiveNotifications()
    }

    override fun onListenerDisconnected() {
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.isOngoing) return
        val app = application as? FocryptApp ?: return
        val config = app.configRepository.getConfig()
        if (!config.hideBlockedNotifications) return
        if (shouldHideNotification(app, sbn.packageName)) {
            runCatching { cancelNotification(sbn.key) }
        }
    }

    private fun sweepActiveNotifications() {
        val app = application as? FocryptApp ?: return
        val config = app.configRepository.getConfig()
        if (!config.hideBlockedNotifications) return
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        for (sbn in active) {
            if (sbn.isOngoing) continue
            if (shouldHideNotification(app, sbn.packageName)) {
                runCatching { cancelNotification(sbn.key) }
            }
        }
    }

    private fun shouldHideNotification(app: FocryptApp, pkg: String?): Boolean {
        if (pkg.isNullOrBlank() || pkg == packageName || pkg in exemptPackages) {
            return false
        }
        val config = app.configRepository.getConfig()
        val now = ZonedDateTime.now()
        val usage = if (config.usageLimits.any { it.enabled && it.hasLimitConfigured }) {
            app.usageTracker.getTodayUsage(now)
        } else {
            emptyMap()
        }
        val decision = app.decisionEngine.evaluate(
            packageName = pkg,
            className = null,
            config = config,
            now = now,
            systemExemptPackages = exemptPackages,
            usageByPackage = usage,
            essentialPackages = essentialPackages,
            isLaunchablePackage = { InstalledAppsRepository.hasLauncherActivity(this, it) },
        )
        return decision is BlockDecision.Blocked && decision.source != BlockSource.TAMPER_PROTECTION
    }

    companion object {
        private val DEFAULT_EXEMPT_PACKAGES = setOf(
            "com.android.systemui",
            "android",
        )

        @Volatile
        private var activeInstance: FocryptNotificationListenerService? = null

        fun syncNow() {
            activeInstance?.sweepActiveNotifications()
        }
    }
}
