package com.simdea.deeplinktester.di

import android.content.Context
import com.simdea.deeplinktester.core.serialization.CollectionBundleCodec
import com.simdea.deeplinktester.data.AppDatabase
import com.simdea.deeplinktester.data.DeeplinkDao
import com.simdea.deeplinktester.data.preferences.UserPreferencesRepository
import com.simdea.deeplinktester.platform.IntentLauncher

interface AppContainer {
    val database: AppDatabase
    val deeplinkDao: DeeplinkDao
    val userPreferencesRepository: UserPreferencesRepository
    val collectionBundleCodec: CollectionBundleCodec
    val intentLauncher: IntentLauncher
}

class DefaultAppContainer(context: Context) : AppContainer {
    private val appContext = context.applicationContext

    override val database: AppDatabase by lazy {
        AppDatabase.getDatabase(appContext)
    }

    override val deeplinkDao: DeeplinkDao by lazy {
        database.deeplinkDao()
    }

    override val userPreferencesRepository: UserPreferencesRepository by lazy {
        UserPreferencesRepository(appContext)
    }

    override val collectionBundleCodec: CollectionBundleCodec by lazy {
        CollectionBundleCodec()
    }

    override val intentLauncher: IntentLauncher by lazy {
        IntentLauncher(appContext)
    }
}
