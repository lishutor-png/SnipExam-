package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object ExamHistoryStatus {
    const val SEDANG_BERLANGSUNG = "SEDANG_BERLANGSUNG"
    const val SELESAI = "SELESAI"
    const val WAKTU_HABIS = "WAKTU_HABIS"
    const val TERGANGGU = "TERGANGGU"
    const val DIBATALKAN = "DIBATALKAN"
}

@Entity(tableName = "exam_history")
data class ExamHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val platform: String,
    val studentNameSnapshot: String,
    val studentClassSnapshot: String,
    val startedAtMillis: Long,
    val endedAtMillis: Long? = null,
    val durationSeconds: Long = 0L,
    val status: String,
    val securityMode: String,
    val endReasonNote: String
)

@Entity(
    tableName = "exam_activity_logs",
    foreignKeys = [
        ForeignKey(
            entity = ExamHistoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["historyId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["historyId"])]
)
data class ExamActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val historyId: Long,
    val timestampMillis: Long,
    val eventType: String,
    val isIndicationOnly: Boolean,
    val description: String
)
