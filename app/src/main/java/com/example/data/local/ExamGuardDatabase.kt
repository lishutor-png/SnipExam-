package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.example.data.local.dao.ExamHistoryDao
import com.example.data.local.dao.ExamSessionDao
import com.example.data.local.dao.StudentIdentityDao
import com.example.data.local.entity.ExamActivityLogEntity
import com.example.data.local.entity.ExamHistoryEntity
import com.example.data.local.entity.ExamSessionEntity
import com.example.data.local.entity.StudentIdentityEntity

@Database(
    entities = [
        StudentIdentityEntity::class,
        ExamSessionEntity::class,
        ExamHistoryEntity::class,
        ExamActivityLogEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class ExamGuardDatabase : RoomDatabase() {
    abstract fun studentIdentityDao(): StudentIdentityDao
    abstract fun examSessionDao(): ExamSessionDao
    abstract fun examHistoryDao(): ExamHistoryDao

    companion object {
        private const val DATABASE_NAME = "examguard_local.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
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
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `exam_sessions` ADD COLUMN `unpinViolationCount` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `exam_sessions` ADD COLUMN `multiWindowViolationCount` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `exam_sessions` ADD COLUMN `lastLifecycleEvent` TEXT"
                )
                db.execSQL(
                    "ALTER TABLE `exam_sessions` ADD COLUMN `lastLifecycleEventAtMillis` INTEGER"
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `exam_sessions` ADD COLUMN `expiresAtMillis` INTEGER"
                )
                db.execSQL(
                    "ALTER TABLE `exam_sessions` ADD COLUMN `isNumericExitCode` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `exam_sessions` ADD COLUMN `historyId` INTEGER"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `exam_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `platform` TEXT NOT NULL,
                        `studentNameSnapshot` TEXT NOT NULL,
                        `studentClassSnapshot` TEXT NOT NULL,
                        `startedAtMillis` INTEGER NOT NULL,
                        `endedAtMillis` INTEGER,
                        `durationSeconds` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `securityMode` TEXT NOT NULL,
                        `endReasonNote` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `exam_activity_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `historyId` INTEGER NOT NULL,
                        `timestampMillis` INTEGER NOT NULL,
                        `eventType` TEXT NOT NULL,
                        `isIndicationOnly` INTEGER NOT NULL,
                        `description` TEXT NOT NULL,
                        FOREIGN KEY(`historyId`) REFERENCES `exam_history`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_exam_activity_logs_historyId` ON `exam_activity_logs` (`historyId`)"
                )
            }
        }

        fun create(
            context: Context,
            onDatabaseRecovered: () -> Unit = {}
        ): ExamGuardDatabase {
            val appContext = context.applicationContext
            return Room.databaseBuilder(
                appContext,
                ExamGuardDatabase::class.java,
                DATABASE_NAME
            )
                .openHelperFactory(
                    SelfHealingOpenHelperFactory(
                        context = appContext,
                        onRecovered = onDatabaseRecovered
                    )
                )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
        }
    }

    /**
     * Wraps FrameworkSQLiteOpenHelperFactory so that if an existing database file has a broken
     * schema hash (Room integrity mismatch), failed migration, or SQLite corruption on device,
     * the broken tables are rebuilt cleanly instead of crashing the app on launch.
     */
    private class SelfHealingOpenHelperFactory(
        private val context: Context,
        private val onRecovered: () -> Unit,
        private val delegate: SupportSQLiteOpenHelper.Factory = FrameworkSQLiteOpenHelperFactory()
    ) : SupportSQLiteOpenHelper.Factory {

        override fun create(
            configuration: SupportSQLiteOpenHelper.Configuration
        ): SupportSQLiteOpenHelper {
            val safeCallback = object : SupportSQLiteOpenHelper.Callback(
                configuration.callback.version
            ) {
                override fun onConfigure(db: SupportSQLiteDatabase) {
                    runCatching { configuration.callback.onConfigure(db) }
                }

                override fun onCreate(db: SupportSQLiteDatabase) {
                    configuration.callback.onCreate(db)
                }

                override fun onUpgrade(
                    db: SupportSQLiteDatabase,
                    oldVersion: Int,
                    newVersion: Int
                ) {
                    try {
                        configuration.callback.onUpgrade(db, oldVersion, newVersion)
                    } catch (_: Throwable) {
                        recreateFromScratch(db)
                    }
                }

                override fun onDowngrade(
                    db: SupportSQLiteDatabase,
                    oldVersion: Int,
                    newVersion: Int
                ) {
                    try {
                        configuration.callback.onDowngrade(db, oldVersion, newVersion)
                    } catch (_: Throwable) {
                        recreateFromScratch(db)
                    }
                }

                override fun onOpen(db: SupportSQLiteDatabase) {
                    try {
                        configuration.callback.onOpen(db)
                    } catch (_: Throwable) {
                        recreateFromScratch(db)
                        configuration.callback.onOpen(db)
                    }
                }

                override fun onCorruption(db: SupportSQLiteDatabase) {
                    onRecovered()
                    val dbName = configuration.name
                    runCatching { db.close() }
                    if (!dbName.isNullOrBlank()) {
                        runCatching { context.deleteDatabase(dbName) }
                    }
                }

                private fun recreateFromScratch(db: SupportSQLiteDatabase) {
                    onRecovered()
                    dropAllUserTables(db)
                    configuration.callback.onCreate(db)
                }

                private fun dropAllUserTables(db: SupportSQLiteDatabase) {
                    runCatching { db.execSQL("PRAGMA foreign_keys = OFF") }
                    val tables = mutableListOf<String>()
                    runCatching {
                        db.query(
                            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata'"
                        ).use { cursor ->
                            while (cursor.moveToNext()) {
                                tables.add(cursor.getString(0))
                            }
                        }
                    }
                    tables.forEach { table ->
                        val escaped = table.replace("`", "``")
                        runCatching { db.execSQL("DROP TABLE IF EXISTS `$escaped`") }
                    }
                    runCatching { db.execSQL("PRAGMA foreign_keys = ON") }
                }
            }

            val safeConfig = SupportSQLiteOpenHelper.Configuration.builder(configuration.context)
                .name(configuration.name)
                .callback(safeCallback)
                .noBackupDirectory(configuration.useNoBackupDirectory)
                .allowDataLossOnRecovery(true)
                .build()

            return delegate.create(safeConfig)
        }
    }
}
