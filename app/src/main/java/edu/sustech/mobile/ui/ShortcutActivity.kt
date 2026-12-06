package edu.sustech.mobile.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import edu.sustech.mobile.core.App

/** Launcher-facing router: only known read-only service destinations can be selected. */
class ShortcutActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.init(applicationContext)
        val destination = LauncherShortcuts.resolve(intent.getStringExtra(LauncherShortcuts.EXTRA_DESTINATION))
        if (destination != null) startActivity(LauncherShortcuts.route(this, destination))
        finish()
    }
}
