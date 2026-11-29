package com.example.data.repository

import com.example.data.local.dao.ExamHistoryDao
import com.example.data.local.dao.ExamHistoryWithLogs
import com.example.data.local.entity.ExamActivityLogEntity
import com.example.data.local.entity.ExamHistoryEntity
import com.example.data.local.entity.ExamHistoryStatus
import com.example.security.ExamLockState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

object ExamActivityEventType {
    const val QR_SCANNED = "QR_SCANNED"
    const val EXAM_STARTED = "EXAM_STARTED"
    const val SECURITY_LOCK_UPDATED = "SECURITY_LOCK_UPDATED"
    const val APP_BACKGROUND = "APP_BACKGROUND"
    const val APP_FOREGROUND = "APP_FOREGROUND"
    const val LOCK_RELEASED = "LOCK_RELEASED"
    const val MULTI_WINDOW = "MULTI_WINDOW"
    const val NETWORK_LOST = "NETWORK_LOST"
    const val NETWORK_RESTORED = "NETWORK_RESTORED"
    const val TIME_EXPIRED = "TIME_EXPIRED"
    const val SESSION_RECOVERED = "SESSION_RECOVERED"
    const val EXIT_CODE_ENTERED = "EXIT_CODE_ENTERED"
    const val EXAM_COMPLETED = "EXAM_COMPLETED"
    const val SESSION_INTERRUPTED = "SESSION_INTERRUPTED"
    const val SESSION_CANCELLED = "SESSION_CANCELLED"
}

interface ExamHistoryRepository {
    fun observeAllHistory(): Flow<List<ExamHistoryEntity>>
    fun observeAllHistoryWithLogs(): Flow<List<ExamHistoryWithLogs>>
    fun observeHistoryDetail(historyId: Long): Flow<ExamHistoryWithLogs?>
    suspend fun getAllHistoryWithLogsOnce(): List<ExamHistoryWithLogs>
    suspend fun getHistoryDetailOnce(historyId: Long): ExamHistoryWithLogs?

    suspend fun recordExamStarted(
        platform: String,
        studentName: String,
        studentClass: String,
        securityMode: ExamLockState,
        qrScannedAtMillis: Long,
        startedAtMillis: Long
    ): Long

    suspend fun appendActivityLog(
        historyId: Long,
        eventType: String,
        isIndicationOnly: Boolean,
        description: String,
        deduplicateSameLastType: Boolean = false,
        timestampMillis: Long = System.currentTimeMillis()
    )

    suspend fun updateSecurityMode(
        historyId: Long,
        securityMode: ExamLockState,
        timestampMillis: Long = System.currentTimeMillis()
    )

    suspend fun markTimeExpired(
        historyId: Long,
        startedAtMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    )

    suspend fun markCompleted(
        historyId: Long,
        startedAtMillis: Long,
        wasExpired: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    )

    suspend fun markInterrupted(
        historyId: Long,
        startedAtMillis: Long?,
        reason: String,
        nowMillis: Long = System.currentTimeMillis()
    )

    suspend fun markCancelled(
        historyId: Long,
        startedAtMillis: Long?,
        reason: String,
        nowMillis: Long = System.currentTimeMillis()
    )

    suspend fun deleteFinishedHistory(historyId: Long): Result<Boolean>
    suspend fun deleteAllFinishedHistory(): Result<Int>
}

