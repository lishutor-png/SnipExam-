package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ExamGuardDatabase
import com.example.data.local.entity.StudentIdentityEntity
import com.example.security.AndroidDeviceSecurityInspector
import com.example.security.SecurityLockLevel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var context: Context
    private lateinit var database: ExamGuardDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(
            context,
            ExamGuardDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `app name resource matches SnipExam`() {
        val appName = context.getString(R.string.app_name)
        assertEquals("SnipExam", appName)
    }

    @Test
    fun `security inspector detects standard personal device in test environment`() {
        val inspector = AndroidDeviceSecurityInspector(context)
        val status = inspector.inspect()
        assertEquals(SecurityLockLevel.PERSONAL_DEVICE_STANDARD, status.lockLevel)
        assertTrue(status.isPinningSupported)
    }

    @Test
    fun `student identity persists and updates in Room DAO`() = runTest {
        val dao = database.studentIdentityDao()
        val initial = StudentIdentityEntity(
            fullName = "Siti Aminah",
            className = "XII RPL 2",
            attendanceNumber = "21"
        )
        dao.upsertStudent(initial)

        val loaded = dao.observeStudent().first()
        assertNotNull(loaded)
        assertEquals("Siti Aminah", loaded?.fullName)
        assertEquals("XII RPL 2", loaded?.className)
        assertEquals("21", loaded?.attendanceNumber)
    }

    @Test
    fun `database self-heals on schema integrity mismatch without crashing`() = runTest {
        val rawDb = context.openOrCreateDatabase("examguard_local.db", Context.MODE_PRIVATE, null)
        rawDb.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        rawDb.execSQL("INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES(42, 'corrupted_hash_value')")
        rawDb.execSQL("PRAGMA user_version = 5")
        rawDb.close()

        var recovered = false
        val healedDb = ExamGuardDatabase.create(
            context = context,
            onDatabaseRecovered = { recovered = true }
        )
        val student = healedDb.studentIdentityDao().getStudentOnce()
        assertTrue(recovered)
        assertEquals(null, student)
        healedDb.close()
    }
}
