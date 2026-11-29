package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Local student identity stored in Room so students do not have to re-enter
 * their identity across exam sessions. Passwords are NEVER stored here.
 */
@Entity(tableName = "student_identities")
data class StudentIdentityEntity(
    @PrimaryKey val id: Int = ACTIVE_STUDENT_ID,
    val fullName: String,
    val className: String,
    val attendanceNumber: String,
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    val isComplete: Boolean
        get() = fullName.isNotBlank() && className.isNotBlank() && attendanceNumber.isNotBlank()

    companion object {
        const val ACTIVE_STUDENT_ID = 1
    }
}