class RoomExamHistoryRepository(
    private val examHistoryDao: ExamHistoryDao
) : ExamHistoryRepository {

    override fun observeAllHistory(): Flow<List<ExamHistoryEntity>> =
        examHistoryDao.observeAllHistory()

    override fun observeAllHistoryWithLogs(): Flow<List<ExamHistoryWithLogs>> =
        examHistoryDao.observeAllHistoryWithLogs().map { list ->
            list.map { item ->
                item.copy(logs = item.logs.sortedWith(compareBy({ it.timestampMillis }, { it.id })))
            }
        }

    override fun observeHistoryDetail(historyId: Long): Flow<ExamHistoryWithLogs?> =
        examHistoryDao.observeHistoryDetail(historyId).map { detail ->
            detail?.copy(logs = detail.logs.sortedWith(compareBy({ it.timestampMillis }, { it.id })))
        }

    override suspend fun getAllHistoryWithLogsOnce(): List<ExamHistoryWithLogs> =
        examHistoryDao.getAllHistoryWithLogsOnce().map { item ->
            item.copy(logs = item.logs.sortedWith(compareBy({ it.timestampMillis }, { it.id })))
        }

    override suspend fun getHistoryDetailOnce(historyId: Long): ExamHistoryWithLogs? {
        val detail = examHistoryDao.getHistoryDetailOnce(historyId) ?: return null
        return detail.copy(logs = detail.logs.sortedWith(compareBy({ it.timestampMillis }, { it.id })))
    }

    override suspend fun recordExamStarted(
        platform: String,
        studentName: String,
        studentClass: String,
        securityMode: ExamLockState,
        qrScannedAtMillis: Long,
        startedAtMillis: Long
    ): Long {
        val historyId = examHistoryDao.insertHistory(
            ExamHistoryEntity(
                platform = platform,
                studentNameSnapshot = studentName.ifBlank { "Siswa" },
                studentClassSnapshot = studentClass.ifBlank { "-" },
                startedAtMillis = startedAtMillis,
                endedAtMillis = null,
                durationSeconds = 0L,
                status = ExamHistoryStatus.SEDANG_BERLANGSUNG,
                securityMode = securityMode.name,
                endReasonNote = "Sesi ujian sedang berlangsung."
            )
        )

        val scanTime = if (qrScannedAtMillis in 1L..startedAtMillis) qrScannedAtMillis else startedAtMillis
        examHistoryDao.insertActivityLog(
            ExamActivityLogEntity(
                historyId = historyId,
                timestampMillis = scanTime,
                eventType = ExamActivityEventType.QR_SCANNED,
                isIndicationOnly = false,
                description = "QR ujian resmi berhasil dipindai dan diverifikasi"
            )
        )
        examHistoryDao.insertActivityLog(
            ExamActivityLogEntity(
                historyId = historyId,
                timestampMillis = startedAtMillis,
                eventType = ExamActivityEventType.EXAM_STARTED,
                isIndicationOnly = false,
                description = "Sesi ujian dimulai oleh siswa"
            )
        )
        examHistoryDao.insertActivityLog(
            ExamActivityLogEntity(
                historyId = historyId,
                timestampMillis = startedAtMillis,
                eventType = ExamActivityEventType.SECURITY_LOCK_UPDATED,
                isIndicationOnly = securityMode == ExamLockState.UNPINNED,
                description = securityLockLogDescription(securityMode)
            )
        )
        return historyId
    }

    override suspend fun appendActivityLog(
        historyId: Long,
        eventType: String,
        isIndicationOnly: Boolean,
        description: String,
        deduplicateSameLastType: Boolean,
        timestampMillis: Long
    ) {
        val history = examHistoryDao.getHistoryByIdOnce(historyId) ?: return
        if (deduplicateSameLastType) {
            val latest = examHistoryDao.getLatestLogForHistory(history.id)
            if (latest != null && latest.eventType == eventType) {
                return
            }
        }
        examHistoryDao.insertActivityLog(
            ExamActivityLogEntity(
                historyId = history.id,
                timestampMillis = timestampMillis,
                eventType = eventType,
                isIndicationOnly = isIndicationOnly,
                description = description
            )
        )
    }

    override suspend fun updateSecurityMode(
        historyId: Long,
        securityMode: ExamLockState,
        timestampMillis: Long
    ) {
        val existing = examHistoryDao.getHistoryByIdOnce(historyId) ?: return
        if (existing.securityMode != securityMode.name) {
            examHistoryDao.updateSecurityMode(historyId, securityMode.name)
            examHistoryDao.insertActivityLog(
                ExamActivityLogEntity(
                    historyId = historyId,
                    timestampMillis = timestampMillis,
                    eventType = ExamActivityEventType.SECURITY_LOCK_UPDATED,
                    isIndicationOnly = securityMode == ExamLockState.UNPINNED,
                    description = securityLockLogDescription(securityMode)
                )
            )
        }
    }

    override suspend fun markTimeExpired(
        historyId: Long,
        startedAtMillis: Long,
        nowMillis: Long
    ) {
        val existing = examHistoryDao.getHistoryByIdOnce(historyId) ?: return
        if (existing.status == ExamHistoryStatus.SEDANG_BERLANGSUNG) {
            val durationSec = ((nowMillis - startedAtMillis).coerceAtLeast(0L)) / 1000L
            examHistoryDao.updateHistoryStatusAndNote(
                historyId = historyId,
                status = ExamHistoryStatus.WAKTU_HABIS,
                durationSeconds = durationSec,
                endReasonNote = "Batas waktu ujian telah berakhir. Menunggu penyelesaian dengan kode guru."
            )
            appendActivityLog(
                historyId = historyId,
                eventType = ExamActivityEventType.TIME_EXPIRED,
                isIndicationOnly = false,
                description = "Batas waktu sesi ujian berakhir",
                deduplicateSameLastType = true,
                timestampMillis = nowMillis
            )
        }
    }

    override suspend fun markCompleted(
        historyId: Long,
        startedAtMillis: Long,
        wasExpired: Boolean,
        nowMillis: Long
    ) {
        val existing = examHistoryDao.getHistoryByIdOnce(historyId) ?: return
        val effectiveStart = if (startedAtMillis > 0L) startedAtMillis else existing.startedAtMillis
        val durationSec = ((nowMillis - effectiveStart).coerceAtLeast(0L)) / 1000L
        val finalStatus = if (wasExpired || existing.status == ExamHistoryStatus.WAKTU_HABIS) {
            ExamHistoryStatus.WAKTU_HABIS
        } else {
            ExamHistoryStatus.SELESAI
        }
        val note = if (finalStatus == ExamHistoryStatus.WAKTU_HABIS) {
            "Sesi berakhir setelah batas waktu ujian habis dan kode keluar guru diverifikasi."
        } else {
            "Sesi ujian selesai secara normal setelah kode keluar guru diverifikasi."
        }
        examHistoryDao.finalizeHistory(
            historyId = historyId,
            status = finalStatus,
            endedAtMillis = nowMillis,
            durationSeconds = durationSec,
            endReasonNote = note
        )
        examHistoryDao.insertActivityLog(
            ExamActivityLogEntity(
                historyId = historyId,
                timestampMillis = nowMillis,
                eventType = ExamActivityEventType.EXAM_COMPLETED,
                isIndicationOnly = false,
                description = "Sesi ujian selesai setelah verifikasi kode keluar guru"
            )
        )
    }

    override suspend fun markInterrupted(
        historyId: Long,
        startedAtMillis: Long?,
        reason: String,
        nowMillis: Long
    ) {
        val existing = examHistoryDao.getHistoryByIdOnce(historyId) ?: return
        val effectiveStart = startedAtMillis ?: existing.startedAtMillis
        val durationSec = ((nowMillis - effectiveStart).coerceAtLeast(0L)) / 1000L
        examHistoryDao.finalizeHistory(
            historyId = historyId,
            status = ExamHistoryStatus.TERGANGGU,
            endedAtMillis = nowMillis,
            durationSeconds = durationSec,
            endReasonNote = reason
        )
        examHistoryDao.insertActivityLog(
            ExamActivityLogEntity(
                historyId = historyId,
                timestampMillis = nowMillis,
                eventType = ExamActivityEventType.SESSION_INTERRUPTED,
                isIndicationOnly = true,
                description = reason
            )
        )
    }

    override suspend fun markCancelled(
        historyId: Long,
        startedAtMillis: Long?,
        reason: String,
        nowMillis: Long
    ) {
        val existing = examHistoryDao.getHistoryByIdOnce(historyId) ?: return
        val effectiveStart = startedAtMillis ?: existing.startedAtMillis
        val durationSec = ((nowMillis - effectiveStart).coerceAtLeast(0L)) / 1000L
        examHistoryDao.finalizeHistory(
            historyId = historyId,
            status = ExamHistoryStatus.DIBATALKAN,
            endedAtMillis = nowMillis,
            durationSeconds = durationSec,
            endReasonNote = reason
        )
        examHistoryDao.insertActivityLog(
            ExamActivityLogEntity(
                historyId = historyId,
                timestampMillis = nowMillis,
                eventType = ExamActivityEventType.SESSION_CANCELLED,
                isIndicationOnly = false,
                description = reason
            )
        )
    }

    override suspend fun deleteFinishedHistory(historyId: Long): Result<Boolean> = runCatching {
        val deletedRows = examHistoryDao.deleteFinishedHistoryById(historyId)
        deletedRows > 0
    }

    override suspend fun deleteAllFinishedHistory(): Result<Int> = runCatching {
        examHistoryDao.deleteAllFinishedHistory()
    }

    private fun securityLockLogDescription(mode: ExamLockState): String = when (mode) {
        ExamLockState.LOCK_TASK_ACTIVE ->
            "Mode Kiosk Penuh (Lock Task Mode) aktif"
        ExamLockState.SCREEN_PINNING_ACTIVE ->
            "Penguncian Screen Pinning aktif"
        ExamLockState.UNPINNED ->
            "Indikasi penguncian layar belum aktif / berjalan di mode standar"
    }
}
