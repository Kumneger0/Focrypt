package com.focrypt.app.domain

data class TamperConfig(
    val enabled: Boolean = false,
    val passcodeHash: String = "",
    val passcodeSalt: String = "",
    val blockDeveloperOptions: Boolean = true,
    val blockDateAndTime: Boolean = true,
    val blockLanguageSettings: Boolean = true,
    val blockAppStores: Boolean = false,
    val allowTightenWithoutPasscode: Boolean = false,
    val failedPasscodeAttempts: Int = 0,
    val passcodeLockoutUntilEpochMs: Long = 0L,
) {
    fun isConfigured(): Boolean {
        return enabled && passcodeHash.isNotBlank() && passcodeSalt.isNotBlank()
    }

    fun isLocked(): Boolean {
        return isConfigured()
    }
}
