package dev.caraalink.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

/**
 * In-app language override. Kept outside Android 13's per-app LocaleManager so it
 * behaves the same on every supported Android version (minSdk 29) and doesn't
 * depend on the system settings screen. Every Activity/Application wraps its
 * base context via [wrap], so persisting the choice is enough for the next
 * launch; changing it recreates the current Activity.
 */
object AppLocale {

    const val SYSTEM = "system"

    /** Supported tags, in the order the settings dialog shows them. */
    val choices = listOf(SYSTEM, "ru", "en", "ar")

    private fun prefs(context: Context) =
        context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)

    fun language(context: Context): String =
        prefs(context).getString("app_language", SYSTEM) ?: SYSTEM

    fun setLanguage(context: Context, tag: String) {
        prefs(context).edit().putString("app_language", tag).apply()
        applyToProcess(context, tag)
    }

    /** Wraps [base] with the saved app locale, or returns it untouched for SYSTEM. */
    fun wrap(base: Context): Context {
        val tag = language(base)
        if (tag == SYSTEM) return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    /** Updates resources of the running process so notifications/services see the new language too. */
    private fun applyToProcess(context: Context, tag: String) {
        val locales = if (tag == SYSTEM) {
            Resources.getSystem().configuration.locales
        } else {
            LocaleList(Locale.forLanguageTag(tag))
        }
        val primary = if (locales.isEmpty) Locale.getDefault() else locales[0]
        Locale.setDefault(primary)
        listOf(context.resources, context.applicationContext?.resources)
            .filterNotNull()
            .distinct()
            .forEach { res ->
                val config = Configuration(res.configuration)
                config.setLocales(locales)
                config.setLayoutDirection(primary)
                @Suppress("DEPRECATION")
                res.updateConfiguration(config, res.displayMetrics)
            }
    }
}

/** Finds the Activity hosting a Compose [Context], if any. */
fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
