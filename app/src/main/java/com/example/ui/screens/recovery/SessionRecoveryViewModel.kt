package com.example.ui.screens.recovery

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.ExamSessionEntity
import com.example.data.local.entity.ExamSessionStatus
import com.example.data.local.entity.StudentIdentityEntity
import com.example.data.repository.ExamSessionRepository
import com.example.data.repository.StudentRepository
import com.example.security.DeviceSecurityStatus
import com.example.security.ExamSecurityController
import com.example.security.SecurityInspector
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SessionRecoveryUiState(
    val session: ExamSessionEntity? = null,
    val student: StudentIdentityEntity? = null,
    val securityStatus: DeviceSecurityStatus,
    val remainingSeconds: Long = 0L,
    val isTimeExpired: Boolean = false,
    val isCorrupted: Boolean = false,
    val showPinningDialog: Boolean = false,
    val navigateToExam: Boolean = false,
    val navigateHome: Boolean = false
)

class SessionRecoveryViewModel(
    private val examSessionRepository: ExamSessionRepository,
    studentRepository: StudentRepository,
    private val securityInspector: SecurityInspector,
    private val securityController: ExamSecurityController
) : ViewModel() {

    private val _securityStatus = MutableStateFlow(securityInspector.inspect())
    private val _remainingSeconds = MutableStateFlow(0L)
    private val _flags = MutableStateFlow(LocalFlags())

    val uiState: StateFlow<SessionRecoveryUiState> = combine(
        examSessionRepository.activeSession.catch { emit(null) },
        studentRepository.activeStudent.catch { emit(null) },
        _securityStatus,
        _remainingSeconds,
        _flags
    ) { session, student, security, remaining, flags ->
        val corrupted = session != null && runCatching { !session.isIntegrityValid() }.getOrDefault(true)
        val expired = session != null && !corrupted &&
            (session.status == ExamSessionStatus.TIME_EXPIRED || remaining == 0L)
        SessionRecoveryUiState(
            session = session,
            student = student,
            securityStatus = security,
            remainingSeconds = remaining,
            isTimeExpired = expired,
            isCorrupted = corrupted,
            showPinningDialog = flags.showPinningDialog,
            navigateToExam = flags.navigateToExam,
            navigateHome = flags.navigateHome
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SessionRecoveryUiState(securityStatus = _securityStatus.value)
    )

    init {
        viewModelScope.launch {
            while (true) {
                syncSessionTimer()
                delay(1_000L)
            }
        }
    }

    private suspend fun syncSessionTimer() {
        runCatching {
            val session = examSessionRepository.getActiveSessionOnce() ?: return
            if (!session.isIntegrityValid()) return
            val now = System.currentTimeMillis()
            val remaining = session.remainingSeconds(now)
            _remainingSeconds.value = remaining
            if (remaining == 0L && session.status == ExamSessionStatus.IN_PROGRESS) {
                examSessionRepository.markSessionExpired(now)
            }
        }
    }

    fun refreshSecurity() {
        _securityStatus.value = runCatching { securityInspector.inspect() }
            .getOrDefault(_securityStatus.value)
        viewModelScope.launch { syncSessionTimer() }
    }

    fun onResumeExamClicked(activity: Activity?) {
        viewModelScope.launch {
            val session = examSessionRepository.getActiveSessionOnce()
            if (session == null || !session.isIntegrityValid()) {
                return@launch
            }
            val status = securityInspector.inspect()
            _securityStatus.value = status

            if (status.isDeviceOwner || status.isLockTaskPermitted ||
                securityController.inspectLiveLockState().name != "UNPINNED"
            ) {
                resumeWithLock(activity)
            } else {
                _flags.update { it.copy(showPinningDialog = true) }
            }
        }
    }

    fun dismissPinningDialog() {
        _flags.update { it.copy(showPinningDialog = false) }
    }

    fun confirmPinningAndResume(activity: Activity?) {
        _flags.update { it.copy(showPinningDialog = false) }
        viewModelScope.launch { resumeWithLock(activity) }
    }

    private suspend fun resumeWithLock(activity: Activity?) {
        securityController.setScreenCaptureBlocked(activity, blocked = true)
        val lockState = securityController.requestExamLock(activity)
        examSessionRepository.updateLockState(lockState)
        examSessionRepository.recordSessionRecoveredLog()
        _flags.update { it.copy(navigateToExam = true) }
    }

    fun clearCorruptedAndGoHome(activity: Activity?) {
        viewModelScope.launch {
            securityController.releaseExamLock(activity)
            examSessionRepository.markInterruptedAndClear(
                reason = "Sesi berakhir karena data sesi tidak lengkap atau rusak saat pemulihan."
            )
            _flags.update { it.copy(navigateHome = true) }
        }
    }

    fun consumeNavigateToExam() {
        _flags.update { it.copy(navigateToExam = false) }
    }

    fun consumeNavigateHome() {
        _flags.update { it.copy(navigateHome = false) }
    }

    private data class LocalFlags(
        val showPinningDialog: Boolean = false,
        val navigateToExam: Boolean = false,
        val navigateHome: Boolean = false
    )

    class Factory(
        private val examSessionRepository: ExamSessionRepository,
        private val studentRepository: StudentRepository,
        private val securityInspector: SecurityInspector,
        private val securityController: ExamSecurityController
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SessionRecoveryViewModel(
                examSessionRepository,
                studentRepository,
                securityInspector,
                securityController
            ) as T
        }
    }
}
