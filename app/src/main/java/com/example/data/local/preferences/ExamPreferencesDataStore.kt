package com.example.data.local.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.examGuardDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "examguard_preferences",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

class ExamPreferencesDataStore(private val context: Context) {

    private val safeData: Flow<Preferences> = context.examGuardDataStore.data
        .catch { emit(emptyPreferences()) }

    val hasSeenGuide: Flow<Boolean> = safeData.map { prefs ->
        prefs[KEY_HAS_SEEN_GUIDE] ?: false
    }

    val lastIdentityUpdatedAt: Flow<Long> = safeData.map { prefs ->
        prefs[KEY_LAST_IDENTITY_UPDATED_AT] ?: 0L
    }

    /**
     * Configurable default exam duration in minutes for upcoming Settings support.
     * Defaults to 120 minutes when not configured.
     */
    val defaultExamDurationMinutes: Flow<Int> = safeData.map { prefs ->
        (prefs[KEY_DEFAULT_EXAM_DURATION_MINUTES] ?: DEFAULT_EXAM_DURATION_MINUTES)
            .coerceIn(MIN_EXAM_DURATION_MINUTES, MAX_EXAM_DURATION_MINUTES)
    }

    suspend fun setHasSeenGuide(seen: Boolean) {
        runCatching {
            context.examGuardDataStore.edit { prefs ->
                prefs[KEY_HAS_SEEN_GUIDE] = seen
            }
        }
    }

    suspend fun setLastIdentityUpdatedAt(timestampMillis: Long) {
        runCatching {
            context.examGuardDataStore.edit { prefs ->
                prefs[KEY_LAST_IDENTITY_UPDATED_AT] = timestampMillis
            }
        }
    }

    suspend fun setDefaultExamDurationMinutes(minutes: Int) {
        runCatching {
            context.examGuardDataStore.edit { prefs ->
                prefs[KEY_DEFAULT_EXAM_DURATION_MINUTES] = minutes.coerceIn(
                    MIN_EXAM_DURATION_MINUTES,
                    MAX_EXAM_DURATION_MINUTES
                )
            }
        }
    }

    companion object {
        const val DEFAULT_EXAM_DURATION_MINUTES = 120
        const val MIN_EXAM_DURATION_MINUTES = 5
        const val MAX_EXAM_DURATION_MINUTES = 480

        private val KEY_HAS_SEEN_GUIDE = booleanPreferencesKey("has_seen_guide")
        private val KEY_LAST_IDENTITY_UPDATED_AT = longPreferencesKey("last_identity_updated_at")
        private val KEY_DEFAULT_EXAM_DURATION_MINUTES = intPreferencesKey("default_exam_duration_minutes")
    }
}
