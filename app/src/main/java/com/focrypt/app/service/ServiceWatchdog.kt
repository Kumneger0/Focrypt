package com.focrypt.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.domain.ServiceWatchdogPolicy
import com.focrypt.app.ui.MainActivity

object ServiceWatchdog {

    private const val PREFS_NAME = "focrypt_watchdog"
    private const val KEY_LAST_NOTIFIED_MS = "last_notified_epoch_ms"
    private const val CHANNEL_ID = "focrypt_watchdog"
    private const val NOTIFICATION_ID = 7101

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        return nm.areNotificationsEnabled()
    }

    fun checkAndNotify(context: Context, forceUnbound: Boolean = false) {
        val app = context.applicationContext as? FocryptApp ?: return
        val config = app.configRepository.getConfig()
        val nowMs = System.currentTimeMillis()
        val serviceEnabled = AccessibilityStatusHelper.isServiceEnabled(app)
        val serviceRunning = if (forceUnbound) false else AccessibilityStatusHelper.isServiceRunning()

        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastNotified = prefs.getLong(KEY_LAST_NOTIFIED_MS, 0L)

        val shouldAlert = ServiceWatchdogPolicy.shouldNotify(
            watchdogEnabled = config.watchdogAlertsEnabled,
            config = config,
            serviceEnabled = serviceEnabled,
            serviceRunning = serviceRunning,
            lastNotifiedEpochMs = lastNotified,
            nowEpochMs = nowMs,
        )
        if (!shouldAlert || !canPostNotifications(app)) {
            return
        }

        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(app, nm)

        val launchIntent = Intent(app, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val contentIntent = PendingIntent.getActivity(
            app,
            NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = Notification.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_focrypt_mark)
            .setContentTitle(app.getString(R.string.watchdog_notif_title))
            .setContentText(app.getString(R.string.watchdog_notif_body))
            .setStyle(
                Notification.BigTextStyle().bigText(app.getString(R.string.watchdog_notif_body)),
            )
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()

        nm.notify(NOTIFICATION_ID, notification)
        prefs.edit().putLong(KEY_LAST_NOTIFIED_MS, nowMs).apply()
    }

    fun cancelNotification(context: Context) {
        val app = context.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(NOTIFICATION_ID)
    }

    private fun ensureChannel(context: Context, nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.watchdog_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.watchdog_channel_desc)
        }
        nm.createNotificationChannel(channel)
    }
}
