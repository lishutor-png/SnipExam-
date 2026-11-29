package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ExamGuardDatabase
import com.example.data.local.entity.ExamHistoryStatus
import com.example.data.local.entity.ExamViolationType
import com.example.data.repository.ExamActivityEventType
import com.example.data.repository.ExitCodeVerifyResult
import com.example.data.repository.RoomExamHistoryRepository
import com.example.data.repository.RoomExamSessionRepository
import com.example.domain.qr.ExamPlatform
import com.example.domain.qr.QrParseResult
import com.example.security.ExamLockState
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExamHistoryRepositoryTest {

    private lateinit var database: ExamGuardDatabase
    private lateinit var historyRepository: RoomExamHistoryRepository
    private lateinit var sessionRepository: RoomExamSessionRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, ExamGuardDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        historyRepository = RoomExamHistoryRepository(database.examHistoryDao())
        sessionRepository = RoomExamSessionRepository(
            examSessionDao = database.examSessionDao(),
            examHistoryRepository = historyRepository,
            studentSnapshotProvider = { "Budi Santoso" to "XI RPL 1" }
        )
    }

    @After
    fun teardown() {
        database.close()
    }

    @Test
    fun `startSession creates single history record and recovery reuses historyId without duplicates`() = runTest {
        val parsed = QrParseResult.Success(
            examUrl = "https://docs.google.com/forms/d/e/test_history_1/viewform",
            exitCode = "123456",
            platform = ExamPlatform.GOOGLE_FORMS
        )
        sessionRepository.saveVerifiedQrSession(parsed)

        val startAt = 1_700_000_000_000L
        val started = sessionRepository.startSession(ExamLockState.SCREEN_PINNING_ACTIVE, nowMillis = startAt)
        val firstHistoryId = started?.historyId
        assertNotNull(firstHistoryId)

        // Recovery call must reuse existing historyId and not create a second row
        val recovered = sessionRepository.startSession(ExamLockState.UNPINNED, nowMillis = startAt + 15_000L)
        assertEquals(firstHistoryId, recovered?.historyId)
        sessionRepository.recordSessionRecoveredLog(nowMillis = startAt + 16_000L)
        sessionRepository.recordSessionRecoveredLog(nowMillis = startAt + 17_000L) // deduplicated

        val allHistories = historyRepository.getAllHistoryWithLogsOnce()
        assertEquals(1, allHistories.size)

        val detail = allHistories.first()
        assertEquals(ExamHistoryStatus.SEDANG_BERLANGSUNG, detail.history.status)
        assertEquals("Budi Santoso", detail.history.studentNameSnapshot)
        assertEquals("XI RPL 1", detail.history.studentClassSnapshot)
        assertEquals(1, detail.logs.count { it.eventType == ExamActivityEventType.SESSION_RECOVERED })
    }

    @Test
    fun `lifecycle events distinguish Terdeteksi vs Indikasi and exit completion finalizes history`() = runTest {
        val parsed = QrParseResult.Success(
            examUrl = "https://forms.office.com/r/sampleHistory",
            exitCode = "778899",
            platform = ExamPlatform.MICROSOFT_FORMS
        )
        sessionRepository.saveVerifiedQrSession(parsed)

        val startAt = 1_700_000_000_000L
        val started = sessionRepository.startSession(ExamLockState.LOCK_TASK_ACTIVE, nowMillis = startAt)
        val historyId = started!!.historyId!!

        sessionRepository.recordLifecycleViolation(ExamViolationType.APP_BACKGROUND, nowMillis = startAt + 10_000L)
        sessionRepository.recordAppForegroundLog(nowMillis = startAt + 20_000L)
        sessionRepository.recordNetworkTransitionLog(isOnline = false, nowMillis = startAt + 30_000L)
        sessionRepository.recordNetworkTransitionLog(isOnline = true, nowMillis = startAt + 40_000L)
        sessionRepository.recordExitCodeAttemptLog(nowMillis = startAt + 50_000L)

        val exitResult = sessionRepository.verifyAndCompleteExit("778899", nowMillis = startAt + 60_000L)
        assertEquals(ExitCodeVerifyResult.Success, exitResult)
        assertNull(sessionRepository.getActiveSessionOnce())

        val detail = historyRepository.getHistoryDetailOnce(historyId)!!
        assertEquals(ExamHistoryStatus.SELESAI, detail.history.status)
        assertEquals(60L, detail.history.durationSeconds)
        assertEquals(startAt + 60_000L, detail.history.endedAtMillis)

        val bgLog = detail.logs.first { it.eventType == ExamActivityEventType.APP_BACKGROUND }
        assertTrue(bgLog.isIndicationOnly)

        val netLostLog = detail.logs.first { it.eventType == ExamActivityEventType.NETWORK_LOST }
        assertTrue(netLostLog.isIndicationOnly)

        val fgLog = detail.logs.first { it.eventType == ExamActivityEventType.APP_FOREGROUND }
        assertFalse(fgLog.isIndicationOnly)

        val completedLog = detail.logs.first { it.eventType == ExamActivityEventType.EXAM_COMPLETED }
        assertFalse(completedLog.isIndicationOnly)
    }

    @Test
    fun `delete operations protect active SEDANG_BERLANGSUNG sessions and remove finished records`() = runTest {
        val activeId = historyRepository.recordExamStarted(
            platform = ExamPlatform.GOOGLE_FORMS.name,
            studentName = "Andi",
            studentClass = "XII IPA 1",
            securityMode = ExamLockState.SCREEN_PINNING_ACTIVE,
            qrScannedAtMillis = 1_000L,
            startedAtMillis = 2_000L
        )
        val finishedId = historyRepository.recordExamStarted(
            platform = ExamPlatform.MICROSOFT_FORMS.name,
            studentName = "Andi",
            studentClass = "XII IPA 1",
            securityMode = ExamLockState.LOCK_TASK_ACTIVE,
            qrScannedAtMillis = 10_000L,
            startedAtMillis = 11_000L
        )
        historyRepository.markCompleted(
            historyId = finishedId,
            startedAtMillis = 11_000L,
            wasExpired = false,
            nowMillis = 71_000L
        )

        // Attempting to delete active session returns false and preserves it
        val deleteActiveResult = historyRepository.deleteFinishedHistory(activeId)
        assertTrue(deleteActiveResult.isSuccess)
        assertEquals(false, deleteActiveResult.getOrNull())
        assertNotNull(historyRepository.getHistoryDetailOnce(activeId))

        // Deleting all finished keeps active session intact and deletes finished record + logs
        val deleteAllResult = historyRepository.deleteAllFinishedHistory()
        assertTrue(deleteAllResult.isSuccess)
        assertEquals(1, deleteAllResult.getOrNull())

        val remaining = historyRepository.getAllHistoryWithLogsOnce()
        assertEquals(1, remaining.size)
        assertEquals(activeId, remaining.first().history.id)
        assertNull(historyRepository.getHistoryDetailOnce(finishedId))
    }

    @Test
    fun `time expired and corrupted clear finalize history statuses properly`() = runTest {
        sessionRepository.saveVerifiedQrSession(
            QrParseResult.Success(
                examUrl = "https://docs.google.com/forms/d/e/expired_test/viewform",
                exitCode = "654321",
                platform = ExamPlatform.GOOGLE_FORMS
            )
        )
        val startAt = 1_700_000_000_000L
        val started = sessionRepository.startSession(ExamLockState.UNPINNED, nowMillis = startAt)
        val historyId = started!!.historyId!!

        sessionRepository.markSessionExpired(nowMillis = startAt + 120 * 60_000L)
        assertEquals(
            ExamHistoryStatus.WAKTU_HABIS,
            historyRepository.getHistoryDetailOnce(historyId)?.history?.status
        )

        sessionRepository.markInterruptedAndClear(
            reason = "Sesi dihentikan karena gangguan data.",
            nowMillis = startAt + 121 * 60_000L
        )
        assertEquals(
            ExamHistoryStatus.TERGANGGU,
            historyRepository.getHistoryDetailOnce(historyId)?.history?.status
        )
    }

    @Test
    fun `migration 4 to 5 preserves existing v4 tables and adds exam history tables`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_4_5_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `student_identities` (
                                `id` INTEGER NOT NULL,
                                `fullName` TEXT NOT NULL,
                                `className` TEXT NOT NULL,
                                `attendanceNumber` TEXT NOT NULL,
                                `updatedAtMillis` INTEGER NOT NULL,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `exam_sessions` (
                                `id` INTEGER NOT NULL,
                                `examUrl` TEXT NOT NULL,
                                `platform` TEXT NOT NULL,
                                `exitCodeHash` TEXT NOT NULL,
                                `exitCodeSalt` TEXT NOT NULL,
                                `status` TEXT NOT NULL,
                                `lockStatus` TEXT NOT NULL,
                                `createdAtMillis` INTEGER NOT NULL,
                                `startedAtMillis` INTEGER,
                                `endedAtMillis` INTEGER,
                                `durationMinutes` INTEGER,
                                `failedExitAttempts` INTEGER NOT NULL,
                                `exitAttemptLockedUntilMillis` INTEGER NOT NULL,
                                `backgroundViolationCount` INTEGER NOT NULL,
                                `unpinViolationCount` INTEGER NOT NULL DEFAULT 0,
                                `multiWindowViolationCount` INTEGER NOT NULL DEFAULT 0,
                                `lastLifecycleEvent` TEXT,
                                `lastLifecycleEventAtMillis` INTEGER,
                                `expiresAtMillis` INTEGER,
                                `isNumericExitCode` INTEGER NOT NULL DEFAULT 0,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO `student_identities` VALUES (1, 'Dewi Lestari', 'X IPA 2', '12', 1000)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.close()
        helper.close()

        val migratedDb = Room.databaseBuilder(context, ExamGuardDatabase::class.java, dbName)
            .addMigrations(
                ExamGuardDatabase.MIGRATION_1_2,
                ExamGuardDatabase.MIGRATION_2_3,
                ExamGuardDatabase.MIGRATION_3_4,
                ExamGuardDatabase.MIGRATION_4_5
            )
            .allowMainThreadQueries()
            .build()

        runTest {
            val student = migratedDb.studentIdentityDao().getStudentOnce()
            assertEquals("Dewi Lestari", student?.fullName)
            val histories = migratedDb.examHistoryDao().getAllHistoryWithLogsOnce()
            assertTrue(histories.isEmpty())
        }
        migratedDb.close()
        context.deleteDatabase(dbName)
    }
}
