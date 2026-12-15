package com.simdea.deeplinktester.ai

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Debug-only Firebase App Check installer using [DebugAppCheckProviderFactory].
 */
object AppCheckProviderInstaller {
    private val initialized = AtomicBoolean(false)

    fun ensureInstalled(context: Context) {
        if (initialized.compareAndSet(false, true)) {
            val appContext = context.applicationContext
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                FirebaseApp.initializeApp(appContext)
            }
            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
        }
    }
}
