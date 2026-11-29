package com.example.ui.screens.webview

import android.app.Activity
import android.os.Bundle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.ExamSessionEntity
import com.example.data.local.entity.ExamSessionStatus
import com.example.data.local.entity.ExamViolationType
import com.example.data.local.entity.StudentIdentityEntity
import com.example.data.repository.ExamSessionRepository
import com.example.data.repository.StudentRepository
import com.example.security.ExamLockState
import com.example.security.ExamSecurityController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExamWebViewUiState(
    val session: ExamSessionEntity? = null,
    val student: StudentIdentityEntity? = null,
    val lockState: ExamLockState = ExamLockState.UNPINNED,
    val wasUnpinnedUnexpectedly: Boolean = false,
    val isMultiWindowMode: Boolean = false,
    val isScreenCaptureBlocked: Boolean = false,
    val remainingSeconds: Long = 0L,
    val hasCountdownTarget: Boolean = false,
    val isTimeExpired: Boolean = false,
    val showTimeExpiredDialog: Boolean = false,
    val isOnline: Boolean = true,
    val isLoading: Boolean = true,
    val loadProgress: Int = 0,
    val hasLoadError: Boolean = false,
    val blockedNavigationMessage: Boolean = false,
    val backBlockedMessage: Boolean = false
)

