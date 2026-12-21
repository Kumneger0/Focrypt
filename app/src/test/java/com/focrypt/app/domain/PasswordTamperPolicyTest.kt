package com.focrypt.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

class PasswordTamperPolicyTest {

    private val policy = PasswordTamperPolicy(
        selfPackageName = "com.focrypt.app",
        selfAppName = "Focrypt",
    )

    private val nowMs = 1_700_000_000_000L

    private fun lockedConfig(
        blockDev: Boolean = true,
        blockDateTime: Boolean = true,
        blockLanguage: Boolean = true,
        blockAppStores: Boolean = false,
    ): BlockerConfig {
        val hashed = PasscodeHasher.hash("1234")
        return BlockerConfig(
            schedules = emptyList(),
            tamperConfig = TamperConfig(
                enabled = true,
                passcodeHash = hashed.hashBase64,
                passcodeSalt = hashed.saltBase64,
                blockDeveloperOptions = blockDev,
                blockDateAndTime = blockDateTime,
                blockLanguageSettings = blockLanguage,
                blockAppStores = blockAppStores,
            ),
        )
    }

    @Test
    fun enforcesAllTimeEvenWithoutActiveSchedules() {
        val config = lockedConfig()
        val result = policy.evaluateTamperBlock(
            context = ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.Settings\$DevelopmentSettingsDashboardActivity",
            ),
            config = config,
            activeSchedules = emptyList(),
            nowEpochMs = nowMs,
        )

