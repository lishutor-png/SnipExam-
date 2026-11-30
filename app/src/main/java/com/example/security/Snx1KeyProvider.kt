package com.example.security

import com.example.domain.qr.Base64UrlNoPadding
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.interfaces.RSAPrivateKey
import java.security.spec.PKCS8EncodedKeySpec

fun interface Snx1KeyResolver {
    fun resolvePrivateKey(keyId: String): PrivateKey?
}

/**
 * Legacy RSA-3072 key resolver placeholder for SNX1 format.
 *
 * Manual build-time environment variables (`SNX1_KEY_ID`, `SNX1_PRIVATE_KEY_B64`) have been
 * retired because SnipExam now uses compact ECDH P-256 format `S1` with embedded Key ID `A1`
 * ([EmbeddedS1KeyResolver]). Returns `null` unless a custom [Snx1KeyResolver] is injected.
 */
object BuildConfigSnx1KeyResolver : Snx1KeyResolver {

    private const val REQUIRED_RSA_KEY_BITS = 3072

    override fun resolvePrivateKey(keyId: String): PrivateKey? = null

    internal fun parseRsa3072Pkcs8PrivateKey(rawInput: String): PrivateKey? {
        val normalized = rawInput
            .replace("-----BEGIN PRIVATE KEY-----", "")
            .replace("-----END PRIVATE KEY-----", "")
            .filterNot { it.isWhitespace() }

        if (normalized.isEmpty()) return null

        val keyBytes = Base64UrlNoPadding.decodeFlexible(normalized) ?: return null
        return try {
            val spec = PKCS8EncodedKeySpec(keyBytes)
            val privateKey = runCatching {
                KeyFactory.getInstance("RSA").generatePrivate(spec)
            }.getOrNull() ?: return null

            val rsaKey = privateKey as? RSAPrivateKey ?: return null
            if (rsaKey.modulus.bitLength() != REQUIRED_RSA_KEY_BITS) {
                return null
            }
            privateKey
        } finally {
            keyBytes.fill(0)
        }
    }
}
