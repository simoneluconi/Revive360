package com.simoneluconi.revive360.settings

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.os.SystemClock
import androidx.core.content.edit
import java.util.Locale

/** The languages the app is translated into; [SYSTEM] follows the phone. */
enum class AppLanguage(val tag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    FRENCH("fr"),
    ITALIAN("it"),
}

/**
 * The app's own language, apart from the phone's. Android 13+ keeps it itself (the per-app language,
 * also in the system's settings for the app, see res/xml/locales_config.xml) and recreates the
 * screens; below that the app keeps it and applies it to each activity and service it starts.
 */
object AppLanguages {
    fun current(context: Context): AppLanguage {
        val tag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales.get(0)?.language
        } else {
            prefs(context).getString(KEY, null)
        }
        return AppLanguage.entries.firstOrNull { it.tag != null && it.tag == tag } ?: AppLanguage.SYSTEM
    }

    /** Switches the app to [language]; the screen comes back in it, on the settings. */
    fun set(activity: Activity, language: AppLanguage) {
        reopenSettingsAt = SystemClock.elapsedRealtime()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // The system recreates the activities in the new language
            activity.getSystemService(LocaleManager::class.java).applicationLocales =
                language.tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
        } else {
            prefs(activity).edit(commit = true) { putString(KEY, language.tag) }
            activity.recreate()
        }
    }

    /** Below Android 13: [base] in the app's language, for attachBaseContext. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = prefs(base).getString(KEY, null) ?: return base
        val config = Configuration(base.resources.configuration).apply { setLocales(LocaleList(Locale.forLanguageTag(tag))) }
        return base.createConfigurationContext(config)
    }

    /**
     * The activity comes back on the home screen (its back stack is not saved): it reopens the
     * settings, where the language was changed, once, and only right after the change (a language
     * the screen already showed recreates nothing).
     */
    fun consumeReopenSettings(): Boolean {
        val at = reopenSettingsAt
        reopenSettingsAt = 0L
        return at > 0L && SystemClock.elapsedRealtime() - at < REOPEN_WINDOW_MS
    }

    @Volatile private var reopenSettingsAt = 0L
    private const val REOPEN_WINDOW_MS = 5_000L

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private const val KEY = "language"
}
