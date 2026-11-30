package com.example.domain.qr

import com.example.security.EmbeddedS1KeyResolver
import com.example.security.S1KeyResolver
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECPoint
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
internal data class S1PlaintextPayload(
    val v: Int,
    val u: String,
    val c: String
)

internal sealed interface S1DecryptOutcome {
    data class Success(val data: Snx1DecryptedData) : S1DecryptOutcome
    data class Failure(val reason: QrErrorReason) : S1DecryptOutcome
}

/**
 * Offline hybrid decryption for compact SnipExam QR format:
 * `S1.<KEY_ID>.<EPHEMERAL_PUBLIC_KEY>.<SALT>.<NONCE>.<CIPHERTEXT>`
 *
 * - Key agreement: ECDH on NIST P-256 (secp256r1)
 * - Ephemeral public key: 65-byte raw uncompressed EC point (`0x04 || X || Y`)
 * - KDF: RFC 5869 HKDF-SHA256 (`salt` = 16 bytes, `info` = `"SNIPEXAM-S1-AES256GCM|<KEY_ID>"`)
 * - Cipher: AES-256-GCM (12-byte nonce, 128-bit authentication tag)
 * - AAD: UTF-8 bytes of `"S1.<KEY_ID>.<EPHEMERAL_PUBLIC_KEY>.<SALT>"`
 * - Encoding: Base64 URL-safe without padding
 */
internal object S1Crypto {

    const val PREFIX = "S1"
    const val PREFIX_WITH_DOT = "S1."
    const val EXPECTED_PAYLOAD_VERSION = 1
    const val HKDF_INFO_PREFIX = "SNIPEXAM-S1-AES256GCM|"

    private const val P256_FIELD_BITS = 256
    private const val EPHEMERAL_PUBLIC_KEY_BYTES = 65
    private const val UNCOMPRESSED_POINT_INDICATOR: Byte = 0x04
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val AES_KEY_BYTES = 32
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8 // 16 bytes
    private const val MIN_CIPHERTEXT_BYTES = GCM_TAG_BYTES + 1

    private const val AES_TRANSFORMATION = "AES/GCM/NoPadding"
    private val KEY_ID_REGEX = Regex("""^[A-Za-z0-9_-]{1,32}$""")

    // Standard X.509 SubjectPublicKeyInfo ASN.1 DER prefix for uncompressed EC P-256 (secp256r1) 65-byte point
    private val P256_SPKI_PREFIX = byteArrayOf(
        0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2A, 0x86.toByte(),
        0x48, 0xCE.toByte(), 0x3D, 0x02, 0x01, 0x06, 0x08, 0x2A,
        0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07, 0x03,
        0x42, 0x00
    )

