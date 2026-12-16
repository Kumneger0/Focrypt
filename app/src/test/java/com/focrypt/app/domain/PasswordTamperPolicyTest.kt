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
}
