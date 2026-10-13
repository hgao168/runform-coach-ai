package com.runformcoach.runformcoachai

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import java.util.Locale

enum class AppLanguage(
    val preferenceValue: String?,
) {
    SYSTEM(null),
    ENGLISH("en"),
    SIMPLIFIED_CHINESE("zh-CN"),
}

object AppLanguageManager {
    private const val PREFERENCES = "app_language_preferences"
    private const val LANGUAGE_KEY = "language"

    fun selected(context: Context): AppLanguage {
        val stored =
            context
                .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .getString(LANGUAGE_KEY, null)
        return when (stored) {
            AppLanguage.ENGLISH.preferenceValue -> AppLanguage.ENGLISH
            AppLanguage.SIMPLIFIED_CHINESE.preferenceValue -> AppLanguage.SIMPLIFIED_CHINESE
            else -> AppLanguage.SYSTEM
        }
    }

    fun set(
        context: Context,
        language: AppLanguage,
    ) {
        context
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .apply {
                if (language.preferenceValue == null) {
                    remove(LANGUAGE_KEY)
                } else {
                    putString(LANGUAGE_KEY, language.preferenceValue)
                }
            }.apply()
    }

    fun setAndRecreate(
        context: Context,
        language: AppLanguage,
    ) {
        set(context, language)
        context.findActivity()?.recreate()
    }

    fun effectiveLanguageCode(context: Context): String =
        when (selected(context)) {
            AppLanguage.ENGLISH -> "en"
            AppLanguage.SIMPLIFIED_CHINESE -> "zh"
            AppLanguage.SYSTEM -> if (deviceLocale(context).language == "zh") "zh" else "en"
        }

    fun wrap(context: Context): Context {
        val language = selected(context)
        if (language == AppLanguage.SYSTEM) return context
        val locale = Locale.forLanguageTag(requireNotNull(language.preferenceValue))
        val configuration =
            Configuration(context.resources.configuration).apply {
                setLocale(locale)
                setLayoutDirection(locale)
            }
        return context.createConfigurationContext(configuration)
    }

    private fun deviceLocale(context: Context): Locale =
        runCatching {
            context.resources.configuration.locales[0]
        }.getOrDefault(Locale.getDefault())

    private tailrec fun Context.findActivity(): Activity? =
        when (this) {
            is Activity -> this
            is ContextWrapper -> baseContext.findActivity()
            else -> null
        }
}
