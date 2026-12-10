package edu.sustech.mobile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.SystemClock
import androidx.appcompat.app.AppCompatActivity
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.core.App
import edu.sustech.mobile.service.Services
import edu.sustech.mobile.sso.Session
import edu.sustech.mobile.ui.LoginActivity
import edu.sustech.mobile.ui.ServiceActivity

/** Signed-in lifecycle reads only; never changes credentials or captures a campus code. */
class EcardOrientationCheck(private val instrument: Instrumentation) {
    private fun ui(block: () -> Unit) {
        var failure: Throwable? = null
        instrument.runOnMainSync { try { block() } catch (e: Throwable) { failure = e } }
        failure?.let { throw it }
    }

    private fun await(checkState: () -> Boolean) {
        repeat(100) {
            var ready = false
            ui { ready = checkState() }
            if (ready) return
            SystemClock.sleep(100)
        }
        error("Orientation lifecycle did not settle")
    }

    fun run() {
        val result = Bundle()
        val activities = mutableListOf<Activity>()
        var code = Activity.RESULT_CANCELED
        try {
            App.init(instrument.targetContext)
            check(Credentials.configured)
            check(Session.signIn().access == Session.Access.ACCEPTED)
            if (!App.ecard.isSignedIn()) check(Session.reloginCard())
            check(App.ecard.accountInfo().sid.isNotBlank())
            val context = instrument.targetContext
            val card = instrument.startActivitySync(ServiceActivity.intent(context, Services.ecard)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            activities += card
            val expected = context.packageManager.getActivityInfo(card.componentName, 0).screenOrientation
            await { card.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LOCKED }
            val editor = instrument.startActivitySync(Intent(context, LoginActivity::class.java)
                .putExtra(LoginActivity.EXTRA_FORCE_LOGIN, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            activities += editor
            await { card.requestedOrientation == expected }
            ui { editor.finish() }
            await { card.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LOCKED }
            ui { card.finish() }
            await { card.requestedOrientation == expected }
            result.putString("stream", "PASS: signed-in campus-card orientation locks, restores on pause, locks on return and restores on exit; no account replacement.\n")
            code = Activity.RESULT_OK
        } catch (e: Throwable) {
            val frame = e.stackTrace.firstOrNull { it.fileName == "EcardOrientationCheck.kt" }
            result.putString("stream", "FAIL: campus-card orientation check (${e.javaClass.simpleName}, line ${frame?.lineNumber ?: -1}).\n")
        } finally {
            activities.reversed().forEach { activity -> ui { if (!activity.isDestroyed) activity.finish() } }
        }
        instrument.finish(code, result)
    }
}
