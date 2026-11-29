package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ExamGuardDatabase
import com.example.data.local.entity.ExamSessionEntity
import com.example.data.local.entity.ExamSessionStatus
import com.example.data.local.entity.ExamViolationType
import com.example.data.repository.ExitCodeVerifyResult
import com.example.data.repository.RoomExamSessionRepository
import com.example.domain.qr.ExamPlatform
import com.example.domain.qr.QrParseResult
import com.example.security.ExamLockState
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class ExamSessionRepositoryTest {

    private lateinit var database: ExamGuardDatabase
    private lateinit var repository: RoomExamSessionRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, ExamGuardDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = RoomExamSessionRepository(database.examSessionDao())
    }

    @After
    fun teardown() {
        database.close()
    }

    @Test
    fun `saveVerifiedQrSession hashes exit code with salt, sets 120m default, and tracks numeric flag`() = runTest {
        val parsed = QrParseResult.Success(
            examUrl = "https://docs.google.com/forms/d/e/test/viewform",
            exitCode = "739251",
            platform = ExamPlatform.GOOGLE_FORMS
        )

        val saved = repository.saveVerifiedQrSession(parsed)

        assertEquals(ExamSessionStatus.QR_VERIFIED, saved.status)
        assertEquals(120, saved.durationMinutes)
        assertTrue(saved.isNumericExitCode)
        assertNull(saved.startedAtMillis)
        assertNull(saved.expiresAtMillis)
        assertNotEquals("739251", saved.exitCodeHash)
        assertTrue(saved.exitCodeSalt.isNotBlank())
        assertTrue(saved.isIntegrityValid())
    }

    @Test
    fun `timer starts on MULAI UJIAN, preserves deadline on restart, and transitions to TIME_EXPIRED`() = runTest {
        val parsed = QrParseResult.Success(
            examUrl = "https://forms.office.com/r/sample",
            exitCode = "GURU88",
            platform = ExamPlatform.MICROSOFT_FORMS
        )
        val verified = repository.saveVerifiedQrSession(parsed)
        assertFalse(verified.isNumericExitCode)

        val startTime = 1_000_000L
        val started = repository.startSession(ExamLockState.UNPINNED, nowMillis = startTime)
        assertNotNull(started)
        assertEquals(ExamSessionStatus.IN_PROGRESS, started?.status)
        assertEquals(startTime, started?.startedAtMillis)
        assertEquals(startTime + 120 * 60_000L, started?.expiresAtMillis)

        // Simulated recovery / later start call must NOT overwrite original deadline
        val resumed = repository.startSession(ExamLockState.SCREEN_PINNING_ACTIVE, nowMillis = startTime + 60_000L)
        assertEquals(startTime, resumed?.startedAtMillis)
        assertEquals(startTime + 120 * 60_000L, resumed?.expiresAtMillis)
        assertEquals(119 * 60L, resumed?.remainingSeconds(startTime + 60_000L))

        // After deadline passes, remainingSeconds returns 0 and status marks TIME_EXPIRED
        assertEquals(0L, resumed?.remainingSeconds(startTime + 125 * 60_000L))
        repository.markSessionExpired(nowMillis = startTime + 125 * 60_000L)
        assertEquals(ExamSessionStatus.TIME_EXPIRED, repository.getActiveSessionOnce()?.status)
    }

    @Test
    fun `corrupted session without startedAtMillis fails integrity validation`() {
        val corrupted = ExamSessionEntity(
            examUrl = "https://docs.google.com/forms/d/e/test/viewform",
            platform = ExamPlatform.GOOGLE_FORMS.name,
            exitCodeHash = "hash",
            exitCodeSalt = "salt",
            status = ExamSessionStatus.IN_PROGRESS,
            lockStatus = ExamLockState.UNPINNED.name,
            createdAtMillis = 100L,
            startedAtMillis = null,
            expiresAtMillis = null
        )
        assertFalse(corrupted.isIntegrityValid())
    }

    @Test
    fun `wrong exit code triggers attempt decrement and cooldown lock then valid code purges session`() = runTest {
        val parsed = QrParseResult.Success(
            examUrl = "https://forms.office.com/r/sample",
            exitCode = "GURU88",
            platform = ExamPlatform.MICROSOFT_FORMS
        )
        repository.saveVerifiedQrSession(parsed)
        repository.startSession(ExamLockState.SCREEN_PINNING_ACTIVE)
        repository.recordBackgroundViolation()
        repository.recordLifecycleViolation(ExamViolationType.LOCK_RELEASED)
        repository.recordLifecycleViolation(ExamViolationType.MULTI_WINDOW)

        val active = repository.getActiveSessionOnce()
        assertNotNull(active)
        assertEquals(ExamSessionStatus.IN_PROGRESS, active?.status)
        assertEquals(1, active?.backgroundViolationCount)
        assertEquals(1, active?.unpinViolationCount)
        assertEquals(1, active?.multiWindowViolationCount)
        assertEquals(3, active?.totalViolationCount)
        assertEquals("MULTI_WINDOW", active?.lastLifecycleEvent)

        val baseTime = 1_000_000L
        for (attempt in 1..4) {
            val res = repository.verifyAndCompleteExit("WRONG$attempt", nowMillis = baseTime + attempt)
            assertEquals(
                ExitCodeVerifyResult.WrongCode(remainingAttempts = 5 - attempt),
                res
            )
        }

        // 5th wrong attempt triggers 30s cooldown
        val lockedRes = repository.verifyAndCompleteExit("WRONG5", nowMillis = baseTime + 100L)
        assertTrue(lockedRes is ExitCodeVerifyResult.CooldownLocked)
        assertEquals(30L, (lockedRes as ExitCodeVerifyResult.CooldownLocked).remainingSeconds)

        // During cooldown even correct code is rejected until timer expires
        val duringCooldown = repository.verifyAndCompleteExit("GURU88", nowMillis = baseTime + 5_000L)
        assertTrue(duringCooldown is ExitCodeVerifyResult.CooldownLocked)

        // After cooldown expires, valid code succeeds and purges session from Room
        val success = repository.verifyAndCompleteExit("GURU88", nowMillis = baseTime + 35_000L)
        assertEquals(ExitCodeVerifyResult.Success, success)
        assertNull(repository.getActiveSessionOnce())
    }

    @Test
    fun `exit code with leading zeros is preserved and distinguished from unpadded number`() = runTest {
        val parsed = QrParseResult.Success(
            examUrl = "https://forms.gle/AbCdEfGh12345",
            exitCode = "007123",
            platform = ExamPlatform.GOOGLE_FORMS
        )
        val saved = repository.saveVerifiedQrSession(parsed)
        assertTrue(saved.isNumericExitCode)

        val wrong = repository.verifyAndCompleteExit("7123", nowMillis = 1_000_000L)
        assertTrue(wrong is ExitCodeVerifyResult.WrongCode)

        val valid = repository.verifyAndCompleteExit("007123", nowMillis = 1_001_000L)
        assertEquals(ExitCodeVerifyResult.Success, valid)
    }
}
