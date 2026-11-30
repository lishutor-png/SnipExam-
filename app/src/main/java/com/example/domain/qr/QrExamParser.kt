package com.example.domain.qr

import com.example.security.BuildConfigSnx1KeyResolver
import com.example.security.EmbeddedS1KeyResolver
import com.example.security.S1KeyResolver
import com.example.security.Snx1KeyResolver
import java.net.URI
import java.util.Locale

enum class ExamPlatform {
    GOOGLE_FORMS,
    MICROSOFT_FORMS
}

enum class QrErrorReason {
    INVALID_FORMAT,
    UNSUPPORTED_URL,
    EMPTY_OR_INVALID_CODE,
    UNKNOWN_KEY_ID,
    DECRYPTION_FAILED
}

enum class QrDiagnosticStage {
    FORMAT_INVALID,
    KEY_ID_UNKNOWN,
    PUBLIC_KEY_INVALID,
    ECDH_FAILED,
    HKDF_FAILED,
    GCM_AUTH_FAILED,
    PLAINTEXT_INVALID,
    URL_REJECTED
}

/**
 * Safe, non-secret diagnostic metadata for troubleshooting QR compatibility.
 * Never holds keys, shared secrets, plaintext, exam URLs, exit codes, or raw QR strings.
 */
data class QrParseDiagnostics(
    val stage: QrDiagnosticStage,
    val detailCode: String
)

data class QrParseDetailedResult(
    val result: QrParseResult,
    val diagnostics: QrParseDiagnostics? = null
)

sealed interface QrParseResult {
    data class Success(
        val examUrl: String,
        val exitCode: String,
        val platform: ExamPlatform
    ) : QrParseResult

    data class Error(val reason: QrErrorReason) : QrParseResult
}

/**
 * Parses and validates SnipExam QR payloads in any supported format:
 * 1. Compact ECDH P-256 format: `S1.<KEY_ID>.<EPHEMERAL_PUBLIC_KEY>.<SALT>.<NONCE>.<CIPHERTEXT>`
 * 2. Legacy RSA-3072 format: `SNX1.<KEY_ID>.<WRAPPED_KEY>.<NONCE>.<CIPHERTEXT>`
 * 3. Legacy plain format: `LINK_UJIAN|EG|KODE_KELUAR`
 */
object QrExamParser {

    const val SEPARATOR = "|EG|"
    private const val MIN_EXIT_CODE_LENGTH = 4
    private const val MAX_EXIT_CODE_LENGTH = 32

    private val BLOCKED_FILE_REGEX = Regex(""".*\.(apk|aab|exe|msi|bat|sh|jar|dex)(?:$|[/?#&=%]).*""")

    fun parse(
        rawQrText: String?,
        keyResolver: Snx1KeyResolver = BuildConfigSnx1KeyResolver,
        s1KeyResolver: S1KeyResolver = EmbeddedS1KeyResolver
    ): QrParseResult {
        return parseWithDiagnostics(rawQrText, keyResolver, s1KeyResolver).result
    }

    fun parseWithDiagnostics(
        rawQrText: String?,
        keyResolver: Snx1KeyResolver = BuildConfigSnx1KeyResolver,
        s1KeyResolver: S1KeyResolver = EmbeddedS1KeyResolver
    ): QrParseDetailedResult {
        if (rawQrText.isNullOrBlank()) {
            return QrParseDetailedResult(
                result = QrParseResult.Error(QrErrorReason.INVALID_FORMAT),
                diagnostics = QrParseDiagnostics(QrDiagnosticStage.FORMAT_INVALID, "empty_input")
            )
        }

        val trimmed = rawQrText.trim()
        return when {
            trimmed.startsWith(S1Crypto.PREFIX_WITH_DOT) -> parseS1(trimmed, s1KeyResolver)
            trimmed.startsWith(Snx1Crypto.PREFIX_WITH_DOT) -> parseSnx1(trimmed, keyResolver)
            else -> parseLegacy(rawQrText)
        }
    }

    private fun parseS1(
        rawS1Text: String,
        s1KeyResolver: S1KeyResolver
    ): QrParseDetailedResult {
        return when (val decrypted = S1Crypto.decrypt(rawS1Text, s1KeyResolver)) {
            is S1DecryptOutcome.Failure -> QrParseDetailedResult(
                result = QrParseResult.Error(decrypted.reason),
                diagnostics = decrypted.diagnostics
            )
            is S1DecryptOutcome.Success -> validateExtractedFields(
                rawUrl = decrypted.data.examUrl,
                rawExitCode = decrypted.data.exitCode
            )
        }
    }

