# Focrypt

A minimal, lightweight native Android app blocker built with Kotlin and Android Views/XML, featuring **Option D Hybrid Tamper Protection** (Device Admin + Accessibility Settings Guard + local passcode lock, with automatic OS-level policy enforcement if promoted to Device Owner).

## Architecture

Focrypt keeps pure domain logic, local persistence, Device Policy control, accessibility foreground detection, and UI separate without heavy frameworks or background polling:

- **Domain (`app/src/main/java/com/focrypt/app/domain/`)** — Pure Kotlin + `java.time` / `javax.crypto` (zero Android imports):
  - `BlockSchedule`: Schedule model (`id`, `name`, `enabled`, `daysOfWeek`, `startMinuteOfDay`, `endMinuteOfDay`, per-schedule `blockedPackages`, optional `breakDurationMinutes` & `breakIntervalMinutes` capped at `1/3` of the interval), overnight/all-day classification, and formatting helpers.
  - `BlockerConfig`, `TamperConfig`, & `ScheduleBreakState`: Immutable configuration snapshot (`schedules`, `tamperConfig`, `breakStates`).
  - `ScheduleEvaluator`: Evaluates same-day (`[start, end)`), overnight (spanning midnight onto `today.minus(1)`), and 24-hour schedules in the device's `ZonedDateTime` (handles time zone changes and DST transitions automatically) and resolves `currentWindowStart(...)` for each occurrence.
  - `BreakEvaluator`: Evaluates per-schedule and combined scheduled breaks (`"Take Xm break every Ym"`), computing `Disabled`, `OnBreak`, `Available`, or `Cooldown` against the current schedule window start or last break end.
  - `PasscodeHasher`: Salted `PBKDF2WithHmacSHA256` (31,000 iterations, 16-byte `SecureRandom` salt, constant-time `MessageDigest.isEqual`), accepting 4+ digits or characters.
  - `TamperPolicy` & `PasswordTamperPolicy`: Guards protected Settings and Package Installer screens all-time while Tamper Protection is locked (or until `temporaryUnlockUntilEpochMs` expires) and gates `canModifyConfiguration(...)` for UI edits.
  - `BlockingDecisionEngine`: Evaluates blank package, self-app exemption, system/launcher/IME exemptions, `TamperPolicy` (always active when locked — never bypassed by breaks), active schedules targeting the foreground app (`packageName in schedule.blockedPackages`), and per-schedule break state (`AllowReason.ON_BREAK`).