        assertEquals(TamperBlockReason.DEVELOPER_OPTIONS, result?.tamperReason)
        assertEquals(BlockSource.TAMPER_PROTECTION, result?.source)
        assertFalse(policy.canModifyConfiguration(config, emptyList(), nowMs))
    }

    @Test
    fun blocksProtectedSettingsScreensAndSelfUninstall() {
        val config = lockedConfig()

        val devBySubSettingsText = policy.evaluateTamperBlock(
            context = ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "Developer options",
                visibleTexts = listOf("Developer options", "USB debugging"),
            ),
            config = config,
            activeSchedules = emptyList(),
            nowEpochMs = nowMs,
        )
        assertEquals(TamperBlockReason.DEVELOPER_OPTIONS, devBySubSettingsText?.tamperReason)

        val deviceAdmin = policy.evaluateTamperBlock(
            context = ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.Settings\$DeviceAdminSettingsActivity",
            ),
            config = config,
            activeSchedules = emptyList(),
            nowEpochMs = nowMs,
        )
        assertEquals(TamperBlockReason.DEVICE_ADMIN, deviceAdmin?.tamperReason)

        val samsungAdminDetail = policy.evaluateTamperBlock(
            context = ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.samsung.android.settings.applications.specialaccess.SecDeviceAdminAdd",
            ),
            config = config,
            activeSchedules = emptyList(),
            nowEpochMs = nowMs,
        )
        assertEquals(TamperBlockReason.DEVICE_ADMIN, samsungAdminDetail?.tamperReason)

        val appInfoSelf = policy.evaluateTamperBlock(
            context = ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.applications.InstalledAppDetails",
                visibleTexts = listOf("App info", "Focrypt", "Force stop", "Uninstall"),
            ),
            config = config,
            activeSchedules = emptyList(),
            nowEpochMs = nowMs,
        )
        assertEquals(TamperBlockReason.APP_INFO_SELF, appInfoSelf?.tamperReason)

        val accessibilitySelf = policy.evaluateTamperBlock(
            context = ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "Focrypt App Blocker",
                visibleTexts = listOf("Focrypt App Blocker", "Turn off", "Accessibility"),
            ),
            config = config,
            activeSchedules = emptyList(),
            nowEpochMs = nowMs,
        )
        assertEquals(TamperBlockReason.ACCESSIBILITY_SETTINGS, accessibilitySelf?.tamperReason)

        // General Accessibility screen: Focrypt is listed among installed services, and
        // another service has a "Turn off" toggle. Must NOT block — only Focrypt's own
        // accessibility detail page is guarded.
        val accessibilityGeneralList = policy.evaluateTamperBlock(
            context = ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "Accessibility",
                visibleTexts = listOf(
                    "Accessibility",
                    "Installed services",
                    "Focrypt App Blocker",
                    "Turn off TalkBack",
                    "TalkBack",
                ),
            ),
            config = config,
            activeSchedules = emptyList(),
            nowEpochMs = nowMs,
        )
        assertNull(accessibilityGeneralList?.tamperReason)

        val uninstallSelf = policy.evaluateTamperBlock(
            context = ForegroundContext(
                packageName = "com.google.android.packageinstaller",
                className = "com.android.packageinstaller.UninstallerActivity",
                visibleTexts = listOf("Focrypt", "Do you want to uninstall this app?", "Uninstall"),
            ),
            config = config,
            activeSchedules = emptyList(),
            nowEpochMs = nowMs,
        )
        assertEquals(TamperBlockReason.UNINSTALL_SELF, uninstallSelf?.tamperReason)

        val dateTime = policy.evaluateTamperBlock(
            context = ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.Settings\$DateTimeSettingsActivity",
            ),
            config = config,
            activeSchedules = emptyList(),
            nowEpochMs = nowMs,
        )
        assertEquals(TamperBlockReason.DATE_AND_TIME, dateTime?.tamperReason)

        val language = policy.evaluateTamperBlock(
            context = ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.Settings\$LanguageSettingsActivity",
            ),
            config = config,
            activeSchedules = emptyList(),
            nowEpochMs = nowMs,
        )
        assertEquals(TamperBlockReason.LANGUAGE_SETTINGS, language?.tamperReason)
    }

    @Test
    fun allowsNormalSettingsSearchHomepageWifiAndOtherApps() {
        val config = lockedConfig()

        // Settings search app
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_INTELLIGENCE_PACKAGE,
                    className = "com.android.settings.intelligence.search.SearchActivity",
                    visibleTexts = listOf("USB debugging", "Developer options"),
                ),
                config,
                emptyList(),
                nowMs,
            ),
        )

        // Settings homepage
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.Settings",
                    visibleTexts = listOf("Connections", "Developer options", "Date and time"),
                ),
                config,
                emptyList(),
                nowMs,
            ),
        )

        // Wi-Fi settings
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.Settings\$WifiSettingsActivity",
                    windowTitle = "Wi-Fi",
                    visibleTexts = listOf("Wi-Fi", "On"),
                ),
                config,
                emptyList(),
                nowMs,
            ),
        )

        // App info for another app
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.applications.InstalledAppDetails",
                    visibleTexts = listOf("App info", "Calculator", "Force stop", "Uninstall"),
                ),
                config,
                emptyList(),
                nowMs,
            ),
        )

        // Uninstall for another app
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = "com.google.android.packageinstaller",
                    className = "com.android.packageinstaller.UninstallerActivity",
                    visibleTexts = listOf("Calculator", "Uninstall"),
                ),
                config,
                emptyList(),
                nowMs,
            ),
        )
    }

    @Test
    fun allowsGeneralAccessibilityScreensButBlocksOnlyFocryptDetailPage() {
        val config = lockedConfig()

        fun eval(cls: String, title: String?, texts: List<String>) = policy.evaluateTamperBlock(
            ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = cls,
                windowTitle = title,
                visibleTexts = texts,
            ),
            config,
            emptyList(),
            nowMs,
        )

        // Top-level Accessibility page and installed-services list (Focrypt only listed among others)
        assertNull(
            eval(
                "com.android.settings.Settings\$AccessibilitySettingsActivity",
                "Accessibility",
                listOf("Accessibility", "Installed apps", "Screen reader", "Visibility enhancements"),
            ),
        )
        assertNull(
            eval(
                "com.android.settings.SubSettings",
                "Installed apps",
                listOf("Installed apps", "Focrypt App Blocker", "Off", "MacroDroid", "On", "Grammarly"),
            ),
        )
        // Another app's accessibility detail page stays accessible
        assertNull(
            eval(
                "com.android.settings.SubSettings",
                "MacroDroid",
                listOf("MacroDroid", "Use MacroDroid", "Shortcut"),
            ),
        )

        // Focrypt's own detail page is blocked (by title or by its toggle label)
        assertEquals(
            TamperBlockReason.ACCESSIBILITY_SETTINGS,
            eval(
                "com.android.settings.SubSettings",
                "Focrypt App Blocker",
                listOf("Focrypt App Blocker", "On"),
            )?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.ACCESSIBILITY_SETTINGS,
            eval(
                "com.android.settings.SubSettings",
                null,
                listOf("Use Focrypt App Blocker", "Shortcut"),
            )?.tamperReason,
        )
    }

    @Test
    fun respectsDisabledStateAndPerOptionToggles() {
        val devContext = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "com.android.settings.Settings\$DevelopmentSettingsDashboardActivity",
        )

        // When Tamper Protection is disabled
        val disabledConfig = BlockerConfig(tamperConfig = TamperConfig(enabled = false))
        assertNull(policy.evaluateTamperBlock(devContext, disabledConfig, emptyList(), nowMs))
        assertTrue(policy.canModifyConfiguration(disabledConfig, emptyList(), nowMs))

        // When enabled, stays locked across timestamps until explicitly disabled
        val enabledConfig = lockedConfig()
        assertEquals(
            TamperBlockReason.DEVELOPER_OPTIONS,
            policy.evaluateTamperBlock(devContext, enabledConfig, emptyList(), nowMs + 3_600_000L)?.tamperReason,
        )
        assertFalse(policy.canModifyConfiguration(enabledConfig, emptyList(), nowMs + 3_600_000L))

        // Optional toggles disabled
        val optionalOff = lockedConfig(
            blockDev = false,
            blockDateTime = false,
            blockLanguage = false,
        )
        assertNull(policy.evaluateTamperBlock(devContext, optionalOff, emptyList(), nowMs))
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.Settings\$DateTimeSettingsActivity",
                ),
                optionalOff,
                emptyList(),
                nowMs,
            ),
        )
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.Settings\$LanguageSettingsActivity",
                ),
                optionalOff,
                emptyList(),
                nowMs,
            ),
        )
    }

    @Test
    fun blocksOneUiBypassScreensAndOptionalAppStores() {
        val standard = lockedConfig(blockAppStores = false)
        val storesLocked = lockedConfig(blockAppStores = true)

        // One UI Dual Messenger, Secure Folder, Multi-User, Factory Reset always blocked when locked
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(
                ForegroundContext(packageName = "com.samsung.android.da.daagent"),
                standard,
                emptyList(),
                nowMs,
            )?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.SubSettings",
                    windowTitle = "Secure Folder",
                    visibleTexts = listOf("Secure Folder"),
                ),
                standard,
                emptyList(),
                nowMs,
            )?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.Settings\$UserSettingsActivity",
                ),
                standard,
                emptyList(),
                nowMs,
            )?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.SubSettings",
                    visibleTexts = listOf("Factory data reset", "Erase all data"),
                ),
                standard,
                emptyList(),
                nowMs,
            )?.tamperReason,
        )

        // Play Store, Galaxy Store, and PackageInstaller installs allowed by default
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(packageName = "com.android.vending"),
                standard,
                emptyList(),
                nowMs,
            ),
        )
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = "com.google.android.packageinstaller",
                    className = "com.android.packageinstaller.InstallStart",
                    visibleTexts = listOf("Do you want to install this app?", "Install"),
                ),
                standard,
                emptyList(),
                nowMs,
            ),
        )

        // Allowed outside active locks even when blockAppStores = true
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(packageName = "com.android.vending"),
                storesLocked,
                emptyList(),
                nowMs,
            ),
        )
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(packageName = "com.sec.android.app.samsungapps"),
                storesLocked,
                emptyList(),
                nowMs,
            ),
        )
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = "com.google.android.packageinstaller",
                    className = "com.android.packageinstaller.InstallStart",
                    visibleTexts = listOf("Do you want to install this app?", "Install"),
                ),
                storesLocked,
                emptyList(),
                nowMs,
            ),
        )

        // Self-uninstall is still blocked 24/7 even outside active locks
        assertEquals(
            TamperBlockReason.UNINSTALL_SELF,
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = "com.google.android.packageinstaller",
                    className = "com.android.packageinstaller.UninstallerActivity",
                    visibleTexts = listOf("Focrypt", "Do you want to uninstall this app?"),
                ),
                storesLocked,
                emptyList(),
                nowMs,
            )?.tamperReason,
        )

        val activeSchedule = BlockSchedule(
            id = "s-app-stores",
            name = "Focus",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.MONDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 17 * 60,
            blockedPackages = setOf("com.example.ig"),
        )

        // Allowed during active schedule when blockAppStores = false
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(packageName = "com.android.vending"),
                standard,
                listOf(activeSchedule),
                nowMs,
            ),
        )

        // Blocked when blockAppStores = true AND an active schedule is running
        assertEquals(
            TamperBlockReason.APP_STORES,
            policy.evaluateTamperBlock(
                ForegroundContext(packageName = "com.android.vending"),
                storesLocked,
                listOf(activeSchedule),
                nowMs,
            )?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.APP_STORES,
            policy.evaluateTamperBlock(
                ForegroundContext(packageName = "com.sec.android.app.samsungapps"),
                storesLocked,
                listOf(activeSchedule),
                nowMs,
            )?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.APP_STORES,
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = "com.google.android.packageinstaller",
                    className = "com.android.packageinstaller.InstallStart",
                    visibleTexts = listOf("Do you want to install this app?", "Install"),
                ),
                storesLocked,
                listOf(activeSchedule),
                nowMs,
            )?.tamperReason,
        )

        // Blocked when blockAppStores = true AND Quick Focus Lock is active
        val quickLocked = storesLocked.copy(
            quickLock = QuickLockSession(
                blockedPackages = setOf("com.example.ig"),
                endsAtEpochMs = nowMs + 60_000L,
            ),
        )
        assertEquals(
            TamperBlockReason.APP_STORES,
            policy.evaluateTamperBlock(
                ForegroundContext(packageName = "com.android.vending"),
                quickLocked,
                emptyList(),
                nowMs,
            )?.tamperReason,
        )

        // Blocked when blockAppStores = true AND a daily usage limit is exceeded
        assertEquals(
            TamperBlockReason.APP_STORES,
            policy.evaluateTamperBlock(
                ForegroundContext(packageName = "com.android.vending"),
                storesLocked,
                emptyList(),
                nowMs,
                hasExceededUsageLimit = true,
            )?.tamperReason,
        )
    }

    @Test
    fun activeOnlyGuardProtectsSelfAndDateTimeWhileBlockingEvenWithoutPasscode() {
        val activeSchedule = BlockSchedule(
            id = "s1",
            name = "Work",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.MONDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 17 * 60,
            blockedPackages = setOf("com.example.ig"),
        )
        val emptyBlocklistSchedule = activeSchedule.copy(blockedPackages = emptySet())
        val guardOnConfig = BlockerConfig(
            schedules = listOf(activeSchedule),
            tamperConfig = TamperConfig(enabled = false, guardDuringActiveLock = true),
        )
        val guardOffConfig = guardOnConfig.copy(
            tamperConfig = TamperConfig(enabled = false, guardDuringActiveLock = false),
        )

        val appInfoCtx = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "com.android.settings.applications.InstalledAppDetails",
            visibleTexts = listOf("App info", "Focrypt", "Force stop"),
        )
        val a11ySelfCtx = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "com.android.settings.SubSettings",
            windowTitle = "Focrypt App Blocker",
            visibleTexts = listOf("Focrypt App Blocker", "On"),
        )
        val dateTimeCtx = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "com.android.settings.Settings\$DateTimeSettingsActivity",
        )
        val devCtx = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "com.android.settings.Settings\$DevelopmentSettingsDashboardActivity",
        )

        // When no active blocking schedule or QuickLock -> allows everything
        assertNull(policy.evaluateTamperBlock(appInfoCtx, guardOnConfig, emptyList(), nowMs))
        assertNull(policy.evaluateTamperBlock(appInfoCtx, guardOnConfig, listOf(emptyBlocklistSchedule), nowMs))

        // When blocking schedule is active -> blocks self app info, self a11y, date/time; allows dev options
        assertEquals(
            TamperBlockReason.APP_INFO_SELF,
            policy.evaluateTamperBlock(appInfoCtx, guardOnConfig, listOf(activeSchedule), nowMs)?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.ACCESSIBILITY_SETTINGS,
            policy.evaluateTamperBlock(a11ySelfCtx, guardOnConfig, listOf(activeSchedule), nowMs)?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.DATE_AND_TIME,
            policy.evaluateTamperBlock(dateTimeCtx, guardOnConfig, listOf(activeSchedule), nowMs)?.tamperReason,
        )
        assertNull(policy.evaluateTamperBlock(devCtx, guardOnConfig, listOf(activeSchedule), nowMs))

        // QuickLock active also activates guard
        val quickLockConfig = BlockerConfig(
            tamperConfig = TamperConfig(enabled = false, guardDuringActiveLock = true),
            quickLock = QuickLockSession(
                blockedPackages = emptySet(),
                blockMode = BlockMode.ALLOWLIST,
                endsAtEpochMs = nowMs + 60_000L,
            ),
        )
        assertEquals(
            TamperBlockReason.APP_INFO_SELF,
            policy.evaluateTamperBlock(appInfoCtx, quickLockConfig, emptyList(), nowMs)?.tamperReason,
        )

        // Guard disabled -> allows everything
        assertNull(policy.evaluateTamperBlock(appInfoCtx, guardOffConfig, listOf(activeSchedule), nowMs))
    }

    @Test
    fun blocksResetAppPreferencesAndResetOptionsWithoutFalsePositives() {
        val locked = lockedConfig()
        val activeSchedule = BlockSchedule(
            id = "s-reset",
            name = "Work",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.MONDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 17 * 60,
            blockedPackages = setOf("com.example.ig"),
        )
        val activeGuardConfig = BlockerConfig(
            schedules = listOf(activeSchedule),
            tamperConfig = TamperConfig(enabled = false, guardDuringActiveLock = true),
        )

        val aospResetDialog = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "androidx.appcompat.app.AlertDialog",
            visibleTexts = listOf(
                "Reset app preferences?",
                "This will reset all preferences for: Disabled apps, Disabled app notifications, Default applications, Background data restrictions, Any permission restrictions",
                "Cancel",
                "Reset apps",
            ),
        )
        val samsungResetDialog = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "androidx.appcompat.app.AlertDialog",
            visibleTexts = listOf(
                "Reset app preferences",
                "Reset all preferences for: Disabled apps, Any permission restrictions",
                "Cancel",
                "Reset",
            ),
        )
        val resetOptionsScreen = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "com.android.settings.Settings\$ResetDashboardActivity",
            windowTitle = "Reset options",
            visibleTexts = listOf("Reset options", "Reset app preferences", "Reset Wi-Fi, mobile & Bluetooth"),
        )
        val samsungResetAccessibility = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "com.android.settings.SubSettings",
            windowTitle = "Reset accessibility settings",
            visibleTexts = listOf("Reset accessibility settings", "Reset settings"),
        )

        // Blocked under permanent Tamper Protection
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(aospResetDialog, locked, emptyList(), nowMs)?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(samsungResetDialog, locked, emptyList(), nowMs)?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(resetOptionsScreen, locked, emptyList(), nowMs)?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(samsungResetAccessibility, locked, emptyList(), nowMs)?.tamperReason,
        )

        // Blocked under active-only guard during an active focus lock, allowed when no lock is active
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(aospResetDialog, activeGuardConfig, listOf(activeSchedule), nowMs)?.tamperReason,
        )
        assertNull(policy.evaluateTamperBlock(aospResetDialog, activeGuardConfig, emptyList(), nowMs))

        // Samsung One UI title-less confirmation dialog (omits "Reset app preferences" header)
        val samsungTitlelessResetDialog = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "com.android.settings.SubSettings",
            visibleTexts = listOf(
                "This will reset all your preferences for:\n\n" +
                    "• Disabled apps\n" +
                    "• Notification restrictions for apps\n" +
                    "• Default apps\n" +
                    "• Background data restrictions for apps\n" +
                    "• Permission restrictions\n\n" +
                    "You won't lose your existing app data.",
                "Cancel",
                "Reset",
            ),
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(samsungTitlelessResetDialog, locked, emptyList(), nowMs)?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(samsungTitlelessResetDialog, activeGuardConfig, listOf(activeSchedule), nowMs)?.tamperReason,
        )

        // General Samsung Apps screen stays accessible
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.SubSettings",
                    windowTitle = "Apps",
                    visibleTexts = listOf("Apps", "Choose default apps", "Samsung app settings", "Your apps (135)"),
                ),
                locked,
                emptyList(),
                nowMs,
            ),
        )

        // Dialog is blocked by its class even when the wording differs from AOSP.
        val dialogByClass = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "android.app.AlertDialog",
            visibleTexts = listOf("Reset app preferences", "Cancel", "Reset"),
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(dialogByClass, locked, emptyList(), nowMs)?.tamperReason,
        )

        // The Apps overflow menu that holds the reset item is blocked, so it can be closed.
        val appsOverflowMenu = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "android.widget.PopupWindow",
            visibleTexts = listOf("Show system", "Reset app preferences"),
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(appsOverflowMenu, locked, emptyList(), nowMs)?.tamperReason,
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(appsOverflowMenu, activeGuardConfig, listOf(activeSchedule), nowMs)?.tamperReason,
        )
        assertNull(policy.evaluateTamperBlock(appsOverflowMenu, activeGuardConfig, emptyList(), nowMs))

        // Compose popup menus report a generic view class; the menu label still blocks it.
        val composeResetMenu = ForegroundContext(
            packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
            className = "android.view.ViewGroup",
            visibleTexts = listOf("Show system", "Reset app preferences"),
        )
        assertEquals(
            TamperBlockReason.SYSTEM_BYPASS_SETTINGS,
            policy.evaluateTamperBlock(composeResetMenu, locked, emptyList(), nowMs)?.tamperReason,
        )

        // System menu with a "Reset options" row stays accessible (no false positive).
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.SubSettings",
                    windowTitle = "System",
                    visibleTexts = listOf("System", "Languages", "Gestures", "Date & time", "Backup", "Reset options"),
                ),
                locked,
                emptyList(),
                nowMs,
            ),
        )
    }

    @Test
    fun blocksFocryptSpecialAppAccessPagesWithoutBlockingListsOrOtherApps() {
        val locked = lockedConfig()
        val activeSchedule = BlockSchedule(
            id = "s-special",
            name = "Work",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.MONDAY),
            startMinuteOfDay = 9 * 60,
            endMinuteOfDay = 17 * 60,
            blockedPackages = setOf("com.example.ig"),
        )
        val activeGuardConfig = BlockerConfig(
            schedules = listOf(activeSchedule),
            tamperConfig = TamperConfig(enabled = false, guardDuringActiveLock = true),
        )

        val selfSpecialAccessPages = listOf(
            ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "Usage access",
                visibleTexts = listOf("Usage access", "Focrypt", "Permit usage access"),
            ),
            ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "App usage data",
                visibleTexts = listOf(
                    "App usage data",
                    "Focrypt",
                    "0.1.0",
                    "App usage data allows an app to track what other apps you’re using and how often",
                ),
            ),
            ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "Notification read, reply & control",
                visibleTexts = listOf(
                    "Notification read, reply & control",
                    "Focrypt",
                    "Focrypt Notification Filter",
                    "Real-time",
                    "See all apps",
                ),
            ),
            ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "Usage data access",
                visibleTexts = listOf("Usage data access", "Focrypt", "Allow usage tracking"),
            ),
            ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "Notification access",
                visibleTexts = listOf("Device & app notifications", "Focrypt", "Allow notification access"),
            ),
            ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "Do Not Disturb access",
                visibleTexts = listOf("Do Not Disturb access", "Focrypt", "Allow Do Not Disturb"),
            ),
            ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "Alarms & reminders",
                visibleTexts = listOf("Alarms & reminders", "Focrypt", "Allow setting alarms and reminders"),
            ),
            ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "Display over other apps",
                visibleTexts = listOf("Display over other apps", "Focrypt", "Allow display over other apps"),
            ),
            ForegroundContext(
                packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                className = "com.android.settings.SubSettings",
                windowTitle = "App battery usage",
                visibleTexts = listOf("App battery usage", "Focrypt", "Allow background usage"),
            ),
        )

        for (ctx in selfSpecialAccessPages) {
            assertEquals(
                TamperBlockReason.APP_INFO_SELF,
                policy.evaluateTamperBlock(ctx, locked, emptyList(), nowMs)?.tamperReason,
            )
            assertEquals(
                TamperBlockReason.APP_INFO_SELF,
                policy.evaluateTamperBlock(ctx, activeGuardConfig, listOf(activeSchedule), nowMs)?.tamperReason,
            )
        }

        // General Usage access and Notification access lists mentioning Focrypt remain accessible
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.SubSettings",
                    windowTitle = "Usage access",
                    visibleTexts = listOf("Usage access", "Digital Wellbeing", "Allowed", "Focrypt", "Allowed"),
                ),
                locked,
                emptyList(),
                nowMs,
            ),
        )
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.Settings\$NotificationAccessSettingsActivity",
                    windowTitle = "Notification read, reply & control",
                    visibleTexts = listOf(
                        "Notification read, reply & control",
                        "Allowed",
                        "Focrypt",
                        "Android System Intelligence",
                        "Not allowed",
                    ),
                ),
                locked,
                emptyList(),
                nowMs,
            ),
        )

        // Another app's Usage access detail page remains accessible
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.SubSettings",
                    windowTitle = "Usage access",
                    visibleTexts = listOf("Usage access", "Digital Wellbeing", "Permit usage access"),
                ),
                locked,
                emptyList(),
                nowMs,
            ),
        )
    }

    @Test
    fun blocksSamsungSplitScreenTwoPaneAccessibilityAndDeviceAdminUnderHomepageClass() {
        val locked = lockedConfig()

        // Samsung One UI Accessibility detail page in split-screen (windowTitle="Settings", hosted under homepage class)
        assertEquals(
            TamperBlockReason.ACCESSIBILITY_SETTINGS,
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.homepage.SettingsHomepageActivity",
                    windowTitle = "Settings",
                    visibleTexts = listOf(
                        "Focrypt App Blocker",
                        "On",
                        "Focrypt App Blocker shortcut",
                        "Detects when a user-selected blocked app or website enters the foreground",
                    ),
                ),
                locked,
                emptyList(),
                nowMs,
            )?.tamperReason,
        )

        // Samsung two-pane Device Admin detail page under SettingsHomepageActivity
        assertEquals(
            TamperBlockReason.DEVICE_ADMIN,
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.homepage.SettingsHomepageActivity",
                    windowTitle = "Settings",
                    visibleTexts = listOf("Device admin apps", "Focrypt", "Deactivate"),
                ),
                locked,
                emptyList(),
                nowMs,
            )?.tamperReason,
        )

        // Plain SettingsHomepageActivity remains unblocked
        assertNull(
            policy.evaluateTamperBlock(
                ForegroundContext(
                    packageName = PasswordTamperPolicy.SETTINGS_PACKAGE,
                    className = "com.android.settings.homepage.SettingsHomepageActivity",
                    visibleTexts = listOf("Connections", "Developer options", "Date and time", "Display"),
                ),
                locked,
                emptyList(),
                nowMs,
            ),
        )
    }
}
