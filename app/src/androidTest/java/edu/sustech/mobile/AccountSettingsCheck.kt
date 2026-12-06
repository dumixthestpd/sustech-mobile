package edu.sustech.mobile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial
import edu.sustech.mobile.ui.*
import edu.sustech.mobile.ui.bb.DeadlineReminderActivity

/** Real category-row clicks, native destinations, back navigation and preserved display settings. */
class AccountSettingsCheck(private val instrument: Instrumentation) {
    private fun ui(block: () -> Unit) {
        var failure: Throwable? = null
        instrument.runOnMainSync { try { block() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    private fun await(check: () -> Boolean) {
        repeat(100) { var ready = false; ui { ready = check() }; if (ready) return; SystemClock.sleep(100) }
        error("Settings navigation did not settle")
    }
    private fun descendants(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    fun run() {
        val context = instrument.targetContext
        val originalHome = HomePreferences.read(context)
        val result = Bundle()
        var host: AppCompatActivity? = null
        var detail: Activity? = null
        try {
            val activity = instrument.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            host = activity
            ui { activity.findViewById<View>(R.id.nav_account).performClick() }
            await { activity.supportFragmentManager.findFragmentById(R.id.container) is AccountFragment }
            val root = activity.supportFragmentManager.findFragmentById(R.id.container)!!.requireView()
            ui {
                val children = descendants(root)
                check(children.count { it is SettingsRow } == 8)
                check(children.none { it is SwitchMaterial || it is EditText }) { "Controls leaked into the settings directory" }
                check(root.findViewById<View>(R.id.btn_forget) == null)
                check(root.findViewById<View>(R.id.account_desktop_widgets) == null)
            }
            val entries = listOf(
                Triple(R.id.settings_appearance, AccountSettingsActivity::class.java, R.id.btn_theme),
                Triple(R.id.settings_home, HomeSettingsActivity::class.java, R.id.home_reorder_list),
                Triple(R.id.settings_desktop, AccountSettingsActivity::class.java, R.id.account_desktop_widgets),
                Triple(R.id.settings_reminders, DeadlineReminderActivity::class.java, R.id.reminder_enabled),
                Triple(R.id.settings_permissions, AccountSettingsActivity::class.java, R.id.btn_location_permission),
                Triple(R.id.settings_about, AccountSettingsActivity::class.java, R.id.account_version),
                Triple(R.id.settings_experimental, AccountSettingsActivity::class.java, R.id.experimental_enabled),
                Triple(R.id.settings_account, AccountSettingsActivity::class.java, R.id.btn_forget),
            )
            for ((row, target, expectedView) in entries) {
                val monitor = instrument.addMonitor(target.name, null, false)
                try {
                    ui { activity.findViewById<View>(row).performClick() }
                    val opened = instrument.waitForMonitorWithTimeout(monitor, 10000) ?: error("Missing settings destination for row $row")
                    detail = opened
                    await { opened.findViewById<View>(expectedView)?.isShown == true }
                    ui {
                        if (row != R.id.settings_account) check(opened.findViewById<View>(R.id.btn_forget) == null)
                        if (row == R.id.settings_appearance) check(opened.findViewById<View>(R.id.btn_language).isShown)
                        if (row == R.id.settings_desktop) {
                            check(opened.findViewById<View>(R.id.account_desktop_shortcuts).isShown)
                            check(opened.findViewById<View>(R.id.account_desktop_manage).isShown)
                        }
                        if (row == R.id.settings_permissions) check(opened.findViewById<View>(R.id.btn_notification_permission).isShown)
                        if (row == R.id.settings_home) check(opened.findViewById<View>(R.id.home_show_submitted).isShown)
                        if (row == R.id.settings_about) check(opened.findViewById<TextView>(R.id.account_version).text.contains(BuildConfig.VERSION_NAME))
                        opened.finish()
                    }
                    detail = null
                    await { activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) }
                    ui { check(activity.supportFragmentManager.findFragmentById(R.id.container) is AccountFragment) }
                } finally { instrument.removeMonitor(monitor) }
            }
            check(HomePreferences.read(context) == originalHome) { "Opening settings changed Home preferences" }
            result.putString("stream", "PASS: eight category destinations open through real Account rows; directory has no loose switches/forms; appearance, Home, desktop, reminders, permissions, experimental, version and sign-in controls remain reachable; back returns to Account and Home preferences remain unchanged.")
        } catch (error: Throwable) { result.putString("stream", "FAIL: ${error.stackTraceToString()}") }
        finally {
            detail?.let { ui { it.finish() } }
            host?.let { ui { it.finish() } }
            HomePreferences.write(context, originalHome)
            context.getSharedPreferences("home_layout", 0).edit().commit()
        }
        instrument.finish(if (result.getString("stream")!!.startsWith("PASS")) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }
}
