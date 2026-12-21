package com.focrypt.app.domain

import java.util.Locale

class PasswordTamperPolicy(
    private val selfPackageName: String,
    private val selfAppName: String = "Focrypt",
) : TamperPolicy {

    private val selfAppLower = selfAppName.lowercase(Locale.ROOT)
    private val selfPkgLower = selfPackageName.lowercase(Locale.ROOT)

    override fun canModifyConfiguration(
        config: BlockerConfig,
        activeSchedules: List<BlockSchedule>,
        nowEpochMs: Long,
    ): Boolean {
        return !config.tamperConfig.isLocked()
    }

    override fun evaluateTamperBlock(
        context: ForegroundContext,
        config: BlockerConfig,
        activeSchedules: List<BlockSchedule>,
        nowEpochMs: Long,
        hasExceededUsageLimit: Boolean,
    ): BlockDecision.Blocked? {
        val tamper = config.tamperConfig
        val permanentLock = tamper.isLocked()
        val hasActiveBlockingSession = activeSchedules.any { it.hasBlockingEffect } ||
            (config.quickLock?.isActive(nowEpochMs) == true) ||
            hasExceededUsageLimit
        val activeOnlyGuard = !permanentLock && tamper.guardDuringActiveLock && hasActiveBlockingSession
        if (!permanentLock && !activeOnlyGuard) {
            return null
        }

        val effectiveTamper = if (permanentLock) {
            tamper
        } else {
            TamperConfig(
                enabled = true,
                blockDeveloperOptions = false,
                blockDateAndTime = true,
                blockLanguageSettings = false,
                blockAppStores = false,
            )
        }
        val blockAppStoresNow = effectiveTamper.blockAppStores && hasActiveBlockingSession

        val pkg = context.packageName ?: return null
        if (pkg == SETTINGS_INTELLIGENCE_PACKAGE) {
            return null
        }

        val clsLower = context.className.orEmpty().lowercase(Locale.ROOT)
        val titleLower = context.windowTitle.orEmpty().lowercase(Locale.ROOT)
        val textsLower = context.visibleTexts
            .asSequence()
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toList()
        val combinedText = buildString {
            if (titleLower.isNotEmpty()) append(titleLower).append('\n')
            for (t in textsLower) {
                append(t).append('\n')
            }
        }

        val reason = when (pkg) {
            in DUAL_MESSENGER_PACKAGES -> if (permanentLock) TamperBlockReason.SYSTEM_BYPASS_SETTINGS else null
            in APP_STORE_PACKAGES -> if (blockAppStoresNow) TamperBlockReason.APP_STORES else null
            in INSTALLER_PACKAGES -> evaluateInstaller(clsLower, combinedText, blockAppStoresNow)
            SETTINGS_PACKAGE -> evaluateSettings(
                clsLower = clsLower,
                titleLower = titleLower,
                textsLower = textsLower,
                combinedText = combinedText,
                tamper = effectiveTamper,
                blockSystemBypass = permanentLock,
            )
            else -> null
        } ?: return null

        return BlockDecision.Blocked(
            packageName = pkg,
            activeSchedules = activeSchedules,
            source = BlockSource.TAMPER_PROTECTION,
            tamperReason = reason,
        )
    }

    private fun evaluateInstaller(
        clsLower: String,
        combinedText: String,
        blockAppStoresNow: Boolean,
    ): TamperBlockReason? {
        val mentionsSelf = selfAppLower in combinedText || selfPkgLower in combinedText
        val isUninstall = "uninstall" in clsLower ||
            "uninstall" in combinedText ||
            "remove" in combinedText ||
            "delete" in combinedText
        if (mentionsSelf && isUninstall) {
            return TamperBlockReason.UNINSTALL_SELF
        }
        if (blockAppStoresNow && !isUninstall) {
            val isInstall = "install" in clsLower || "install" in combinedText
            if (isInstall) {
                return TamperBlockReason.APP_STORES
            }
        }
        return null
    }

    private fun evaluateSettings(
        clsLower: String,
        titleLower: String,
        textsLower: List<String>,
        combinedText: String,
        tamper: TamperConfig,
        blockSystemBypass: Boolean,
    ): TamperBlockReason? {
        val isHomepage = isSettingsHomepage(clsLower)

        if ("deviceadmin" in clsLower) {
            return TamperBlockReason.DEVICE_ADMIN
        }
        if ("device admin apps" in combinedText ||
            "device administrator" in combinedText ||
            "deactivate this device admin" in combinedText ||
            (selfAppLower in combinedText && (
                "deactivate" in combinedText ||
                    "remove active admin" in combinedText
                ))
        ) {
            return TamperBlockReason.DEVICE_ADMIN
        }

        if (tamper.blockDeveloperOptions) {
            if ("developmentsettings" in clsLower) {
                return TamperBlockReason.DEVELOPER_OPTIONS
            }
            if (!isHomepage && (
                    "developer options" in titleLower ||
                        textsLower.take(5).any { "developer options" in it } ||
                        "usb debugging" in combinedText ||
                        "revoke usb debugging" in combinedText ||
                        "wireless debugging" in combinedText ||
                        "oem unlocking" in combinedText
                    )
            ) {
                return TamperBlockReason.DEVELOPER_OPTIONS
            }
        }

        if (tamper.blockDateAndTime) {
            if ("datetime" in clsLower) {
                return TamperBlockReason.DATE_AND_TIME
            }
            if (!isHomepage && (
                    "date and time" in titleLower ||
                        "date & time" in titleLower ||
                        (("date and time" in combinedText || "date & time" in combinedText) &&
                            ("automatic date" in combinedText ||
                                "set date" in combinedText ||
                                "set time" in combinedText ||
                                "time zone" in combinedText))
                    )
            ) {
                return TamperBlockReason.DATE_AND_TIME
            }
        }

        if (tamper.blockLanguageSettings) {
            if ("languagesettings" in clsLower ||
                "languageandinput" in clsLower ||
                "localepicker" in clsLower
            ) {
                return TamperBlockReason.LANGUAGE_SETTINGS
            }
            if (!isHomepage && (
                    "language" in titleLower ||
                        "add language" in combinedText
                    )
            ) {
                return TamperBlockReason.LANGUAGE_SETTINGS
            }
        }

        val mentionsSelf = selfAppLower in combinedText || selfPkgLower in combinedText
        if (mentionsSelf) {
            val onSpecialAccessSelfDetail =
                "permit usage access" in combinedText ||
                    "permit access to app usage data" in combinedText ||
                    "allow usage tracking" in combinedText ||
                    "usage access allows an app to track" in combinedText ||
                    "app usage data allows an app to track" in combinedText ||
                    "allow notification access" in combinedText ||
                    "$selfAppLower notification filter" in combinedText ||
                    ("notification read, reply" in combinedText && "real-time" in combinedText) ||
                    "allow do not disturb" in combinedText ||
                    "turn do not disturb on or off" in combinedText ||
                    "allow setting alarms and reminders" in combinedText ||
                    "allow display over other apps" in combinedText ||
                    "allow background usage" in combinedText
            if ("installedappdetails" in clsLower ||
                "force stop" in combinedText ||
                "app info" in combinedText ||
                "clear data" in combinedText ||
                "clear cache" in combinedText ||
                "restricted settings" in combinedText ||
                onSpecialAccessSelfDetail ||
                ("uninstall" in combinedText && "accessibility" !in combinedText)
            ) {
                return TamperBlockReason.APP_INFO_SELF
            }

            // Block only Focrypt's own accessibility detail page, never the general Accessibility
            // screens or the installed-services list that merely mention Focrypt among other apps.
            val onSelfDetailPage = selfAppLower in titleLower ||
                "use $selfAppLower" in combinedText ||
                "turn off $selfAppLower" in combinedText ||
                "stop $selfAppLower" in combinedText ||
                "$selfAppLower shortcut" in combinedText ||
                "$selfAppLower app blocker shortcut" in combinedText ||
                "about $selfAppLower" in combinedText ||
                "detects when a user-selected blocked app" in combinedText ||
                "does not transmit any data" in combinedText ||
                "full control of your device" in combinedText
            if (onSelfDetailPage) {
                return TamperBlockReason.ACCESSIBILITY_SETTINGS
            }
        }

        val isDialogClass = "alertdialog" in clsLower || "dialog" in clsLower
        val isResetAppPreferencesDialog = "reset app preferences?" in combinedText ||
            "reset all your preferences for" in combinedText ||
            "reset all preferences for" in combinedText ||
            ("disabled apps" in combinedText && "permission restrictions" in combinedText) ||
            ("background data restrictions for apps" in combinedText && "reset" in combinedText) ||
            ("reset app preferences" in combinedText && (
                isDialogClass ||
                    "reset apps" in combinedText ||
                    "reset all preferences" in combinedText ||
                    "permission restrictions" in combinedText ||
                    "disabled apps" in combinedText ||
                    "background data" in combinedText
                ))
        if (isResetAppPreferencesDialog || "reset accessibility settings" in combinedText) {
            return TamperBlockReason.SYSTEM_BYPASS_SETTINGS
        }

        if (!isHomepage) {
            // Close the Apps overflow menu that holds the "Reset app preferences" item.
            // Compose popups report a generic view class, so also match the menu label.
            val isResetMenuPopup = "reset app preferences" in combinedText && (
                "popupwindow" in clsLower ||
                    "popupmenu" in clsLower ||
                    "show system" in combinedText
                )
            val isResetOptionsScreen = "resetdashboard" in clsLower ||
                "resetapppreferences" in clsLower ||
                "resetoptions" in clsLower ||
                "reset options" in titleLower ||
                textsLower.take(2).any { it == "reset options" } ||
                ("reset app preferences" in combinedText && (
                    "reset wi-fi" in combinedText ||
                        "reset mobile" in combinedText ||
                        "reset bluetooth" in combinedText ||
                        "erase all data" in combinedText ||
                        "factory data reset" in combinedText ||
                        "reset all settings" in combinedText
                    ))
            if (isResetMenuPopup || isResetOptionsScreen) {
                return TamperBlockReason.SYSTEM_BYPASS_SETTINGS
            }
        }

        if (blockSystemBypass && !isHomepage) {
            if ("dualmessenger" in clsLower || "dual messenger" in combinedText) {
                return TamperBlockReason.SYSTEM_BYPASS_SETTINGS
            }
            if ("securefolder" in clsLower ||
                "secure folder" in titleLower ||
                textsLower.take(5).any { "secure folder" in it }
            ) {
                return TamperBlockReason.SYSTEM_BYPASS_SETTINGS
            }
            if ("usersettings" in clsLower ||
                "multiple users" in combinedText ||
                ("guest" in combinedText && "add user" in combinedText)
            ) {
                return TamperBlockReason.SYSTEM_BYPASS_SETTINGS
            }
            if ("masterclear" in clsLower ||
                "factory data reset" in combinedText ||
                "erase all data" in combinedText ||
                "reset all settings" in combinedText
            ) {
                return TamperBlockReason.SYSTEM_BYPASS_SETTINGS
            }
        }

        return null
    }

    private fun isSettingsHomepage(clsLower: String): Boolean {
        return clsLower == "com.android.settings.settings" ||
            clsLower.endsWith(".settingshomepageactivity") ||
            clsLower.endsWith(".toplevelsettings")
    }

    companion object {
        const val SETTINGS_PACKAGE = "com.android.settings"
        const val SETTINGS_INTELLIGENCE_PACKAGE = "com.android.settings.intelligence"

        val INSTALLER_PACKAGES = setOf(
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.samsung.android.packageinstaller",
        )

        val APP_STORE_PACKAGES = setOf(
            "com.android.vending",
            "com.sec.android.app.samsungapps",
        )

        val DUAL_MESSENGER_PACKAGES = setOf(
            "com.samsung.android.da.daagent",
        )
    }
}
