package com.example.security

import com.example.BuildConfig
import com.example.domain.qr.Base64UrlNoPadding
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.interfaces.RSAPrivateKey
import java.security.spec.PKCS8EncodedKeySpec

fun interface Snx1KeyResolver {
    fun resolvePrivateKey(keyId: String): PrivateKey?
}

/**
 * Resolves the pre-provisioned RSA-3072 private key for a given SNX1 Key ID
 * from BuildConfig (populated at build time via .env / AI Studio Secrets).
 *
 * Never generates runtime keys, never embeds fallback/dummy production keys,
 * and never logs key material.
 */
object BuildConfigSnx1KeyResolver : Snx1KeyResolver {

    private const val REQUIRED_RSA_KEY_BITS = 3072
    private const val UNCONFIGURED_PLACEHOLDER = "UNCONFIGURED"

    private val lock = Any()

    @Volatile
    private var cachedKeyId: String? = null

    @Volatile
    private var cachedPrivateKey: PrivateKey? = null

    override fun resolvePrivateKey(keyId: String): PrivateKey? {
        val configuredId = BuildConfig.SNX1_KEY_ID.trim()
        val configuredRawKey = BuildConfig.SNX1_PRIVATE_KEY_B64.trim()
        if (!isConfiguredValue(configuredId) || !isConfiguredValue(configuredRawKey)) {
            return null
        }
        if (keyId != configuredId) {
            return null
        }

        val currentCachedId = cachedKeyId
        val currentCachedKey = cachedPrivateKey
        if (currentCachedId == configuredId && currentCachedKey != null) {
            return currentCachedKey
        }

        return synchronized(lock) {
            if (cachedKeyId == configuredId && cachedPrivateKey != null) {
                cachedPrivateKey
            } else {
                val parsed = parseRsa3072Pkcs8PrivateKey(configuredRawKey)
                if (parsed != null) {
                    cachedKeyId = configuredId
                    cachedPrivateKey = parsed
                }
                parsed
            }
        }
    }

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

    private fun isConfiguredValue(value: String): Boolean {
        return value.isNotEmpty() && !value.equals(UNCONFIGURED_PLACEHOLDER, ignoreCase = true)
    }
}
