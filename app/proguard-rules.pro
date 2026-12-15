# Manifest-declared components (activities and AppBlockerAccessibilityService) are kept automatically by AAPT2.
# Keep public entrypoints explicitly documented for clarity under R8 minification.
-keep class com.focrypt.app.FocryptApp { *; }
-keep class com.focrypt.app.admin.FocryptDeviceAdminReceiver { *; }
-keep class com.focrypt.app.service.AppBlockerAccessibilityService { *; }
-keep class com.focrypt.app.ui.MainActivity { *; }
-keep class com.focrypt.app.ui.SettingsActivity { *; }
-keep class com.focrypt.app.ui.AppPickerActivity { *; }
-keep class com.focrypt.app.ui.BlockedActivity { *; }
