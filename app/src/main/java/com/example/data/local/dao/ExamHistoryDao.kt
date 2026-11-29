package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import com.example.data.local.entity.ExamActivityLogEntity
import com.example.data.local.entity.ExamHistoryEntity
import com.example.data.local.entity.ExamHistoryStatus
import kotlinx.coroutines.flow.Flow

data class ExamHistoryWithLogs(
    @Embedded val history: ExamHistoryEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "historyId"
    )
    val logs: List<ExamActivityLogEntity>
)

@Dao
interface ExamHistoryDao {

    @Query("SELECT * FROM exam_history ORDER BY startedAtMillis DESC, id DESC")
    fun observeAllHistory(): Flow<List<ExamHistoryEntity>>

    @Transaction
    @Query("SELECT * FROM exam_history ORDER BY startedAtMillis DESC, id DESC")
    fun observeAllHistoryWithLogs(): Flow<List<ExamHistoryWithLogs>>

    @Transaction
    @Query("SELECT * FROM exam_history ORDER BY startedAtMillis DESC, id DESC")
    suspend fun getAllHistoryWithLogsOnce(): List<ExamHistoryWithLogs>

    @Transaction
    @Query("SELECT * FROM exam_history WHERE id = :historyId LIMIT 1")
    fun observeHistoryDetail(historyId: Long): Flow<ExamHistoryWithLogs?>

    @Transaction
    @Query("SELECT * FROM exam_history WHERE id = :historyId LIMIT 1")
    suspend fun getHistoryDetailOnce(historyId: Long): ExamHistoryWithLogs?

    @Query("SELECT * FROM exam_history WHERE id = :historyId LIMIT 1")
    suspend fun getHistoryByIdOnce(historyId: Long): ExamHistoryEntity?

    @Insert
    suspend fun insertHistory(history: ExamHistoryEntity): Long

    @Insert
    suspend fun insertActivityLog(log: ExamActivityLogEntity): Long

    @Query(
        "SELECT * FROM exam_activity_logs WHERE historyId = :historyId ORDER BY timestampMillis DESC, id DESC LIMIT 1"
    )
    suspend fun getLatestLogForHistory(historyId: Long): ExamActivityLogEntity?

    @Query(
        """
        UPDATE exam_history
        SET securityMode = :securityMode
        WHERE id = :historyId
        """
    )
    suspend fun updateSecurityMode(historyId: Long, securityMode: String)

    @Query(
        """
        UPDATE exam_history
        SET status = :status,
            endedAtMillis = :endedAtMillis,
            durationSeconds = :durationSeconds,
            endReasonNote = :endReasonNote
        WHERE id = :historyId
        """
    )
    suspend fun finalizeHistory(
        historyId: Long,
        status: String,
        endedAtMillis: Long,
        durationSeconds: Long,
        endReasonNote: String
    )

    @Query(
        """
        UPDATE exam_history
        SET status = :status,
            durationSeconds = :durationSeconds,
            endReasonNote = :endReasonNote
        WHERE id = :historyId
        """
    )
    suspend fun updateHistoryStatusAndNote(
        historyId: Long,
        status: String,
        durationSeconds: Long,
        endReasonNote: String
    )

    /**
     * Never deletes an active (SEDANG_BERLANGSUNG) session record.
     */
    @Query("DELETE FROM exam_history WHERE id = :historyId AND status != :activeStatus")
    suspend fun deleteFinishedHistoryById(
        historyId: Long,
        activeStatus: String = ExamHistoryStatus.SEDANG_BERLANGSUNG
    ): Int

    @Query("DELETE FROM exam_history WHERE status != :activeStatus")
    suspend fun deleteAllFinishedHistory(
        activeStatus: String = ExamHistoryStatus.SEDANG_BERLANGSUNG
    ): Int
}
