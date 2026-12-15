package com.simdea.deeplinktester.platform

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import com.simdea.deeplinktester.core.model.ExtraType
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.model.IntentFlag
import com.simdea.deeplinktester.core.validation.UriValidationResult
import com.simdea.deeplinktester.core.validation.UriValidator
import com.simdea.deeplinktester.data.Deeplink

sealed interface LaunchResult {
    data class Success(
        val resolvedPackage: String?,
        val resolvedActivity: String?
    ) : LaunchResult

    data class NoMatchingHandler(val uri: String) : LaunchResult
    data class SecurityBlocked(val message: String) : LaunchResult
    data class InvalidInput(val reason: String) : LaunchResult
}

data class HandlerInfo(
    val packageName: String,
    val activityName: String,
    val label: String
)

data class HandlerPreviewResult(
    val handlers: List<HandlerInfo>,
    val visibilityNote: String? = null
)

/**
 * Centralized Intent builder, launcher, and Play-Policy-safe handler inspector.
 */
class IntentLauncher(private val context: Context) {

    fun launch(deeplink: Deeplink): LaunchResult {
        val config = IntentConfig.fromJsonOrNull(deeplink.intentConfigJson) ?: IntentConfig()
        return launch(deeplink.deeplink, config)
    }

    fun launch(resolvedUri: String, config: IntentConfig = IntentConfig()): LaunchResult {
        val intent = buildIntent(resolvedUri, config).getOrElse { error ->
            return LaunchResult.InvalidInput(error.message ?: "Invalid intent configuration")
        }

        val launchIntent = Intent(intent).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        val resolvedComponent = runCatching {
            launchIntent.resolveActivity(context.packageManager)
        }.getOrNull() ?: launchIntent.component

        return try {
            context.startActivity(launchIntent)
            LaunchResult.Success(
                resolvedPackage = resolvedComponent?.packageName
                    ?: config.targetPackage?.trim()?.takeIf { it.isNotEmpty() },
                resolvedActivity = resolvedComponent?.flattenToShortString()
                    ?: config.targetComponent?.trim()?.takeIf { it.isNotEmpty() }
            )
        } catch (_: ActivityNotFoundException) {
            LaunchResult.NoMatchingHandler(resolvedUri)
        } catch (e: SecurityException) {
            LaunchResult.SecurityBlocked(
                e.message ?: "Target component is not exported or requires permission"
            )
        } catch (e: IllegalArgumentException) {
            LaunchResult.InvalidInput(e.message ?: "Invalid intent parameters")
        }
    }

    fun buildIntent(resolvedUri: String, config: IntentConfig = IntentConfig()): Result<Intent> =
        runCatching {
            val cleanUri = resolvedUri.trim()
            val cleanComponent = config.targetComponent?.trim()?.takeIf { it.isNotEmpty() }
            require(cleanUri.isNotEmpty() || cleanComponent != null) {
                "URI or target component is required"
            }

            if (cleanUri.isNotEmpty()) {
                val validation = UriValidator.validate(cleanUri)
                if (validation is UriValidationResult.Invalid) {
                    throw IllegalArgumentException(validation.reason)
                }
            }

            val parsedUri = if (cleanUri.isNotEmpty()) Uri.parse(cleanUri) else null
            val mimeType = config.mimeType?.trim()?.takeIf { it.isNotEmpty() }

            val intent = Intent(config.action.trim().ifEmpty { Intent.ACTION_VIEW })

            when {
                parsedUri != null && mimeType != null -> intent.setDataAndType(parsedUri, mimeType)
                parsedUri != null -> intent.data = parsedUri
                mimeType != null -> intent.type = mimeType
            }

            for (category in config.categories) {
                val cleanCat = category.trim()
                if (cleanCat.isNotEmpty()) {
                    intent.addCategory(cleanCat)
                }
            }

            val cleanPackage = config.targetPackage?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanPackage != null) {
                intent.setPackage(cleanPackage)
            }

            if (cleanComponent != null) {
                val componentName = ComponentName.unflattenFromString(cleanComponent)
                    ?: throw IllegalArgumentException(
                        "Invalid component '$cleanComponent' (expected pkg/.Activity)"
                    )
                intent.component = componentName
            }

            val flagsMask = IntentFlag.toMask(config.flags)
            if (flagsMask != 0) {
                intent.addFlags(flagsMask)
            }

            for (extra in config.extras) {
                val key = extra.key.trim()
                if (key.isEmpty()) continue
                when (extra.type) {
                    ExtraType.STRING -> intent.putExtra(key, extra.value)
                    ExtraType.INT -> {
                        val parsed = extra.value.trim().toIntOrNull()
                            ?: throw IllegalArgumentException("Extra '$key' must be a valid Int")
                        intent.putExtra(key, parsed)
                    }
                    ExtraType.LONG -> {
                        val parsed = extra.value.trim().toLongOrNull()
                            ?: throw IllegalArgumentException("Extra '$key' must be a valid Long")
                        intent.putExtra(key, parsed)
                    }
                    ExtraType.BOOLEAN -> {
                        val parsed = parseBooleanStrict(extra.value)
                            ?: throw IllegalArgumentException("Extra '$key' must be true or false")
                        intent.putExtra(key, parsed)
                    }
                    ExtraType.FLOAT -> {
                        val parsed = extra.value.trim().toFloatOrNull()
                            ?: throw IllegalArgumentException("Extra '$key' must be a valid Float")
                        intent.putExtra(key, parsed)
                    }
                    ExtraType.URI -> {
                        intent.putExtra(key, Uri.parse(extra.value.trim()))
                    }
                }
            }

            intent
        }

    fun previewHandlers(
        resolvedUri: String,
        config: IntentConfig = IntentConfig()
    ): HandlerPreviewResult {
        val intent = buildIntent(resolvedUri, config).getOrElse { error ->
            return HandlerPreviewResult(
                handlers = emptyList(),
                visibilityNote = error.message ?: "Enter a valid URI or component to inspect handlers."
            )
        }

        val pm = context.packageManager
        val resolveInfos: List<ResolveInfo> = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        }.getOrDefault(emptyList())

        val handlers = resolveInfos.mapNotNull { info ->
            val activityInfo = info.activityInfo ?: return@mapNotNull null
            val label = runCatching { info.loadLabel(pm).toString() }
                .getOrDefault(activityInfo.packageName)
            HandlerInfo(
                packageName = activityInfo.packageName,
                activityName = activityInfo.name,
                label = label
            )
        }

        val scheme = intent.data?.scheme?.lowercase()
        val isWebScheme = scheme == "http" || scheme == "https"
        val note = when {
            handlers.isNotEmpty() -> null
            !isWebScheme && config.targetPackage.isNullOrBlank() && config.targetComponent.isNullOrBlank() ->
                "No visible handlers. Android 11+ package visibility hides custom-scheme apps without QUERY_ALL_PACKAGES — tap Launch to test directly."
            else ->
                "No visible matching handler found for this Intent."
        }

        return HandlerPreviewResult(handlers = handlers, visibilityNote = note)
    }

    private fun parseBooleanStrict(raw: String): Boolean? {
        return when (raw.trim().lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
    }
}
