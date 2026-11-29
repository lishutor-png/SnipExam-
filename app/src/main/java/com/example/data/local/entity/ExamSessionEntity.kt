package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.domain.qr.QrExamParser

object ExamSessionStatus {
    const val QR_VERIFIED = "QR_VERIFIED"
    const val IN_PROGRESS = "IN_PROGRESS"
    const val TIME_EXPIRED = "TIME_EXPIRED"
    const val COMPLETED = "COMPLETED"
    const val CANCELLED = "CANCELLED"
}

enum class ExamViolationType {
    APP_BACKGROUND,
    LOCK_RELEASED,
    MULTI_WINDOW
}

/**
 * Private Room-persisted active exam session.
 * Exit code is stored strictly as salted SHA-256 hash; never plaintext.
 */
@Entity(tableName = "exam_sessions")
data class ExamSessionEntity(
    @PrimaryKey val id: Int = ACTIVE_SESSION_ID,
    val examUrl: String,
    val platform: String,
    val exitCodeHash: String,
    val exitCodeSalt: String,
    val status: String,
    val lockStatus: String,
    val createdAtMillis: Long,
    val startedAtMillis: Long? = null,
    val expiresAtMillis: Long? = null,
    val endedAtMillis: Long? = null,
    val durationMinutes: Int? = null,
    val isNumericExitCode: Boolean = false,
    val failedExitAttempts: Int = 0,
    val exitAttemptLockedUntilMillis: Long = 0L,
    val backgroundViolationCount: Int = 0,
    val unpinViolationCount: Int = 0,
    val multiWindowViolationCount: Int = 0,
    val lastLifecycleEvent: String? = null,
    val lastLifecycleEventAtMillis: Long? = null,
    val historyId: Long? = null
) {
    val totalViolationCount: Int
        get() = backgroundViolationCount + unpinViolationCount + multiWindowViolationCount

    val isActiveOrExpired: Boolean
        get() = status == ExamSessionStatus.IN_PROGRESS || status == ExamSessionStatus.TIME_EXPIRED

    fun remainingSeconds(nowMillis: Long = System.currentTimeMillis()): Long {
        val deadline = expiresAtMillis ?: return (durationMinutes ?: 120) * 60L
        if (nowMillis >= deadline) return 0L
        return ((deadline - nowMillis) + 999L) / 1000L
    }

    fun isIntegrityValid(): Boolean {
        val validStatus = status == ExamSessionStatus.QR_VERIFIED ||
            status == ExamSessionStatus.IN_PROGRESS ||
            status == ExamSessionStatus.TIME_EXPIRED
        if (!validStatus) return false
        if (QrExamParser.validateExamUrl(examUrl) == null) return false
        if (exitCodeHash.isBlank() || exitCodeSalt.isBlank()) return false

        if (status == ExamSessionStatus.IN_PROGRESS || status == ExamSessionStatus.TIME_EXPIRED) {
            val start = startedAtMillis ?: return false
            val end = expiresAtMillis ?: return false
            if (end <= start) return false
        }
        return true
    }

    companion object {
        const val ACTIVE_SESSION_ID = 1
    }
}
