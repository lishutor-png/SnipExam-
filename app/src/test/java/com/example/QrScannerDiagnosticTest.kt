package com.example

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.domain.qr.Base64UrlNoPadding
import com.example.domain.qr.QrDiagnosticStage
import com.example.domain.qr.QrErrorReason
import com.example.domain.qr.S1Crypto
import com.example.domain.qr.S1PlaintextPayload
import com.example.ui.screens.scanner.QrErrorCard
import com.example.ui.screens.scanner.QrScannerViewModel
import com.example.ui.theme.ExamGuardTheme
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QrScannerDiagnosticTest {

    @get:Rule
    val composeRule = createComposeRule()

    private companion object {
        const val ACTIVE_KEY_ID = "A1"
        const val GENERATOR_PUBLIC_KEY_RAW65_B64URL =
            "BLOJcJ4MAoSf5oz-EtHbOgrGXmJK6pJ8CiMEmot_R_MNrxQq4M-M_zChcpRftg4T31EPxp-QVUlz8w2hzexagKU"
    }

    @Test
    fun `viewModel preserves parser diagnosticStage and diagnosticDetail in uiState across S1 failures`() {
        val app = ApplicationProvider.getApplicationContext<Application>() as ExamGuardApp
        val viewModel = QrScannerViewModel(app.container.examSessionRepository)

        val validQr = encryptS1(
            keyId = ACTIVE_KEY_ID,
            plaintextJson = Json.encodeToString(
                S1PlaintextPayload.serializer(),
                S1PlaintextPayload(
                    v = 1,
                    u = "https://docs.google.com/forms/d/e/1FAIpQLSeSecretExam01/viewform",
                    c = "007123"
                )
            )
        )
        val parts = validQr.split('.')

        // 1. FORMAT_INVALID
        viewModel.onBarcodeDetected("S1.A1.short")
        waitUntilState(viewModel) { !it.isProcessing && it.errorReason != null }
        assertEquals(QrErrorReason.INVALID_FORMAT, viewModel.uiState.value.errorReason)
        assertEquals(QrDiagnosticStage.FORMAT_INVALID, viewModel.uiState.value.diagnosticStage)
        assertEquals("parts_count=3", viewModel.uiState.value.diagnosticDetail)

        // resumeScanning clears diagnostic fields
        viewModel.resumeScanning()
        assertNull(viewModel.uiState.value.errorReason)
        assertNull(viewModel.uiState.value.diagnosticStage)
        assertNull(viewModel.uiState.value.diagnosticDetail)
        assertTrue(viewModel.uiState.value.isScanningActive)

        // 2. PUBLIC_KEY_INVALID (91-byte SPKI instead of 65-byte raw point)
        val spki91 = loadPublishedA1PublicKey().encoded
        val spkiQr = parts.toMutableList().apply {
            this[2] = Base64UrlNoPadding.encode(spki91)
        }.joinToString(".")
        viewModel.onBarcodeDetected(spkiQr)
        waitUntilState(viewModel) { !it.isProcessing && it.errorReason != null }
        assertEquals(QrErrorReason.DECRYPTION_FAILED, viewModel.uiState.value.errorReason)
        assertEquals(QrDiagnosticStage.PUBLIC_KEY_INVALID, viewModel.uiState.value.diagnosticStage)
        assertEquals("eph_pub_len=${spki91.size}", viewModel.uiState.value.diagnosticDetail)
        viewModel.resumeScanning()

        // 3. KEY_ID_UNKNOWN
        val unknownKeyQr = parts.toMutableList().apply { this[1] = "A2" }.joinToString(".")
        viewModel.onBarcodeDetected(unknownKeyQr)
        waitUntilState(viewModel) { !it.isProcessing && it.errorReason != null }
        assertEquals(QrErrorReason.UNKNOWN_KEY_ID, viewModel.uiState.value.errorReason)
        assertEquals(QrDiagnosticStage.KEY_ID_UNKNOWN, viewModel.uiState.value.diagnosticStage)
        assertEquals("key_id=A2", viewModel.uiState.value.diagnosticDetail)
        viewModel.resumeScanning()

        // 4. GCM_AUTH_FAILED
        val tamperedQr = parts.toMutableList().apply {
            val cipher = Base64UrlNoPadding.decodeStrict(this[5])!!
            cipher[0] = (cipher[0].toInt() xor 0xFF).toByte()
            this[5] = Base64UrlNoPadding.encode(cipher)
        }.joinToString(".")
        viewModel.onBarcodeDetected(tamperedQr)
        waitUntilState(viewModel) { !it.isProcessing && it.errorReason != null }
        assertEquals(QrErrorReason.DECRYPTION_FAILED, viewModel.uiState.value.errorReason)
        assertEquals(QrDiagnosticStage.GCM_AUTH_FAILED, viewModel.uiState.value.diagnosticStage)
        assertEquals("gcm_bad_tag", viewModel.uiState.value.diagnosticDetail)
        viewModel.resumeScanning()

        // 5. PLAINTEXT_INVALID (ensure no secret URL/exit code leaks into diagnostic state)
        val wrongJsonQr = encryptS1(
            keyId = ACTIVE_KEY_ID,
            plaintextJson = """{"url":"https://docs.google.com/forms/d/e/1FAIpQLSeSecretLeak/viewform","code":"007123"}"""
        )
        viewModel.onBarcodeDetected(wrongJsonQr)
        waitUntilState(viewModel) { !it.isProcessing && it.errorReason != null }
        assertEquals(QrErrorReason.INVALID_FORMAT, viewModel.uiState.value.errorReason)
        assertEquals(QrDiagnosticStage.PLAINTEXT_INVALID, viewModel.uiState.value.diagnosticStage)
        assertEquals("plaintext_json_invalid", viewModel.uiState.value.diagnosticDetail)
        assertFalse((viewModel.uiState.value.diagnosticDetail ?: "").contains("SecretLeak"))
        assertFalse((viewModel.uiState.value.diagnosticDetail ?: "").contains("007123"))
        viewModel.resumeScanning()

        // 6. URL_REJECTED
        val badUrlQr = encryptS1(
            keyId = ACTIVE_KEY_ID,
            plaintextJson = Json.encodeToString(
                S1PlaintextPayload.serializer(),
                S1PlaintextPayload(1, "https://evil.example.org/hidden", "007123")
            )
        )
        viewModel.onBarcodeDetected(badUrlQr)
        waitUntilState(viewModel) { !it.isProcessing && it.errorReason != null }
        assertEquals(QrErrorReason.UNSUPPORTED_URL, viewModel.uiState.value.errorReason)
        assertEquals(QrDiagnosticStage.URL_REJECTED, viewModel.uiState.value.diagnosticStage)
        assertEquals("url_not_allowlisted", viewModel.uiState.value.diagnosticDetail)
        assertFalse((viewModel.uiState.value.diagnosticDetail ?: "").contains("evil.example.org"))
        viewModel.resumeScanning()

        // 7. Valid S1 QR transitions to verifiedNavigateReady with null diagnostics
        viewModel.onBarcodeDetected(validQr)
        waitUntilState(viewModel) { !it.isProcessing && it.verifiedNavigateReady }
        assertTrue(viewModel.uiState.value.verifiedNavigateReady)
        assertNull(viewModel.uiState.value.errorReason)
        assertNull(viewModel.uiState.value.diagnosticStage)
        assertNull(viewModel.uiState.value.diagnosticDetail)
    }

    @Test
    fun `qrErrorCard renders live diagnostic stage from parser and viewModel`() {
        val app = ApplicationProvider.getApplicationContext<Application>() as ExamGuardApp
        val viewModel = QrScannerViewModel(app.container.examSessionRepository)

        composeRule.setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            ExamGuardTheme {
                val reason = uiState.errorReason
                if (reason != null) {
                    QrErrorCard(
                        errorReason = reason,
                        diagnosticStage = uiState.diagnosticStage,
                        diagnosticDetail = uiState.diagnosticDetail,
                        onRetryScan = viewModel::resumeScanning
                    )
                }
            }
        }

        val validQr = encryptS1(
            keyId = ACTIVE_KEY_ID,
            plaintextJson = Json.encodeToString(
                S1PlaintextPayload.serializer(),
                S1PlaintextPayload(1, "https://forms.office.com/r/TestDiagUi", "123456")
            )
        )
        val parts = validQr.split('.').toMutableList()
        val tampered = Base64UrlNoPadding.decodeStrict(parts[5])!!.also {
            it[0] = (it[0].toInt() xor 0xFF).toByte()
        }
        parts[5] = Base64UrlNoPadding.encode(tampered)

        viewModel.onBarcodeDetected(parts.joinToString("."))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("qr_error_diagnostic")
            ).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("qr_error_card").assertIsDisplayed()
        composeRule.onNodeWithTag("qr_error_diagnostic").assertIsDisplayed()
        composeRule.onNodeWithText("Tahap gagal (diagnostik): GCM_AUTH_FAILED (gcm_bad_tag)").assertIsDisplayed()
    }

    @Test
    fun `qrErrorCard explicitly reports missing diagnostics without fabricating a stage code`() {
        composeRule.setContent {
            ExamGuardTheme {
                QrErrorCard(
                    errorReason = QrErrorReason.DECRYPTION_FAILED,
                    diagnosticStage = null,
                    diagnosticDetail = null,
                    onRetryScan = {}
                )
            }
        }

        composeRule.onNodeWithTag("qr_error_card").assertIsDisplayed()
        composeRule.onNodeWithTag("qr_error_diagnostic").assertIsDisplayed()
        composeRule.onNodeWithText("Diagnostik tidak diterima dari parser.").assertIsDisplayed()
    }

    private fun waitUntilState(
        viewModel: QrScannerViewModel,
        predicate: (com.example.ui.screens.scanner.QrScannerUiState) -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (!predicate(viewModel.uiState.value)) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (predicate(viewModel.uiState.value)) return
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("Timed out waiting for QrScannerUiState: ${viewModel.uiState.value}")
            }
            Thread.sleep(15)
        }
    }

    private fun loadPublishedA1PublicKey(): ECPublicKey {
        val raw65 = Base64UrlNoPadding.decodeStrict(GENERATOR_PUBLIC_KEY_RAW65_B64URL)!!
        return S1Crypto.decodeP256UncompressedPublicKey(raw65)!!
    }

    private fun encryptS1(keyId: String, plaintextJson: String): String {
        val random = SecureRandom()
        val ephPair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val ephPubB64 = Base64UrlNoPadding.encode(
            S1Crypto.encodeP256UncompressedPublicKey(ephPair.public as ECPublicKey)!!
        )
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val saltB64 = Base64UrlNoPadding.encode(salt)
        val nonce = ByteArray(12).also { random.nextBytes(it) }
        val nonceB64 = Base64UrlNoPadding.encode(nonce)

        val agreement = KeyAgreement.getInstance("ECDH").apply {
            init(ephPair.private)
            doPhase(loadPublishedA1PublicKey(), true)
        }
        val aesKey = S1Crypto.hkdfSha256(
            ikm = agreement.generateSecret(),
            salt = salt,
            info = "SNIPEXAM-S1-AES256GCM|$keyId".toByteArray(StandardCharsets.UTF_8),
            outputLength = 32
        )

        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(128, nonce))
            updateAAD("S1.$keyId.$ephPubB64.$saltB64".toByteArray(StandardCharsets.UTF_8))
        }
        val ciphertext = cipher.doFinal(plaintextJson.toByteArray(StandardCharsets.UTF_8))
        return listOf("S1", keyId, ephPubB64, saltB64, nonceB64, Base64UrlNoPadding.encode(ciphertext)).joinToString(".")
    }
}
