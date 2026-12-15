# Focrypt

> [!WARNING]
> **Vibe-Coded App Alert — Use at Your Own Risk:** Focrypt was built with AI-assisted development. Some features may not work as expected or may behave inconsistently across Android versions and OEM skins. **Use at your own risk**—especially before enabling **Tamper Protection** or **Device Owner** mode. Export a backup first and do not forget your passcode.

Minimal, offline native Android app blocker built with Kotlin and XML Views (release APK ~820 KB, zero network permissions, zero polling).

## Features

- **Per-schedule blocking:** Multiple same-day, overnight, and 24h schedules, each with its own blocked app list.
- **Scheduled breaks:** Optional *"X min break every Y min"* per schedule, capped at `<= 1/3` of the interval.
- **Tamper Protection:** Device Admin + Accessibility Settings Guard + local passcode lock, plus automatic OS-level restrictions (`DISALLOW_SAFE_BOOT`, `DISALLOW_DEBUGGING_FEATURES`, uninstall block) if promoted to Device Owner.
- **Offline Backup & Restore:** Export/import schedules as JSON via Android's file picker (passcodes are never exported).

## Setup

1. Open **Focrypt** → **Enable Accessibility** → turn on **Focrypt App Blocker**. *(On Android 13+ sideloaded builds, enable **Allow restricted settings** from the **⋮** menu in Focrypt's App Info first.)*
2. Set Focrypt battery usage to **Unrestricted** so the OS does not kill the Accessibility Service.
3. *(Optional)* In **Settings → Tamper Protection**, activate Device Admin, turn off **USB Debugging**, and have a trusted person set a passcode.
4. *(Optional, advanced)* Promote to Device Owner after temporarily removing device accounts:
   ```bash
   adb shell dpm set-device-owner com.focrypt.app/.admin.FocryptDeviceAdminReceiver
   ```

## Build & Release

Requires OpenJDK 17 and Android SDK (`ANDROID_HOME`).

```bash
./gradlew testDebugUnitTest      # Run unit tests (36 tests)
./gradlew assembleRelease        # Build app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/release/app-release.apk
```

Pushing a `v*` tag (e.g., `git tag v0.1.0 && git push origin v0.1.0`) triggers [.github/workflows/release.yml](.github/workflows/release.yml) to run tests, build the APK, and publish a GitHub Release with changelog notes and a `.sha256` file. Add `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` repository secrets for persistent release signing (otherwise CI falls back to a runner debug key).

## Known Limitations

- **Normal mode:** Can be bypassed via Safe Mode, pre-authorized ADB if USB Debugging is left on, or Factory Reset; already-open apps at schedule start are blocked on the next window transition.
- **Settings Guard:** Brief (~50–200 ms) UI flash before blocking; label matching targets English One UI/AOSP headers (mitigated by locking Language settings).
- **Forgotten passcode:** No cloud reset—recovery requires Safe Mode / ADB in normal mode, or Factory Reset in Device Owner mode.
