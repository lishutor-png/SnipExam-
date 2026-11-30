package com.example.security

import com.example.domain.qr.Base64UrlNoPadding
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.interfaces.ECPrivateKey
import java.security.spec.PKCS8EncodedKeySpec

fun interface S1KeyResolver {
    fun resolvePrivateKey(keyId: String): PrivateKey?
}

/**
 * Embedded static ECDH P-256 (secp256r1) private key provider for SnipExam S1 QR payloads.
 *
 * Provisioned once offline by the developer (`scripts/provision_s1_keypair.py`) for Key ID "A1"
 * so all student app installations can decrypt QR codes from SnipExam QR Generator offline
 * without requiring manual key import or runtime key generation.
 *
 * Never logs key material and never exposes keys to UI or network layers.
 */
object EmbeddedS1KeyResolver : S1KeyResolver {

    const val ACTIVE_KEY_ID = "A1"
    private const val REQUIRED_EC_BITS = 256

    // PKCS#8 DER (Base64) of the secp256r1 private key paired with the QR Generator public key for Key ID "A1".
    private const val EMBEDDED_A1_PKCS8_B64 =
        "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgvr5PUiVbWxpHV4czdRxMReKJjUpQWj9V2lDbzik5W6qhRANCAASziXCeDAKEn+aM/hLR2zoKxl5iSuqSfAojBJqLf0fzDa8UKuDPjP8woXKUX7YOE99RD8afkFVJc/MNoc3sWoCl"

    private val lock = Any()

    @Volatile
    private var cachedPrivateKey: PrivateKey? = null

    override fun resolvePrivateKey(keyId: String): PrivateKey? {
        if (keyId != ACTIVE_KEY_ID) {
            return null
        }

        cachedPrivateKey?.let { return it }

        return synchronized(lock) {
            cachedPrivateKey ?: parseP256Pkcs8PrivateKey(EMBEDDED_A1_PKCS8_B64)?.also {
                cachedPrivateKey = it
            }
        }
    }

    internal fun parseP256Pkcs8PrivateKey(rawBase64: String): PrivateKey? {
        val normalized = rawBase64
            .replace("-----BEGIN PRIVATE KEY-----", "")
            .replace("-----END PRIVATE KEY-----", "")
            .filterNot { it.isWhitespace() }

        if (normalized.isEmpty()) return null

        val keyBytes = Base64UrlNoPadding.decodeFlexible(normalized) ?: return null
        return try {
            val spec = PKCS8EncodedKeySpec(keyBytes)
            val privateKey = runCatching {
                KeyFactory.getInstance("EC").generatePrivate(spec)
            }.getOrNull() ?: return null

            val ecKey = privateKey as? ECPrivateKey ?: return null
            if (ecKey.params.curve.field.fieldSize != REQUIRED_EC_BITS) {
                return null
            }
            privateKey
        } finally {
            keyBytes.fill(0)
        }
    }
}
