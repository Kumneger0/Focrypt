# Focrypt

> [!WARNING]
> **Vibe-Coded App Alert — Use at Your Own Risk:** Focrypt was built with AI-assisted development. Some features may not work as expected or may behave inconsistently across Android versions and OEM skins. **Use at your own risk**—especially before enabling **Tamper Protection** or **Device Owner** mode. Export a backup first and do not forget your passcode.

Minimal, offline native Android app blocker built with Kotlin and XML Views (release APK ~848 KB, zero network permissions, zero polling).

## Screenshots

| Home | Schedule Editor | Block Screen | Settings & Tamper |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home.png" width="200" alt="Focrypt home screen showing schedules and daily usage limits" /> | <img src="docs/screenshots/schedule-editor.png" width="200" alt="Schedule editor dialog with time window, days, apps, and websites" /> | <img src="docs/screenshots/blocked.png" width="200" alt="Block screen showing paused domain and scheduled break option" /> | <img src="docs/screenshots/settings.png" width="200" alt="Settings screen showing active Device Owner Tamper Protection and backup controls" /> |

## Features

- **Per-schedule & multi-window blocking:** Same-day, overnight, and 24h schedules per app list, enforced across split-screen/pop-up windows and right when schedules start.
- **Quick Focus Lock & scheduled breaks:** Instant one-off app lock sessions (`1–1440m`), plus optional per-schedule breaks capped at `<= 1/3` of the interval.
- **Tamper Protection:** Per-action passcode lock with brute-force cooldowns, Device Admin + Settings Guard (including Developer Options, Device Admin, Dual Messenger, Secure Folder, Reset, and optional App Store/APK lock), optional **Tighten-Only** mode, plus Device Owner support (`DISALLOW_SAFE_BOOT`, `DISALLOW_DEBUGGING_FEATURES`, uninstall block).
- **Watchdog & Offline Backup:** Optional Service-Stopped alert notification and JSON schedule export/import via Android's file picker.

## Setup

1. Open **Focrypt** → **Enable Accessibility** → turn on **Focrypt App Blocker**. *(On Android 13+ sideloaded builds, enable **Allow restricted settings** from the **⋮** menu in Focrypt's App Info first.)*
2. Set Focrypt battery usage to **Unrestricted** (and optionally enable **Service Stopped Alert** in **Settings**).
3. *(Optional)* In **Settings → Tamper Protection**, activate Device Admin, turn off **USB Debugging**, and have a trusted person set a passcode.
4. *(Optional, advanced)* Promote to Device Owner after temporarily removing device accounts:
   ```bash
   adb shell dpm set-device-owner com.focrypt.app/.admin.FocryptDeviceAdminReceiver
   ```

## Build & Release

Requires OpenJDK 17 and Android SDK (`ANDROID_HOME`).

```bash
./gradlew testDebugUnitTest      # Run unit tests (48 tests)
./gradlew assembleRelease        # Build app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/release/app-release.apk
```

Pushing a `v*` tag (e.g., `git tag v0.2.0 && git push origin v0.2.0`) triggers [.github/workflows/release.yml](.github/workflows/release.yml) to run tests, build the APK, and publish a GitHub Release with changelog notes and a `.sha256` file. Add `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` repository secrets for persistent release signing (otherwise CI falls back to a runner debug key).

## Known Limitations

- **Normal mode:** Can be bypassed via Safe Mode, pre-authorized ADB if USB Debugging is left on, or Factory Reset.
- **Settings Guard:** Brief (~50–200 ms) UI flash before blocking; label matching targets English One UI/AOSP headers (mitigated by locking Language settings).
- **Forgotten passcode:** No cloud reset—recovery requires Safe Mode / ADB in normal mode, or Factory Reset in Device Owner mode.
