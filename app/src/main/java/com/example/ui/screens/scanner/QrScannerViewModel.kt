package com.example.ui.screens.scanner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.ExamSessionRepository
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

        _uiState.update { it.copy(isScanningActive = false, isProcessing = true, errorReason = null) }

        viewModelScope.launch {
            val parsed = withContext(Dispatchers.Default) {
                QrExamParser.parse(rawValue)
            }
            when (parsed) {
                is QrParseResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isScanningActive = false,
                            isProcessing = false,
                            errorReason = parsed.reason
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

    class Factory(
        private val examSessionRepository: ExamSessionRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return QrScannerViewModel(examSessionRepository) as T
        }
    }
}
