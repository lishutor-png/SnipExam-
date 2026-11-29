package com.example

import com.example.domain.qr.ExamPlatform
import com.example.domain.qr.QrErrorReason
import com.example.domain.qr.QrExamParser
import com.example.domain.qr.QrParseResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrExamParserTest {

    @Test
    fun `parses valid Google Forms docs url`() {
        val raw = "https://docs.google.com/forms/d/e/1FAIpQLSeExampleForm/viewform|EG|739251"
        val result = QrExamParser.parse(raw)

        assertTrue(result is QrParseResult.Success)
        val success = result as QrParseResult.Success
        assertEquals("https://docs.google.com/forms/d/e/1FAIpQLSeExampleForm/viewform", success.examUrl)
        assertEquals("739251", success.exitCode)
        assertEquals(ExamPlatform.GOOGLE_FORMS, success.platform)
    }

    @Test
    fun `parses valid Google Forms short forms gle url`() {
        val raw = "https://forms.gle/AbCdEfGh12345|EG|KELUAR99"
        val result = QrExamParser.parse(raw)

        assertTrue(result is QrParseResult.Success)
        val success = result as QrParseResult.Success
        assertEquals(ExamPlatform.GOOGLE_FORMS, success.platform)
        assertEquals("KELUAR99", success.exitCode)
    }

    @Test
    fun `parses valid forms google com url`() {
        val raw = "https://forms.google.com/xxxxxxx|EG|739251"
        val result = QrExamParser.parse(raw)

        assertTrue(result is QrParseResult.Success)
        val success = result as QrParseResult.Success
        assertEquals(ExamPlatform.GOOGLE_FORMS, success.platform)
    }

    @Test
    fun `parses valid Google Workspace domain forms url`() {
        val raw = "https://docs.google.com/a/sman1.sch.id/forms/d/e/1FAIpQLSeSchoolForm/viewform|EG|739251"
        val result = QrExamParser.parse(raw)

        assertTrue(result is QrParseResult.Success)
        assertEquals(ExamPlatform.GOOGLE_FORMS, (result as QrParseResult.Success).platform)
    }

    @Test
    fun `parses valid Microsoft Forms office, microsoft, and cloud microsoft domains`() {
        val office = QrExamParser.parse("https://forms.office.com/r/AbCd1234|EG|901234")
        val ms = QrExamParser.parse("https://forms.microsoft.com/Pages/ResponsePage.aspx?id=xyz|EG|901234")
        val cloud = QrExamParser.parse("https://forms.cloud.microsoft/r/AbCd1234|EG|901234")

        assertTrue(office is QrParseResult.Success)
        assertEquals(ExamPlatform.MICROSOFT_FORMS, (office as QrParseResult.Success).platform)

        assertTrue(ms is QrParseResult.Success)
        assertEquals(ExamPlatform.MICROSOFT_FORMS, (ms as QrParseResult.Success).platform)

        assertTrue(cloud is QrParseResult.Success)
        assertEquals(ExamPlatform.MICROSOFT_FORMS, (cloud as QrParseResult.Success).platform)
    }

    @Test
    fun `splits only on first EG separator when exit code contains delimiter`() {
        val raw = "https://forms.office.com/r/TestForm|EG|CODE|EG|EXTRA"
        val result = QrExamParser.parse(raw)

        assertTrue(result is QrParseResult.Success)
        val success = result as QrParseResult.Success
        assertEquals("https://forms.office.com/r/TestForm", success.examUrl)
        assertEquals("CODE|EG|EXTRA", success.exitCode)
    }

    @Test
    fun `rejects missing separator or blank input`() {
        assertEquals(
            QrParseResult.Error(QrErrorReason.INVALID_FORMAT),
            QrExamParser.parse("https://forms.office.com/r/TestForm")
        )
        assertEquals(
            QrParseResult.Error(QrErrorReason.INVALID_FORMAT),
            QrExamParser.parse("   ")
        )
        assertEquals(
            QrParseResult.Error(QrErrorReason.INVALID_FORMAT),
            QrExamParser.parse(null)
        )
    }

    @Test
    fun `rejects empty or too short exit code`() {
        assertEquals(
            QrParseResult.Error(QrErrorReason.EMPTY_OR_INVALID_CODE),
            QrExamParser.parse("https://forms.office.com/r/TestForm|EG|")
        )
        assertEquals(
            QrParseResult.Error(QrErrorReason.EMPTY_OR_INVALID_CODE),
            QrExamParser.parse("https://forms.office.com/r/TestForm|EG|12")
        )
        assertEquals(
            QrParseResult.Error(QrErrorReason.EMPTY_OR_INVALID_CODE),
            QrExamParser.parse("https://forms.office.com/r/TestForm|EG|12 345")
        )
    }

    @Test
    fun `rejects apk links unknown domains non https schemes and ip hosts`() {
        val cases = listOf(
            "https://evil.example.com/exam.apk|EG|123456",
            "https://docs.google.com/forms/evil.apk|EG|123456",
            "http://forms.office.com/r/TestForm|EG|123456",
            "https://192.168.1.10/forms|EG|123456",
            "https://evil-forms.office.com/r/Test|EG|123456",
            "intent://forms.gle/abc|EG|123456",
            "javascript:alert(1)|EG|123456",
            "https://docs.google.com/document/d/123|EG|123456"
        )

        cases.forEach { payload ->
            val result = QrExamParser.parse(payload)
            assertEquals(
                "Expected UNSUPPORTED_URL for: $payload",
                QrParseResult.Error(QrErrorReason.UNSUPPORTED_URL),
                result
            )
        }
    }
}
