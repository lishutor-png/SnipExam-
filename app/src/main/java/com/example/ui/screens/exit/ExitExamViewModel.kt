package com.example.ui.screens.exit

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.ExamSessionStatus
import com.example.data.repository.ExamSessionRepository
import com.example.data.repository.ExitCodeVerifyResult
import com.example.security.ExamSecurityController
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExitExamUiState(
    val codeInput: String = "",
    val isNumericExitCode: Boolean = false,
    val isTimeExpired: Boolean = false,
    val isVerifying: Boolean = false,
    val emptyError: Boolean = false,
    val remainingAttempts: Int? = null,
    val cooldownSeconds: Long = 0L,
    val sessionMissing: Boolean = false,
    val exitCompleted: Boolean = false
)

class ExitExamViewModel(
    private val examSessionRepository: ExamSessionRepository,
    private val securityController: ExamSecurityController
) : ViewModel() {

    private val _uiState = MutableStateFlow(ExitExamUiState())
    val uiState: StateFlow<ExitExamUiState> = _uiState.asStateFlow()

    private var cooldownJob: Job? = null

    init {
        viewModelScope.launch {
            val session = examSessionRepository.getActiveSessionOnce()
            if (session != null && session.isIntegrityValid()) {
                val now = System.currentTimeMillis()
                val expired = session.status == ExamSessionStatus.TIME_EXPIRED ||
                    (session.expiresAtMillis != null && now >= session.expiresAtMillis)
                _uiState.update {
                    it.copy(
                        isNumericExitCode = session.isNumericExitCode,
                        isTimeExpired = expired
                    )
                }
                if (session.exitAttemptLockedUntilMillis > now) {
                    startCooldownCountdown(((session.exitAttemptLockedUntilMillis - now) + 999L) / 1000L)
                }
            } else {
                _uiState.update { it.copy(sessionMissing = true) }
            }
        }
    }

    fun onCodeInputChange(value: String) {
        _uiState.update {
            it.copy(
                codeInput = value,
                emptyError = false
            )
        }
    }

    fun verifyExitCode(activity: Activity?) {
        val current = _uiState.value
        if (current.isVerifying || current.cooldownSeconds > 0L) return

        val candidate = current.codeInput.trim()
        if (candidate.isEmpty()) {
            _uiState.update { it.copy(emptyError = true) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isVerifying = true, emptyError = false) }
            examSessionRepository.recordExitCodeAttemptLog()
            when (val result = examSessionRepository.verifyAndCompleteExit(candidate)) {
                is ExitCodeVerifyResult.Success -> {
                    securityController.releaseExamLock(activity)
                    _uiState.update {
                        it.copy(
                            isVerifying = false,
                            codeInput = "",
                            remainingAttempts = null,
                            exitCompleted = true
                        )
                    }
                }

                is ExitCodeVerifyResult.WrongCode -> {
                    _uiState.update {
                        it.copy(
                            isVerifying = false,
                            codeInput = "",
                            remainingAttempts = result.remainingAttempts
                        )
                    }
                }

                is ExitCodeVerifyResult.CooldownLocked -> {
                    _uiState.update {
                        it.copy(
                            isVerifying = false,
                            codeInput = "",
                            remainingAttempts = null
                        )
                    }
                    startCooldownCountdown(result.remainingSeconds)
                }

                is ExitCodeVerifyResult.NoActiveSession -> {
                    securityController.releaseExamLock(activity)
                    _uiState.update {
                        it.copy(isVerifying = false, sessionMissing = true)
                    }
                }
            }
        }
    }

    private fun startCooldownCountdown(initialSeconds: Long) {
        cooldownJob?.cancel()
        cooldownJob = viewModelScope.launch {
            var remaining = initialSeconds
            while (remaining > 0) {
                _uiState.update { it.copy(cooldownSeconds = remaining) }
                delay(1_000L)
                remaining -= 1
            }
            _uiState.update { it.copy(cooldownSeconds = 0L) }
        }
    }

    fun consumeExitCompleted() {
        _uiState.update { it.copy(exitCompleted = false) }
    }

    class Factory(
        private val examSessionRepository: ExamSessionRepository,
        private val securityController: ExamSecurityController
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ExitExamViewModel(examSessionRepository, securityController) as T
        }
    }
}
