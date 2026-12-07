package com.instinctappsv8.koshari.settings

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

// Path-filter proof for the motion lane: the app locale decides LTR or RTL.

/**
 * The app's own language, independent of the phone's (F-124).
 *
 * Two mechanisms, because Android has two. From API 33 the system owns per-app languages and the
 * platform recreates the activity itself. Below 33 there is no such service, so the saved choice is
 * applied to the resources in attachBaseContext, and the activity recreates when the choice
 * changes. The saved value is the same either way, so an upgrade from 32 to 33 keeps the choice.
 */
object SettingsLocales {

    /** Wraps the base context in the saved language. A no-op above API 32, where the system does it. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = PrefsSettingsStore.savedLanguage(base).tag ?: return base
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    /** Hands the choice to the platform. Below API 33 the caller recreates the activity itself. */
    fun apply(context: Context, choice: LanguageChoice) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val manager = context.getSystemService(LocaleManager::class.java) ?: return
        manager.applicationLocales = choice.tag
            ?.let { LocaleList.forLanguageTags(it) }
            ?: LocaleList.getEmptyLocaleList()
    }

    /** True when changing the language needs the activity recreated by us rather than by the system. */
    fun needsManualRecreate(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
}
