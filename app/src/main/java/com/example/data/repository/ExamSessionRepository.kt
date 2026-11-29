package com.example.data.repository

import com.example.data.local.dao.ExamSessionDao
import com.example.data.local.entity.ExamSessionEntity
import com.example.data.local.entity.ExamSessionStatus
import com.example.data.local.entity.ExamViolationType
import com.example.data.local.preferences.ExamPreferencesDataStore
import com.example.domain.qr.QrParseResult
import com.example.security.ExamLockState
import com.example.security.ExitCodeHasher
import kotlinx.coroutines.flow.Flow

sealed interface ExitCodeVerifyResult {
    data object Success : ExitCodeVerifyResult
    data class WrongCode(val remainingAttempts: Int) : ExitCodeVerifyResult
    data class CooldownLocked(val remainingSeconds: Long) : ExitCodeVerifyResult
    data object NoActiveSession : ExitCodeVerifyResult
}

interface ExamSessionRepository {
    val activeSession: Flow<ExamSessionEntity?>

    suspend fun getActiveSessionOnce(): ExamSessionEntity?
    suspend fun saveVerifiedQrSession(parsed: QrParseResult.Success): ExamSessionEntity
    suspend fun startSession(
        lockState: ExamLockState,
        nowMillis: Long = System.currentTimeMillis()
    ): ExamSessionEntity?
    suspend fun markSessionExpired(nowMillis: Long = System.currentTimeMillis())
    suspend fun updateLockState(lockState: ExamLockState)
    suspend fun recordBackgroundViolation()
    suspend fun recordLifecycleViolation(type: ExamViolationType, nowMillis: Long = System.currentTimeMillis())
    suspend fun recordLifecycleInfo(eventLabel: String, nowMillis: Long = System.currentTimeMillis())
    suspend fun recordNetworkTransitionLog(isOnline: Boolean, nowMillis: Long = System.currentTimeMillis())
    suspend fun recordAppForegroundLog(nowMillis: Long = System.currentTimeMillis())
    suspend fun recordSessionRecoveredLog(nowMillis: Long = System.currentTimeMillis())
    suspend fun recordExitCodeAttemptLog(nowMillis: Long = System.currentTimeMillis())
    suspend fun verifyAndCompleteExit(candidateCode: String, nowMillis: Long = System.currentTimeMillis()): ExitCodeVerifyResult
    suspend fun markInterruptedAndClear(reason: String, nowMillis: Long = System.currentTimeMillis())
    suspend fun clearSession()
}

