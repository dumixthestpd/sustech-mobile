package edu.sustech.mobile

import android.app.Activity
import android.app.Instrumentation
import android.content.ComponentName
import android.content.pm.ShortcutManager
import android.os.Bundle
import android.os.SystemClock
import androidx.appcompat.app.AppCompatActivity
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.ui.*
import edu.sustech.mobile.ui.bb.BbDeadlinesFragment
import edu.sustech.mobile.ui.ecard.EcardFragment
import edu.sustech.mobile.ui.tis.TisFragment
import edu.sustech.mobile.ui.transit.TransitFragment

/** Validates the platform registry and launches its actual published intents. Campus reads only. */
class LauncherShortcutCheck(private val instrument: Instrumentation) {
    fun run() {
        val context = instrument.targetContext
        val result = Bundle()
        val opened = mutableListOf<AppCompatActivity>()
        try {
            val published = context.getSystemService(ShortcutManager::class.java).manifestShortcuts
            check(published.map { it.id }.toSet() == LauncherShortcuts.destinations.map { it.id }.toSet()) {
                "Launcher shortcuts were not published by the installed manifest"
            }
            check(LauncherShortcuts.resolve("https://example.invalid") == null)
            check(LauncherShortcuts.resolve(null) == null)
            check(Credentials.configured) { "Live destination checks need the existing account; never alter credentials" }
            for (shortcut in published) {
                val destination = requireNotNull(LauncherShortcuts.resolve(shortcut.id))
                check(shortcut.isEnabled && shortcut.isDeclaredInManifest)
                check(shortcut.activity == ComponentName(context, LoginActivity::class.java))
                check(shortcut.shortLabel.toString() == context.getString(destination.label))
                val entry = requireNotNull(shortcut.intent)
                check(entry.component == ComponentName(context, ShortcutActivity::class.java))
                check(entry.getStringExtra(LauncherShortcuts.EXTRA_DESTINATION) == destination.id)
                val loggedOut = LauncherShortcuts.route(context, destination, false)
                if (destination.requiresAccount) {
                    check(loggedOut.component == ComponentName(context, LoginActivity::class.java))
                    check(loggedOut.getStringExtra(LauncherShortcuts.EXTRA_DESTINATION) == destination.id)
                } else check(loggedOut.component == ComponentName(context, ServiceActivity::class.java))
                val monitor = instrument.addMonitor(ServiceActivity::class.java.name, null, false)
                try {
                    instrument.runOnMainSync { context.startActivity(entry.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    val host = monitor.waitForActivityWithTimeout(10000) as? AppCompatActivity
                        ?: error("Published shortcut ${destination.id} did not open a service")
                    opened.add(host)
                    instrument.waitForIdleSync()
                    val end = SystemClock.uptimeMillis() + 10000
                    var correct = false
                    while (!correct && SystemClock.uptimeMillis() < end) {
                        instrument.runOnMainSync {
                            val page = host.supportFragmentManager.findFragmentById(R.id.service_container)
                            correct = when (destination.id) {
                                "ecard" -> page is EcardFragment
                                "bb_deadlines" -> page is BbDeadlinesFragment
                                "transit" -> page is TransitFragment
                                "timetable" -> page is TisFragment
                                else -> false
                            }
                        }
                        if (!correct) SystemClock.sleep(100)
                    }
                    check(correct) { "Wrong destination for ${destination.id}" }
                    check(host.intent.getStringExtra(ServiceActivity.EXTRA_SERVICE) == destination.service)
                    instrument.runOnMainSync { host.finish() }
                    opened.remove(host)
                    instrument.waitForIdleSync()
                } finally { instrument.removeMonitor(monitor) }
            }
            result.putString("stream", "PASS: four installed manifest shortcuts, correct localized labels and launcher activity, actual published intents open all four native destinations, allowlisted IDs only, logged-out login continuation and guest bus routing.")
        } catch (error: Throwable) { result.putString("stream", "FAIL: ${error.stackTraceToString()}") }
        finally { instrument.runOnMainSync { opened.forEach { it.finish() } } }
        instrument.finish(if (result.getString("stream")!!.startsWith("PASS")) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }
}
