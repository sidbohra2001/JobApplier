package com.jobapplier.core.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.jobapplier.core.model.AppSettings
import com.jobapplier.core.model.JobPreferences
import com.jobapplier.core.model.SyncMode
import com.jobapplier.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "job_applier_settings")

class SettingsStore(private val context: Context) {
    private val gson = Gson()
    private val keyTheme = stringPreferencesKey("theme_mode")
    private val keySyncMode = stringPreferencesKey("sync_mode")
    private val keySyncIntervalHours = intPreferencesKey("sync_interval_hours")
    private val keyNextAutoSlot = intPreferencesKey("next_auto_slot")
    private val keyLastSyncTimeMs = longPreferencesKey("last_sync_time_ms")
    private val keyLastSyncSlot = intPreferencesKey("last_sync_slot")
    private val keyNextAutoSyncTimeMs = longPreferencesKey("next_auto_sync_time_ms")
    private val keyGeminiModel = stringPreferencesKey("gemini_model")
    private val keyGeminiFallbacks = stringPreferencesKey("gemini_fallbacks")
    private val keyProfileJson = stringPreferencesKey("profile_json")
    private val keyResumeText = stringPreferencesKey("resume_text")
    private val keyResumeFileName = stringPreferencesKey("resume_file_name")
    private val keyResumeFileMime = stringPreferencesKey("resume_file_mime")
    private val keyResumeLocalPath = stringPreferencesKey("resume_local_path")
    private val keyCoverLetterTemplateJson = stringPreferencesKey("cover_letter_template_json")
    private val keyPrefsJson = stringPreferencesKey("preferences_json")

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { p ->
        val theme = p[keyTheme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM
        val syncMode = p[keySyncMode]?.let { runCatching { SyncMode.valueOf(it) }.getOrNull() } ?: SyncMode.MANUAL
        val prefs = p[keyPrefsJson]?.let { raw ->
            runCatching { gson.fromJson(raw, JobPreferences::class.java) }.getOrNull()
        } ?: JobPreferences()
        AppSettings(
            themeMode = theme,
            syncMode = syncMode,
            syncIntervalHours = (p[keySyncIntervalHours] ?: 6).coerceIn(1, 48),
            lastSyncTimeMs = p[keyLastSyncTimeMs] ?: 0L,
            lastSyncSlot = (p[keyLastSyncSlot] ?: 0).coerceIn(0, 4),
            nextAutoSyncTimeMs = p[keyNextAutoSyncTimeMs] ?: 0L,
            nextAutoSyncSlot = (p[keyNextAutoSlot] ?: 1).coerceIn(1, 4),
            geminiModel = p[keyGeminiModel]?.takeIf { it.isNotBlank() } ?: AppSettings.DEFAULT_GEMINI_MODEL,
            geminiFallbackModels = p[keyGeminiFallbacks]?.takeIf { it.isNotBlank() }
                ?: AppSettings.DEFAULT_GEMINI_FALLBACK_MODELS,
            profileJson = p[keyProfileJson]?.takeIf { it.isNotBlank() } ?: AppSettings.DEFAULT_PROFILE_JSON,
            resumeText = p[keyResumeText].orEmpty(),
            resumeFileName = p[keyResumeFileName].orEmpty(),
            resumeFileMime = p[keyResumeFileMime].orEmpty(),
            resumeLocalPath = p[keyResumeLocalPath].orEmpty(),
            coverLetterTemplateJson = p[keyCoverLetterTemplateJson].orEmpty(),
            preferences = prefs
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[keyTheme] = mode.name }
    }

    suspend fun setSyncMode(mode: SyncMode) {
        context.settingsDataStore.edit { it[keySyncMode] = mode.name }
    }

    suspend fun setSyncIntervalHours(hours: Int) {
        context.settingsDataStore.edit { it[keySyncIntervalHours] = hours.coerceIn(1, 48) }
    }

    suspend fun consumeNextAutoSyncSlot(slotCount: Int = 4): Int {
        var current = 1
        context.settingsDataStore.edit { prefs ->
            current = (prefs[keyNextAutoSlot] ?: 1).coerceIn(1, slotCount)
            val next = if (current >= slotCount) 1 else current + 1
            prefs[keyNextAutoSlot] = next
        }
        return current
    }

    suspend fun recordSyncCompleted(slot: Int?, timeMs: Long = System.currentTimeMillis()) {
        context.settingsDataStore.edit { prefs ->
            prefs[keyLastSyncTimeMs] = timeMs
            prefs[keyLastSyncSlot] = (slot ?: 0).coerceIn(0, 4)
        }
    }

    suspend fun setNextAutoSyncTimeMs(timeMs: Long) {
        context.settingsDataStore.edit { prefs ->
            prefs[keyNextAutoSyncTimeMs] = timeMs.coerceAtLeast(0L)
        }
    }

    suspend fun saveGeminiModels(primary: String, fallbacks: String) {
        context.settingsDataStore.edit {
            it[keyGeminiModel] = primary.trim()
            it[keyGeminiFallbacks] = fallbacks.trim()
        }
    }

    suspend fun saveProfileJson(json: String) {
        context.settingsDataStore.edit { it[keyProfileJson] = json.trim() }
    }

    suspend fun saveResumeText(text: String) {
        context.settingsDataStore.edit { it[keyResumeText] = text.trim() }
    }

    suspend fun saveResumeFile(fileName: String, mimeType: String, localPath: String, text: String) {
        context.settingsDataStore.edit {
            it[keyResumeFileName] = fileName.trim()
            it[keyResumeFileMime] = mimeType.trim()
            it[keyResumeLocalPath] = localPath.trim()
            it[keyResumeText] = text.trim()
        }
    }

    suspend fun saveCoverLetterTemplateJson(rawJson: String) {
        context.settingsDataStore.edit { it[keyCoverLetterTemplateJson] = rawJson.trim() }
    }

    suspend fun savePreferences(prefs: JobPreferences) {
        context.settingsDataStore.edit { it[keyPrefsJson] = gson.toJson(prefs) }
    }
}
