package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.entity.ExamSessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ExamSessionDao {

    @Query("SELECT * FROM exam_sessions WHERE id = :id LIMIT 1")
    fun observeActiveSession(id: Int = ExamSessionEntity.ACTIVE_SESSION_ID): Flow<ExamSessionEntity?>

    @Query("SELECT * FROM exam_sessions WHERE id = :id LIMIT 1")
    suspend fun getActiveSessionOnce(id: Int = ExamSessionEntity.ACTIVE_SESSION_ID): ExamSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: ExamSessionEntity)

    @Query(
        """
        UPDATE exam_sessions
        SET status = :status,
            lockStatus = :lockStatus,
            startedAtMillis = :startedAtMillis,
            expiresAtMillis = :expiresAtMillis,
            durationMinutes = :durationMinutes,
            lastLifecycleEvent = :eventLabel,
            lastLifecycleEventAtMillis = :eventAtMillis,
            historyId = COALESCE(:historyId, historyId)
        WHERE id = :id
        """
    )
    suspend fun markSessionStarted(
        status: String,
        lockStatus: String,
        startedAtMillis: Long,
        expiresAtMillis: Long,
        durationMinutes: Int,
        eventLabel: String,
        eventAtMillis: Long,
        historyId: Long? = null,
        id: Int = ExamSessionEntity.ACTIVE_SESSION_ID
    )

    @Query(
        """
        UPDATE exam_sessions
        SET historyId = :historyId
        WHERE id = :id
        """
    )
    suspend fun updateHistoryId(
        historyId: Long,
        id: Int = ExamSessionEntity.ACTIVE_SESSION_ID
    )

    @Query(
        """
        UPDATE exam_sessions
        SET status = :status,
            lastLifecycleEvent = :eventLabel,
            lastLifecycleEventAtMillis = :eventAtMillis
        WHERE id = :id
        """
    )
    suspend fun markSessionStatus(
        status: String,
        eventLabel: String,
        eventAtMillis: Long,
        id: Int = ExamSessionEntity.ACTIVE_SESSION_ID
    )

    @Query(
        """
        UPDATE exam_sessions
        SET lockStatus = :lockStatus
        WHERE id = :id
        """
    )
    suspend fun updateLockStatus(
        lockStatus: String,
        id: Int = ExamSessionEntity.ACTIVE_SESSION_ID
    )

    @Query(
        """
        UPDATE exam_sessions
        SET failedExitAttempts = :attempts,
            exitAttemptLockedUntilMillis = :lockedUntilMillis
        WHERE id = :id
        """
    )
    suspend fun updateExitAttempts(
        attempts: Int,
        lockedUntilMillis: Long,
        id: Int = ExamSessionEntity.ACTIVE_SESSION_ID
    )

    @Query(
        """
        UPDATE exam_sessions
        SET backgroundViolationCount = backgroundViolationCount + 1,
            lastLifecycleEvent = :eventLabel,
            lastLifecycleEventAtMillis = :eventAtMillis
        WHERE id = :id
        """
    )
    suspend fun incrementBackgroundViolation(
        eventLabel: String,
        eventAtMillis: Long,
        id: Int = ExamSessionEntity.ACTIVE_SESSION_ID
    )

    @Query(
        """
        UPDATE exam_sessions
        SET unpinViolationCount = unpinViolationCount + 1,
            lastLifecycleEvent = :eventLabel,
            lastLifecycleEventAtMillis = :eventAtMillis
        WHERE id = :id
        """
    )
    suspend fun incrementUnpinViolation(
        eventLabel: String,
        eventAtMillis: Long,
        id: Int = ExamSessionEntity.ACTIVE_SESSION_ID
    )

    @Query(
        """
        UPDATE exam_sessions
        SET multiWindowViolationCount = multiWindowViolationCount + 1,
            lastLifecycleEvent = :eventLabel,
            lastLifecycleEventAtMillis = :eventAtMillis
        WHERE id = :id
        """
    )
    suspend fun incrementMultiWindowViolation(
        eventLabel: String,
        eventAtMillis: Long,
        id: Int = ExamSessionEntity.ACTIVE_SESSION_ID
    )

    @Query(
        """
        UPDATE exam_sessions
        SET lastLifecycleEvent = :eventLabel,
            lastLifecycleEventAtMillis = :eventAtMillis
        WHERE id = :id
        """
    )
    suspend fun updateLifecycleEvent(
        eventLabel: String,
        eventAtMillis: Long,
        id: Int = ExamSessionEntity.ACTIVE_SESSION_ID
    )

    @Query("DELETE FROM exam_sessions")
    suspend fun clearAllSessions()
}
