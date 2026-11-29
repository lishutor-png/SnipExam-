package com.example.data.repository

import com.example.data.local.dao.StudentIdentityDao
import com.example.data.local.entity.StudentIdentityEntity
import com.example.data.local.preferences.ExamPreferencesDataStore
import kotlinx.coroutines.flow.Flow

interface StudentRepository {
    val activeStudent: Flow<StudentIdentityEntity?>
    val hasSeenGuide: Flow<Boolean>

    suspend fun getActiveStudentOnce(): StudentIdentityEntity?
    suspend fun saveStudentIdentity(
        fullName: String,
        className: String,
        attendanceNumber: String
    ): StudentIdentityEntity

    suspend fun markGuideSeen()
}

class RoomStudentRepository(
    private val studentIdentityDao: StudentIdentityDao,
    private val preferencesDataStore: ExamPreferencesDataStore
) : StudentRepository {

    override val activeStudent: Flow<StudentIdentityEntity?> =
        studentIdentityDao.observeStudent()

    override val hasSeenGuide: Flow<Boolean> =
        preferencesDataStore.hasSeenGuide

    override suspend fun getActiveStudentOnce(): StudentIdentityEntity? {
        return studentIdentityDao.getStudentOnce()
    }

    override suspend fun saveStudentIdentity(
        fullName: String,
        className: String,
        attendanceNumber: String
    ): StudentIdentityEntity {
        val now = System.currentTimeMillis()
        val normalized = StudentIdentityEntity(
            id = StudentIdentityEntity.ACTIVE_STUDENT_ID,
            fullName = fullName.trim(),
            className = className.trim(),
            attendanceNumber = attendanceNumber.trim(),
            updatedAtMillis = now
        )
        studentIdentityDao.upsertStudent(normalized)
        preferencesDataStore.setLastIdentityUpdatedAt(now)
        return normalized
    }

    override suspend fun markGuideSeen() {
        preferencesDataStore.setHasSeenGuide(true)
    }
}
