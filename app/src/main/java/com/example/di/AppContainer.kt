package com.example.di

import android.content.Context
import com.example.data.local.ExamGuardDatabase
import com.example.data.local.preferences.ExamPreferencesDataStore
import com.example.data.repository.ExamHistoryRepository
import com.example.data.repository.ExamSessionRepository
import com.example.data.repository.RoomExamHistoryRepository
import com.example.data.repository.RoomExamSessionRepository
import com.example.data.repository.RoomStudentRepository
import com.example.data.repository.StudentRepository
import com.example.security.AndroidDeviceSecurityInspector
import com.example.security.ExamSecurityController
import com.example.security.SecurityInspector

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

interface AppContainer {
    val studentRepository: StudentRepository
    val examHistoryRepository: ExamHistoryRepository
    val examSessionRepository: ExamSessionRepository
    val securityInspector: SecurityInspector
    val securityController: ExamSecurityController
    val databaseRecovered: StateFlow<Boolean>
    fun clearDatabaseRecoveryNotice()
}

class DefaultAppContainer(context: Context) : AppContainer {
    private val appContext = context.applicationContext

    private val _databaseRecovered = MutableStateFlow(false)
    override val databaseRecovered: StateFlow<Boolean> = _databaseRecovered.asStateFlow()

    override fun clearDatabaseRecoveryNotice() {
        _databaseRecovered.value = false
    }

    internal val database: ExamGuardDatabase by lazy {
        ExamGuardDatabase.create(
            context = appContext,
            onDatabaseRecovered = { _databaseRecovered.value = true }
        )
    }

    private val preferencesDataStore: ExamPreferencesDataStore by lazy {
        ExamPreferencesDataStore(appContext)
    }

    override val studentRepository: StudentRepository by lazy {
        RoomStudentRepository(
            studentIdentityDao = database.studentIdentityDao(),
            preferencesDataStore = preferencesDataStore
        )
    }

    override val examHistoryRepository: ExamHistoryRepository by lazy {
        RoomExamHistoryRepository(
            examHistoryDao = database.examHistoryDao()
        )
    }

    override val examSessionRepository: ExamSessionRepository by lazy {
        RoomExamSessionRepository(
            examSessionDao = database.examSessionDao(),
            durationMinutesProvider = {
                preferencesDataStore.defaultExamDurationMinutes.first()
            },
            examHistoryRepository = examHistoryRepository,
            studentSnapshotProvider = {
                val student = studentRepository.getActiveStudentOnce()
                (student?.fullName ?: "Siswa") to (student?.className ?: "-")
            }
        )
    }

    override val securityInspector: SecurityInspector by lazy {
        AndroidDeviceSecurityInspector(appContext)
    }

    override val securityController: ExamSecurityController by lazy {
        ExamSecurityController(securityInspector)
    }
}
