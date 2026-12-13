package edu.sustech.mobile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.core.Hosts
import edu.sustech.mobile.ui.WebLoginActivity

/** Load the real school page in a disposable browser profile. Never submit a form. */
class WebLoginCheck(private val instrument: Instrumentation) {
    fun run(manual: Boolean) {
        val result = Bundle()
        try {
            check(android.os.Build.VERSION.SDK_INT >= 28)
            val context = instrument.targetContext
            instrument.runOnMainSync {
                WebView.setDataDirectorySuffix("web-login-test")
                App.init(context)
                CookieManager.getInstance().setCookie("https://cas.sustech.edu.cn/cas/login", "fixture=old; Secure; Path=/")
            }
            val old = Credentials.snapshot()
            val before = App.cookies.cookiesForHost(Hosts.BLACKBOARD.substringAfter("://"))
            val activity = instrument.startActivitySync(Intent(context, WebLoginActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            instrument.runOnMainSync {
                val button = activity.findViewById<View>(R.id.web_action)
                button.performClick()
                if (manual) button.isEnabled = false
            }
            var official = false
            val end = SystemClock.uptimeMillis() + 30000
            while (!official && SystemClock.uptimeMillis() < end) {
                SystemClock.sleep(300)
                instrument.runOnMainSync {
                    val web = activity.findViewById<WebView>(R.id.web_cas)
                    official = web != null && web.importantForAutofill == View.IMPORTANT_FOR_AUTOFILL_YES && web.progress == 100 && web.isShown &&
                        web.url?.startsWith("https://cas.sustech.edu.cn/cas/login?service=") == true &&
                        !web.title.isNullOrBlank()
                }
            }
            var verified = 0
            if (manual && official) {
                val until = SystemClock.uptimeMillis() + 240000
                var done = false
                while (!activity.isFinishing && !done && SystemClock.uptimeMillis() < until) {
                    SystemClock.sleep(350)
                    instrument.runOnMainSync {
                        done = activity.findViewById<View>(R.id.web_action).isShown
                        if (done) {
                            val title = activity.findViewById<android.widget.TextView>(R.id.web_title).text.toString()
                            verified = (0..4).firstOrNull { title == activity.getString(R.string.web_result, it, 4) } ?: 0
                        }
                    }
                }
                if (done) SystemClock.sleep(5000)
            }
            instrument.runOnMainSync {
                check(!CookieManager.getInstance().getCookie("https://cas.sustech.edu.cn/cas/login").orEmpty().contains("fixture=old"))
                activity.findViewById<View>(R.id.web_cancel).performClick()
            }
            instrument.waitForIdleSync()
            check(official && activity.isFinishing)
            check(if (old == null) Credentials.snapshot() == null else Credentials.isCurrent(old))
            check(before == App.cookies.cookiesForHost(Hosts.BLACKBOARD.substringAfter("://")))
            result.putString("stream", "PASS: fresh isolated browser, official CAS page, cancel retains native account and BB session. No form submitted.")
            if (manual) result.putString("stream", "Manual trial verified $verified of 4 services. Original account retained.")
            instrument.finish(Activity.RESULT_OK, result)
        } catch (e: Throwable) {
            result.putString("stream", "FAIL: " + e.javaClass.simpleName + " at " + e.stackTrace.firstOrNull())
            instrument.finish(Activity.RESULT_CANCELED, result)
        }
    }
}
