package com.example.security

import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Hashes and verifies teacher exit codes with a per-session random salt
 * so plaintext exit codes are never persisted on disk or logged.
 */
object ExitCodeHasher {

    private const val SALT_BYTES = 16
    private val secureRandom = SecureRandom()

    data class HashedExitCode(
        val saltBase64: String,
        val hashBase64: String
    )

    fun hash(rawExitCode: String): HashedExitCode {
        val salt = ByteArray(SALT_BYTES)
        secureRandom.nextBytes(salt)
        val saltBase64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val hashBase64 = computeSha256(saltBase64, rawExitCode.trim())
        return HashedExitCode(saltBase64 = saltBase64, hashBase64 = hashBase64)
    }

    fun verify(candidateExitCode: String, storedSaltBase64: String, storedHashBase64: String): Boolean {
        if (candidateExitCode.isBlank() || storedSaltBase64.isBlank() || storedHashBase64.isBlank()) {
            return false
        }
        val candidateHash = computeSha256(storedSaltBase64, candidateExitCode.trim())
        val expectedBytes = runCatching { Base64.decode(storedHashBase64, Base64.NO_WRAP) }.getOrNull()
            ?: return false
        val actualBytes = runCatching { Base64.decode(candidateHash, Base64.NO_WRAP) }.getOrNull()
            ?: return false
        return MessageDigest.isEqual(expectedBytes, actualBytes)
    }

    private fun computeSha256(saltBase64: String, code: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val input = "$saltBase64:$code".toByteArray(StandardCharsets.UTF_8)
        val hashed = digest.digest(input)
        return Base64.encodeToString(hashed, Base64.NO_WRAP)
    }
}
