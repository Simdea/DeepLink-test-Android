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

    fun install(context: Context) {
        ensureInstalled(context)
    }

    fun ensureInstalled(context: Context) {
        if (initialized.get()) return
        runCatching {
            val appContext = context.applicationContext
            val firebaseApp = FirebaseApp.getApps(appContext).firstOrNull()
                ?: FirebaseApp.initializeApp(appContext)
                ?: return@runCatching
            if (initialized.compareAndSet(false, true)) {
                FirebaseAppCheck.getInstance(firebaseApp).installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
            }
        }
    }
}