- **Data (`app/src/main/java/com/focrypt/app/data/`)**:
  - `ConfigSerializer`: Versioned JSON serialization (`schemaVersion = 4`, migrating legacy `v1`–`v3` global `blockedPackages` onto existing schedules) plus `serializeBackup(...)` / `deserializeBackup(...)` (`BackupParseResult`) for portable schedule backups that never export passcodes or ephemeral break state.
  - `ConfigRepository`: `SharedPreferences`-backed store (`MODE_PRIVATE`) with a `@Volatile` in-memory `cachedConfig` for lock-free, zero-disk-I/O reads from the Accessibility Service hot path.
  - `InstalledAppsRepository`: Queries launchable apps via `<queries>` (`ACTION_MAIN` + `CATEGORY_LAUNCHER`), excludes Focrypt and user Home launchers (`CATEGORY_HOME`, explicitly filtering out Android's `com.android.settings/.FallbackHome` so Settings is never exempted), and caches resolved app labels in memory.
- **Admin (`app/src/main/java/com/focrypt/app/admin/`)**:
  - `FocryptDeviceAdminReceiver`: Minimal `DeviceAdminReceiver` (`BIND_DEVICE_ADMIN`) preventing direct uninstallation while active.
  - `DevicePolicyController`: Manages Device Admin status/deactivation and automatically applies/clears OS-level Device Owner restrictions (`setUninstallBlocked`, `DISALLOW_SAFE_BOOT`, `DISALLOW_DEBUGGING_FEATURES`, `DISALLOW_CONFIG_DATE_TIME`) when promoted via `dpm set-device-owner`.
  - `SystemSecurityStatusHelper`: Reads `Settings.Global.ADB_ENABLED`, `DEVELOPMENT_SETTINGS_ENABLED`, and `PowerManager.isIgnoringBatteryOptimizations`.
- **Service (`app/src/main/java/com/focrypt/app/service/`)**:
  - `AppBlockerAccessibilityService`: Event-driven foreground detector listening to `TYPE_WINDOW_STATE_CHANGED` and (only inside guarded Settings/Package Installer packages while Tamper Protection is locked, throttled at 150 ms) bounded `TYPE_WINDOW_CONTENT_CHANGED` scans (`<= 40` nodes, `<= 25` strings). Never reads window content on ordinary apps. When a blocked app enters the foreground during an active break, schedules a single `Handler.postDelayed` recheck for the break's expiry time so the app is re-blocked automatically even without switching screens.
  - `AccessibilityStatusHelper`: Checks `AccessibilityManager` + `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` and exposes live connection state.
- **UI (`app/src/main/java/com/focrypt/app/ui/`)**:
  - `MainActivity`: Clean Home screen with top **Settings** button, compact live protection status card, optional clickable USB Debugging warning strip when Tamper Protection is active, and the schedule list with per-schedule app counts and **Take Xm Break** / **End Break Early** controls.
  - `SettingsActivity`: Dedicated settings screen housing **Protection & Permissions** (Accessibility & Battery optimization status + shortcuts), **Tamper Protection** (Device Admin/Owner badge, live USB Debugging warning, passcode lock/unlock/disable), and **Backup & Restore** via Android's Storage Access Framework (`CreateDocument` / `OpenDocument` — zero storage permissions; Restore is guarded by Tamper Protection).
  - `TamperSetupDialog` & `PasscodeVerifyDialog`: Rotation-safe dialogs for activating Device Admin, checking USB Debugging, setting a 4+ char/digit passcode, 5-minute temporary unlock, and disabling protection.
  - `AppPickerActivity`: Background-loaded, searchable result-returning app selector invoked per schedule.
  - `ScheduleEditorDialog`: Rotation-safe `DialogFragment` for creating, editing, and deleting schedules, including per-schedule **Select Apps** and optional scheduled breaks (`Break (min)` and `Every (min)`).
  - `BlockedActivity`: Full-screen card blocking prompt (`excludeFromRecents="true"`, `taskAffinity="com.focrypt.app.blocker"`) displaying either blocked app + active schedule (with one-tap **Take Xm Break** when available or live cooldown countdown) or Tamper Protection lock reason, with Home and Focrypt navigation.

## Key Android API Decisions

- **Event-driven Accessibility (`typeWindowStateChanged|typeWindowContentChanged`)**: Avoids polling `UsageStatsManager` or running a foreground notification service. Window content inspection (`canRetrieveWindowContent="true"`) runs **exclusively** when `packageName` is Android Settings or a Package Installer **and** Tamper Protection is locked; Settings Search (`com.android.settings.intelligence`) and the Settings homepage remain unblocked so normal Settings stay usable.
- **No `QUERY_ALL_PACKAGES`, `INTERNET`, or `RECEIVE_BOOT_COMPLETED`**:
  - `<queries>` declares only `ACTION_MAIN` + `CATEGORY_LAUNCHER` and `ACTION_MAIN` + `CATEGORY_HOME`.
  - Zero network permissions or analytics dependencies.
  - Android automatically rebinds enabled `AccessibilityService` components after reboot and process restarts; `onServiceConnected()` warms `ConfigRepository.getConfig()` and syncs Device Owner restrictions if active.
- **Same-process `Application` singleton (`FocryptApp`)**: UI edits immediately update the `@Volatile` config cache read by `AppBlockerAccessibilityService` with no IPC overhead.

## Build, Test, and Install

Requirements: OpenJDK 17, Android SDK (`ANDROID_HOME` configured), and the included Gradle Wrapper (`Gradle 9.4.0`, AGP `9.1.0`).

```bash
# Run JVM unit tests (36 tests)
./gradlew testDebugUnitTest

# Build minified release APK (signed with debug key for local verification)
./gradlew assembleRelease

# Install release APK on a connected device
adb install -r app/build/outputs/apk/release/app-release.apk
```

> **Note on release signing:** `buildTypes.release` in [app/build.gradle.kts](file:///home/kumneger/projects/side-projects/Focrypt/app/build.gradle.kts) currently uses `signingConfigs.getByName("debug")` so the minified APK can be installed directly over ADB for MVP testing. Configure a dedicated release keystore before distributing outside local testing.

## Permissions & Setup on Android 13+ / Samsung One UI

Focrypt declares **no runtime permissions** and **no internet permission**.

1. Open **Focrypt**, tap **Enable Accessibility**, and turn on **Focrypt App Blocker**.
2. **Android 13 / 14+ sideloaded APKs ("Restricted settings"):** If Android disables the Accessibility switch, tap **App Info** in Focrypt's status banner (or **Settings → Apps → Focrypt**), tap the **⋮** menu, and choose **Allow restricted settings**, then return to Accessibility settings.
3. **Enable Tamper Protection (Hybrid Mode):**
   - Have a trusted friend or relative tap **Enable Tamper Protection**, tap **Activate Device Admin**, turn **USB Debugging** off in Developer options if the warning is shown, and set a 4+ digit/character passcode.
   - Set Focrypt's battery usage to **Unrestricted** if prompted so One UI does not put the Accessibility Service to sleep.
4. **Optional OS-Level Device Owner Promotion (Advanced):**
   - To also block **Safe Mode**, **Force Stop**, and OS-level USB Debugging/Date & Time, remove all accounts from the phone temporarily and run:
     ```bash
     adb shell dpm set-device-owner com.focrypt.app/.admin.FocryptDeviceAdminReceiver
     ```
   - Focrypt detects Device Owner automatically and locks/unlocks `DISALLOW_SAFE_BOOT`, `DISALLOW_DEBUGGING_FEATURES`, `DISALLOW_CONFIG_DATE_TIME`, and `setUninstallBlocked` in sync with your passcode. While temporarily unlocked, **Clear Device Owner** lets you cleanly exit Device Owner mode.

## Measured Results (Verified)

- **Release APK:** [app-release.apk](file:///home/kumneger/projects/side-projects/Focrypt/app/build/outputs/apk/release/app-release.apk) — **839,738 bytes (~820 KB)** (well under 10 MB).
- **JVM Unit Tests (`./gradlew testDebugUnitTest`):** **36 / 36 passing** (`ConfigSerializerTest`: 9, `ScheduleEvaluatorTest`: 8, `BreakEvaluatorTest`: 6, `BlockingDecisionEngineTest`: 5, `PasscodeHasherTest`: 4, `PasswordTamperPolicyTest`: 4).
- **Device Verification:** Tested on a physical **Samsung Galaxy A04e (`SM-A042F`, Android 14 / SDK 34, One UI 6.1, serial `R8YW50S0DPR`)**:
  - **Two-Screen Home + Settings UI & Tamper-Guarded Restore:** Verified clean Home screen (`btnSettings`, compact status card, empty state) navigating to `SettingsActivity` with Protection & Permissions, Tamper Protection, and Backup & Restore (`btnExportBackup`, `btnRestoreBackup`); verified enabling Tamper Protection (`1234`) from `SettingsActivity`, verified tapping **Restore Backup** while locked opened `PasscodeVerifyDialog`, and verified disabling Tamper Protection (`1234`) cleanly returned to `MainActivity` with zero crashes.
  - **Multi-Schedule App Scoping & Per-Schedule Breaks:** Created Schedule 1 (Calculator + `1m break every 1m`) and Schedule 2 (Clock + no breaks), both active simultaneously:
    - Launching Clock showed `BlockedActivity` with no break button; launching Calculator showed `BlockedActivity` with **Take 1m Break** (`btnTakeBreak`).
    - Tapping **Take 1m Break** on Calculator opened Calculator and kept it allowed; while Calculator was on break, launching Clock still triggered `BlockedActivity`, and re-launching Calculator kept Calculator allowed.
  - **Option D Tamper Protection:** Activated `FocryptDeviceAdminReceiver`, set passcode `1234`, observed live USB Debugging warning on `MainActivity`:
    - Opening **Developer Options** (`APPLICATION_DEVELOPMENT_SETTINGS`) and **Date & Time** (`DATE_SETTINGS`) immediately triggered `BlockedActivity`.
    - Tapping **Select Apps** while locked opened `PasscodeVerifyDialog` instead of `AppPickerActivity`; wrong passcode (`9999`) was rejected; `1234` + **Unlock 5 min** unlocked configuration and allowed opening Developer Options; **Lock Now** immediately re-blocked Developer Options; **Disable Protection** with `1234` cleared Tamper Protection and deactivated Device Admin.
    - **Wi-Fi Settings** (`WIFI_SETTINGS`), **Calculator App Info** (`InstalledAppDetails`), and **Settings Homepage** (`SettingsHomepageActivity`) stayed open with zero false positives while locked.
  - **Measured RAM (`dumpsys meminfo com.focrypt.app`):**
    - Idle service-only (`Activities: 0`, `Views: 0`): **8,606 KB (~8.4 MB)** TOTAL PSS.
    - Active UI + service (`MainActivity` + `BlockedActivity`, `Activities: 2`, `Views: 107`): **33,474 KB (~32.7 MB)** TOTAL PSS.

## Known Limitations & Bypasses

In **Normal Mode (Device Admin + Accessibility Guard)**:
1. **Safe Mode** disables third-party Accessibility Services on boot, allowing Device Admin deactivation and uninstallation.
2. **Pre-authorized ADB (if USB Debugging was left on)** can uninstall or force-stop Focrypt over USB (Focrypt warns prominently whenever `ADB_ENABLED == 1`).
3. **Recovery / Factory Reset** can wipe the device.
4. **Brief UI flash (~50–200 ms)** before Accessibility covers a protected Settings screen; Settings header matching targets English One UI/AOSP labels (mitigated by blocking Language settings).
5. **Already-open foreground apps at schedule start** are not interrupted until the next window transition because no polling or alarms are used.
6. **Samsung battery optimization** can unbind background services if battery usage is not set to **Unrestricted**.
7. **Forgotten passcode:** There is no cloud/email reset; recovery requires Safe Mode (or ADB if USB Debugging was left on).

In **Device Owner Mode (optional `dpm set-device-owner`)**:
- Safe Boot, Force Stop, direct uninstall, USB Debugging, and Date & Time changes are blocked at the Android OS policy level; **only** Factory Reset via Recovery (or unlocking with the passcode) can remove it. Keep the passcode safe before promoting to Device Owner.
