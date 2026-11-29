package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExamGuardStage1UiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `home screen displays branding security status and action buttons`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_app_name").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("SnipExam").assertIsDisplayed()
        composeRule.onNodeWithText("Secure Examination Application").assertIsDisplayed()
        composeRule.onNodeWithTag("home_app_slogan").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("security_status_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_start_exam").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_scan_qr").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_guide").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("app_version_text").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `student can fill and persist identity then view it on home screen`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_edit_identity").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("input_full_name").performScrollTo().performTextInput("Budi Santoso")
        composeRule.onNodeWithTag("input_class_name").performScrollTo().performTextInput("XI TKJ 1")
        composeRule.onNodeWithTag("input_attendance_number").performScrollTo().performTextInput("12")
        composeRule.onNodeWithTag("btn_save_identity").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("identity_saved_banner").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("identity_saved_banner").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("btn_back_identity").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasTestTag("home_student_name")).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("home_student_name").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Budi Santoso").assertIsDisplayed()
        composeRule.onNodeWithText("XI TKJ 1 • Absen 12").assertIsDisplayed()
    }

    @Test
    fun `guide screen opens and navigates back cleanly`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_guide").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("guide_intro_text").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("btn_back_guide").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("home_app_name").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `empty history screen displays empty state and navigates back cleanly`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_history").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("history_empty_state").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("history_empty_state").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("btn_history_back").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("home_app_name").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `qr scanner shows permission prompt when camera permission denied and navigates back cleanly`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_scan_qr").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("camera_permission_card").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("camera_permission_card").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_grant_camera").assertIsDisplayed()

        composeRule.onNodeWithTag("btn_back_scanner").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("home_app_name").performScrollTo().assertIsDisplayed()
    }
}
