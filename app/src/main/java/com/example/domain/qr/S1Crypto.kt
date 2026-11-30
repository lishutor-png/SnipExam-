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
import javax.crypto.AEADBadTagException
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
    data class Failure(
        val reason: QrErrorReason,
        val diagnostics: QrParseDiagnostics
    ) : S1DecryptOutcome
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
            return failure(QrErrorReason.INVALID_FORMAT, QrDiagnosticStage.FORMAT_INVALID, "prefix_missing")
        }

        val parts = trimmed.split('.')
        if (parts.size != 6 || parts[0] != PREFIX) {
            return failure(
                QrErrorReason.INVALID_FORMAT,
                QrDiagnosticStage.FORMAT_INVALID,
                "parts_count=${parts.size}"
            )
        }

        val keyId = parts[1]
        if (!KEY_ID_REGEX.matches(keyId)) {
            return failure(QrErrorReason.INVALID_FORMAT, QrDiagnosticStage.FORMAT_INVALID, "key_id_format_invalid")
        }

        val ephPubRaw = Base64UrlNoPadding.decodeStrict(parts[2])
            ?: return failure(QrErrorReason.INVALID_FORMAT, QrDiagnosticStage.FORMAT_INVALID, "eph_pub_b64_invalid")
        val saltBytes = Base64UrlNoPadding.decodeStrict(parts[3])
        if (saltBytes == null) {
            ephPubRaw.fill(0)
            return failure(QrErrorReason.INVALID_FORMAT, QrDiagnosticStage.FORMAT_INVALID, "salt_b64_invalid")
        }
        val nonceBytes = Base64UrlNoPadding.decodeStrict(parts[4])
        if (nonceBytes == null) {
            ephPubRaw.fill(0)
            saltBytes.fill(0)
            return failure(QrErrorReason.INVALID_FORMAT, QrDiagnosticStage.FORMAT_INVALID, "nonce_b64_invalid")
        }
        val ciphertextBytes = Base64UrlNoPadding.decodeStrict(parts[5])
        if (ciphertextBytes == null) {
            ephPubRaw.fill(0)
            saltBytes.fill(0)
            nonceBytes.fill(0)
            return failure(QrErrorReason.INVALID_FORMAT, QrDiagnosticStage.FORMAT_INVALID, "cipher_b64_invalid")
        }

        var sharedSecret: ByteArray? = null
        var aesKeyBytes: ByteArray? = null
        var plaintextBytes: ByteArray? = null

        return try {
            // Stage 1: Validate decoded envelope component lengths
            if (saltBytes.size != SALT_BYTES) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.FORMAT_INVALID,
                    "salt_len=${saltBytes.size}"
                )
            }
            if (nonceBytes.size != NONCE_BYTES) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.FORMAT_INVALID,
                    "nonce_len=${nonceBytes.size}"
                )
            }
            if (ciphertextBytes.size < MIN_CIPHERTEXT_BYTES) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.FORMAT_INVALID,
                    "cipher_len=${ciphertextBytes.size}"
                )
            }

            // Stage 2: Validate and reconstruct ephemeral P-256 public key (65-byte 0x04 || X || Y)
            if (ephPubRaw.size != EPHEMERAL_PUBLIC_KEY_BYTES) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.PUBLIC_KEY_INVALID,
                    "eph_pub_len=${ephPubRaw.size}"
                )
            }
            if (ephPubRaw[0] != UNCOMPRESSED_POINT_INDICATOR) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.PUBLIC_KEY_INVALID,
                    "eph_pub_prefix=0x%02x".format(ephPubRaw[0])
                )
            }
            val x = BigInteger(1, ephPubRaw.copyOfRange(1, 33))
            val y = BigInteger(1, ephPubRaw.copyOfRange(33, 65))
            if (!isPointOnP256Curve(x, y)) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.PUBLIC_KEY_INVALID,
                    "eph_pub_not_on_p256"
                )
            }
            val ephemeralPublicKey = decodeP256UncompressedPublicKey(ephPubRaw)
                ?: return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.PUBLIC_KEY_INVALID,
                    "eph_pub_keyfactory_failed"
                )

            // Stage 3: Resolve static P-256 private key for Key ID
            val staticPrivateKey = keyResolver.resolvePrivateKey(keyId)
                ?: return failure(
                    QrErrorReason.UNKNOWN_KEY_ID,
                    QrDiagnosticStage.KEY_ID_UNKNOWN,
                    "key_id=$keyId"
                )

            val ecPrivateKey = staticPrivateKey as? ECPrivateKey
                ?: return failure(
                    QrErrorReason.UNKNOWN_KEY_ID,
                    QrDiagnosticStage.KEY_ID_UNKNOWN,
                    "key_type_not_ec"
                )
            if (ecPrivateKey.params.curve.field.fieldSize != P256_FIELD_BITS) {
                return failure(
                    QrErrorReason.UNKNOWN_KEY_ID,
                    QrDiagnosticStage.KEY_ID_UNKNOWN,
                    "key_bits=${ecPrivateKey.params.curve.field.fieldSize}"
                )
            }

            // Stage 4: ECDH shared secret agreement
            sharedSecret = try {
                val keyAgreement = KeyAgreement.getInstance("ECDH")
                keyAgreement.init(ecPrivateKey)
                keyAgreement.doPhase(ephemeralPublicKey, true)
                keyAgreement.generateSecret()
            } catch (e: Throwable) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.ECDH_FAILED,
                    "ecdh_${e.javaClass.simpleName}"
                )
            }

            if (sharedSecret.size != 32) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.ECDH_FAILED,
                    "shared_secret_len=${sharedSecret.size}"
                )
            }

            // Stage 5: HKDF-SHA256 key derivation
            val infoBytes = "$HKDF_INFO_PREFIX$keyId".toByteArray(StandardCharsets.UTF_8)
            aesKeyBytes = try {
                hkdfSha256(
                    ikm = sharedSecret,
                    salt = saltBytes,
                    info = infoBytes,
                    outputLength = AES_KEY_BYTES
                )
            } catch (e: Throwable) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.HKDF_FAILED,
                    "hkdf_${e.javaClass.simpleName}"
                )
            }

            if (aesKeyBytes.size != AES_KEY_BYTES) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.HKDF_FAILED,
                    "aes_key_len=${aesKeyBytes.size}"
                )
            }

            // Stage 6: AES-256-GCM decryption and authentication tag verification
            val aadString = "${parts[0]}.${parts[1]}.${parts[2]}.${parts[3]}"
            val aadBytes = aadString.toByteArray(StandardCharsets.UTF_8)

            plaintextBytes = try {
                val aesCipher = Cipher.getInstance(AES_TRANSFORMATION)
                val aesKeySpec = SecretKeySpec(aesKeyBytes, "AES")
                val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, nonceBytes)
                aesCipher.init(Cipher.DECRYPT_MODE, aesKeySpec, gcmSpec)
                aesCipher.updateAAD(aadBytes)
                aesCipher.doFinal(ciphertextBytes)
            } catch (_: AEADBadTagException) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.GCM_AUTH_FAILED,
                    "gcm_bad_tag"
                )
            } catch (e: Throwable) {
                return failure(
                    QrErrorReason.DECRYPTION_FAILED,
                    QrDiagnosticStage.GCM_AUTH_FAILED,
                    "gcm_${e.javaClass.simpleName}"
                )
            }

            // Stage 7: Strict UTF-8 and JSON plaintext validation
            if (plaintextBytes.isEmpty()) {
                return failure(
                    QrErrorReason.INVALID_FORMAT,
                    QrDiagnosticStage.PLAINTEXT_INVALID,
                    "plaintext_empty"
                )
            }

            val jsonText = decodeStrictUtf8(plaintextBytes)
                ?: return failure(
                    QrErrorReason.INVALID_FORMAT,
                    QrDiagnosticStage.PLAINTEXT_INVALID,
                    "plaintext_not_utf8"
                )

            val payload = runCatching {
                jsonParser.decodeFromString(S1PlaintextPayload.serializer(), jsonText)
            }.getOrNull() ?: return failure(
                QrErrorReason.INVALID_FORMAT,
                QrDiagnosticStage.PLAINTEXT_INVALID,
                "plaintext_json_invalid"
            )

            if (payload.v != EXPECTED_PAYLOAD_VERSION) {
                return failure(
                    QrErrorReason.INVALID_FORMAT,
                    QrDiagnosticStage.PLAINTEXT_INVALID,
                    "plaintext_version=${payload.v}"
                )
            }

            S1DecryptOutcome.Success(
                Snx1DecryptedData(
                    examUrl = payload.u.trim(),
                    exitCode = payload.c.trim()
                )
            )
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

    private fun failure(
        reason: QrErrorReason,
        stage: QrDiagnosticStage,
        detailCode: String
    ): S1DecryptOutcome.Failure {
        return S1DecryptOutcome.Failure(
            reason = reason,
            diagnostics = QrParseDiagnostics(stage = stage, detailCode = detailCode)
        )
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
