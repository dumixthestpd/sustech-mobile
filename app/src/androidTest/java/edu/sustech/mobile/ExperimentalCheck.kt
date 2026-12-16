package edu.sustech.mobile

import android.app.Activity
import android.app.Instrumentation
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ContextThemeWrapper
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.switchmaterial.SwitchMaterial
import edu.sustech.mobile.core.ExperimentalFeatures
import edu.sustech.mobile.core.UpdateChecker
import edu.sustech.mobile.service.Services
import edu.sustech.mobile.ui.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.util.Locale

/** Native navigation and update metadata fixtures. No external join/call or account changes. */
class ExperimentalCheck(private val instrument: Instrumentation) {
    private fun ui(block: () -> Unit) {
        var failure: Throwable? = null
        instrument.runOnMainSync { try { block() } catch (e: Throwable) { failure = e } }
        failure?.let { throw it }
    }
    private fun await(test: () -> Boolean) {
        repeat(100) { var ready = false; ui { ready = test() }; if (ready) return; SystemClock.sleep(100) }
        error("Experimental settings did not settle")
    }
    private fun metadata(body: String, code: Int = 200) = OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code)
            .message("fixture").body(body.toResponseBody()).build()
    }.build()
    fun run() {
        val context = instrument.targetContext
        val prefs = context.getSharedPreferences("experimental_features", 0)
        val originalHome = HomePreferences.read(context)
        val hadSetting = prefs.contains("enabled")
        val original = ExperimentalFeatures.enabled(context)
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val previousClip = clipboard.primaryClip
        val activities = mutableListOf<Activity>()
        val result = Bundle()
        var opened: Intent? = null
        val external = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_VIEW) return null
                opened = intent
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrument.addMonitor(external)
        try {
            prefs.edit().remove("enabled").commit()
            check(!ExperimentalFeatures.enabled(context)) { "Must default off" }
            check(Services.visible(context).none { it.id in setOf("emergency", "sestown") })
            check(Services.visible(context).size == Services.catalog.size - 2)
            val redirected = instrument.addMonitor(AccountSettingsActivity::class.java.name, null, false)
            val blocked = instrument.startActivitySync(ServiceActivity.intent(context, Services.emergency)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            activities += blocked
            val settings = instrument.waitForMonitorWithTimeout(redirected, 10000) as? AppCompatActivity
                ?: error("Disabled deep link bypassed experimental settings")
            instrument.removeMonitor(redirected)
            activities += settings
            await { settings.findViewById<View>(R.id.experimental_enabled)?.isShown == true }
            ui {
                val toggle = settings.findViewById<SwitchMaterial>(R.id.experimental_enabled)
                check(!toggle.isChecked)
                val location = settings.findViewById<View>(R.id.experimental_web_login)
                check(location.isShown && !location.isClickable)
                toggle.performClick()
                check(location.isShown && !location.isClickable)
                check(ExperimentalFeatures.enabled(context))
                check(Services.visible(context).containsAll(listOf(Services.emergency, Services.sestown)))
                settings.findViewById<View>(R.id.experimental_copy_group).performClick()
                check(clipboard.primaryClip?.getItemAt(0)?.text.toString() == "980133038")
                settings.findViewById<View>(R.id.experimental_join_group).performClick()
                check(opened?.dataString == FeedbackGroup.INVITE && opened?.`package` == "com.tencent.mobileqq")
            }
            val attempts = mutableListOf<Intent>()
            ui {
                FeedbackGroup.open(object : Activity() {
                    override fun startActivity(intent: Intent) {
                        attempts += intent
                        if (intent.`package` != null) throw ActivityNotFoundException("QQ absent fixture")
                    }
                })
            }
            check(attempts.size == 2 && attempts.last().`package` == null)
            check(attempts.all { it.dataString == FeedbackGroup.INVITE })
            ui { settings.finish() }
            val identity = instrument.startActivitySync(AccountSettingsActivity.intent(context,
                edu.sustech.mobile.ui.AccountSettingsSection.ACCOUNT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            activities += identity
            await { identity.findViewById<View>(R.id.web_renew)?.isShown == true }
            ui {
                check(identity.findViewById<View>(R.id.web_renew).isClickable)
                identity.finish()
            }
            val town = instrument.startActivitySync(ServiceActivity.intent(context, Services.sestown)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            activities += town
            instrument.waitForIdleSync()
            ui {
                check(town.findViewById<View>(R.id.ses_open).isShown)
                town.findViewById<View>(R.id.ses_copy).performClick()
                check(clipboard.primaryClip?.getItemAt(0)?.text.toString().contains("://SESTown/"))
            }
            SystemClock.sleep(4500)
            ui { town.finish() }
            val allowed = instrument.startActivitySync(ServiceActivity.intent(context, Services.emergency)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            activities += allowed
            instrument.waitForIdleSync()
            check(!allowed.isFinishing)
            ui { allowed.finish() }
            val quick = listOf(edu.sustech.mobile.widget.QuickShortcut.EMERGENCY) + edu.sustech.mobile.widget.QuickShortcut.defaults.drop(1)
            edu.sustech.mobile.widget.QuickAccessWidgetPrefs.save(context, -2500, quick)
            ui {
                for (enabled in listOf(false, true)) {
                    ExperimentalFeatures.setEnabled(context, enabled)
                    val views = edu.sustech.mobile.widget.CampusCardWidgetProvider.renderViews(context, -2500,
                        edu.sustech.mobile.widget.WidgetVariant.QUICK_SINGLE, 90, 90, quick).apply(context, android.widget.FrameLayout(context))
                    val expected = if (enabled) edu.sustech.mobile.widget.QuickShortcut.EMERGENCY else edu.sustech.mobile.widget.QuickShortcut.defaults.first()
                    check(views.findViewById<android.widget.TextView>(R.id.widget_shortcut_label_1).text == context.getString(expected.label))
                    check(edu.sustech.mobile.widget.QuickAccessWidgetPrefs.actions(context, -2500).first() == edu.sustech.mobile.widget.QuickShortcut.EMERGENCY)
                }
            }
            check(runCatching { UpdateChecker.check(metadata("{}", 404)) }.exceptionOrNull() is edu.sustech.mobile.core.ApiException)
            val release = """{"tag_name":"v999.0.0","html_url":"https://github.com/dumixthestpd/sustech-mobile/releases/tag/v999.0.0","assets":[{"name":"app.apk","browser_download_url":"https://github.com/dumixthestpd/sustech-mobile/releases/download/v999.0.0/app.apk","size":123}]}"""
            val update = UpdateChecker.check(metadata(release)) ?: error("New release missing")
            check(UpdateChecker.latest == update && update.apkUrl != null)
            try { UpdateChecker.check(metadata("unavailable", 503)); error("HTTP error ignored") }
            catch (_: edu.sustech.mobile.core.ApiException) { check(UpdateChecker.latest == update) }
            check(UpdateChecker.check(metadata(release.replace("\"assets\":", "\"prerelease\":true,\"assets\":"))) == null)
            check(UpdateChecker.latest == null)
            check(UpdateChecker.check(metadata("""{"tag_name":"v0.1.0"}""")) == null)
            val noApk = UpdateChecker.check(metadata("""{"tag_name":"v999.0.0"}"""))!!
            check(noApk.apkUrl == null)
            // Real toolbar preparation and click, with deterministic release fixture state.
            HomePreferences.write(context, originalHome.copy(services = listOf("emergency"), landing = "home"))
            val main = instrument.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            activities += main
            instrument.waitForIdleSync()
            ui {
                val field = UpdateChecker::class.java.getDeclaredField("latest").apply { isAccessible = true }
                val toolbar = main.findViewById<MaterialToolbar>(R.id.toolbar)
                field.set(null, update)
                main.onPrepareOptionsMenu(toolbar.menu)
                check(toolbar.menu.findItem(R.id.action_update).isVisible)
                main.onOptionsItemSelected(toolbar.menu.findItem(R.id.action_update))
                check(opened?.dataString == update.pageUrl)
                field.set(null, noApk)
                main.onPrepareOptionsMenu(toolbar.menu)
                check(toolbar.menu.findItem(R.id.action_update).isVisible)
                ExperimentalFeatures.setEnabled(context, false)
                main.onPrepareOptionsMenu(toolbar.menu)
                check(!toolbar.menu.findItem(R.id.action_emergency).isVisible)
                val today = main.supportFragmentManager.findFragmentById(R.id.container) as TodayFragment
                today.onResume()
                check(main.findViewById<android.widget.GridLayout>(R.id.today_shortcuts).childCount == 0)
                ExperimentalFeatures.setEnabled(context, true)
                main.onPrepareOptionsMenu(toolbar.menu)
                check(toolbar.menu.findItem(R.id.action_emergency).isVisible)
                today.onResume()
                check(main.findViewById<android.widget.GridLayout>(R.id.today_shortcuts).childCount == 1)
            }
            val output = File(context.getExternalFilesDir(null), "experimental-check").apply { mkdirs() }
            for (night in listOf(false, true)) for (font in listOf(1f, 1.3f)) {
                val config = Configuration(context.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    fontScale = font
                    setLocale(Locale.SIMPLIFIED_CHINESE)
                }
                val themed = ContextThemeWrapper(context.createConfigurationContext(config), R.style.Theme_SustechMobile)
                lateinit var root: LinearLayout
                lateinit var content: View
                ui {
                    root = LinearLayout(themed).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(themed.getColor(R.color.background)) }
                    val toolbar = MaterialToolbar(themed).apply { setTitle(R.string.settings_experimental_title) }
                    root.addView(toolbar, LinearLayout.LayoutParams(-1, (56 * themed.resources.displayMetrics.density).toInt()))
                    content = LayoutInflater.from(themed).inflate(R.layout.fragment_account_settings, root, false)
                    root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
                    LayoutInflater.from(themed).inflate(R.layout.settings_experimental_content, content.findViewById(R.id.account_settings_content), true)
                    content.findViewById<SwitchMaterial>(R.id.experimental_enabled).isChecked = true
                    main.setContentView(root)
                }
                instrument.waitForIdleSync()
                SystemClock.sleep(400)
                ui {
                    val width = (390 * themed.resources.displayMetrics.density).toInt()
                    val height = (844 * themed.resources.displayMetrics.density).toInt()
                    root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    root.layout(0, 0, width, height)
                    root.jumpDrawablesToCurrentState()
                    check(content.findViewById<View>(R.id.experimental_copy_group).bottom < height)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        root.draw(Canvas(bitmap))
                        File(output, "settings-${if (night) "dark" else "light"}-$font.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    } finally { bitmap.recycle() }
                }
            }
            result.putString("stream", "PASS: default off; disabled deep link redirects; real switch persists and gates Emergency; group button uses supplied official QQ invite; clipboard number and no-QQ web fallback; update metadata/current/error/prerelease/no-APK cases, real toolbar visibility and destination; four native phone-width light/dark renders. External actions intercepted, no group joined.\n")
        } catch (e: Throwable) { result.putString("stream", "FAIL: ${e.stackTraceToString()}") }
        finally {
            activities.reversed().forEach { activity -> ui { if (!activity.isDestroyed) activity.finish() } }
            instrument.removeMonitor(external)
            val edit = prefs.edit()
            if (hadSetting) edit.putBoolean("enabled", original) else edit.remove("enabled")
            edit.commit()
            edu.sustech.mobile.widget.QuickAccessWidgetPrefs.clear(context, -2500)
            context.getSharedPreferences("quick_access_widgets", 0).edit().commit()
            HomePreferences.write(context, originalHome)
            context.getSharedPreferences("home_layout", 0).edit().commit()
            ui { if (previousClip != null) clipboard.setPrimaryClip(previousClip) else clipboard.clearPrimaryClip() }
            UpdateChecker.check(metadata("""{"tag_name":"v0.1.0"}"""))
        }
        instrument.finish(if (result.getString("stream")!!.startsWith("PASS")) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }
}