    // NIST P-256 curve constants for explicit point-on-curve validation
    private val P256_P = BigInteger(
        "FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF",
        16
    )
    private val P256_A = P256_P.subtract(BigInteger.valueOf(3))
    private val P256_B = BigInteger(
        "5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B",
        16
    )

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    fun decrypt(
        rawQrText: String,
        keyResolver: S1KeyResolver = EmbeddedS1KeyResolver
    ): S1DecryptOutcome {
        val trimmed = rawQrText.trim()
        if (!trimmed.startsWith(PREFIX_WITH_DOT)) {
            return S1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        }

        val parts = trimmed.split('.')
        if (parts.size != 6 || parts[0] != PREFIX) {
            return S1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        }

        val keyId = parts[1]
        if (!KEY_ID_REGEX.matches(keyId)) {
            return S1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        }

        val ephPubRaw = Base64UrlNoPadding.decodeStrict(parts[2])
            ?: return S1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        val saltBytes = Base64UrlNoPadding.decodeStrict(parts[3])
        if (saltBytes == null) {
            ephPubRaw.fill(0)
            return S1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        }
        val nonceBytes = Base64UrlNoPadding.decodeStrict(parts[4])
        if (nonceBytes == null) {
            ephPubRaw.fill(0)
            saltBytes.fill(0)
            return S1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        }
        val ciphertextBytes = Base64UrlNoPadding.decodeStrict(parts[5])
        if (ciphertextBytes == null) {
            ephPubRaw.fill(0)
            saltBytes.fill(0)
            nonceBytes.fill(0)
            return S1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
        }

        var sharedSecret: ByteArray? = null
        var aesKeyBytes: ByteArray? = null
        var plaintextBytes: ByteArray? = null

        return try {
            if (ephPubRaw.size != EPHEMERAL_PUBLIC_KEY_BYTES ||
                ephPubRaw[0] != UNCOMPRESSED_POINT_INDICATOR ||
                saltBytes.size != SALT_BYTES ||
                nonceBytes.size != NONCE_BYTES ||
                ciphertextBytes.size < MIN_CIPHERTEXT_BYTES
            ) {
                return S1DecryptOutcome.Failure(QrErrorReason.DECRYPTION_FAILED)
            }

            val ephemeralPublicKey = decodeP256UncompressedPublicKey(ephPubRaw)
                ?: return S1DecryptOutcome.Failure(QrErrorReason.DECRYPTION_FAILED)

            val staticPrivateKey = keyResolver.resolvePrivateKey(keyId)
                ?: return S1DecryptOutcome.Failure(QrErrorReason.UNKNOWN_KEY_ID)

            val ecPrivateKey = staticPrivateKey as? ECPrivateKey
                ?: return S1DecryptOutcome.Failure(QrErrorReason.UNKNOWN_KEY_ID)
            if (ecPrivateKey.params.curve.field.fieldSize != P256_FIELD_BITS) {
                return S1DecryptOutcome.Failure(QrErrorReason.UNKNOWN_KEY_ID)
            }

            val keyAgreement = KeyAgreement.getInstance("ECDH")
            keyAgreement.init(ecPrivateKey)
            keyAgreement.doPhase(ephemeralPublicKey, true)
            sharedSecret = keyAgreement.generateSecret()

            if (sharedSecret.size != 32) {
                return S1DecryptOutcome.Failure(QrErrorReason.DECRYPTION_FAILED)
            }

            val infoBytes = "$HKDF_INFO_PREFIX$keyId".toByteArray(StandardCharsets.UTF_8)
            aesKeyBytes = hkdfSha256(
                ikm = sharedSecret,
                salt = saltBytes,
                info = infoBytes,
                outputLength = AES_KEY_BYTES
            )

            val aadString = "${parts[0]}.${parts[1]}.${parts[2]}.${parts[3]}"
            val aadBytes = aadString.toByteArray(StandardCharsets.UTF_8)

            val aesCipher = Cipher.getInstance(AES_TRANSFORMATION)
            val aesKeySpec = SecretKeySpec(aesKeyBytes, "AES")
            val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, nonceBytes)
            aesCipher.init(Cipher.DECRYPT_MODE, aesKeySpec, gcmSpec)
            aesCipher.updateAAD(aadBytes)

            plaintextBytes = aesCipher.doFinal(ciphertextBytes)
            if (plaintextBytes.isEmpty()) {
                return S1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
            }

            val jsonText = decodeStrictUtf8(plaintextBytes)
                ?: return S1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)

