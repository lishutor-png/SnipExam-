package com.example.ui.screens.confirm

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.ExamSessionEntity
import com.example.data.local.entity.ExamSessionStatus
import com.example.data.local.entity.StudentIdentityEntity
import com.example.data.repository.ExamSessionRepository
import com.example.data.repository.StudentRepository
import com.example.domain.qr.QrExamParser
import com.example.security.DeviceSecurityStatus
import com.example.security.ExamSecurityController
import com.example.security.SecurityInspector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExamConfirmationUiState(
    val session: ExamSessionEntity? = null,
    val student: StudentIdentityEntity? = null,
    val securityStatus: DeviceSecurityStatus,
    val showPinningDialog: Boolean = false,
    val isStarting: Boolean = false,
    val navigateToExam: Boolean = false,
    val sessionInvalidError: Boolean = false
)

class ExamConfirmationViewModel(
    private val examSessionRepository: ExamSessionRepository,
    studentRepository: StudentRepository,
    private val securityInspector: SecurityInspector,
    private val securityController: ExamSecurityController
) : ViewModel() {

    private val _securityStatus = MutableStateFlow(securityInspector.inspect())
    private val _localState = MutableStateFlow(LocalConfirmFlags())

    val uiState: StateFlow<ExamConfirmationUiState> = combine(
        examSessionRepository.activeSession,
        studentRepository.activeStudent,
        _securityStatus,
        _localState
    ) { session, student, security, flags ->
        ExamConfirmationUiState(
            session = session,
            student = student,
            securityStatus = security,
            showPinningDialog = flags.showPinningDialog,
            isStarting = flags.isStarting,
            navigateToExam = flags.navigateToExam,
            sessionInvalidError = flags.sessionInvalidError
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ExamConfirmationUiState(securityStatus = _securityStatus.value)
    )

    fun refreshSecurity() {
        _securityStatus.value = securityInspector.inspect()
    }

    fun onStartExamClicked(activity: Activity?) {
        if (_localState.value.isStarting) return
        viewModelScope.launch {
            val session = examSessionRepository.getActiveSessionOnce()
            if (!isSessionValidToStart(session)) {
                examSessionRepository.clearSession()
                _localState.update { it.copy(sessionInvalidError = true, showPinningDialog = false) }
                return@launch
            }

            val status = securityInspector.inspect()
            _securityStatus.value = status

            if (status.isDeviceOwner || status.isLockTaskPermitted) {
                beginExamSession(activity)
            } else {
                _localState.update { it.copy(showPinningDialog = true, sessionInvalidError = false) }
            }
        }
    }

    fun dismissPinningDialog() {
        _localState.update { it.copy(showPinningDialog = false) }
    }

    fun confirmPinningAndStart(activity: Activity?) {
        _localState.update { it.copy(showPinningDialog = false) }
        beginExamSession(activity)
    }

    private fun beginExamSession(activity: Activity?) {
        viewModelScope.launch {
            _localState.update { it.copy(isStarting = true, sessionInvalidError = false) }

            val session = examSessionRepository.getActiveSessionOnce()
            if (!isSessionValidToStart(session)) {
                examSessionRepository.clearSession()
                _localState.update { it.copy(isStarting = false, sessionInvalidError = true) }
                return@launch
            }

            // Re-inspect device security before engaging lock mechanisms
            _securityStatus.value = securityInspector.inspect()

            // Enable screen capture protection (FLAG_SECURE) and request OS lock/pinning
            securityController.setScreenCaptureBlocked(activity, blocked = true)
            val lockState = securityController.requestExamLock(activity)
            examSessionRepository.startSession(lockState)

            _localState.update { it.copy(isStarting = false, navigateToExam = true) }
        }
    }

    private fun isSessionValidToStart(session: ExamSessionEntity?): Boolean {
        if (session == null) return false
        val statusValid = session.status == ExamSessionStatus.QR_VERIFIED ||
            session.status == ExamSessionStatus.IN_PROGRESS
        val urlValid = QrExamParser.validateExamUrl(session.examUrl) != null
        val exitCodePresent = session.exitCodeHash.isNotBlank() && session.exitCodeSalt.isNotBlank()
        return statusValid && urlValid && exitCodePresent
    }

    fun consumeNavigateToExam() {
        _localState.update { it.copy(navigateToExam = false) }
    }

    fun cancelSession(onCancelled: () -> Unit) {
        viewModelScope.launch {
            examSessionRepository.clearSession()
            onCancelled()
        }
    }

    private data class LocalConfirmFlags(
        val showPinningDialog: Boolean = false,
        val isStarting: Boolean = false,
        val navigateToExam: Boolean = false,
        val sessionInvalidError: Boolean = false
    )

    class Factory(
        private val examSessionRepository: ExamSessionRepository,
        private val studentRepository: StudentRepository,
        private val securityInspector: SecurityInspector,
        private val securityController: ExamSecurityController
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ExamConfirmationViewModel(
                examSessionRepository,
                studentRepository,
                securityInspector,
                securityController
            ) as T
        }
    }
}
