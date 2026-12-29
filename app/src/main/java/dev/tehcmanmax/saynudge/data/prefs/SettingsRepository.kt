package dev.tehcmanmax.saynudge.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.AppThemePreset
import dev.tehcmanmax.saynudge.domain.AutoStopSilence
import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.ReminderSortOrder
import dev.tehcmanmax.saynudge.domain.WidgetSizePreset
import dev.tehcmanmax.saynudge.network.OfflineModeGate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.saynudgeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "saynudge_settings"
)

interface ReminderSettingsProvider {
    suspend fun currentSettings(): AppSettings
}

class SettingsRepository internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val offlineModeGate: OfflineModeGate
) : ReminderSettingsProvider {
    constructor(
        context: Context,
        offlineModeGate: OfflineModeGate
    ) : this(context.applicationContext.saynudgeDataStore, offlineModeGate)

    private object Keys {
        val OFFLINE_MODE = booleanPreferencesKey("offline_mode")
        val THEME_PRESET = stringPreferencesKey("theme_preset")
        val WIDGET_SIZE_PRESET = stringPreferencesKey("widget_size_preset")
        val RESET_HOUR = intPreferencesKey("reset_hour")
        val RESET_MINUTE = intPreferencesKey("reset_minute")
        val AI_PROVIDER = stringPreferencesKey("ai_provider")
        val GROQ_API_KEY = stringPreferencesKey("groq_api_key")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        val GEMINI_MODEL = stringPreferencesKey("gemini_model")
        val CUSTOM_BASE_URL = stringPreferencesKey("custom_base_url")
        val CUSTOM_API_KEY = stringPreferencesKey("custom_api_key")
        val CUSTOM_STT_MODEL = stringPreferencesKey("custom_stt_model")
        val CUSTOM_LLM_MODEL = stringPreferencesKey("custom_llm_model")
        val OFFLINE_VOSK_MODEL = stringPreferencesKey("offline_vosk_model")
        val CALENDAR_SYNC_ENABLED = booleanPreferencesKey("calendar_sync_enabled")
        val USE_PARAKEETYPE = booleanPreferencesKey("use_parakeetype")
        val SELECTED_CALENDAR_ID = longPreferencesKey("selected_calendar_id")
        val SELECTED_CALENDAR_NAME = stringPreferencesKey("selected_calendar_name")
        val SELECTED_CALENDAR_ACCOUNT = stringPreferencesKey("selected_calendar_account")
        val REMINDER_SORT_ORDER = stringPreferencesKey("reminder_sort_order")
        val LAST_SEEN_RELEASE_NOTES = intPreferencesKey("last_seen_release_notes_version_code")
        val AUTO_STOP_ON_SILENCE = booleanPreferencesKey("auto_stop_on_silence")
        val AUTO_STOP_SILENCE_MS = longPreferencesKey("auto_stop_silence_ms")
    }

    private val offlineWriteMutex = Mutex()
    private val offlineGateLock = Any()
    private var offlineGateHydrated = false

    val settingsFlow: Flow<AppSettings> = dataStore.data.map { prefs ->
        val offline = prefs[Keys.OFFLINE_MODE] ?: false
        synchronized(offlineGateLock) {
            if (!offlineGateHydrated) {
                offlineGateHydrated = true
                offlineModeGate.setOffline(offline)
            }
        }
        AppSettings(
            offlineMode = offline,
            themePreset = prefs[Keys.THEME_PRESET]
                ?.let { runCatching { AppThemePreset.valueOf(it) }.getOrNull() }
                ?: AppThemePreset.AMETHYST,
            widgetSizePreset = prefs[Keys.WIDGET_SIZE_PRESET]
                ?.let { runCatching { WidgetSizePreset.valueOf(it) }.getOrNull() }
                ?: WidgetSizePreset.NORMAL,
            resetHour = (prefs[Keys.RESET_HOUR] ?: ReminderLifecyclePolicy.RESET_HOUR).coerceIn(0, 23),
            resetMinute = (prefs[Keys.RESET_MINUTE] ?: ReminderLifecyclePolicy.RESET_MINUTE).coerceIn(0, 59),
            aiProvider = AiProviderType.resolveStored(
                storedName = prefs[Keys.AI_PROVIDER],
                hasGroqKey = !prefs[Keys.GROQ_API_KEY].isNullOrBlank()
            ),
            groqApiKey = prefs[Keys.GROQ_API_KEY] ?: "",
            geminiApiKey = prefs[Keys.GEMINI_API_KEY] ?: "",
            geminiModel = prefs[Keys.GEMINI_MODEL] ?: "",
            customBaseUrl = prefs[Keys.CUSTOM_BASE_URL] ?: "",
            customApiKey = prefs[Keys.CUSTOM_API_KEY] ?: "",
            customSttModel = prefs[Keys.CUSTOM_STT_MODEL] ?: "whisper-1",
            customLlmModel = prefs[Keys.CUSTOM_LLM_MODEL] ?: "llama3.2",
            offlineVoskModelId = prefs[Keys.OFFLINE_VOSK_MODEL] ?: OfflineModelOption.MOONSHINE_V2_TINY_EN.id,
            calendarSyncEnabled = prefs[Keys.CALENDAR_SYNC_ENABLED] ?: false,
            useParakeetype = prefs[Keys.USE_PARAKEETYPE] ?: false,
            selectedCalendarId = prefs[Keys.SELECTED_CALENDAR_ID],
            selectedCalendarName = prefs[Keys.SELECTED_CALENDAR_NAME] ?: "",
            selectedCalendarAccount = prefs[Keys.SELECTED_CALENDAR_ACCOUNT] ?: "",
            reminderSortOrder = ReminderSortOrder.fromNameOrDefault(prefs[Keys.REMINDER_SORT_ORDER]),
            autoStopOnSilence = prefs[Keys.AUTO_STOP_ON_SILENCE] ?: false,
            autoStopSilenceMs = AutoStopSilence.sanitize(prefs[Keys.AUTO_STOP_SILENCE_MS]),
        )
    }

    override suspend fun currentSettings(): AppSettings = settingsFlow.first()

    suspend fun lastSeenReleaseNotesVersionCode(): Int? = dataStore.data.first()[Keys.LAST_SEEN_RELEASE_NOTES]

    suspend fun setLastSeenReleaseNotesVersionCode(versionCode: Int) {
        dataStore.edit { it[Keys.LAST_SEEN_RELEASE_NOTES] = versionCode }
    }

    suspend fun setOfflineMode(enabled: Boolean) {
        offlineWriteMutex.withLock {
            if (enabled) {
                // Fail closed immediately so no outbound request slips through while saving.
                synchronized(offlineGateLock) {
                    offlineGateHydrated = true
                    offlineModeGate.setOffline(true)
                }
                dataStore.edit { it[Keys.OFFLINE_MODE] = true }
            } else {
                // Only open the gate after disabling offline mode persists cleanly.
                dataStore.edit { it[Keys.OFFLINE_MODE] = false }
                synchronized(offlineGateLock) {
                    offlineGateHydrated = true
                    offlineModeGate.setOffline(false)
                }
            }
        }
    }

    suspend fun setThemePreset(preset: AppThemePreset) {
        dataStore.edit { it[Keys.THEME_PRESET] = preset.name }
    }

    suspend fun setReminderSortOrder(order: ReminderSortOrder) {
        dataStore.edit { it[Keys.REMINDER_SORT_ORDER] = order.name }
    }

    suspend fun setResetTime(hour: Int, minute: Int) {
        dataStore.edit {
            it[Keys.RESET_HOUR] = hour.coerceIn(0, 23)
            it[Keys.RESET_MINUTE] = minute.coerceIn(0, 59)
        }
    }

    suspend fun setAiProvider(provider: AiProviderType) {
        dataStore.edit { it[Keys.AI_PROVIDER] = provider.name }
    }

    suspend fun setGroqApiKey(apiKey: String) {
        dataStore.edit { it[Keys.GROQ_API_KEY] = apiKey.trim() }
    }

    suspend fun setGeminiConfig(apiKey: String, modelOverride: String) {
        dataStore.edit {
            it[Keys.GEMINI_API_KEY] = apiKey.trim()
            it[Keys.GEMINI_MODEL] = modelOverride.trim()
        }
    }

    suspend fun setCustomEndpoint(baseUrl: String, apiKey: String, sttModel: String, llmModel: String) {
        dataStore.edit {
            it[Keys.CUSTOM_BASE_URL] = baseUrl.trim().trimEnd('/')
            it[Keys.CUSTOM_API_KEY] = apiKey.trim()
            it[Keys.CUSTOM_STT_MODEL] = sttModel.trim().ifEmpty { "whisper-1" }
            it[Keys.CUSTOM_LLM_MODEL] = llmModel.trim().ifEmpty { "llama3.2" }
        }
    }

    suspend fun setOfflineVoskModelId(modelId: String) {
        dataStore.edit { it[Keys.OFFLINE_VOSK_MODEL] = modelId }
    }

    suspend fun setUseParakeetype(enabled: Boolean) {
        dataStore.edit { it[Keys.USE_PARAKEETYPE] = enabled }
    }

    suspend fun setAutoStopOnSilence(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_STOP_ON_SILENCE] = enabled }
    }

    suspend fun setAutoStopSilenceMs(ms: Long) {
        dataStore.edit { it[Keys.AUTO_STOP_SILENCE_MS] = AutoStopSilence.sanitize(ms) }
    }

    suspend fun setCalendarSyncEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.CALENDAR_SYNC_ENABLED] = enabled }
    }

    suspend fun setSelectedCalendar(id: Long?, name: String, account: String) {
        dataStore.edit {
            if (id == null) {
                it.remove(Keys.SELECTED_CALENDAR_ID)
            } else {
                it[Keys.SELECTED_CALENDAR_ID] = id
            }
            it[Keys.SELECTED_CALENDAR_NAME] = name
            it[Keys.SELECTED_CALENDAR_ACCOUNT] = account
        }
    }
}
