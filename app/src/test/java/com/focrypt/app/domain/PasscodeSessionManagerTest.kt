package com.focrypt.app.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasscodeSessionManagerTest {

    private fun lockedConfig(hash: String = "hash_abc"): TamperConfig {
        return TamperConfig(
            enabled = true,
            passcodeSalt = "salt_xyz",
            passcodeHash = hash,
        )
    }

    @Test
    fun unlocksOnlyForActiveMatchingLockedConfig() {
        val manager = PasscodeSessionManager()
        val locked = lockedConfig("hash_1")
        val unlockedConfig = TamperConfig(enabled = false, passcodeSalt = "", passcodeHash = "")

        assertFalse(manager.isUnlocked(locked))

        // markUnlocked on unlocked config is a no-op
        manager.markUnlocked(unlockedConfig)
        assertFalse(manager.isUnlocked(locked))

        // markUnlocked on locked config unlocks for that hash
        manager.markUnlocked(locked)
        assertTrue(manager.isUnlocked(locked))

        // Changing passcode hash invalidates unlock
        assertFalse(manager.isUnlocked(lockedConfig("hash_2")))
        // Disabling tamper protection returns false
        assertFalse(manager.isUnlocked(locked.copy(enabled = false)))
    }

    @Test
    fun staysUnlockedAcrossInAppActivityTransitionsAndLocksOnExit() {
        val manager = PasscodeSessionManager()
        val locked = lockedConfig()

        // MainActivity starts -> user verifies passcode
        manager.onActivityStarted()
        manager.markUnlocked(locked)
        assertTrue(manager.isUnlocked(locked))

        // Navigate MainActivity -> SettingsActivity (overlap: Settings starts before Main stops)
        manager.onActivityStarted()
        manager.onActivityStopped(isChangingConfigurations = false)
        assertTrue(manager.isUnlocked(locked))

        // Navigate back SettingsActivity -> MainActivity
        manager.onActivityStarted()
        manager.onActivityStopped(isChangingConfigurations = false)
        assertTrue(manager.isUnlocked(locked))

        // User presses Home / exits app (no remaining started activities)
        manager.onActivityStopped(isChangingConfigurations = false)
        assertFalse(manager.isUnlocked(locked))
    }

    @Test
    fun staysUnlockedAcrossConfigChangeAndLocksOnSubsequentExit() {
        val manager = PasscodeSessionManager()
        val locked = lockedConfig()

        manager.onActivityStarted()
        manager.markUnlocked(locked)
        assertTrue(manager.isUnlocked(locked))

        // Screen rotation / config change
        manager.onActivityStopped(isChangingConfigurations = true)
        assertTrue(manager.isUnlocked(locked))
        manager.onActivityStarted()
        assertTrue(manager.isUnlocked(locked))

        // Real exit afterwards locks session
        manager.onActivityStopped(isChangingConfigurations = false)
        assertFalse(manager.isUnlocked(locked))
    }

    @Test
    fun excludedActivityImmediatelyLocksWithoutBreakingActivityCount() {
        val manager = PasscodeSessionManager()
        val locked = lockedConfig()

        manager.onActivityStarted()
        manager.markUnlocked(locked)
        assertTrue(manager.isUnlocked(locked))

        // BlockedActivity starts -> locks session immediately without bumping started count
        manager.onActivityStarted(isExcludedActivity = true)
        assertFalse(manager.isUnlocked(locked))
        manager.onActivityStopped(isChangingConfigurations = false, isExcludedActivity = true)

        // Original activity still tracks count properly and cleans up on stop
        manager.markUnlocked(locked)
        assertTrue(manager.isUnlocked(locked))
        manager.onActivityStopped(isChangingConfigurations = false)
        assertFalse(manager.isUnlocked(locked))
    }
}
