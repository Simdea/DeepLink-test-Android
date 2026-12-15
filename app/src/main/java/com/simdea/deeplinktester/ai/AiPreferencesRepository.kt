package com.simdea.deeplinktester.ai

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class ByokProviderType(
    val displayName: String,
    val defaultModel: String,
    val defaultBaseUrl: String
) {
    GEMINI(
        displayName = "Google Gemini (AI Studio)",
        defaultModel = "gemini-2.5-flash",
        defaultBaseUrl = "https://generativelanguage.googleapis.com"
    ),
    OPENAI_COMPATIBLE(
        displayName = "OpenAI-Compatible",
        defaultModel = "gpt-4o-mini",
        defaultBaseUrl = "https://api.openai.com/v1"
    )
}

data class AiPreferences(
    val preferOnDeviceWhenOffline: Boolean = true,
    val hasAcceptedCloudDisclosure: Boolean = false,
    val byokProviderType: ByokProviderType = ByokProviderType.GEMINI,
    val byokModelName: String = ByokProviderType.GEMINI.defaultModel,
    val byokBaseUrl: String = ByokProviderType.GEMINI.defaultBaseUrl
)

interface AiPreferencesStore {
    val preferencesFlow: Flow<AiPreferences>
    suspend fun getPreferences(): AiPreferences
    suspend fun setPreferOnDeviceWhenOffline(enabled: Boolean)
    suspend fun setHasAcceptedCloudDisclosure(accepted: Boolean)
    suspend fun updateByokConfig(
        providerType: ByokProviderType,
        modelName: String,
        baseUrl: String
    )
}

private val Context.aiPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(name = "ai_preferences")

class AiPreferencesRepository(
    private val context: Context
) : AiPreferencesStore {

    private object Keys {
        val PREFER_ON_DEVICE_OFFLINE = booleanPreferencesKey("prefer_on_device_offline")
        val CLOUD_DISCLOSURE_ACCEPTED = booleanPreferencesKey("cloud_disclosure_accepted")
        val BYOK_PROVIDER_TYPE = stringPreferencesKey("byok_provider_type")
        val BYOK_MODEL_NAME = stringPreferencesKey("byok_model_name")
        val BYOK_BASE_URL = stringPreferencesKey("byok_base_url")
    }

    override val preferencesFlow: Flow<AiPreferences> = context.aiPreferencesDataStore.data.map { prefs ->
        val providerType = prefs[Keys.BYOK_PROVIDER_TYPE]
            ?.let { raw -> ByokProviderType.entries.firstOrNull { it.name == raw } }
            ?: ByokProviderType.GEMINI
        AiPreferences(
            preferOnDeviceWhenOffline = prefs[Keys.PREFER_ON_DEVICE_OFFLINE] ?: true,
            hasAcceptedCloudDisclosure = prefs[Keys.CLOUD_DISCLOSURE_ACCEPTED] ?: false,
            byokProviderType = providerType,
            byokModelName = prefs[Keys.BYOK_MODEL_NAME]?.takeIf { it.isNotBlank() }
                ?: providerType.defaultModel,
            byokBaseUrl = prefs[Keys.BYOK_BASE_URL]?.takeIf { it.isNotBlank() }
                ?: providerType.defaultBaseUrl
        )
    }

    override suspend fun getPreferences(): AiPreferences = preferencesFlow.first()

    override suspend fun setPreferOnDeviceWhenOffline(enabled: Boolean) {
        context.aiPreferencesDataStore.edit { prefs ->
            prefs[Keys.PREFER_ON_DEVICE_OFFLINE] = enabled
        }
    }

    override suspend fun setHasAcceptedCloudDisclosure(accepted: Boolean) {
        context.aiPreferencesDataStore.edit { prefs ->
            prefs[Keys.CLOUD_DISCLOSURE_ACCEPTED] = accepted
        }
    }

    override suspend fun updateByokConfig(
        providerType: ByokProviderType,
        modelName: String,
        baseUrl: String
    ) {
        context.aiPreferencesDataStore.edit { prefs ->
            prefs[Keys.BYOK_PROVIDER_TYPE] = providerType.name
            prefs[Keys.BYOK_MODEL_NAME] = modelName.trim().ifEmpty { providerType.defaultModel }
            prefs[Keys.BYOK_BASE_URL] = baseUrl.trim().ifEmpty { providerType.defaultBaseUrl }
        }
    }
}
