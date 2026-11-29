package com.example.export

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.data.local.dao.ExamHistoryWithLogs
import com.example.data.local.entity.ExamHistoryStatus
import com.example.ui.history.ExamHistoryFormatters
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ExamReportExporter {

    private const val EXPORTS_DIR_NAME = "exports"
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN_LEFT = 36f
    private const val MARGIN_RIGHT = 36f
    private const val CONTENT_WIDTH = PAGE_WIDTH - MARGIN_LEFT - MARGIN_RIGHT
    private const val BOTTOM_LIMIT = PAGE_HEIGHT - 44f

    const val MIME_PDF = "application/pdf"
    const val MIME_CSV = "text/csv"

    fun exportToCsv(
        context: Context,
        items: List<ExamHistoryWithLogs>,
        singleHistoryId: Long? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): Result<File> = runCatching {
        val exportDir = File(context.cacheDir, EXPORTS_DIR_NAME).apply { mkdirs() }
        val file = File(exportDir, buildFileName("csv", singleHistoryId, nowMillis))

        val sb = StringBuilder()
        // UTF-8 BOM for clean spreadsheet compatibility
        sb.append('\uFEFF')
        sb.appendLine(
            listOf(
                "ID Sesi",
                "Tanggal",
                "Waktu Mulai",
                "Waktu Selesai",
                "Durasi",
                "Status Ujian",
                "Platform",
                "Nama Siswa",
                "Kelas",
                "Status Penguncian Perangkat",
                "Keterangan Sesi",
                "Waktu Aktivitas",
                "Kategori Aktivitas",
                "Jenis Kejadian",
                "Deskripsi Aktivitas"
            ).joinToString(",") { escapeCsv(it) }
        )

        items.forEach { entry ->
            val h = entry.history
            val dateStr = ExamHistoryFormatters.formatExamDate(h.startedAtMillis)
            val startStr = ExamHistoryFormatters.formatExamTime(h.startedAtMillis)
            val endStr = ExamHistoryFormatters.formatExamTime(h.endedAtMillis)
            val durationStr = ExamHistoryFormatters.formatDurationSeconds(
                ExamHistoryFormatters.effectiveDurationSeconds(h, nowMillis)
            )
            val statusStr = ExamHistoryFormatters.statusDisplayName(h.status)
            val platformStr = ExamHistoryFormatters.platformDisplayName(h.platform)
            val lockStr = ExamHistoryFormatters.securityModeDisplayName(h.securityMode)

            if (entry.logs.isEmpty()) {
                sb.appendLine(
                    listOf(
                        "#${h.id}",
                        dateStr,
                        startStr,
                        endStr,
                        durationStr,
                        statusStr,
                        platformStr,
                        h.studentNameSnapshot,
                        h.studentClassSnapshot,
                        lockStr,
                        h.endReasonNote,
                        "-",
                        "-",
                        "-",
                        "Belum ada catatan aktivitas"
                    ).joinToString(",") { escapeCsv(it) }
                )
            } else {
                entry.logs.forEach { log ->
                    val logCategory = if (log.isIndicationOnly) "Indikasi" else "Terdeteksi"
                    sb.appendLine(
                        listOf(
                            "#${h.id}",
                            dateStr,
                            startStr,
                            endStr,
                            durationStr,
                            statusStr,
                            platformStr,
                            h.studentNameSnapshot,
                            h.studentClassSnapshot,
                            lockStr,
                            h.endReasonNote,
                            ExamHistoryFormatters.formatExamTime(log.timestampMillis),
                            logCategory,
                            log.eventType,
                            log.description
                        ).joinToString(",") { escapeCsv(it) }
                    )
                }
            }
        }

        file.writeText(sb.toString(), Charsets.UTF_8)
        file
    }

    fun exportToPdf(
        context: Context,
        items: List<ExamHistoryWithLogs>,
        singleHistoryId: Long? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): Result<File> = runCatching {
        val exportDir = File(context.cacheDir, EXPORTS_DIR_NAME).apply { mkdirs() }
        val file = File(exportDir, buildFileName("pdf", singleHistoryId, nowMillis))

        val document = PdfDocument()
        var nativeDocumentUnavailable = false
        try {
            val writer = PdfPageWriter(document, nowMillis)
            writer.drawReportHeader(
                title = "SnipExam - Laporan Riwayat & Aktivitas Ujian",
                subtitle = if (singleHistoryId != null) {
                    "Laporan Detail Sesi Ujian #$singleHistoryId"
                } else {
                    "Rekapitulasi Riwayat Ujian (${items.size} sesi)"
                }
            )
            writer.drawSummarySection(items)

            if (items.isEmpty()) {
                writer.drawParagraph(
                    "Belum ada data riwayat ujian yang tersimpan di perangkat ini.",
                    writer.bodyPaint
                )
            } else {
                items.forEachIndexed { index, entry ->
                    if (index > 0) {
                        writer.advance(10f)
                    }
                    writer.drawSessionSection(entry)
                }
            }

            writer.finishCurrentPage()
            FileOutputStream(file).use { output ->
                document.writeTo(output)
            }
        } catch (e: IllegalStateException) {
            if (e.message?.contains("closed", ignoreCase = true) == true) {
                nativeDocumentUnavailable = true
            } else {
                throw e
            }
        } finally {
            runCatching { document.close() }
        }

        if (nativeDocumentUnavailable) {
            writeFallbackPdf14(file, items, singleHistoryId, nowMillis)
        }
        file
    }

    private fun writeFallbackPdf14(
        file: File,
        items: List<ExamHistoryWithLogs>,
        singleHistoryId: Long?,
        nowMillis: Long
    ) {
        val lines = buildList {
            add("SnipExam - Laporan Riwayat & Aktivitas Ujian")
            add(
                if (singleHistoryId != null) {
                    "Laporan Detail Sesi Ujian #$singleHistoryId"
                } else {
                    "Rekapitulasi Riwayat Ujian (${items.size} sesi)"
                }
            )
            add("Diekspor: ${ExamHistoryFormatters.formatExamDateTime(nowMillis)}")
            add("")
            items.forEach { entry ->
                val h = entry.history
                add(
                    "Sesi #${h.id} - ${ExamHistoryFormatters.statusDisplayName(h.status)} (${ExamHistoryFormatters.platformDisplayName(h.platform)})"
                )
                add(
                    "Siswa: ${h.studentNameSnapshot} (${h.studentClassSnapshot}) | Tanggal: ${ExamHistoryFormatters.formatExamDate(h.startedAtMillis)}"
                )
                add("Keterangan: ${h.endReasonNote}")
                entry.logs.forEach { log ->
                    val tag = if (log.isIndicationOnly) "[Indikasi]" else "[Terdeteksi]"
                    add("  * ${ExamHistoryFormatters.formatExamTime(log.timestampMillis)} $tag ${log.description}")
                }
                add("")
            }
        }

        val streamContent = buildString {
            appendLine("BT")
            appendLine("/F1 10 Tf")
            appendLine("40 790 Td")
            appendLine("14 TL")
            lines.take(48).forEachIndexed { idx, raw ->
                val escaped = raw
                    .replace("\\", "\\\\")
                    .replace("(", "\\(")
                    .replace(")", "\\)")
                if (idx == 0) {
                    appendLine("($escaped) Tj")
                } else {
                    appendLine("T* ($escaped) Tj")
                }
            }
            appendLine("ET")
        }.toByteArray(Charsets.ISO_8859_1)

        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\nendobj\n",
            "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n"
        )

        FileOutputStream(file).use { out ->
            val offsets = mutableListOf<Int>()
            var pos = 0
            fun writeAscii(s: String) {
                val b = s.toByteArray(Charsets.ISO_8859_1)
                out.write(b)
                pos += b.size
            }
            writeAscii("%PDF-1.4\n")
            objects.forEach { obj ->
                offsets.add(pos)
                writeAscii(obj)
            }
            offsets.add(pos)
            writeAscii("5 0 obj\n<< /Length ${streamContent.size} >>\nstream\n")
            out.write(streamContent)
            pos += streamContent.size
            writeAscii("\nendstream\nendobj\n")

            val xrefPos = pos
            writeAscii("xref\n0 ${offsets.size + 1}\n")
            writeAscii("0000000000 65535 f \n")
            offsets.forEach { off ->
                writeAscii(String.format(Locale.US, "%010d 00000 n \n", off))
            }
            writeAscii("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xrefPos\n%%EOF\n")
        }
    }

    fun shareReportFile(
        context: Context,
        file: File,
        mimeType: String,
        chooserTitle: String
    ): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    private fun buildFileName(
        extension: String,
        singleHistoryId: Long?,
        nowMillis: Long
    ): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(nowMillis))
        return if (singleHistoryId != null) {
            "Detail_Ujian_SnipExam_ID${singleHistoryId}_$stamp.$extension"
        } else {
            "Riwayat_Ujian_SnipExam_$stamp.$extension"
        }
    }

    private fun escapeCsv(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return "\"$escaped\""
    }

    private class PdfPageWriter(
        private val document: PdfDocument,
        private val generatedAtMillis: Long
    ) {
        private var pageNumber = 0
        private var currentPage: PdfDocument.Page? = null
        private var y = 0f

        private val royalBluePaint = Paint().apply {
            color = Color.rgb(30, 58, 138)
            style = Paint.Style.FILL
        }
        private val goldAccentPaint = Paint().apply {
            color = Color.rgb(245, 158, 11)
            style = Paint.Style.FILL
        }
        private val cardFillPaint = Paint().apply {
            color = Color.rgb(241, 245, 249)
            style = Paint.Style.FILL
        }
        private val dividerPaint = Paint().apply {
            color = Color.rgb(203, 213, 225)
            strokeWidth = 1f
        }
        private val headerTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val headerSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(226, 232, 240)
            textSize = 10f
        }
        val sectionTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 58, 138)
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val boldBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 10f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 41, 59)
            textSize = 9.5f
        }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(71, 85, 105)
            textSize = 8.5f
        }
        val indicationPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(180, 83, 9)
            textSize = 9.5f
        }

        init {
            startNewPage()
        }

        private fun startNewPage() {
            finishCurrentPage()
            pageNumber += 1
            val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
            currentPage = document.startPage(info)
            y = 40f
        }

        fun finishCurrentPage() {
            val page = currentPage ?: return
            page.canvas.drawText(
                "SnipExam • Halaman $pageNumber",
                MARGIN_LEFT,
                PAGE_HEIGHT - 20f,
                mutedPaint
            )
            document.finishPage(page)
            currentPage = null
        }

        private fun ensureSpace(neededHeight: Float) {
            if (y + neededHeight > BOTTOM_LIMIT) {
                startNewPage()
            }
        }

        fun advance(points: Float) {
            y += points
        }

        fun drawReportHeader(title: String, subtitle: String) {
            val canvas = currentPage?.canvas ?: return
            canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), 74f, royalBluePaint)
            canvas.drawRect(0f, 74f, PAGE_WIDTH.toFloat(), 78f, goldAccentPaint)
            canvas.drawText(title, MARGIN_LEFT, 32f, headerTitlePaint)
            canvas.drawText(subtitle, MARGIN_LEFT, 50f, headerSubPaint)
            canvas.drawText(
                "Diekspor: ${ExamHistoryFormatters.formatExamDateTime(generatedAtMillis)}",
                MARGIN_LEFT,
                64f,
                headerSubPaint
            )
            y = 98f
        }

        fun drawSummarySection(items: List<ExamHistoryWithLogs>) {
            val total = items.size
            val completed = items.count { it.history.status == ExamHistoryStatus.SELESAI }
            val expired = items.count { it.history.status == ExamHistoryStatus.WAKTU_HABIS }
            val interrupted = items.count { it.history.status == ExamHistoryStatus.TERGANGGU }
            val active = items.count { it.history.status == ExamHistoryStatus.SEDANG_BERLANGSUNG }

            ensureSpace(52f)
            val canvas = currentPage?.canvas ?: return
            canvas.drawRect(MARGIN_LEFT, y, PAGE_WIDTH - MARGIN_RIGHT, y + 40f, cardFillPaint)
            canvas.drawText(
                "Ringkasan Statistik Lokal",
                MARGIN_LEFT + 10f,
                y + 15f,
                boldBodyPaint
            )
            canvas.drawText(
                "Total: $total   •   Selesai: $completed   •   Waktu Habis: $expired   •   Terganggu: $interrupted   •   Berlangsung: $active",
                MARGIN_LEFT + 10f,
                y + 30f,
                bodyPaint
            )
            y += 54f
        }

        fun drawSessionSection(entry: ExamHistoryWithLogs) {
            val h = entry.history
            ensureSpace(95f)
            val canvas = currentPage?.canvas ?: return
            val statusLabel = ExamHistoryFormatters.statusDisplayName(h.status)
            canvas.drawText(
                "Sesi #${h.id} — $statusLabel (${ExamHistoryFormatters.platformDisplayName(h.platform)})",
                MARGIN_LEFT,
                y,
                sectionTitlePaint
            )
            y += 14f

            val durStr = ExamHistoryFormatters.formatDurationSeconds(
                ExamHistoryFormatters.effectiveDurationSeconds(h, generatedAtMillis)
            )
            drawParagraph(
                "Siswa: ${h.studentNameSnapshot} (${h.studentClassSnapshot})  |  Tanggal: ${ExamHistoryFormatters.formatExamDate(h.startedAtMillis)}",
                bodyPaint
            )
            drawParagraph(
                "Mulai: ${ExamHistoryFormatters.formatExamTime(h.startedAtMillis)}  |  Selesai: ${ExamHistoryFormatters.formatExamTime(h.endedAtMillis)}  |  Durasi: $durStr",
                bodyPaint
            )
            drawParagraph(
                "Penguncian Perangkat: ${ExamHistoryFormatters.securityModeDisplayName(h.securityMode)}",
                bodyPaint
            )
            drawParagraph("Keterangan: ${h.endReasonNote}", bodyPaint)
            y += 4f

            drawParagraph(
                "Kronologi Aktivitas (${entry.logs.size} catatan):",
                boldBodyPaint
            )
            if (entry.logs.isEmpty()) {
                drawParagraph("  - Belum ada aktivitas tercatat.", mutedPaint)
            } else {
                entry.logs.forEach { log ->
                    val tag = if (log.isIndicationOnly) "[Indikasi]" else "[Terdeteksi]"
                    val paint = if (log.isIndicationOnly) indicationPaint else bodyPaint
                    val line = "  • ${ExamHistoryFormatters.formatExamTime(log.timestampMillis)} $tag ${log.description}"
                    drawParagraph(line, paint)
                }
            }

            ensureSpace(14f)
            currentPage?.canvas?.drawLine(MARGIN_LEFT, y + 2f, PAGE_WIDTH - MARGIN_RIGHT, y + 2f, dividerPaint)
            y += 14f
        }

        fun drawParagraph(text: String, paint: Paint) {
            text.split('\n').forEach { segment ->
                val wrapped = wrapLine(segment, paint, CONTENT_WIDTH)
                wrapped.forEach { line ->
                    ensureSpace(15f)
                    currentPage?.canvas?.drawText(line, MARGIN_LEFT, y, paint)
                    y += 13f
                }
            }
        }

        private fun wrapLine(text: String, paint: Paint, maxWidth: Float): List<String> {
            if (text.isEmpty()) return listOf("")
            val lines = mutableListOf<String>()
            var start = 0
            while (start < text.length) {
                val count = paint.breakText(text, start, text.length, true, maxWidth, null)
                if (count <= 0) break
                val end = start + count
                if (end < text.length) {
                    val lastSpace = text.lastIndexOf(' ', end - 1)
                    if (lastSpace > start) {
                        lines.add(text.substring(start, lastSpace).trimEnd())
                        start = lastSpace + 1
                        continue
                    }
                }
                lines.add(text.substring(start, end))
                start = end
            }
            return lines
        }
    }
}
