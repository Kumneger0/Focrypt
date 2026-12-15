package com.focrypt.app.service

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.SystemClock
import com.focrypt.app.admin.SystemSecurityStatusHelper
import com.focrypt.app.domain.PackageUsageToday
import java.time.ZonedDateTime

class AppUsageTracker(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()

    @Volatile
    private var lastQueriedElapsedMs: Long = 0L

    @Volatile
    private var cachedUsage: Map<String, PackageUsageToday> = emptyMap()

    fun getTodayUsage(
        now: ZonedDateTime = ZonedDateTime.now(),
        forceRefresh: Boolean = false,
    ): Map<String, PackageUsageToday> {
        if (!SystemSecurityStatusHelper.hasUsageStatsPermission(appContext)) {
            return emptyMap()
        }
        val elapsed = SystemClock.elapsedRealtime()
        if (!forceRefresh && elapsed - lastQueriedElapsedMs < CACHE_TTL_MS) {
            return cachedUsage
        }
        val computed = queryTodayUsageInternal(now)
        synchronized(lock) {
            cachedUsage = computed
            lastQueriedElapsedMs = SystemClock.elapsedRealtime()
        }
        return computed
    }

    private fun queryTodayUsageInternal(now: ZonedDateTime): Map<String, PackageUsageToday> {
        val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyMap()
        val startOfDayMs = now.toLocalDate().atStartOfDay(now.zone).toInstant().toEpochMilli()
        val nowMs = now.toInstant().toEpochMilli()
        if (nowMs <= startOfDayMs) return emptyMap()

        return runCatching {
            val events = usm.queryEvents(startOfDayMs, nowMs) ?: return emptyMap()
            val event = UsageEvents.Event()

            val activeStartByPkg = HashMap<String, Long>()
            val totalDurationByPkg = HashMap<String, Long>()
            val launchCountByPkg = HashMap<String, Int>()
            var lastForegroundApp: String? = null

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val pkg = event.packageName ?: continue
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        if (pkg != lastForegroundApp) {
                            launchCountByPkg[pkg] = (launchCountByPkg[pkg] ?: 0) + 1
                            lastForegroundApp = pkg
                        }
                        if (!activeStartByPkg.containsKey(pkg)) {
                            activeStartByPkg[pkg] = event.timeStamp
                        }
                    }

                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.ACTIVITY_STOPPED -> {
                        val startedAt = activeStartByPkg.remove(pkg)
                        if (startedAt != null && event.timeStamp > startedAt) {
                            totalDurationByPkg[pkg] =
                                (totalDurationByPkg[pkg] ?: 0L) + (event.timeStamp - startedAt)
                        }
                    }
                }
            }

            for ((pkg, startedAt) in activeStartByPkg) {
                if (nowMs > startedAt) {
                    totalDurationByPkg[pkg] = (totalDurationByPkg[pkg] ?: 0L) + (nowMs - startedAt)
                }
            }

            val allPkgs = LinkedHashSet<String>(totalDurationByPkg.size + launchCountByPkg.size)
            allPkgs.addAll(totalDurationByPkg.keys)
            allPkgs.addAll(launchCountByPkg.keys)

            val result = HashMap<String, PackageUsageToday>(allPkgs.size)
            for (pkg in allPkgs) {
                result[pkg] = PackageUsageToday(
                    foregroundMs = totalDurationByPkg[pkg] ?: 0L,
                    launchCount = launchCountByPkg[pkg] ?: 0,
                )
            }
            result
        }.getOrElse { emptyMap() }
    }

    companion object {
        private const val CACHE_TTL_MS = 3_000L
    }
}
