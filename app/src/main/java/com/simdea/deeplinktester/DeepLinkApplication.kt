package com.simdea.deeplinktester

import android.app.Application
import com.simdea.deeplinktester.ai.AppCheckProviderInstaller
import com.simdea.deeplinktester.di.AppContainer
import com.simdea.deeplinktester.di.DefaultAppContainer

class DeepLinkApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        runCatching { AppCheckProviderInstaller.install(this) }
        container = DefaultAppContainer(this)
    }
}
