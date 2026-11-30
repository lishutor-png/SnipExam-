package com.example.ui.screens.scanner

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.ExamSessionRepository
import com.example.domain.qr.QrDiagnosticStage
import com.example.domain.qr.QrErrorReason
import com.example.domain.qr.QrExamParser
import com.example.domain.qr.QrParseResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class QrScannerUiState(
    val isScanningActive: Boolean = true,
    val isTorchEnabled: Boolean = false,
    val isProcessing: Boolean = false,
    val errorReason: QrErrorReason? = null,
    val diagnosticStage: QrDiagnosticStage? = null,
    val diagnosticDetail: String? = null,
    val verifiedNavigateReady: Boolean = false
)

class QrScannerViewModel(
    private val examSessionRepository: ExamSessionRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(QrScannerUiState())
    val uiState: StateFlow<QrScannerUiState> = _uiState.asStateFlow()

    fun onBarcodeDetected(rawValue: String) {
        val current = _uiState.value
        if (!current.isScanningActive || current.isProcessing || current.verifiedNavigateReady) {
            return
        }

        _uiState.update {
            it.copy(
                isScanningActive = false,
                isProcessing = true,
                errorReason = null,
                diagnosticStage = null,
                diagnosticDetail = null
            )
        }

        viewModelScope.launch {
            val detailed = withContext(Dispatchers.Default) {
                QrExamParser.parseWithDiagnostics(rawValue)
            }
            when (val parsed = detailed.result) {
                is QrParseResult.Error -> {
                    val diag = detailed.diagnostics
                    if (diag != null) {
                        // Safe non-secret stage log: never logs keys, secrets, URLs, exit codes, or plaintext
                        runCatching {
                            Log.w(TAG, "QR parse failed at stage=${diag.stage.name} (${diag.detailCode})")
                        }
                    } else {
                        runCatching {
                            Log.w(TAG, "QR parse failed without diagnostics (reason=${parsed.reason.name})")
                        }
                    }
                    _uiState.update {
                        it.copy(
                            isScanningActive = false,
                            isProcessing = false,
                            errorReason = parsed.reason,
                            diagnosticStage = diag?.stage,
                            diagnosticDetail = diag?.detailCode
                        )
                    }
                }

                is QrParseResult.Success -> {
                    examSessionRepository.saveVerifiedQrSession(parsed)
                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            isScanningActive = false,
                            errorReason = null,
                            diagnosticStage = null,
                            diagnosticDetail = null,
                            verifiedNavigateReady = true
                        )
                    }
                }
            }
        }
    }

    fun resumeScanning() {
        _uiState.update {
            it.copy(
                isScanningActive = true,
                isProcessing = false,
                errorReason = null,
                diagnosticStage = null,
                diagnosticDetail = null,
                verifiedNavigateReady = false
            )
        }
    }

    fun toggleTorch() {
        _uiState.update { it.copy(isTorchEnabled = !it.isTorchEnabled) }
    }

    fun consumeVerifiedNavigation() {
        _uiState.update { it.copy(verifiedNavigateReady = false) }
    }

    private companion object {
        const val TAG = "SnipExamQrDiag"
    }

    class Factory(
        private val examSessionRepository: ExamSessionRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return QrScannerViewModel(examSessionRepository) as T
        }
    }
}