    private fun parseSnx1(
        rawSnx1Text: String,
        keyResolver: Snx1KeyResolver
    ): QrParseDetailedResult {
        return when (val decrypted = Snx1Crypto.decrypt(rawSnx1Text, keyResolver)) {
            is Snx1DecryptOutcome.Failure -> {
                val diagStage = when (decrypted.reason) {
                    QrErrorReason.INVALID_FORMAT -> QrDiagnosticStage.FORMAT_INVALID
                    QrErrorReason.UNKNOWN_KEY_ID -> QrDiagnosticStage.KEY_ID_UNKNOWN
                    QrErrorReason.DECRYPTION_FAILED -> QrDiagnosticStage.GCM_AUTH_FAILED
                    QrErrorReason.UNSUPPORTED_URL -> QrDiagnosticStage.URL_REJECTED
                    QrErrorReason.EMPTY_OR_INVALID_CODE -> QrDiagnosticStage.PLAINTEXT_INVALID
                }
                QrParseDetailedResult(
                    result = QrParseResult.Error(decrypted.reason),
                    diagnostics = QrParseDiagnostics(diagStage, "snx1_${decrypted.reason.name.lowercase(Locale.ROOT)}")
                )
            }
            is Snx1DecryptOutcome.Success -> validateExtractedFields(
                rawUrl = decrypted.data.examUrl,
                rawExitCode = decrypted.data.exitCode
            )
        }
    }

    private fun parseLegacy(rawQrText: String): QrParseDetailedResult {
        val separatorIndex = rawQrText.indexOf(SEPARATOR)
        if (separatorIndex <= 0) {
            return QrParseDetailedResult(
                result = QrParseResult.Error(QrErrorReason.INVALID_FORMAT),
                diagnostics = QrParseDiagnostics(QrDiagnosticStage.FORMAT_INVALID, "missing_eg_separator")
            )
        }

        val rawUrl = rawQrText.substring(0, separatorIndex).trim()
        val rawExitCode = rawQrText.substring(separatorIndex + SEPARATOR.length).trim()

        return validateExtractedFields(rawUrl = rawUrl, rawExitCode = rawExitCode)
    }

    private fun validateExtractedFields(
        rawUrl: String,
        rawExitCode: String
    ): QrParseDetailedResult {
        if (rawUrl.isEmpty()) {
            return QrParseDetailedResult(
                result = QrParseResult.Error(QrErrorReason.UNSUPPORTED_URL),
                diagnostics = QrParseDiagnostics(QrDiagnosticStage.URL_REJECTED, "url_empty")
            )
        }

        if (!isValidExitCode(rawExitCode)) {
            return QrParseDetailedResult(
                result = QrParseResult.Error(QrErrorReason.EMPTY_OR_INVALID_CODE),
                diagnostics = QrParseDiagnostics(
                    QrDiagnosticStage.PLAINTEXT_INVALID,
                    "exit_code_invalid(len=${rawExitCode.length})"
                )
            )
        }

        val platform = validateExamUrl(rawUrl)
            ?: return QrParseDetailedResult(
                result = QrParseResult.Error(QrErrorReason.UNSUPPORTED_URL),
                diagnostics = QrParseDiagnostics(QrDiagnosticStage.URL_REJECTED, "url_not_allowlisted")
            )

        return QrParseDetailedResult(
            result = QrParseResult.Success(
                examUrl = rawUrl,
                exitCode = rawExitCode,
                platform = platform
            ),
            diagnostics = null
        )
    }

    fun validateExamUrl(rawUrl: String): ExamPlatform? {
        val trimmed = rawUrl.trim()
        if (trimmed.contains(" ") || trimmed.contains("\n") || trimmed.contains("\r")) {
            return null
        }

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "https") {
            return null
        }

        if (uri.userInfo != null) {
            return null
        }

        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
        if (host.isBlank() || isIpAddress(host)) {
            return null
        }

        val pathLower = (uri.rawPath ?: "").lowercase(Locale.ROOT)
        val fullLower = trimmed.lowercase(Locale.ROOT)
        if (BLOCKED_FILE_REGEX.matches(fullLower) || fullLower.endsWith(".zip")) {
            return null
        }

        return when {
            isApprovedGoogleFormsHost(host, pathLower) -> ExamPlatform.GOOGLE_FORMS
            isApprovedMicrosoftFormsHost(host) -> ExamPlatform.MICROSOFT_FORMS
            else -> null
        }
    }

    private fun isApprovedGoogleFormsHost(host: String, pathLower: String): Boolean {
        return when (host) {
            "forms.gle", "forms.google.com" -> pathLower.length > 1
            "docs.google.com" -> pathLower.startsWith("/forms/") ||
                GOOGLE_WORKSPACE_FORMS_PATH_REGEX.matches(pathLower)
            else -> false
        }
    }

    private fun isApprovedMicrosoftFormsHost(host: String): Boolean {
        return host == "forms.office.com" ||
            host == "forms.microsoft.com" ||
            host == "forms.cloud.microsoft"
    }

    private val GOOGLE_WORKSPACE_FORMS_PATH_REGEX = Regex("""^/a/[^/]+/forms/.*""")

    private fun isValidExitCode(code: String): Boolean {
        if (code.length !in MIN_EXIT_CODE_LENGTH..MAX_EXIT_CODE_LENGTH) {
            return false
        }
        return code.none { ch -> ch.isWhitespace() || ch.isISOControl() }
    }

    private fun isIpAddress(host: String): Boolean {
        val ipv4Regex = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
        return ipv4Regex.matches(host) || host.contains(":") || host == "localhost"
    }
}
