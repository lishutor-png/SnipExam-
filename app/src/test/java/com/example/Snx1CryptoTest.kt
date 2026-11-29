package com.example

import com.example.domain.qr.Base64UrlNoPadding
import com.example.domain.qr.ExamPlatform
import com.example.domain.qr.QrErrorReason
import com.example.domain.qr.QrExamParser
import com.example.domain.qr.QrParseResult
import com.example.domain.qr.Snx1PlaintextPayload
import com.example.security.BuildConfigSnx1KeyResolver
import com.example.security.Snx1KeyResolver
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

class Snx1CryptoTest {

    companion object {
        private const val TEST_KEY_ID = "snx-test-2026"

        // Ephemeral test-only RSA-3072 keypairs (never shipped in production APK)
        private val primaryKeyPair: KeyPair by lazy {
            KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair()
        }

        private val otherKeyPair: KeyPair by lazy {
            KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair()
        }

        private val testResolver = Snx1KeyResolver { keyId ->
            if (keyId == TEST_KEY_ID) primaryKeyPair.private else null
        }
    }

    @Test
    fun `parses valid SNX1 encrypted payload for Google Forms and Microsoft Forms`() {
        val googleQr = encryptSnx1ForTest(
            keyId = TEST_KEY_ID,
            publicKey = primaryKeyPair.public,
            examUrl = "https://docs.google.com/forms/d/e/1FAIpQLSeTestForm01/viewform",
            exitCode = "739251"
        )
        val googleResult = QrExamParser.parse(googleQr, testResolver)
        assertTrue(googleResult is QrParseResult.Success)
        val googleSuccess = googleResult as QrParseResult.Success
        assertEquals("https://docs.google.com/forms/d/e/1FAIpQLSeTestForm01/viewform", googleSuccess.examUrl)
        assertEquals("739251", googleSuccess.exitCode)
        assertEquals(ExamPlatform.GOOGLE_FORMS, googleSuccess.platform)

        val msQr = encryptSnx1ForTest(
            keyId = TEST_KEY_ID,
            publicKey = primaryKeyPair.public,
            examUrl = "https://forms.office.com/r/TestFormSnx1",
            exitCode = "KELUAR2026"
        )
        val msResult = QrExamParser.parse(msQr, testResolver)
        assertTrue(msResult is QrParseResult.Success)
        assertEquals(ExamPlatform.MICROSOFT_FORMS, (msResult as QrParseResult.Success).platform)
    }

    @Test
    fun `preserves exit code with leading zeros through SNX1 decryption`() {
        val qr = encryptSnx1ForTest(
            keyId = TEST_KEY_ID,
            publicKey = primaryKeyPair.public,
            examUrl = "https://forms.gle/AbCdEfGh12345",
            exitCode = "007123"
        )

        val result = QrExamParser.parse(qr, testResolver)
        assertTrue(result is QrParseResult.Success)
        val success = result as QrParseResult.Success
        assertEquals("007123", success.exitCode)
        assertEquals(6, success.exitCode.length)
    }

