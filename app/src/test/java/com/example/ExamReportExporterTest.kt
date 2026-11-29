package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.dao.ExamHistoryWithLogs
import com.example.data.local.entity.ExamActivityLogEntity
import com.example.data.local.entity.ExamHistoryEntity
import com.example.data.local.entity.ExamHistoryStatus
import com.example.data.repository.ExamActivityEventType
import com.example.export.ExamReportExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExamReportExporterTest {

    private fun sampleItems(): List<ExamHistoryWithLogs> {
        val baseTime = 1_700_000_000_000L
        return listOf(
            ExamHistoryWithLogs(
                history = ExamHistoryEntity(
                    id = 42L,
                    platform = "GOOGLE_FORMS",
                    studentNameSnapshot = "Rani Putri",
                    studentClassSnapshot = "XI IPS 1",
                    startedAtMillis = baseTime,
                    endedAtMillis = baseTime + 3600_000L,
                    durationSeconds = 3600L,
                    status = ExamHistoryStatus.SELESAI,
                    securityMode = "SCREEN_PINNING_ACTIVE",
                    endReasonNote = "Sesi ujian selesai secara normal setelah kode keluar guru diverifikasi."
                ),
                logs = listOf(
                    ExamActivityLogEntity(
                        id = 1L,
                        historyId = 42L,
                        timestampMillis = baseTime,
                        eventType = ExamActivityEventType.EXAM_STARTED,
                        isIndicationOnly = false,
                        description = "Sesi ujian dimulai oleh siswa"
                    ),
                    ExamActivityLogEntity(
                        id = 2L,
                        historyId = 42L,
                        timestampMillis = baseTime + 120_000L,
                        eventType = ExamActivityEventType.APP_BACKGROUND,
                        isIndicationOnly = true,
                        description = "Indikasi aplikasi berpindah ke latar belakang"
                    )
                )
            )
        )
    }

    @Test
    fun `exportToCsv creates readable UTF-8 BOM csv in cacheDir exports without leaking secrets`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val items = sampleItems()

        val result = ExamReportExporter.exportToCsv(
            context = context,
            items = items,
            nowMillis = 1_700_005_000_000L
        )
        assertTrue(result.isSuccess)
        val file = result.getOrThrow()
        assertTrue(file.exists())
        assertTrue(file.name.startsWith("Riwayat_Ujian_SnipExam_"))
        assertTrue(file.name.endsWith(".csv"))
        assertEquals("exports", file.parentFile?.name)

        val content = file.readText(Charsets.UTF_8)
        assertTrue(content.startsWith("\uFEFF"))
        assertTrue(content.contains("ID Sesi"))
        assertTrue(content.contains("#42"))
        assertTrue(content.contains("Rani Putri"))
        assertTrue(content.contains("Google Forms"))
        assertTrue(content.contains("Terdeteksi"))
        assertTrue(content.contains("Indikasi"))
        assertFalse(content.contains("https://"))
        assertFalse(content.contains("|EG|"))
    }

    @Test
    fun `exportToPdf creates PDF file in cacheDir exports with descriptive single-detail filename`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val items = sampleItems()

        val result = ExamReportExporter.exportToPdf(
            context = context,
            items = items,
            singleHistoryId = 42L,
            nowMillis = 1_700_005_000_000L
        )
        assertTrue(
            "PDF export failed: ${result.exceptionOrNull()?.stackTraceToString()}",
            result.isSuccess
        )
        val file = result.getOrThrow()
        assertTrue(file.exists())
        assertTrue(file.length() > 100L)
        assertEquals("exports", file.parentFile?.name)
        assertTrue(file.name.startsWith("Detail_Ujian_SnipExam_ID42_"))
        assertTrue(file.name.endsWith(".pdf"))
        val headerBytes = file.readBytes().take(5).toByteArray().toString(Charsets.US_ASCII)
        assertEquals("%PDF-", headerBytes)
    }
}