class RoomExamSessionRepository(
    private val examSessionDao: ExamSessionDao,
    private val durationMinutesProvider: suspend () -> Int = {
        ExamPreferencesDataStore.DEFAULT_EXAM_DURATION_MINUTES
    },
    private val examHistoryRepository: ExamHistoryRepository? = null,
    private val studentSnapshotProvider: suspend () -> Pair<String, String> = { "Siswa" to "-" }
) : ExamSessionRepository {

    override val activeSession: Flow<ExamSessionEntity?> =
        examSessionDao.observeActiveSession()

    override suspend fun getActiveSessionOnce(): ExamSessionEntity? {
        return examSessionDao.getActiveSessionOnce()
    }

    override suspend fun saveVerifiedQrSession(parsed: QrParseResult.Success): ExamSessionEntity {
        val now = System.currentTimeMillis()
        val previous = examSessionDao.getActiveSessionOnce()
        if (previous != null && previous.isActiveOrExpired && previous.historyId != null) {
            examHistoryRepository?.markCancelled(
                historyId = previous.historyId,
                startedAtMillis = previous.startedAtMillis,
                reason = "Sesi sebelumnya digantikan oleh pemindaian QR ujian baru.",
                nowMillis = now
            )
        }

        val hashed = ExitCodeHasher.hash(parsed.exitCode)
        val isNumeric = parsed.exitCode.isNotEmpty() && parsed.exitCode.all { it.isDigit() }
        val configuredDuration = durationMinutesProvider()
            .coerceIn(
                ExamPreferencesDataStore.MIN_EXAM_DURATION_MINUTES,
                ExamPreferencesDataStore.MAX_EXAM_DURATION_MINUTES
            )
        val entity = ExamSessionEntity(
            id = ExamSessionEntity.ACTIVE_SESSION_ID,
            examUrl = parsed.examUrl,
            platform = parsed.platform.name,
            exitCodeHash = hashed.hashBase64,
            exitCodeSalt = hashed.saltBase64,
            status = ExamSessionStatus.QR_VERIFIED,
            lockStatus = ExamLockState.UNPINNED.name,
            createdAtMillis = now,
            startedAtMillis = null,
            expiresAtMillis = null,
            endedAtMillis = null,
            durationMinutes = configuredDuration,
            isNumericExitCode = isNumeric,
            failedExitAttempts = 0,
            exitAttemptLockedUntilMillis = 0L,
            backgroundViolationCount = 0,
            unpinViolationCount = 0,
            multiWindowViolationCount = 0,
            lastLifecycleEvent = "QR_VERIFIED",
            lastLifecycleEventAtMillis = now,
            historyId = null
        )
        examSessionDao.upsertSession(entity)
        return entity
    }

    override suspend fun startSession(
        lockState: ExamLockState,
        nowMillis: Long
    ): ExamSessionEntity? {
        val existing = examSessionDao.getActiveSessionOnce() ?: return null
        val duration = (existing.durationMinutes ?: durationMinutesProvider())
            .coerceIn(
                ExamPreferencesDataStore.MIN_EXAM_DURATION_MINUTES,
                ExamPreferencesDataStore.MAX_EXAM_DURATION_MINUTES
            )
        val startedAt = existing.startedAtMillis ?: nowMillis
        val expiresAt = existing.expiresAtMillis ?: (startedAt + duration * 60_000L)
        val nextStatus = if (nowMillis >= expiresAt) {
            ExamSessionStatus.TIME_EXPIRED
        } else {
            ExamSessionStatus.IN_PROGRESS
        }
        val eventLabel = "SESSION_STARTED_${lockState.name}"

        val historyId = existing.historyId ?: examHistoryRepository?.let { historyRepo ->
            val (studentName, studentClass) = studentSnapshotProvider()
            historyRepo.recordExamStarted(
                platform = existing.platform,
                studentName = studentName,
                studentClass = studentClass,
                securityMode = lockState,
                qrScannedAtMillis = existing.createdAtMillis,
                startedAtMillis = startedAt
            )
        }
        if (existing.historyId != null) {
            examHistoryRepository?.updateSecurityMode(
                historyId = existing.historyId,
                securityMode = lockState,
                timestampMillis = nowMillis
            )
        }

        examSessionDao.markSessionStarted(
            status = nextStatus,
            lockStatus = lockState.name,
            startedAtMillis = startedAt,
            expiresAtMillis = expiresAt,
            durationMinutes = duration,
            eventLabel = eventLabel,
            eventAtMillis = nowMillis,
            historyId = historyId
        )
        return existing.copy(
            status = nextStatus,
            lockStatus = lockState.name,
            startedAtMillis = startedAt,
            expiresAtMillis = expiresAt,
            durationMinutes = duration,
            lastLifecycleEvent = eventLabel,
            lastLifecycleEventAtMillis = nowMillis,
            historyId = historyId
        )
    }

    override suspend fun markSessionExpired(nowMillis: Long) {
        val existing = examSessionDao.getActiveSessionOnce() ?: return
        if (existing.status == ExamSessionStatus.IN_PROGRESS) {
            examSessionDao.markSessionStatus(
                status = ExamSessionStatus.TIME_EXPIRED,
                eventLabel = "TIME_EXPIRED",
                eventAtMillis = nowMillis
            )
            existing.historyId?.let { hid ->
                examHistoryRepository?.markTimeExpired(
                    historyId = hid,
                    startedAtMillis = existing.startedAtMillis ?: existing.createdAtMillis,
                    nowMillis = nowMillis
                )
            }
        }
    }

    override suspend fun updateLockState(lockState: ExamLockState) {
        val existing = examSessionDao.getActiveSessionOnce()
        examSessionDao.updateLockStatus(lockStatus = lockState.name)
        if (existing != null && existing.isActiveOrExpired && existing.historyId != null) {
            examHistoryRepository?.updateSecurityMode(
                historyId = existing.historyId,
                securityMode = lockState
            )
        }
    }

    override suspend fun recordBackgroundViolation() {
        recordLifecycleViolation(ExamViolationType.APP_BACKGROUND)
    }

    override suspend fun recordLifecycleViolation(type: ExamViolationType, nowMillis: Long) {
        val existing = examSessionDao.getActiveSessionOnce() ?: return
        if (!existing.isActiveOrExpired) return

        when (type) {
            ExamViolationType.APP_BACKGROUND -> {
                examSessionDao.incrementBackgroundViolation(
                    eventLabel = "APP_BACKGROUND",
                    eventAtMillis = nowMillis
                )
                existing.historyId?.let { hid ->
                    examHistoryRepository?.appendActivityLog(
                        historyId = hid,
                        eventType = ExamActivityEventType.APP_BACKGROUND,
                        isIndicationOnly = true,
                        description = "Indikasi aplikasi berpindah ke latar belakang",
                        deduplicateSameLastType = true,
                        timestampMillis = nowMillis
                    )
                }
            }
            ExamViolationType.LOCK_RELEASED -> {
                examSessionDao.incrementUnpinViolation(
                    eventLabel = "LOCK_RELEASED",
                    eventAtMillis = nowMillis
                )
                existing.historyId?.let { hid ->
                    examHistoryRepository?.appendActivityLog(
                        historyId = hid,
                        eventType = ExamActivityEventType.LOCK_RELEASED,
                        isIndicationOnly = true,
                        description = "Indikasi penguncian layar / Screen Pinning terlepas",
                        deduplicateSameLastType = true,
                        timestampMillis = nowMillis
                    )
                }
            }
            ExamViolationType.MULTI_WINDOW -> {
                examSessionDao.incrementMultiWindowViolation(
                    eventLabel = "MULTI_WINDOW",
                    eventAtMillis = nowMillis
                )
                existing.historyId?.let { hid ->
                    examHistoryRepository?.appendActivityLog(
                        historyId = hid,
                        eventType = ExamActivityEventType.MULTI_WINDOW,
                        isIndicationOnly = true,
                        description = "Indikasi mode layar terbelah (split-screen) terdeteksi",
                        deduplicateSameLastType = true,
                        timestampMillis = nowMillis
                    )
                }
            }
        }
    }

    override suspend fun recordLifecycleInfo(eventLabel: String, nowMillis: Long) {
        val existing = examSessionDao.getActiveSessionOnce() ?: return
        if (existing.isActiveOrExpired) {
            examSessionDao.updateLifecycleEvent(
                eventLabel = eventLabel,
                eventAtMillis = nowMillis
            )
        }
    }

    override suspend fun recordNetworkTransitionLog(isOnline: Boolean, nowMillis: Long) {
        val existing = examSessionDao.getActiveSessionOnce() ?: return
        if (!existing.isActiveOrExpired) return
        val hid = existing.historyId ?: return
        if (isOnline) {
            examHistoryRepository?.appendActivityLog(
                historyId = hid,
                eventType = ExamActivityEventType.NETWORK_RESTORED,
                isIndicationOnly = false,
                description = "Koneksi internet tersambung kembali",
                deduplicateSameLastType = true,
                timestampMillis = nowMillis
            )
        } else {
            examHistoryRepository?.appendActivityLog(
                historyId = hid,
                eventType = ExamActivityEventType.NETWORK_LOST,
                isIndicationOnly = true,
                description = "Indikasi koneksi internet terputus",
                deduplicateSameLastType = true,
                timestampMillis = nowMillis
            )
        }
    }

    override suspend fun recordAppForegroundLog(nowMillis: Long) {
        val existing = examSessionDao.getActiveSessionOnce() ?: return
        if (!existing.isActiveOrExpired) return
        val hid = existing.historyId ?: return
        examHistoryRepository?.appendActivityLog(
            historyId = hid,
            eventType = ExamActivityEventType.APP_FOREGROUND,
            isIndicationOnly = false,
            description = "Aplikasi kembali aktif di layar utama",
            deduplicateSameLastType = true,
            timestampMillis = nowMillis
        )
    }

    override suspend fun recordSessionRecoveredLog(nowMillis: Long) {
        val existing = examSessionDao.getActiveSessionOnce() ?: return
        if (!existing.isActiveOrExpired) return
        examSessionDao.updateLifecycleEvent(
            eventLabel = "SESSION_RECOVERED",
            eventAtMillis = nowMillis
        )
        val hid = existing.historyId ?: return
        examHistoryRepository?.appendActivityLog(
            historyId = hid,
            eventType = ExamActivityEventType.SESSION_RECOVERED,
            isIndicationOnly = false,
            description = "Sesi ujian dipulihkan setelah aplikasi dibuka kembali",
            deduplicateSameLastType = true,
            timestampMillis = nowMillis
        )
    }

    override suspend fun recordExitCodeAttemptLog(nowMillis: Long) {
        val existing = examSessionDao.getActiveSessionOnce() ?: return
        val hid = existing.historyId ?: return
        examHistoryRepository?.appendActivityLog(
            historyId = hid,
            eventType = ExamActivityEventType.EXIT_CODE_ENTERED,
            isIndicationOnly = false,
            description = "Siswa memasukkan kode keluar untuk verifikasi",
            deduplicateSameLastType = false,
            timestampMillis = nowMillis
        )
    }

    override suspend fun verifyAndCompleteExit(
        candidateCode: String,
        nowMillis: Long
    ): ExitCodeVerifyResult {
        val session = examSessionDao.getActiveSessionOnce()
            ?: return ExitCodeVerifyResult.NoActiveSession

        if (session.exitAttemptLockedUntilMillis > nowMillis) {
            val remainingSec = ((session.exitAttemptLockedUntilMillis - nowMillis) + 999L) / 1000L
            return ExitCodeVerifyResult.CooldownLocked(remainingSeconds = remainingSec)
        }

        val valid = ExitCodeHasher.verify(
            candidateExitCode = candidateCode,
            storedSaltBase64 = session.exitCodeSalt,
            storedHashBase64 = session.exitCodeHash
        )

        if (valid) {
            session.historyId?.let { hid ->
                val wasExpired = session.status == ExamSessionStatus.TIME_EXPIRED ||
                    (session.expiresAtMillis != null && nowMillis >= session.expiresAtMillis)
                examHistoryRepository?.markCompleted(
                    historyId = hid,
                    startedAtMillis = session.startedAtMillis ?: session.createdAtMillis,
                    wasExpired = wasExpired,
                    nowMillis = nowMillis
                )
            }
            examSessionDao.clearAllSessions()
            return ExitCodeVerifyResult.Success
        }

        val nextAttempts = session.failedExitAttempts + 1
        val lockUntil = if (nextAttempts >= MAX_ATTEMPTS_BEFORE_COOLDOWN) {
            nowMillis + COOLDOWN_MILLIS
        } else {
            0L
        }
        val persistedAttempts = if (lockUntil > 0L) 0 else nextAttempts
        examSessionDao.updateExitAttempts(
            attempts = persistedAttempts,
            lockedUntilMillis = lockUntil
        )

        return if (lockUntil > 0L) {
            ExitCodeVerifyResult.CooldownLocked(remainingSeconds = COOLDOWN_MILLIS / 1000L)
        } else {
            ExitCodeVerifyResult.WrongCode(
                remainingAttempts = MAX_ATTEMPTS_BEFORE_COOLDOWN - nextAttempts
            )
        }
    }

    override suspend fun markInterruptedAndClear(reason: String, nowMillis: Long) {
        val existing = examSessionDao.getActiveSessionOnce()
        if (existing?.historyId != null) {
            examHistoryRepository?.markInterrupted(
                historyId = existing.historyId,
                startedAtMillis = existing.startedAtMillis,
                reason = reason,
                nowMillis = nowMillis
            )
        }
        examSessionDao.clearAllSessions()
    }

    override suspend fun clearSession() {
        examSessionDao.clearAllSessions()
    }

    companion object {
        const val MAX_ATTEMPTS_BEFORE_COOLDOWN = 5
        const val COOLDOWN_MILLIS = 30_000L
    }
}
