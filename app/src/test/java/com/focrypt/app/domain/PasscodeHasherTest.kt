package com.focrypt.app.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasscodeHasherTest {

    @Test
    fun acceptsAndVerifiesFourDigitNumericPin() {
        val hashed = PasscodeHasher.hash("1234")
        assertTrue(PasscodeHasher.verify("1234", hashed.saltBase64, hashed.hashBase64))
        assertFalse(PasscodeHasher.verify("1235", hashed.saltBase64, hashed.hashBase64))
        assertFalse(PasscodeHasher.verify("123", hashed.saltBase64, hashed.hashBase64))
    }

    @Test
    fun acceptsAndVerifiesTextPasscodeWithDistinctSalts() {
        val first = PasscodeHasher.hash("focus-lock")
        val second = PasscodeHasher.hash("focus-lock")

        assertNotEquals(first.saltBase64, second.saltBase64)
        assertNotEquals(first.hashBase64, second.hashBase64)
        assertTrue(PasscodeHasher.verify("focus-lock", first.saltBase64, first.hashBase64))
        assertTrue(PasscodeHasher.verify("focus-lock", second.saltBase64, second.hashBase64))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPasscodeShorterThanFourCharacters() {
        PasscodeHasher.hash("123")
    }

    @Test
    fun rejectsBlankOrCorruptInputsSafely() {
        assertFalse(PasscodeHasher.verify("1234", "", "abc"))
        assertFalse(PasscodeHasher.verify("1234", "not-base64!", "not-base64!"))
    }
}
