package edu.sustech.mobile.core

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/** Appearance is independent of credentials, locale, and the home layout. */
object ThemePreferences {
    enum class Mode(val nightMode: Int) {
        SYSTEM(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
        LIGHT(AppCompatDelegate.MODE_NIGHT_NO),
        DARK(AppCompatDelegate.MODE_NIGHT_YES),
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("theme_preferences", Context.MODE_PRIVATE)

    fun read(context: Context): Mode {
        val saved = preferences(context).getString("mode", null)
        return Mode.values().firstOrNull { it.name == saved } ?: Mode.SYSTEM
    }

    fun write(context: Context, mode: Mode) {
        preferences(context).edit().putString("mode", mode.name).apply()
        apply(context)
    }

    fun apply(context: Context) {
        AppCompatDelegate.setDefaultNightMode(read(context).nightMode)
    }
}
