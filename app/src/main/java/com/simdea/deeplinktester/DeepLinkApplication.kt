package com.simdea.deeplinktester

import android.app.Application
import com.simdea.deeplinktester.di.AppContainer
import com.simdea.deeplinktester.di.DefaultAppContainer

class DeepLinkApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(this)
    }
}
