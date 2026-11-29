package com.example.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.ExamSessionEntity
import com.example.data.local.entity.StudentIdentityEntity
import com.example.data.repository.ExamSessionRepository
import com.example.data.repository.StudentRepository
import com.example.security.DeviceSecurityStatus
import com.example.security.SecurityInspector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val activeStudent: StudentIdentityEntity? = null,
    val activeSession: ExamSessionEntity? = null,
    val securityStatus: DeviceSecurityStatus,
    val hasSeenGuide: Boolean = false,
    val hasCorruptedSession: Boolean = false,
    val sessionLoadError: Boolean = false
)

class HomeViewModel(
    studentRepository: StudentRepository,
    private val examSessionRepository: ExamSessionRepository,
    private val securityInspector: SecurityInspector,
    databaseRecovered: StateFlow<Boolean> = MutableStateFlow(false),
    private val onClearDatabaseRecovered: () -> Unit = {}
) : ViewModel() {

    private val _securityStatus = MutableStateFlow(securityInspector.inspect())
    private val _sessionLoadError = MutableStateFlow(false)

    private val safeStudentFlow = studentRepository.activeStudent
        .catch { emit(null) }

    private val safeSessionFlow = examSessionRepository.activeSession
        .catch {
            _sessionLoadError.value = true
            emit(null)
        }

    private val safeGuideFlow = studentRepository.hasSeenGuide
        .catch { emit(false) }

    private val combinedLoadError = combine(_sessionLoadError, databaseRecovered) { a, b -> a || b }

    val uiState: StateFlow<HomeUiState> = combine(
        safeStudentFlow,
        safeSessionFlow,
        _securityStatus,
        safeGuideFlow,
        combinedLoadError
    ) { student, session, security, seenGuide, loadError ->
        val isCorrupted = session != null && runCatching { !session.isIntegrityValid() }.getOrDefault(true)
        HomeUiState(
            activeStudent = student,
            activeSession = session,
            securityStatus = security,
            hasSeenGuide = seenGuide,
            hasCorruptedSession = isCorrupted,
            sessionLoadError = loadError
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(securityStatus = _securityStatus.value)
    )

    fun refreshSecurityStatus() {
        _securityStatus.value = runCatching { securityInspector.inspect() }
            .getOrDefault(_securityStatus.value)
    }

    fun clearCorruptedSession() {
        viewModelScope.launch {
            runCatching {
                examSessionRepository.markInterruptedAndClear(
                    reason = "Sesi sebelumnya dibersihkan dari halaman utama karena data tidak valid atau gagal dimuat."
                )
            }.onFailure {
                runCatching { examSessionRepository.clearSession() }
            }
            _sessionLoadError.value = false
            onClearDatabaseRecovered()
        }
    }

    class Factory(
        private val studentRepository: StudentRepository,
        private val examSessionRepository: ExamSessionRepository,
        private val securityInspector: SecurityInspector,
        private val databaseRecovered: StateFlow<Boolean> = MutableStateFlow(false),
        private val onClearDatabaseRecovered: () -> Unit = {}
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(
                studentRepository = studentRepository,
                examSessionRepository = examSessionRepository,
                securityInspector = securityInspector,
                databaseRecovered = databaseRecovered,
                onClearDatabaseRecovered = onClearDatabaseRecovered
            ) as T
        }
    }
}