class ExamWebViewViewModel(
    private val examSessionRepository: ExamSessionRepository,
    studentRepository: StudentRepository,
    private val securityController: ExamSecurityController
) : ViewModel() {

    var savedWebViewState: Bundle? = null

    private val _lockState = MutableStateFlow(securityController.inspectLiveLockState())
    private val _timerState = MutableStateFlow(TimerUiState())
    private val _webState = MutableStateFlow(WebUiFlags())

    private var previousObservedLock: ExamLockState = _lockState.value
    private var lastObservedMultiWindow: Boolean = false
    private var timeExpiredDialogShownOnce: Boolean = false
    private var hasObservedInitialNetwork: Boolean = false
    private var lastObservedOnline: Boolean = true

    val uiState: StateFlow<ExamWebViewUiState> = combine(
        examSessionRepository.activeSession,
        studentRepository.activeStudent,
        _lockState,
        _timerState,
        _webState
    ) { session, student, lockState, timer, web ->
        ExamWebViewUiState(
            session = session,
            student = student,
            lockState = lockState,
            wasUnpinnedUnexpectedly = web.wasUnpinnedUnexpectedly,
            isMultiWindowMode = web.isMultiWindowMode,
            isScreenCaptureBlocked = web.isScreenCaptureBlocked,
            remainingSeconds = timer.remainingSeconds,
            hasCountdownTarget = timer.hasCountdownTarget,
            isTimeExpired = timer.isTimeExpired || session?.status == ExamSessionStatus.TIME_EXPIRED,
            showTimeExpiredDialog = timer.showTimeExpiredDialog,
            isOnline = web.isOnline,
            isLoading = web.isLoading,
            loadProgress = web.loadProgress,
            hasLoadError = web.hasLoadError,
            blockedNavigationMessage = web.blockedNavigationMessage,
            backBlockedMessage = web.backBlockedMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ExamWebViewUiState(lockState = _lockState.value)
    )

    init {
        viewModelScope.launch {
            while (true) {
                syncDeadlineAndLockState()
                delay(1_000L)
            }
        }
    }

    private suspend fun syncDeadlineAndLockState() {
        val active = examSessionRepository.getActiveSessionOnce()
        val now = System.currentTimeMillis()

        if (active != null && active.isIntegrityValid() && active.expiresAtMillis != null) {
            val remaining = active.remainingSeconds(now)
            val expired = remaining == 0L || active.status == ExamSessionStatus.TIME_EXPIRED
            if (expired && active.status == ExamSessionStatus.IN_PROGRESS) {
                examSessionRepository.markSessionExpired(now)
            }
            val shouldPrompt = expired && !timeExpiredDialogShownOnce
            if (shouldPrompt) {
                timeExpiredDialogShownOnce = true
            }
            _timerState.update { current ->
                current.copy(
                    remainingSeconds = remaining,
                    hasCountdownTarget = true,
                    isTimeExpired = expired,
                    showTimeExpiredDialog = current.showTimeExpiredDialog || shouldPrompt
                )
            }
        }

        // Live lock monitoring detects user-accepted pinning OR manual unpinning mid-session
        val liveLock = securityController.inspectLiveLockState()
        if (liveLock != previousObservedLock) {
            val droppedFromLocked =
                previousObservedLock != ExamLockState.UNPINNED && liveLock == ExamLockState.UNPINNED
            previousObservedLock = liveLock
            _lockState.value = liveLock
            if (active?.isActiveOrExpired == true) {
                examSessionRepository.updateLockState(liveLock)
                if (droppedFromLocked) {
                    _webState.update { it.copy(wasUnpinnedUnexpectedly = true) }
                    examSessionRepository.recordLifecycleViolation(ExamViolationType.LOCK_RELEASED, now)
                } else if (liveLock != ExamLockState.UNPINNED) {
                    _webState.update { it.copy(wasUnpinnedUnexpectedly = false) }
                    examSessionRepository.recordLifecycleInfo("LOCK_${liveLock.name}", now)
                }
            }
        }
    }

    fun onResumeSession(activity: Activity?) {
        securityController.setScreenCaptureBlocked(activity, blocked = true)
        val liveLock = securityController.inspectLiveLockState()
        previousObservedLock = liveLock
        _lockState.value = liveLock

        val multiWindow = securityController.isMultiWindowActive(activity)
        updateMultiWindowState(multiWindow)

        _webState.update {
            it.copy(
                isScreenCaptureBlocked = securityController.isScreenCaptureBlocked(activity),
                wasUnpinnedUnexpectedly = if (liveLock != ExamLockState.UNPINNED) false else it.wasUnpinnedUnexpectedly
            )
        }

        viewModelScope.launch {
            syncDeadlineAndLockState()
            examSessionRepository.updateLockState(liveLock)
        }
    }

    fun dismissTimeExpiredDialog() {
        _timerState.update { it.copy(showTimeExpiredDialog = false) }
    }

    private fun updateMultiWindowState(isMultiWindow: Boolean) {
        val enteredMultiWindow = isMultiWindow && !lastObservedMultiWindow
        lastObservedMultiWindow = isMultiWindow
        _webState.update { it.copy(isMultiWindowMode = isMultiWindow) }
        if (enteredMultiWindow) {
            viewModelScope.launch {
                examSessionRepository.recordLifecycleViolation(ExamViolationType.MULTI_WINDOW)
            }
        }
    }

    fun requestPinning(activity: Activity?) {
        securityController.setScreenCaptureBlocked(activity, blocked = true)
        val lock = securityController.requestExamLock(activity)
        previousObservedLock = lock
        _lockState.value = lock
        _webState.update {
            it.copy(
                isScreenCaptureBlocked = securityController.isScreenCaptureBlocked(activity),
                wasUnpinnedUnexpectedly = if (lock != ExamLockState.UNPINNED) false else it.wasUnpinnedUnexpectedly
            )
        }
        viewModelScope.launch {
            examSessionRepository.updateLockState(lock)
        }
    }

    fun setInternalPickerActive(active: Boolean) {
        securityController.isInternalPickerActive = active
    }

    fun setNetworkOnline(online: Boolean) {
        val shouldLog = if (!hasObservedInitialNetwork) {
            hasObservedInitialNetwork = true
            lastObservedOnline = online
            !online
        } else if (online != lastObservedOnline) {
            lastObservedOnline = online
            true
        } else {
            false
        }
        _webState.update { it.copy(isOnline = online) }
        if (shouldLog) {
            viewModelScope.launch {
                examSessionRepository.recordNetworkTransitionLog(online)
            }
        }
    }

    fun onPageStarted() {
        _webState.update { it.copy(isLoading = true, hasLoadError = false) }
    }

    fun onProgressChanged(progress: Int) {
        _webState.update { it.copy(loadProgress = progress, isLoading = progress < 100) }
    }

    fun onPageFinished() {
        _webState.update { it.copy(isLoading = false, loadProgress = 100) }
    }

    fun onPageLoadError() {
        _webState.update { it.copy(isLoading = false, hasLoadError = true) }
    }

    fun onBlockedUrlAttempt() {
        _webState.update { it.copy(blockedNavigationMessage = true) }
    }

    fun dismissBlockedUrlMessage() {
        _webState.update { it.copy(blockedNavigationMessage = false) }
    }

    fun onBackBlocked() {
        _webState.update { it.copy(backBlockedMessage = true) }
    }

    fun dismissBackBlockedMessage() {
        _webState.update { it.copy(backBlockedMessage = false) }
    }

    private data class TimerUiState(
        val remainingSeconds: Long = 0L,
        val hasCountdownTarget: Boolean = false,
        val isTimeExpired: Boolean = false,
        val showTimeExpiredDialog: Boolean = false
    )

    private data class WebUiFlags(
        val wasUnpinnedUnexpectedly: Boolean = false,
        val isMultiWindowMode: Boolean = false,
        val isScreenCaptureBlocked: Boolean = false,
        val isOnline: Boolean = true,
        val isLoading: Boolean = true,
        val loadProgress: Int = 0,
        val hasLoadError: Boolean = false,
        val blockedNavigationMessage: Boolean = false,
        val backBlockedMessage: Boolean = false
    )

    class Factory(
        private val examSessionRepository: ExamSessionRepository,
        private val studentRepository: StudentRepository,
        private val securityController: ExamSecurityController
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ExamWebViewViewModel(
                examSessionRepository,
                studentRepository,
                securityController
            ) as T
        }
    }
}
