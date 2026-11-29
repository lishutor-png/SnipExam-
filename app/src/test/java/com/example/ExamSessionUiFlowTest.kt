package com.example

import android.app.Application
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.entity.ExamSessionEntity
import com.example.data.local.entity.ExamSessionStatus
import com.example.di.DefaultAppContainer
import com.example.domain.qr.ExamPlatform
import com.example.domain.qr.QrParseResult
import com.example.security.ExamLockState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExamSessionUiFlowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `confirmation screen hides raw url and exit code while showing platform and start button`() {
        val app = ApplicationProvider.getApplicationContext<Application>() as ExamGuardApp
        runBlocking {
            app.container.studentRepository.saveStudentIdentity("Siti Aminah", "XII RPL 2", "07")
            app.container.examSessionRepository.saveVerifiedQrSession(
                QrParseResult.Success(
                    examUrl = "https://docs.google.com/forms/d/e/SECRET_EXAM_ID/viewform",
                    exitCode = "SECRET999",
                    platform = ExamPlatform.GOOGLE_FORMS
                )
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("active_session_banner").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("btn_resume_active_session").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("confirm_summary_card").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify required fields are shown
        composeRule.onNodeWithTag("confirm_verified_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("SnipExam").assertIsDisplayed()
        composeRule.onNodeWithText("Google Forms").assertIsDisplayed()
        composeRule.onNodeWithText("QR Valid").assertIsDisplayed()
        composeRule.onNodeWithText("Menunggu dimulai").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_personal_limitation_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_confirm_start_exam").performScrollTo().assertIsDisplayed()

        // Device must remain without FLAG_SECURE before MULAI UJIAN is pressed
        val preStartFlags = composeRule.activity.window.attributes.flags
        assertFalse((preStartFlags and WindowManager.LayoutParams.FLAG_SECURE) != 0)

        // Privacy checks: raw QR, full URL, and exit code MUST NOT appear anywhere on screen
        assertTrue(composeRule.onAllNodesWithText("SECRET999", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("SECRET_EXAM_ID", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("|EG|", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `active session opens home screen first, allows manual recovery, rejects wrong exit code, and clears on valid code`() {
        val app = ApplicationProvider.getApplicationContext<Application>() as ExamGuardApp
        runBlocking {
            app.container.studentRepository.saveStudentIdentity("Rizky Pratama", "XI TKJ 1", "03")
            app.container.examSessionRepository.saveVerifiedQrSession(
                QrParseResult.Success(
                    examUrl = "https://forms.office.com/r/TestMicrosoftForm",
                    exitCode = "739251",
                    platform = ExamPlatform.MICROSOFT_FORMS
                )
            )
            app.container.examSessionRepository.startSession(ExamLockState.UNPINNED)
        }

        // Startup MUST land on HomeScreen first with active session banner (no forced auto-resume)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("active_session_banner").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("home_app_name").performScrollTo().assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("recovery_summary_card").fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("btn_resume_active_session").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("recovery_summary_card").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("recovery_timer_text").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_recovery_finish_exam").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("input_exit_code").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify FLAG_SECURE remains active while on ExitExamScreen before code is verified
        val exitScreenFlags = composeRule.activity.window.attributes.flags
        assertTrue((exitScreenFlags and WindowManager.LayoutParams.FLAG_SECURE) != 0)

        // Wrong code keeps exam active and shows warning banner without revealing actual code
        composeRule.onNodeWithTag("input_exit_code").performTextInput("000000")
        composeRule.onNodeWithTag("btn_verify_exit_code").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("exit_wrong_code_banner").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("exit_wrong_code_banner").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("739251", substring = true).fetchSemanticsNodes().isEmpty())

        // Valid code ends exam, releases FLAG_SECURE, and returns to HomeScreen without active session banner
        composeRule.onNodeWithTag("input_exit_code").performTextInput("739251")
        composeRule.onNodeWithTag("btn_verify_exit_code").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("home_app_name").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(composeRule.onAllNodesWithTag("active_session_banner").fetchSemanticsNodes().isEmpty())

        composeRule.waitUntil(timeoutMillis = 3_000) {
            (composeRule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) == 0
        }
    }

    @Test
    fun `corrupted session data still opens home screen with recovery message and can be cleared`() {
        val app = ApplicationProvider.getApplicationContext<Application>() as ExamGuardApp
        val db = (app.container as DefaultAppContainer).database
        runBlocking {
            db.examSessionDao().upsertSession(
                ExamSessionEntity(
                    id = ExamSessionEntity.ACTIVE_SESSION_ID,
                    examUrl = "https://corrupted.invalid.example/secret-form",
                    platform = ExamPlatform.GOOGLE_FORMS.name,
                    exitCodeHash = "",
                    exitCodeSalt = "",
                    status = ExamSessionStatus.IN_PROGRESS,
                    lockStatus = ExamLockState.UNPINNED.name,
                    createdAtMillis = 1_000L,
                    startedAtMillis = null,
                    expiresAtMillis = null
                )
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("corrupted_session_banner").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("home_app_name").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("corrupted_session_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_scan_qr").performScrollTo().assertIsDisplayed()

        // Raw corrupted URL must never be exposed on HomeScreen
        assertTrue(composeRule.onAllNodesWithText("corrupted.invalid.example", substring = true).fetchSemanticsNodes().isEmpty())

        // Clearing corrupted session keeps user safely on HomeScreen
        composeRule.onNodeWithTag("btn_clear_corrupted_home").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("corrupted_session_banner").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("home_app_name").performScrollTo().assertIsDisplayed()
    }
}
