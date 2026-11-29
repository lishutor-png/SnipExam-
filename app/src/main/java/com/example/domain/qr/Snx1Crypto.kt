package com.example.domain.qr

import com.example.security.BuildConfigSnx1KeyResolver
import com.example.security.Snx1KeyResolver
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.interfaces.RSAPrivateKey
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

@Serializable
internal data class Snx1PlaintextPayload(
    val v: Int,
    val u: String,
    val c: String
)

internal data class Snx1DecryptedData(
    val examUrl: String,
    val exitCode: String
)

internal sealed interface Snx1DecryptOutcome {
    data class Success(val data: Snx1DecryptedData) : Snx1DecryptOutcome
    data class Failure(val reason: QrErrorReason) : Snx1DecryptOutcome
}

/**
 * Offline hybrid decryption for SnipExam QR format:
 * `SNX1.<KEY_ID>.<WRAPPED_KEY>.<NONCE>.<CIPHERTEXT>`
 *
 * - Key wrapping: RSA-3072 OAEP with SHA-256 and explicit MGF1(SHA-256)
 * - Symmetric cipher: AES-256-GCM (12-byte nonce, 128-bit authentication tag)
 * - AAD: UTF-8 bytes of `"SNX1.<KEY_ID>"`
 * - Encoding: Base64 URL-safe without padding
 */
internal object Snx1Crypto {

    const val PREFIX = "SNX1"
    const val PREFIX_WITH_DOT = "SNX1."
    const val EXPECTED_PAYLOAD_VERSION = 1

    private const val RSA_KEY_BITS = 3072
    private const val WRAPPED_KEY_BYTES = RSA_KEY_BITS / 8 // 384 bytes
    private const val AES_KEY_BYTES = 32 // 256 bits
    private const val NONCE_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8 // 16 bytes
    private const val MIN_CIPHERTEXT_BYTES = GCM_TAG_BYTES + 1

    private const val RSA_TRANSFORMATION = "RSA/ECB/OAEPPadding"
    private const val AES_TRANSFORMATION = "AES/GCM/NoPadding"

    private val KEY_ID_REGEX = Regex("""^[A-Za-z0-9_-]{1,32}$""")

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    fun decrypt(
        rawQrText: String,
        keyResolver: Snx1KeyResolver = BuildConfigSnx1KeyResolver
    ): Snx1DecryptOutcome {
        val trimmed = rawQrText.trim()
        if (!trimmed.startsWith(PREFIX_WITH_DOT)) {
            return Snx1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        }

        val parts = trimmed.split('.')
        if (parts.size != 5 || parts[0] != PREFIX) {
            return Snx1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        }

        val keyId = parts[1]
        if (!KEY_ID_REGEX.matches(keyId)) {
            return Snx1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        }

        val wrappedKeyBytes = Base64UrlNoPadding.decodeStrict(parts[2])
            ?: return Snx1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        val nonceBytes = Base64UrlNoPadding.decodeStrict(parts[3])
        if (nonceBytes == null) {
            wrappedKeyBytes.fill(0)
            return Snx1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        }
        val ciphertextBytes = Base64UrlNoPadding.decodeStrict(parts[4])
        if (ciphertextBytes == null) {
            wrappedKeyBytes.fill(0)
            nonceBytes.fill(0)
            return Snx1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        }

        var aesKeyBytes: ByteArray? = null
        var plaintextBytes: ByteArray? = null

        return try {
            if (wrappedKeyBytes.size != WRAPPED_KEY_BYTES ||
                nonceBytes.size != NONCE_BYTES ||
                ciphertextBytes.size < MIN_CIPHERTEXT_BYTES
            ) {
                return Snx1DecryptOutcome.Failure(QrErrorReason.DECRYPTION_FAILED)
            }

            val privateKey = keyResolver.resolvePrivateKey(keyId)
                ?: return Snx1DecryptOutcome.Failure(QrErrorReason.UNKNOWN_KEY_ID)

            val rsaKey = privateKey as? RSAPrivateKey
            if (rsaKey != null && rsaKey.modulus.bitLength() != RSA_KEY_BITS) {
                return Snx1DecryptOutcome.Failure(QrErrorReason.UNKNOWN_KEY_ID)
            }

            val rsaCipher = Cipher.getInstance(RSA_TRANSFORMATION)
            val oaepSpec = OAEPParameterSpec(
                "SHA-256",
                "MGF1",
                MGF1ParameterSpec.SHA256,
                PSource.PSpecified.DEFAULT
            )
            rsaCipher.init(Cipher.DECRYPT_MODE, privateKey, oaepSpec)
            aesKeyBytes = rsaCipher.doFinal(wrappedKeyBytes)

            if (aesKeyBytes.size != AES_KEY_BYTES) {
                return Snx1DecryptOutcome.Failure(QrErrorReason.DECRYPTION_FAILED)
            }

            val aesCipher = Cipher.getInstance(AES_TRANSFORMATION)
            val aesKeySpec = SecretKeySpec(aesKeyBytes, "AES")
            val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, nonceBytes)
            aesCipher.init(Cipher.DECRYPT_MODE, aesKeySpec, gcmSpec)

            val aadBytes = "$PREFIX.$keyId".toByteArray(StandardCharsets.UTF_8)
            aesCipher.updateAAD(aadBytes)

            plaintextBytes = aesCipher.doFinal(ciphertextBytes)
            if (plaintextBytes.isEmpty()) {
                return Snx1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
            }

            val jsonText = decodeStrictUtf8(plaintextBytes)
                ?: return Snx1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)