    @Test
    fun `rejects SNX1 QR when ciphertext is modified`() {
        val qr = encryptSnx1ForTest(
            keyId = TEST_KEY_ID,
            publicKey = primaryKeyPair.public,
            examUrl = "https://forms.office.com/r/TestForm",
            exitCode = "123456"
        )
        val parts = qr.split('.').toMutableList()
        val cipherBytes = Base64UrlNoPadding.decodeStrict(parts[4])!!
        cipherBytes[cipherBytes.lastIndex] = (cipherBytes[cipherBytes.lastIndex].toInt() xor 0xFF).toByte()
        parts[4] = Base64UrlNoPadding.encode(cipherBytes)

        val result = QrExamParser.parse(parts.joinToString("."), testResolver)
        assertEquals(QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED), result)
    }

    @Test
    fun `rejects SNX1 QR with modified or wrong-length nonce`() {
        val qr = encryptSnx1ForTest(
            keyId = TEST_KEY_ID,
            publicKey = primaryKeyPair.public,
            examUrl = "https://forms.office.com/r/TestForm",
            exitCode = "123456"
        )
        val parts = qr.split('.').toMutableList()

        // Modified 12-byte nonce -> GCM authentication failure
        val nonceBytes = Base64UrlNoPadding.decodeStrict(parts[3])!!
        nonceBytes[0] = (nonceBytes[0].toInt() xor 0x01).toByte()
        val tamperedNonceQr = parts.toMutableList().apply {
            this[3] = Base64UrlNoPadding.encode(nonceBytes)
        }.joinToString(".")
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(tamperedNonceQr, testResolver)
        )

        // Wrong nonce length (11 bytes instead of 12)
        val shortNonceQr = parts.toMutableList().apply {
            this[3] = Base64UrlNoPadding.encode(ByteArray(11) { 0x42 })
        }.joinToString(".")
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(shortNonceQr, testResolver)
        )
    }

    @Test
    fun `rejects SNX1 QR with tampered, wrong-key, or wrong-length wrapped key`() {
        val qr = encryptSnx1ForTest(
            keyId = TEST_KEY_ID,
            publicKey = primaryKeyPair.public,
            examUrl = "https://forms.office.com/r/TestForm",
            exitCode = "123456"
        )
        val parts = qr.split('.').toMutableList()

        // Tampered wrapped key
        val wrapped = Base64UrlNoPadding.decodeStrict(parts[2])!!
        wrapped[10] = (wrapped[10].toInt() xor 0x55).toByte()
        val tamperedWrappedQr = parts.toMutableList().apply {
            this[2] = Base64UrlNoPadding.encode(wrapped)
        }.joinToString(".")
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(tamperedWrappedQr, testResolver)
        )

        // Wrong RSA keypair used for encryption while claiming TEST_KEY_ID
        val wrongPublicKeyQr = encryptSnx1ForTest(
            keyId = TEST_KEY_ID,
            publicKey = otherKeyPair.public,
            examUrl = "https://forms.office.com/r/TestForm",
            exitCode = "123456"
        )
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(wrongPublicKeyQr, testResolver)
        )

        // Wrong wrapped key length (128 bytes instead of 384 bytes)
        val shortWrappedQr = parts.toMutableList().apply {
            this[2] = Base64UrlNoPadding.encode(ByteArray(128) { 0x11 })
        }.joinToString(".")
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(shortWrappedQr, testResolver)
        )
    }

    @Test
    fun `rejects SNX1 QR with unknown key ID`() {
        val unknownKeyQr = encryptSnx1ForTest(
            keyId = "unknown-key-99",
            publicKey = primaryKeyPair.public,
            examUrl = "https://forms.office.com/r/TestForm",
            exitCode = "123456"
        )

        assertEquals(
            QrParseResult.Error(QrErrorReason.UNKNOWN_KEY_ID),
            QrExamParser.parse(unknownKeyQr, testResolver)
        )

        // Default unconfigured BuildConfig resolver must also return UNKNOWN_KEY_ID cleanly
        assertEquals(
            QrParseResult.Error(QrErrorReason.UNKNOWN_KEY_ID),
            QrExamParser.parse(unknownKeyQr, BuildConfigSnx1KeyResolver)
        )
    }

    @Test
    fun `rejects SNX1 QR containing invalid or unapproved exam URL`() {
        val badUrlCases = listOf(
            "http://forms.office.com/r/InsecureHttp",
            "https://evil.example.com/exam.apk",
            "https://docs.google.com/document/d/12345"
        )

        badUrlCases.forEach { badUrl ->
            val qr = encryptSnx1ForTest(
                keyId = TEST_KEY_ID,
                publicKey = primaryKeyPair.public,
                examUrl = badUrl,
                exitCode = "123456"
            )
            assertEquals(
                "Expected UNSUPPORTED_URL for $badUrl",
                QrParseResult.Error(QrErrorReason.UNSUPPORTED_URL),
                QrExamParser.parse(qr, testResolver)
            )
        }
    }

    @Test
    fun `rejects malformed SNX1 prefix without falling back to legacy EG separator`() {
        val malformed = "SNX1.bad|EG|123456"
        assertEquals(
            QrParseResult.Error(QrErrorReason.INVALID_FORMAT),
            QrExamParser.parse(malformed, testResolver)
        )
    }

    @Test
    fun `legacy EG format continues to parse alongside SNX1 support`() {
        val legacy = "https://docs.google.com/forms/d/e/1FAIpQLSeLegacyForm/viewform|EG|004321"
        val result = QrExamParser.parse(legacy, testResolver)

        assertTrue(result is QrParseResult.Success)
        val success = result as QrParseResult.Success
        assertEquals("https://docs.google.com/forms/d/e/1FAIpQLSeLegacyForm/viewform", success.examUrl)
        assertEquals("004321", success.exitCode)
        assertEquals(ExamPlatform.GOOGLE_FORMS, success.platform)
    }

    @Test
    fun `base64 url-safe codec encodes without padding and rejects padded or non-url input`() {
        val sample = byteArrayOf(0x00, 0x11, 0x22, 0x33, 0x7F.toByte(), 0xFF.toByte(), 0x80.toByte())
        val encoded = Base64UrlNoPadding.encode(sample)
        assertTrue(!encoded.contains('='))
        assertArrayEquals(sample, Base64UrlNoPadding.decodeStrict(encoded))
        assertNull(Base64UrlNoPadding.decodeStrict("$encoded="))
        assertNull(Base64UrlNoPadding.decodeStrict("ab+c"))
        assertNull(Base64UrlNoPadding.decodeStrict("ab/c"))
    }

    private fun encryptSnx1ForTest(
        keyId: String,
        publicKey: PublicKey,
        examUrl: String,
        exitCode: String
    ): String {
        val random = SecureRandom()
        val aesKey = KeyGenerator.getInstance("AES").apply { init(256, random) }.generateKey()
        val aesKeyBytes = aesKey.encoded
        val nonce = ByteArray(12).also { random.nextBytes(it) }

        val plaintextJson = Json.encodeToString(
            Snx1PlaintextPayload.serializer(),
            Snx1PlaintextPayload(v = 1, u = examUrl, c = exitCode)
        )

        val aesCipher = Cipher.getInstance("AES/GCM/NoPadding")
        aesCipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(aesKeyBytes, "AES"),
            GCMParameterSpec(128, nonce)
        )
        aesCipher.updateAAD("SNX1.$keyId".toByteArray(StandardCharsets.UTF_8))
        val ciphertext = aesCipher.doFinal(plaintextJson.toByteArray(StandardCharsets.UTF_8))

        val rsaCipher = Cipher.getInstance("RSA/ECB/OAEPPadding")
        rsaCipher.init(
            Cipher.ENCRYPT_MODE,
            publicKey,
            OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)
        )
        val wrappedKey = rsaCipher.doFinal(aesKeyBytes)

        return listOf(
            "SNX1",
            keyId,
            Base64UrlNoPadding.encode(wrappedKey),
            Base64UrlNoPadding.encode(nonce),
            Base64UrlNoPadding.encode(ciphertext)
        ).joinToString(".")
    }
}
