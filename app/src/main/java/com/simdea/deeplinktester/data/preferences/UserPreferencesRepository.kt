package com.simdea.deeplinktester.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeOption {
    LIGHT, DARK, SYSTEM
}

interface ActiveEnvironmentPreferences {
    val activeEnvironmentIdFlow: Flow<Int?>
    suspend fun setActiveEnvironmentId(environmentId: Int?)
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class UserPreferencesRepository(private val context: Context) : ActiveEnvironmentPreferences {

    private object PreferencesKeys {
        val THEME_OPTION = stringPreferencesKey("theme_option")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val ACTIVE_ENVIRONMENT_ID = intPreferencesKey("active_environment_id")
        val CLOUD_SYNC_ENABLED = booleanPreferencesKey("cloud_sync_enabled")
        val SYNC_ENVIRONMENT_SECRETS = booleanPreferencesKey("sync_environment_secrets")
    }

    val themeOptionFlow: Flow<ThemeOption> = context.dataStore.data
        .map { preferences ->
            ThemeOption.valueOf(
                preferences[PreferencesKeys.THEME_OPTION] ?: ThemeOption.SYSTEM.name
            )
        }

    val onboardingCompletedFlow: Flow<Boolean> = context.dataStore.data
        .map { preferences ->
            preferences[PreferencesKeys.ONBOARDING_COMPLETED] ?: false
        }

    override val activeEnvironmentIdFlow: Flow<Int?> = context.dataStore.data
        .map { preferences ->
            preferences[PreferencesKeys.ACTIVE_ENVIRONMENT_ID]
        }

    val cloudSyncEnabledFlow: Flow<Boolean> = context.dataStore.data
        .map { preferences ->
            preferences[PreferencesKeys.CLOUD_SYNC_ENABLED] ?: false
        }

    val syncEnvironmentSecretsFlow: Flow<Boolean> = context.dataStore.data
        .map { preferences ->
            preferences[PreferencesKeys.SYNC_ENVIRONMENT_SECRETS] ?: false
        }

    suspend fun updateThemeOption(themeOption: ThemeOption) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.THEME_OPTION] = themeOption.name
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.ONBOARDING_COMPLETED] = completed
        }
    }

    suspend fun setCloudSyncEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.CLOUD_SYNC_ENABLED] = enabled
        }
    }

    suspend fun setSyncEnvironmentSecrets(includeSecrets: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SYNC_ENVIRONMENT_SECRETS] = includeSecrets
        }
    }

    override suspend fun setActiveEnvironmentId(environmentId: Int?) {
        context.dataStore.edit { preferences ->
            if (environmentId == null) {
                preferences.remove(PreferencesKeys.ACTIVE_ENVIRONMENT_ID)
            } else {
                preferences[PreferencesKeys.ACTIVE_ENVIRONMENT_ID] = environmentId
            }
        }
    }
}
