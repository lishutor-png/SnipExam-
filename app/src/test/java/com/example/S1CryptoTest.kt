package com.example

import com.example.domain.qr.Base64UrlNoPadding
import com.example.domain.qr.ExamPlatform
import com.example.domain.qr.QrDiagnosticStage
import com.example.domain.qr.QrErrorReason
import com.example.domain.qr.QrExamParser
import com.example.domain.qr.QrParseResult
import com.example.domain.qr.S1Crypto
import com.example.domain.qr.S1PlaintextPayload
import com.example.security.EmbeddedS1KeyResolver
import com.example.security.S1KeyResolver
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class S1CryptoTest {

    companion object {
        private const val ACTIVE_KEY_ID = "A1"

        // Exact public key published for SnipExam QR Generator (paired with EmbeddedS1KeyResolver A1)
        private const val GENERATOR_PUBLIC_KEY_RAW65_B64URL =
            "BLOJcJ4MAoSf5oz-EtHbOgrGXmJK6pJ8CiMEmot_R_MNrxQq4M-M_zChcpRftg4T31EPxp-QVUlz8w2hzexagKU"
        private const val GENERATOR_PUBLIC_KEY_SPKI_B64 =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEs4lwngwChJ/mjP4S0ds6CsZeYkrqknwKIwSai39H8w2vFCrgz4z/MKFylF+2DhPfUQ/Gn5BVSXPzDaHN7FqApQ=="
        private const val EXPECTED_SPKI_SHA256_HEX =
            "7a02f907a5185b7b6f15ec27f78d79227b194f2a83c0c3aa6ddec0a81b0ed23e"
    }

    @Test
    fun `embedded A1 private key mathematically matches published generator P-256 public key`() {
        val raw65 = Base64UrlNoPadding.decodeStrict(GENERATOR_PUBLIC_KEY_RAW65_B64URL)
        assertNotNull(raw65)
        assertEquals(65, raw65!!.size)
        assertEquals(0x04.toByte(), raw65[0])

        val pubFromRaw = S1Crypto.decodeP256UncompressedPublicKey(raw65)
        assertNotNull(pubFromRaw)

        val spkiBytes = Base64UrlNoPadding.decodeFlexible(GENERATOR_PUBLIC_KEY_SPKI_B64)!!
        val actualSpkiSha256 = MessageDigest.getInstance("SHA-256")
            .digest(spkiBytes)
            .joinToString("") { "%02x".format(it) }
        assertEquals(EXPECTED_SPKI_SHA256_HEX, actualSpkiSha256)

        val pubFromSpki = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(spkiBytes)) as ECPublicKey
        assertArrayEquals(
            S1Crypto.encodeP256UncompressedPublicKey(pubFromSpki),
            raw65
        )

        val embeddedPrivateKey = EmbeddedS1KeyResolver.resolvePrivateKey(ACTIVE_KEY_ID) as? ECPrivateKey
        assertNotNull(embeddedPrivateKey)
        assertNull(EmbeddedS1KeyResolver.resolvePrivateKey("A2"))

        // Verify two-party ECDH shared secret and HKDF-SHA256 derived AES-256 key match identically
        val ephKeyPair = generateP256KeyPair()
        val ephPriv = ephKeyPair.private as ECPrivateKey
        val ephPub = ephKeyPair.public as ECPublicKey

        val generatorAgreement = KeyAgreement.getInstance("ECDH")
        generatorAgreement.init(ephPriv)
        generatorAgreement.doPhase(pubFromRaw!!, true)
        val generatorSharedSecret = generatorAgreement.generateSecret()

        val studentAgreement = KeyAgreement.getInstance("ECDH")
        studentAgreement.init(embeddedPrivateKey)
        studentAgreement.doPhase(ephPub, true)
        val studentSharedSecret = studentAgreement.generateSecret()

        assertEquals(32, generatorSharedSecret.size)
        assertArrayEquals(generatorSharedSecret, studentSharedSecret)

        val salt = ByteArray(16) { (it + 1).toByte() }
        val info = "SNIPEXAM-S1-AES256GCM|$ACTIVE_KEY_ID".toByteArray(StandardCharsets.UTF_8)
        val generatorAesKey = S1Crypto.hkdfSha256(generatorSharedSecret, salt, info, 32)
        val studentAesKey = S1Crypto.hkdfSha256(studentSharedSecret, salt, info, 32)
        assertEquals(32, generatorAesKey.size)
        assertArrayEquals(generatorAesKey, studentAesKey)
    }

    @Test
    fun `parses valid S1 QR encrypted with published A1 public key via default EmbeddedS1KeyResolver`() {
        val googleQr = encryptS1WithPublishedPublicKey(
            examUrl = "https://docs.google.com/forms/d/e/1FAIpQLSeCompactS1Form/viewform",
            exitCode = "739251"
        )
        // Ensure compact payload format (6 dot-separated segments, starting with S1.A1.)
        assertTrue(googleQr.startsWith("S1.A1."))
        assertEquals(6, googleQr.split('.').size)

        val googleResult = QrExamParser.parse(googleQr)
        assertTrue(googleResult is QrParseResult.Success)
        val googleSuccess = googleResult as QrParseResult.Success
        assertEquals("https://docs.google.com/forms/d/e/1FAIpQLSeCompactS1Form/viewform", googleSuccess.examUrl)
        assertEquals("739251", googleSuccess.exitCode)
        assertEquals(ExamPlatform.GOOGLE_FORMS, googleSuccess.platform)

        val msQr = encryptS1WithPublishedPublicKey(
            examUrl = "https://forms.cloud.microsoft/r/TestCompactS1",
            exitCode = "KELUAR2026"
        )
        val msResult = QrExamParser.parse(msQr)
        assertTrue(msResult is QrParseResult.Success)
        assertEquals(ExamPlatform.MICROSOFT_FORMS, (msResult as QrParseResult.Success).platform)
    }

    @Test
    fun `preserves exit code leading zeros and ignores unknown JSON metadata fields in S1`() {
        val qrWithExtraJsonField = encryptS1CustomPlaintext(
            keyId = ACTIVE_KEY_ID,
            recipientPublicKey = loadPublishedA1PublicKey(),
            plaintextJson = """{"v":1,"u":"https://forms.gle/AbCdEfGh12345","c":"007123","ts":1770000000}"""
        )

        val result = QrExamParser.parse(qrWithExtraJsonField)
        assertTrue(result is QrParseResult.Success)
        val success = result as QrParseResult.Success
        assertEquals("007123", success.exitCode)
        assertEquals(6, success.exitCode.length)
        assertEquals(ExamPlatform.GOOGLE_FORMS, success.platform)
    }

    @Test
    fun `rejects tampered S1 ciphertext, nonce, salt, ephemeral key, and wrong recipient key`() {
        val validQr = encryptS1WithPublishedPublicKey(
            examUrl = "https://forms.office.com/r/TestFormS1",
            exitCode = "123456"
        )
        val parts = validQr.split('.')

        // 1. Modified ciphertext byte -> GCM auth tag failure
        val tamperedCipher = Base64UrlNoPadding.decodeStrict(parts[5])!!.also {
            it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte()
        }
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(parts.toMutableList().apply { this[5] = Base64UrlNoPadding.encode(tamperedCipher) }.joinToString("."))
        )

        // 2. Modified 12-byte nonce -> GCM auth tag failure
        val tamperedNonce = Base64UrlNoPadding.decodeStrict(parts[4])!!.also {
            it[0] = (it[0].toInt() xor 0x01).toByte()
        }
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(parts.toMutableList().apply { this[4] = Base64UrlNoPadding.encode(tamperedNonce) }.joinToString("."))
        )

        // 3. Modified 16-byte salt -> HKDF + AAD mismatch -> GCM auth tag failure
        val tamperedSalt = Base64UrlNoPadding.decodeStrict(parts[3])!!.also {
            it[0] = (it[0].toInt() xor 0x80).toByte()
        }
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(parts.toMutableList().apply { this[3] = Base64UrlNoPadding.encode(tamperedSalt) }.joinToString("."))
        )

        // 4. Substituted different valid P-256 ephemeral public key -> ECDH + AAD mismatch
        val otherEphPub = S1Crypto.encodeP256UncompressedPublicKey(generateP256KeyPair().public as ECPublicKey)!!
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(parts.toMutableList().apply { this[2] = Base64UrlNoPadding.encode(otherEphPub) }.joinToString("."))
        )

        // 5. Encrypted using an unrelated static P-256 public key while claiming KEY_ID = A1
        val unrelatedRecipient = generateP256KeyPair().public as ECPublicKey
        val wrongKeyQr = encryptS1CustomPlaintext(
            keyId = ACTIVE_KEY_ID,
            recipientPublicKey = unrelatedRecipient,
            plaintextJson = Json.encodeToString(
                S1PlaintextPayload.serializer(),
                S1PlaintextPayload(1, "https://forms.office.com/r/TestFormS1", "123456")
            )
        )
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(wrongKeyQr)
        )
    }

    @Test
    fun `rejects corrupted S1 envelope formats and off-curve points without legacy fallback`() {
        val validQr = encryptS1WithPublishedPublicKey(
            examUrl = "https://forms.office.com/r/TestFormS1",
            exitCode = "123456"
        )
        val parts = validQr.split('.')

        // Wrong segment counts
        assertEquals(
            QrParseResult.Error(QrErrorReason.INVALID_FORMAT),
            QrExamParser.parse(parts.take(5).joinToString("."))
        )
        assertEquals(
            QrParseResult.Error(QrErrorReason.INVALID_FORMAT),
            QrExamParser.parse("$validQr.extra")
        )

        // Base64 padding '=' is prohibited
        assertEquals(
            QrParseResult.Error(QrErrorReason.INVALID_FORMAT),
            QrExamParser.parse(parts.toMutableList().apply { this[3] = "${this[3]}=" }.joinToString("."))
        )

        // Malformed S1 prefix containing |EG| must not fall back to legacy EG parser
        assertEquals(
            QrParseResult.Error(QrErrorReason.INVALID_FORMAT),
            QrExamParser.parse("S1.A1.bad|EG|123456")
        )

        // Wrong length salt (15 bytes) & wrong length nonce (11 bytes)
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(parts.toMutableList().apply { this[3] = Base64UrlNoPadding.encode(ByteArray(15) { 1 }) }.joinToString("."))
        )
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(parts.toMutableList().apply { this[4] = Base64UrlNoPadding.encode(ByteArray(11) { 2 }) }.joinToString("."))
        )

        // Invalid 65-byte point (0x04 followed by zeros is not on P-256 curve)
        val offCurvePoint = ByteArray(65).apply { this[0] = 0x04 }
        assertNull(S1Crypto.decodeP256UncompressedPublicKey(offCurvePoint))
        assertEquals(
            QrParseResult.Error(QrErrorReason.DECRYPTION_FAILED),
            QrExamParser.parse(parts.toMutableList().apply { this[2] = Base64UrlNoPadding.encode(offCurvePoint) }.joinToString("."))
        )
    }

    @Test
    fun `rejects unknown S1 key ID clearly`() {
        val unknownKeyQr = encryptS1CustomPlaintext(
            keyId = "A2",
            recipientPublicKey = loadPublishedA1PublicKey(),
            plaintextJson = Json.encodeToString(
                S1PlaintextPayload.serializer(),
                S1PlaintextPayload(1, "https://forms.office.com/r/TestFormS1", "123456")
            )
        )

        assertEquals(
            QrParseResult.Error(QrErrorReason.UNKNOWN_KEY_ID),
            QrExamParser.parse(unknownKeyQr)
        )
    }

    @Test
    fun `rejects invalid URLs and invalid exit codes inside decrypted S1 payload`() {
        val badUrlCases = listOf(
            "http://forms.office.com/r/InsecureHttp",
            "https://evil.example.com/exam.apk",
            "https://docs.google.com/document/d/12345"
        )
        badUrlCases.forEach { badUrl ->
            val qr = encryptS1WithPublishedPublicKey(examUrl = badUrl, exitCode = "123456")
            assertEquals(
                "Expected UNSUPPORTED_URL for $badUrl",
                QrParseResult.Error(QrErrorReason.UNSUPPORTED_URL),
                QrExamParser.parse(qr)
            )
        }

        val emptyCodeQr = encryptS1WithPublishedPublicKey(
            examUrl = "https://forms.office.com/r/TestFormS1",
            exitCode = "12"
        )
        assertEquals(
            QrParseResult.Error(QrErrorReason.EMPTY_OR_INVALID_CODE),
            QrExamParser.parse(emptyCodeQr)
        )
    }

    @Test
    fun `legacy EG format continues to parse cleanly alongside S1`() {
        val legacy = "https://docs.google.com/forms/d/e/1FAIpQLSeLegacyForm/viewform|EG|004321"
        val result = QrExamParser.parse(legacy)
        assertTrue(result is QrParseResult.Success)
        val success = result as QrParseResult.Success
        assertEquals("004321", success.exitCode)
        assertEquals(ExamPlatform.GOOGLE_FORMS, success.platform)
    }

    @Test
    fun `hkdfSha256 matches RFC 5869 Appendix A1 official SHA-256 test vector`() {
        // RFC 5869 Section A.1 (Basic test case with SHA-256)
        val ikm = ByteArray(22) { 0x0b }
        val salt = hexToBytes("000102030405060708090a0b0c")
        val info = hexToBytes("f0f1f2f3f4f5f6f7f8f9")
        val expectedOkm = hexToBytes(
            "3cb25f25faacd57a90434f64d0362f2a" +
                "2d2d0a90cf1a5a4c5db02d56ecc4c5bf" +
                "34007208d5b887185865"
        )

        val actualOkm = S1Crypto.hkdfSha256(
            ikm = ikm,
            salt = salt,
            info = info,
            outputLength = 42
        )
        assertArrayEquals(expectedOkm, actualOkm)
    }

    @Test
    fun `diagnostics pinpoint every failure stage accurately without leaking secrets`() {
        val validQr = encryptS1WithPublishedPublicKey(
            examUrl = "https://docs.google.com/forms/d/e/1FAIpQLSeSecretUrl123/viewform",
            exitCode = "009988"
        )
        val parts = validQr.split('.')

        // 1. FORMAT_INVALID: segment count, Base64 padding, salt length
        val badSegmentsDiag = QrExamParser.parseWithDiagnostics("S1.A1.onlythree").diagnostics
        assertEquals(QrDiagnosticStage.FORMAT_INVALID, badSegmentsDiag?.stage)

        val badBase64Diag = QrExamParser.parseWithDiagnostics(
            parts.toMutableList().apply { this[3] = "${this[3]}=" }.joinToString(".")
        ).diagnostics
        assertEquals(QrDiagnosticStage.FORMAT_INVALID, badBase64Diag?.stage)

        val badSaltLenDiag = QrExamParser.parseWithDiagnostics(
            parts.toMutableList().apply { this[3] = Base64UrlNoPadding.encode(ByteArray(15) { 1 }) }.joinToString(".")
        ).diagnostics
        assertEquals(QrDiagnosticStage.FORMAT_INVALID, badSaltLenDiag?.stage)
        assertEquals("salt_len=15", badSaltLenDiag?.detailCode)

        // 2. PUBLIC_KEY_INVALID: 91-byte SPKI DER or 33-byte compressed key instead of 65-byte raw uncompressed point
        val spki91 = loadPublishedA1PublicKey().encoded
        val spkiQr = parts.toMutableList().apply {
            this[2] = Base64UrlNoPadding.encode(spki91)
        }.joinToString(".")
        val spkiDiag = QrExamParser.parseWithDiagnostics(spkiQr).diagnostics
        assertEquals(QrDiagnosticStage.PUBLIC_KEY_INVALID, spkiDiag?.stage)
        assertEquals("eph_pub_len=${spki91.size}", spkiDiag?.detailCode)

        val offCurveDiag = QrExamParser.parseWithDiagnostics(
            parts.toMutableList().apply {
                this[2] = Base64UrlNoPadding.encode(ByteArray(65).apply { this[0] = 0x04 })
            }.joinToString(".")
        ).diagnostics
        assertEquals(QrDiagnosticStage.PUBLIC_KEY_INVALID, offCurveDiag?.stage)
        assertEquals("eph_pub_not_on_p256", offCurveDiag?.detailCode)

        // 3. KEY_ID_UNKNOWN
        val unknownKeyDiag = QrExamParser.parseWithDiagnostics(
            parts.toMutableList().apply { this[1] = "A2" }.joinToString(".")
        ).diagnostics
        assertEquals(QrDiagnosticStage.KEY_ID_UNKNOWN, unknownKeyDiag?.stage)
        assertEquals("key_id=A2", unknownKeyDiag?.detailCode)

        // 4. ECDH_FAILED (simulated mismatched EC private key wrapper reporting 256-bit field but invalid for ECDH)
        val brokenEcdhResolver = S1KeyResolver { keyId ->
            if (keyId != ACTIVE_KEY_ID) return@S1KeyResolver null
            val real = EmbeddedS1KeyResolver.resolvePrivateKey(keyId) as ECPrivateKey
            object : ECPrivateKey {
                override fun getAlgorithm(): String = "EC"
                override fun getFormat(): String? = null
                override fun getEncoded(): ByteArray? = null
                override fun getParams(): ECParameterSpec = real.params
                override fun getS() = java.math.BigInteger.ZERO
            }
        }
        val ecdhDiag = QrExamParser.parseWithDiagnostics(validQr, s1KeyResolver = brokenEcdhResolver).diagnostics
        assertEquals(QrDiagnosticStage.ECDH_FAILED, ecdhDiag?.stage)

        // 5. GCM_AUTH_FAILED (different AAD / HKDF info / wrong keypair / tampered tag)
        val tamperedCipherQr = parts.toMutableList().apply {
            val c = Base64UrlNoPadding.decodeStrict(this[5])!!
            c[0] = (c[0].toInt() xor 0xFF).toByte()
            this[5] = Base64UrlNoPadding.encode(c)
        }.joinToString(".")
        val gcmDiag = QrExamParser.parseWithDiagnostics(tamperedCipherQr).diagnostics
        assertEquals(QrDiagnosticStage.GCM_AUTH_FAILED, gcmDiag?.stage)
        assertEquals("gcm_bad_tag", gcmDiag?.detailCode)

        // 6. PLAINTEXT_INVALID (valid encryption, but Generator used non-standard JSON keys or wrong version)
        val wrongSchemaQr = encryptS1CustomPlaintext(
            keyId = ACTIVE_KEY_ID,
            recipientPublicKey = loadPublishedA1PublicKey(),
            plaintextJson = """{"url":"https://docs.google.com/forms/d/e/1FAIpQLSeSecret/viewform","code":"009988"}"""
        )
        val plaintextDetailed = QrExamParser.parseWithDiagnostics(wrongSchemaQr)
        assertEquals(QrDiagnosticStage.PLAINTEXT_INVALID, plaintextDetailed.diagnostics?.stage)
        assertEquals("plaintext_json_invalid", plaintextDetailed.diagnostics?.detailCode)
        // Ensure diagnostics never leaks URL, exit code, or plaintext
        val diagSerialized = "${plaintextDetailed.diagnostics?.stage}|${plaintextDetailed.diagnostics?.detailCode}"
        assertTrue(!diagSerialized.contains("docs.google.com"))
        assertTrue(!diagSerialized.contains("009988"))
        assertTrue(!diagSerialized.contains("Secret"))

        // 7. URL_REJECTED (valid encryption and JSON schema, but unapproved domain)
        val badUrlQr = encryptS1WithPublishedPublicKey(
            examUrl = "https://unapproved-exam.example.org/test?secret=999",
            exitCode = "009988"
        )
        val urlDetailed = QrExamParser.parseWithDiagnostics(badUrlQr)
        assertEquals(QrDiagnosticStage.URL_REJECTED, urlDetailed.diagnostics?.stage)
        assertEquals("url_not_allowlisted", urlDetailed.diagnostics?.detailCode)
        assertTrue(!(urlDetailed.diagnostics?.detailCode ?: "").contains("unapproved-exam"))
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun loadPublishedA1PublicKey(): ECPublicKey {
        val raw65 = Base64UrlNoPadding.decodeStrict(GENERATOR_PUBLIC_KEY_RAW65_B64URL)!!
        return S1Crypto.decodeP256UncompressedPublicKey(raw65)!!
    }

    private fun generateP256KeyPair() =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()

    private fun encryptS1WithPublishedPublicKey(examUrl: String, exitCode: String): String {
        val plaintextJson = Json.encodeToString(
            S1PlaintextPayload.serializer(),
            S1PlaintextPayload(v = 1, u = examUrl, c = exitCode)
        )
        return encryptS1CustomPlaintext(
            keyId = ACTIVE_KEY_ID,
            recipientPublicKey = loadPublishedA1PublicKey(),
            plaintextJson = plaintextJson
        )
    }

    private fun encryptS1CustomPlaintext(
        keyId: String,
        recipientPublicKey: ECPublicKey,
        plaintextJson: String
    ): String {
        val random = SecureRandom()
        val ephKeyPair = generateP256KeyPair()
        val ephPubRaw = S1Crypto.encodeP256UncompressedPublicKey(ephKeyPair.public as ECPublicKey)!!
        val ephPubB64 = Base64UrlNoPadding.encode(ephPubRaw)

        val salt = ByteArray(16).also { random.nextBytes(it) }
        val saltB64 = Base64UrlNoPadding.encode(salt)

        val nonce = ByteArray(12).also { random.nextBytes(it) }
        val nonceB64 = Base64UrlNoPadding.encode(nonce)

        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(ephKeyPair.private)
        agreement.doPhase(recipientPublicKey, true)
        val sharedSecret = agreement.generateSecret()

        val info = "SNIPEXAM-S1-AES256GCM|$keyId".toByteArray(StandardCharsets.UTF_8)
        val aesKeyBytes = S1Crypto.hkdfSha256(
            ikm = sharedSecret,
            salt = salt,
            info = info,
            outputLength = 32
        )

        val aad = "S1.$keyId.$ephPubB64.$saltB64".toByteArray(StandardCharsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(aesKeyBytes, "AES"),
            GCMParameterSpec(128, nonce)
        )
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintextJson.toByteArray(StandardCharsets.UTF_8))

        return listOf(
            "S1",
            keyId,
            ephPubB64,
            saltB64,
            nonceB64,
            Base64UrlNoPadding.encode(ciphertext)
        ).joinToString(".")
    }
}
