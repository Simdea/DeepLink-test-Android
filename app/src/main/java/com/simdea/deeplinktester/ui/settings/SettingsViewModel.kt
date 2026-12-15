package com.simdea.deeplinktester.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.simdea.deeplinktester.data.preferences.ThemeOption
import com.simdea.deeplinktester.data.preferences.UserPreferencesRepository
import com.simdea.deeplinktester.di.AppContainer
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val userPreferencesRepository: UserPreferencesRepository
) : ViewModel() {

    val themeOptionFlow = userPreferencesRepository.themeOptionFlow
    val cloudSyncEnabledFlow = userPreferencesRepository.cloudSyncEnabledFlow
    val syncEnvironmentSecretsFlow = userPreferencesRepository.syncEnvironmentSecretsFlow

    fun updateThemeOption(themeOption: ThemeOption) {
        viewModelScope.launch {
            userPreferencesRepository.updateThemeOption(themeOption)
        }
    }

    fun updateCloudSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            userPreferencesRepository.setCloudSyncEnabled(enabled)
        }
    }

    fun updateSyncEnvironmentSecrets(includeSecrets: Boolean) {
        viewModelScope.launch {
            userPreferencesRepository.setSyncEnvironmentSecrets(includeSecrets)
        }
    }

    companion object {
        fun provideFactory(
            appContainer: AppContainer,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SettingsViewModel(appContainer.userPreferencesRepository) as T
            }
        }
    }
}
