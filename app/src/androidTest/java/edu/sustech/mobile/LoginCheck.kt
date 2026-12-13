package edu.sustech.mobile

import android.app.Instrumentation
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ContextThemeWrapper
import com.google.android.material.button.MaterialButton
import edu.sustech.mobile.core.SignInIssue
import edu.sustech.mobile.sso.Session
import edu.sustech.mobile.ui.HomeSettingsActivity
import edu.sustech.mobile.ui.LoginFeedback
import java.io.File
import java.util.Locale

/** Synthetic native sign-in feedback: no credential changes or network requests. */
class LoginCheck(private val instrument: Instrumentation) {
    private fun ui(block: () -> Unit) {
        var failure: Throwable? = null
        instrument.runOnMainSync { try { block() } catch (e: Throwable) { failure = e } }
        failure?.let { throw it }
    }

    fun run() {
        val result = Bundle()
        var resultCode = -1
        var activity: AppCompatActivity? = null
        try {
            val context = instrument.targetContext
            val host = instrument.startActivitySync(Intent(context, HomeSettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            activity = host
            var opened = false
            ui {
                val cancel = LoginFeedback.suggestWeb(host, "Login", SignInIssue.CREDENTIALS) { opened = true }
                cancel.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
            }
            instrument.waitForIdleSync()
            check(!opened)
            ui {
                val verify = LoginFeedback.suggestWeb(host, "Challenge", SignInIssue.INTERACTIVE) { opened = true }
                verify.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            }
            instrument.waitForIdleSync()
            check(opened)
            ui {
                val wait = LoginFeedback.suggestWeb(host, "Wait", SignInIssue.THROTTLED) { error("Throttled") }
                wait.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            }
            val output = File(context.getExternalFilesDir(null), "login-check").apply { mkdirs() }
            for (night in listOf(false, true)) for (font in listOf(1.0f, 1.3f)) {
                val config = Configuration(context.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    fontScale = font
                    setLocale(Locale.SIMPLIFIED_CHINESE)
                }
                val themed = ContextThemeWrapper(context.createConfigurationContext(config), R.style.Theme_SustechMobile)
                lateinit var root: View
                ui {
                    root = LayoutInflater.from(themed).inflate(R.layout.activity_login, null)
                    val background = android.util.TypedValue()
                    themed.theme.resolveAttribute(android.R.attr.colorBackground, background, true)
                    root.setBackgroundColor(background.data)
                    host.setContentView(root)
                    val status = root.findViewById<TextView>(R.id.login_status)
                    for ((id, hint) in listOf(R.id.input_username to "username", R.id.input_password to "password")) {
                        val field = root.findViewById<android.widget.EditText>(id)
                        check(field.autofillHints?.contains(hint) == true)
                        field.autofill(android.view.autofill.AutofillValue.forText("test"))
                        check(field.text.toString() == "test")
                        field.text.clear()
                    }
                    val school = root.findViewById<MaterialButton>(R.id.login_school_sign_in)
                    for (issue in SignInIssue.values()) {
                        LoginFeedback.show(Session.SignInReport(Session.Access.UNREACHABLE,
                            "<script>resourceLoadedSuccessfully(); secret fixture</script>", issue), status, school)
                        check(status.text.isNotBlank() && !status.text.contains("script") && !status.text.contains("secret"))
                        check(status.text.length < 90 && school.visibility == View.VISIBLE)
                    }
                    LoginFeedback.show(Session.SignInReport(Session.Access.UNREACHABLE, "", SignInIssue.INCOMPLETE), status, school)
                }
                instrument.waitForIdleSync()
                SystemClock.sleep(400)
                ui {
                    val width = (390 * themed.resources.displayMetrics.density).toInt()
                    val height = (844 * themed.resources.displayMetrics.density).toInt()
                    root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    root.layout(0, 0, width, height)
                    val status = root.findViewById<TextView>(R.id.login_status)
                    check(status.lineCount <= 3) { "Sign-in error is too dense" }
                    check(kotlin.math.abs(root.width / themed.resources.displayMetrics.density - 390) < 1)
                    // Render the actual native view at phone width. WSA's desktop task
                    // coordinates are independent of its overridden display size.
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap.useBitmap {
                        root.draw(android.graphics.Canvas(it))
                        File(output, "login-${if (night) "dark" else "light"}-$font.png").outputStream().use { file ->
                            check(it.compress(Bitmap.CompressFormat.PNG, 100, file))
                        }
                    }
                }
            }
            result.putString("stream", "PASS: native sign-in feedback in Chinese, light/dark, font 1.0/1.3; no credentials or account requests.\n")
        } catch (e: Throwable) {
            resultCode = 0
            result.putString("stream", "FAIL: ${e.javaClass.simpleName}: ${e.message}\n")
        } finally {
            activity?.let { host -> ui { host.finish() } }
        }
        instrument.finish(resultCode, result)
    }

    private fun Bitmap.useBitmap(block: (Bitmap) -> Unit) { try { block(this) } finally { recycle() } }
}
