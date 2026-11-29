package com.example

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.entity.ExamHistoryStatus
import com.example.data.repository.ExamActivityEventType
import com.example.security.ExamLockState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExamHistoryUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `home navigates to history, shows live Room stats and detail logs, and protects active history from deletion`() {
        val app = ApplicationProvider.getApplicationContext<Application>() as ExamGuardApp
        var activeHistoryId = 0L
        var finishedHistoryId = 0L

        runBlocking {
            val baseTime = 1_700_000_000_000L
            activeHistoryId = app.container.examHistoryRepository.recordExamStarted(
                platform = "GOOGLE_FORMS",
                studentName = "Nadia Kusuma",
                studentClass = "XII IPA 3",
                securityMode = ExamLockState.SCREEN_PINNING_ACTIVE,
                qrScannedAtMillis = baseTime,
                startedAtMillis = baseTime + 5_000L
            )
            finishedHistoryId = app.container.examHistoryRepository.recordExamStarted(
                platform = "MICROSOFT_FORMS",
                studentName = "Nadia Kusuma",
                studentClass = "XII IPA 3",
                securityMode = ExamLockState.LOCK_TASK_ACTIVE,
                qrScannedAtMillis = baseTime - 300_000L,
                startedAtMillis = baseTime - 295_000L
            )
            app.container.examHistoryRepository.appendActivityLog(
                historyId = finishedHistoryId,
                eventType = ExamActivityEventType.APP_BACKGROUND,
                isIndicationOnly = true,
                description = "Indikasi aplikasi berpindah ke latar belakang",
                timestampMillis = baseTime - 200_000L
            )
            app.container.examHistoryRepository.markCompleted(
                historyId = finishedHistoryId,
                startedAtMillis = baseTime - 295_000L,
                wasExpired = false,
                nowMillis = baseTime - 100_000L
            )
        }

        // Open Riwayat Ujian from HomeScreen
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("btn_history").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("btn_history").performScrollTo().performClick()

        // Verify live statistics and both history items appear
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("history_stats_card").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("history_list")
            .performScrollToNode(hasTestTag("history_item_$activeHistoryId"))
        composeRule.onNodeWithTag("history_item_$activeHistoryId").assertIsDisplayed()

        // Active session must NOT have a delete button
        assertTrue(
            composeRule.onAllNodesWithTag("btn_delete_history_$activeHistoryId")
                .fetchSemanticsNodes().isEmpty()
        )

        // Scroll to finished session and verify its delete button exists
        composeRule.onNodeWithTag("history_list")
            .performScrollToNode(hasTestTag("history_item_$finishedHistoryId"))
        composeRule.onNodeWithTag("history_item_$finishedHistoryId").assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithTag("btn_delete_history_$finishedHistoryId")
                .fetchSemanticsNodes().isNotEmpty()
        )

        // Open Detail screen for the finished session and verify Terdeteksi vs Indikasi badges
        composeRule.onNodeWithTag("history_item_$finishedHistoryId").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("history_detail_summary_card").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Microsoft Forms").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Lock Task Mode (Kiosk Penuh)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("history_detail_list")
            .performScrollToNode(hasTestTag("history_detail_logs_legend_tag"))
        assertTrue(
            composeRule.onAllNodesWithText("Terdeteksi", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        assertTrue(
            composeRule.onAllNodesWithText("Indikasi", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        )

        // Return to history list and delete all finished records
        composeRule.onNodeWithTag("btn_history_detail_back").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("history_list").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("history_list")
            .performScrollToNode(hasTestTag("btn_delete_all_finished"))
        composeRule.onNodeWithTag("btn_delete_all_finished").performClick()
        composeRule.onNodeWithTag("dialog_delete_all").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_confirm_delete_all").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("history_item_$finishedHistoryId")
                .fetchSemanticsNodes().isEmpty()
        }

        // Active session must remain protected in Room
        runBlocking {
            val remaining = app.container.examHistoryRepository.getAllHistoryWithLogsOnce()
            assertEquals(1, remaining.size)
            assertEquals(activeHistoryId, remaining.first().history.id)
            assertEquals(ExamHistoryStatus.SEDANG_BERLANGSUNG, remaining.first().history.status)
        }
    }
}
