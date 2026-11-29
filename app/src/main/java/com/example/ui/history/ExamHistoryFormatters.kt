package com.example.ui.history

import com.example.data.local.entity.ExamHistoryEntity
import com.example.data.local.entity.ExamHistoryStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ExamHistoryFormatters {

    private val indonesianLocale: Locale = Locale.forLanguageTag("id-ID")

    fun formatExamDate(millis: Long): String {
        val fmt = SimpleDateFormat("dd MMM yyyy", indonesianLocale)
        return fmt.format(Date(millis))
    }

    fun formatExamTime(millis: Long?): String {
        if (millis == null || millis <= 0L) return "-"
        val fmt = SimpleDateFormat("HH:mm:ss", indonesianLocale)
        return fmt.format(Date(millis))
    }

    fun formatExamDateTime(millis: Long?): String {
        if (millis == null || millis <= 0L) return "-"
        val fmt = SimpleDateFormat("dd MMM yyyy • HH:mm:ss", indonesianLocale)
        return fmt.format(Date(millis))
    }

    fun formatDurationSeconds(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0L)
        val hours = safe / 3600L
        val minutes = (safe % 3600L) / 60L
        val secs = safe % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, secs)
        }
    }

    fun effectiveDurationSeconds(
        history: ExamHistoryEntity,
        nowMillis: Long = System.currentTimeMillis()
    ): Long {
        return if (history.status == ExamHistoryStatus.SEDANG_BERLANGSUNG && history.endedAtMillis == null) {
            ((nowMillis - history.startedAtMillis).coerceAtLeast(0L)) / 1000L
        } else {
            history.durationSeconds.coerceAtLeast(0L)
        }
    }

    fun platformDisplayName(platform: String): String = when (platform) {
        "GOOGLE_FORMS" -> "Google Forms"
        "MICROSOFT_FORMS" -> "Microsoft Forms"
        else -> platform
    }

    fun statusDisplayName(status: String): String = when (status) {
        ExamHistoryStatus.SEDANG_BERLANGSUNG -> "Sedang Berlangsung"
        ExamHistoryStatus.SELESAI -> "Selesai"
        ExamHistoryStatus.WAKTU_HABIS -> "Waktu Habis"
        ExamHistoryStatus.TERGANGGU -> "Terputus / Terganggu"
        ExamHistoryStatus.DIBATALKAN -> "Dibatalkan"
        else -> status
    }

    fun securityModeDisplayName(mode: String): String = when (mode) {
        "LOCK_TASK_ACTIVE" -> "Lock Task Mode (Kiosk Penuh)"
        "SCREEN_PINNING_ACTIVE" -> "Screen Pinning"
        "UNPINNED" -> "Perangkat Standar (Tidak Terkunci)"
        else -> mode
    }
}