            val payload = runCatching {
                jsonParser.decodeFromString(S1PlaintextPayload.serializer(), jsonText)
            }.getOrNull() ?: return S1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)

            if (payload.v != EXPECTED_PAYLOAD_VERSION) {
                return S1DecryptOutcome.Failure(QrErrorReason.INVALID_FORMAT)
            }

            S1DecryptOutcome.Success(
                Snx1DecryptedData(
                    examUrl = payload.u.trim(),
                    exitCode = payload.c.trim()
                )
            )
        } catch (_: Throwable) {
            S1DecryptOutcome.Failure(QrErrorReason.DECRYPTION_FAILED)
        } finally {
            ephPubRaw.fill(0)
            saltBytes.fill(0)
            nonceBytes.fill(0)
            ciphertextBytes.fill(0)
            sharedSecret?.fill(0)
            aesKeyBytes?.fill(0)
            plaintextBytes?.fill(0)
        }
    }

    /**
     * Decodes a 65-byte uncompressed P-256 point (`0x04 || X || Y`) into an [ECPublicKey]
     * and verifies that `(X, Y)` lies on NIST P-256 (`secp256r1`) and is not the point at infinity.
     */
    internal fun decodeP256UncompressedPublicKey(rawPoint: ByteArray): ECPublicKey? {
        if (rawPoint.size != EPHEMERAL_PUBLIC_KEY_BYTES ||
            rawPoint[0] != UNCOMPRESSED_POINT_INDICATOR
        ) {
            return null
        }
        val x = BigInteger(1, rawPoint.copyOfRange(1, 33))
        val y = BigInteger(1, rawPoint.copyOfRange(33, 65))
        if (!isPointOnP256Curve(x, y)) {
            return null
        }

        val spkiBytes = ByteArray(P256_SPKI_PREFIX.size + rawPoint.size)
        System.arraycopy(P256_SPKI_PREFIX, 0, spkiBytes, 0, P256_SPKI_PREFIX.size)
        System.arraycopy(rawPoint, 0, spkiBytes, P256_SPKI_PREFIX.size, rawPoint.size)

        return runCatching {
            KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(spkiBytes)) as? ECPublicKey
        }.getOrNull()
    }

    /**
     * Encodes a P-256 [ECPublicKey] into its 65-byte uncompressed point (`0x04 || X || Y`).
     */
    internal fun encodeP256UncompressedPublicKey(publicKey: ECPublicKey): ByteArray? {
        if (publicKey.params.curve.field.fieldSize != P256_FIELD_BITS) {
            return null
        }
        val point = publicKey.w
        if (point == ECPoint.POINT_INFINITY) return null
        val xBytes = toFixed32Bytes(point.affineX) ?: return null
        val yBytes = toFixed32Bytes(point.affineY) ?: return null
        val out = ByteArray(EPHEMERAL_PUBLIC_KEY_BYTES)
        out[0] = UNCOMPRESSED_POINT_INDICATOR
        System.arraycopy(xBytes, 0, out, 1, 32)
        System.arraycopy(yBytes, 0, out, 33, 32)
        return out
    }

    /**
     * RFC 5869 HKDF-SHA256 (Extract + Expand) for deriving symmetric keys.
     */
    internal fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        outputLength: Int = AES_KEY_BYTES
    ): ByteArray {
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(key = effectiveSalt, data = ikm)
        return try {
            val hashLen = 32
            val blocks = (outputLength + hashLen - 1) / hashLen
            require(blocks <= 255) { "HKDF output length too large" }
            val okm = ByteArray(outputLength)
            var t = ByteArray(0)
            var offset = 0
            for (counter in 1..blocks) {
                val input = ByteArray(t.size + info.size + 1)
                System.arraycopy(t, 0, input, 0, t.size)
                System.arraycopy(info, 0, input, t.size, info.size)
                input[input.lastIndex] = counter.toByte()
                val nextT = hmacSha256(key = prk, data = input)
                t.fill(0)
                input.fill(0)
                t = nextT
                val copyLen = minOf(hashLen, outputLength - offset)
                System.arraycopy(t, 0, okm, offset, copyLen)
                offset += copyLen
            }
            t.fill(0)
            okm
        } finally {
            prk.fill(0)
        }
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun isPointOnP256Curve(x: BigInteger, y: BigInteger): Boolean {
        if (x.signum() < 0 || x >= P256_P || y.signum() < 0 || y >= P256_P) {
            return false
        }
        val lhs = y.modPow(BigInteger.valueOf(2), P256_P)
        val rhs = x.modPow(BigInteger.valueOf(3), P256_P)
            .add(P256_A.multiply(x))
            .add(P256_B)
            .mod(P256_P)
        return lhs == rhs
    }

    private fun toFixed32Bytes(value: BigInteger): ByteArray? {
        if (value.signum() < 0) return null
        val raw = value.toByteArray()
        return when {
            raw.size == 32 -> raw
            raw.size == 33 && raw[0] == 0.toByte() -> raw.copyOfRange(1, 33)
            raw.size < 32 -> ByteArray(32).also { out ->
                System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
            }
            else -> null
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
