package com.focrypt.app.domain

enum class TamperBlockReason {
    DEVELOPER_OPTIONS,
    DEVICE_ADMIN,
    ACCESSIBILITY_SETTINGS,
    APP_INFO_SELF,
    UNINSTALL_SELF,
    DATE_AND_TIME,
    LANGUAGE_SETTINGS,
    SYSTEM_BYPASS_SETTINGS,
    APP_STORES,
}

data class ForegroundContext(
    val packageName: String?,
    val className: String? = null,
    val windowTitle: String? = null,
    val visibleTexts: List<String> = emptyList(),
    val currentUrl: String? = null,
)

/**
 * Extension point for tamper protection (e.g., guarding Settings, Device Admin,
 * Developer Options, or uninstall dialogs) without rewriting the blocking decision engine.
 */
interface TamperPolicy {
    fun evaluateTamperBlock(
        context: ForegroundContext,
        config: BlockerConfig,
        activeSchedules: List<BlockSchedule>,
        nowEpochMs: Long,
        hasExceededUsageLimit: Boolean = false,
    ): BlockDecision.Blocked? = null

    fun canModifyConfiguration(
        config: BlockerConfig,
        activeSchedules: List<BlockSchedule>,
        nowEpochMs: Long,
    ): Boolean = true
}

object NoOpTamperPolicy : TamperPolicy
