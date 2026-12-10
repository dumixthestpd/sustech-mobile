package edu.sustech.mobile.core

import android.app.Application

/** Restore appearance before any activity, including share and widget entry points. */
class SustechApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ThemePreferences.apply(this)
    }
}
