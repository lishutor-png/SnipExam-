package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.entity.StudentIdentityEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StudentIdentityDao {
    @Query("SELECT * FROM student_identities WHERE id = :id LIMIT 1")
    fun observeStudent(id: Int = StudentIdentityEntity.ACTIVE_STUDENT_ID): Flow<StudentIdentityEntity?>

    @Query("SELECT * FROM student_identities WHERE id = :id LIMIT 1")
    suspend fun getStudentOnce(id: Int = StudentIdentityEntity.ACTIVE_STUDENT_ID): StudentIdentityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStudent(student: StudentIdentityEntity)

    @Query("DELETE FROM student_identities")
    suspend fun clearAll()
}