            val payload = runCatching {
                jsonParser.decodeFromString(Snx1PlaintextPayload.serializer(), jsonText)
            }.getOrNull() ?: return Snx1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)

            if (payload.v != EXPECTED_PAYLOAD_VERSION) {
                return Snx1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
            }

            Snx1DecryptOutcome.Success(
                Snx1DecryptedData(
                    examUrl = payload.u.trim(),
                    exitCode = payload.c.trim()
                )
            )
        } catch (_: Throwable) {
            Snx1DecryptOutcome.Failure(QrErrorReason.DECRYPTION_FAILED)
        } finally {
            wrappedKeyBytes.fill(0)
            nonceBytes.fill(0)
            ciphertextBytes.fill(0)
            aesKeyBytes?.fill(0)
            plaintextBytes?.fill(0)
        }
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String? {
        return runCatching {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
    }
}

/**
 * Pure-Kotlin RFC 4648 Base64URL codec compatible with Android API 24+ and JVM unit tests.
 */
internal object Base64UrlNoPadding {

    private const val URL_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private val DECODE_TABLE = IntArray(128) { -1 }.apply {
        for (i in URL_ALPHABET.indices) {
            this[URL_ALPHABET[i].code] = i
        }
    }

    fun encode(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val out = StringBuilder((data.size * 4 + 2) / 3)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val hasB1 = i + 1 < data.size
            val hasB2 = i + 2 < data.size
            val b1 = if (hasB1) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) data[i + 2].toInt() and 0xFF else 0

            out.append(URL_ALPHABET[b0 ushr 2])
            out.append(URL_ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            if (hasB1) {
                out.append(URL_ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
            }
            if (hasB2) {
                out.append(URL_ALPHABET[b2 and 0x3F])
            }
            i += 3
        }
        return out.toString()
    }

    /**
     * Strict Base64 URL-safe without padding (`=` rejected, non-URL chars rejected,
     * canonical trailing-zero bits enforced).
     */
    fun decodeStrict(input: String): ByteArray? {
        if (input.isEmpty()) return null
        val rem = input.length % 4
        if (rem == 1) return null

        val outLen = (input.length / 4) * 3 + when (rem) {
            2 -> 1
            3 -> 2
            else -> 0
        }
        val out = ByteArray(outLen)
        var outIdx = 0
        var i = 0

        while (i < input.length) {
            val c0 = decodeChar(input[i])
            val c1 = decodeChar(input[i + 1])
            if (c0 < 0 || c1 < 0) {
                out.fill(0)
                return null
            }

            val remaining = input.length - i
            if (remaining == 2) {
                if ((c1 and 0x0F) != 0) {
                    out.fill(0)
                    return null
                }
                out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
                break
            }

            val c2 = decodeChar(input[i + 2])
            if (c2 < 0) {
                out.fill(0)
                return null
            }

            if (remaining == 3) {
                if ((c2 and 0x03) != 0) {
                    out.fill(0)
                    return null
                }
                out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
                out[outIdx++] = (((c1 and 0x0F) shl 4) or (c2 ushr 2)).toByte()
                break
            }

            val c3 = decodeChar(input[i + 3])
            if (c3 < 0) {
                out.fill(0)
                return null
            }

            out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
            out[outIdx++] = (((c1 and 0x0F) shl 4) or (c2 ushr 2)).toByte()
            out[outIdx++] = (((c2 and 0x03) shl 6) or c3).toByte()
            i += 4
        }

        return out
    }

    /**
     * Flexible decoder for private keys configured in .env/Secrets (accepts either
     * standard Base64 or Base64URL, with or without `=` padding).
     */
    fun decodeFlexible(input: String): ByteArray? {
        if (input.isEmpty()) return null
        val trimmed = input.trimEnd('=')
        if (trimmed.length != input.length && input.length % 4 != 0) {
            return null
        }
        val normalizedUrl = trimmed
            .replace('+', '-')
            .replace('/', '_')
        return decodeStrict(normalizedUrl)
    }

    private fun decodeChar(ch: Char): Int {
        val code = ch.code
        return if (code in 0..127) DECODE_TABLE[code] else -1
    }
}
