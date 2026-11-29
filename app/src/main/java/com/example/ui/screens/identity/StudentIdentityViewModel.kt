package com.example.ui.screens.identity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.repository.StudentRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StudentIdentityUiState(
    val fullName: String = "",
    val className: String = "",
    val attendanceNumber: String = "",
    val fullNameErrorRes: Int? = null,
    val classNameErrorRes: Int? = null,
    val attendanceErrorRes: Int? = null,
    val isSaving: Boolean = false,
    val hasExistingIdentity: Boolean = false,
    val savedSuccessfully: Boolean = false
)

class StudentIdentityViewModel(
    private val studentRepository: StudentRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(StudentIdentityUiState())
    val uiState: StateFlow<StudentIdentityUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = studentRepository.getActiveStudentOnce()
                ?: studentRepository.activeStudent.firstOrNull()
            if (saved != null && saved.isComplete) {
                _uiState.update {
                    it.copy(
                        fullName = saved.fullName,
                        className = saved.className,
                        attendanceNumber = saved.attendanceNumber,
                        hasExistingIdentity = true
                    )
                }
            }
        }
    }

    fun onFullNameChange(value: String) {
        _uiState.update {
            it.copy(
                fullName = value,
                fullNameErrorRes = null,
                savedSuccessfully = false
            )
        }
    }

    fun onClassNameChange(value: String) {
        _uiState.update {
            it.copy(
                className = value,
                classNameErrorRes = null,
                savedSuccessfully = false
            )
        }
    }

    fun onAttendanceNumberChange(value: String) {
        val digitsOnly = value.filter { ch -> ch.isDigit() }.take(3)
        _uiState.update {
            it.copy(
                attendanceNumber = digitsOnly,
                attendanceErrorRes = null,
                savedSuccessfully = false
            )
        }
    }

    fun saveIdentity(onSaved: () -> Unit = {}) {
        val current = _uiState.value
        val trimmedName = current.fullName.trim()
        val trimmedClass = current.className.trim()
        val trimmedAbsen = current.attendanceNumber.trim()
        val absenInt = trimmedAbsen.toIntOrNull()

        val nameError = if (trimmedName.length < 3) R.string.identity_error_name_required else null
        val classError = if (trimmedClass.isBlank()) R.string.identity_error_class_required else null
        val absenError = if (absenInt == null || absenInt !in 1..999) {
            R.string.identity_error_attendance_required
        } else {
            null
        }

        if (nameError != null || classError != null || absenError != null) {
            _uiState.update {
                it.copy(
                    fullNameErrorRes = nameError,
                    classNameErrorRes = classError,
                    attendanceErrorRes = absenError
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            studentRepository.saveStudentIdentity(
                fullName = trimmedName,
                className = trimmedClass,
                attendanceNumber = trimmedAbsen
            )
            _uiState.update {
                it.copy(
                    fullName = trimmedName,
                    className = trimmedClass,
                    attendanceNumber = trimmedAbsen,
                    isSaving = false,
                    hasExistingIdentity = true,
                    savedSuccessfully = true
                )
            }
            onSaved()
        }
    }

    class Factory(
        private val studentRepository: StudentRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return StudentIdentityViewModel(studentRepository) as T
        }
    }
}
