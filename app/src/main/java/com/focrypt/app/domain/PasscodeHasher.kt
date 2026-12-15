package com.focrypt.app.domain

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class HashedPasscode(
    val saltBase64: String,
    val hashBase64: String,
)

object PasscodeHasher {
    const val MIN_PASSCODE_LENGTH = 4

    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 31_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16

    private val random = SecureRandom()

    fun hash(passcode: String): HashedPasscode {
        require(passcode.length >= MIN_PASSCODE_LENGTH) {
            "Passcode must be at least $MIN_PASSCODE_LENGTH characters"
        }
        val salt = ByteArray(SALT_BYTES)
        random.nextBytes(salt)
        val digest = derive(passcode, salt)
        val encoder = Base64.getEncoder()
        return HashedPasscode(
            saltBase64 = encoder.encodeToString(salt),
            hashBase64 = encoder.encodeToString(digest),
        )
    }

    fun verify(passcode: String, saltBase64: String, expectedHashBase64: String): Boolean {
        if (passcode.length < MIN_PASSCODE_LENGTH || saltBase64.isBlank() || expectedHashBase64.isBlank()) {
            return false
        }
        return try {
            val decoder = Base64.getDecoder()
            val salt = decoder.decode(saltBase64)
            val expectedHash = decoder.decode(expectedHashBase64)
            val actualHash = derive(passcode, salt)
            MessageDigest.isEqual(actualHash, expectedHash)
        } catch (_: Exception) {
            false
        }
    }

    private fun derive(passcode: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(passcode.toCharArray(), salt, ITERATIONS, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
