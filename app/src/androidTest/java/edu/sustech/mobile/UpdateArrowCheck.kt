package edu.sustech.mobile

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.view.View
import edu.sustech.mobile.core.UpdateChecker
import edu.sustech.mobile.ui.MainActivity
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class UpdateArrowCheck(private val ins: Instrumentation) {
    fun run() {
        val activity = ins.startActivitySync(Intent(ins.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val checking = MainActivity::class.java.getDeclaredField("checkingUpdate").apply { isAccessible = true }
        var busy = true
        for (i in 1..120) {
            ins.runOnMainSync { busy = checking.getBoolean(activity) }
            if (!busy) break
            Thread.sleep(100)
        }
        check(!busy)
        fun verify(tag: String, expected: Boolean) {
            UpdateChecker.check(OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body("""{"tag_name":"$tag"}""".toResponseBody()).build()
            }.build())
            ins.runOnMainSync { activity.invalidateOptionsMenu() }
            Thread.sleep(600)
            ins.runOnMainSync {
                check((activity.findViewById<View>(R.id.action_update)?.isShown == true) == expected)
            }
        }
        verify("v0.0.1", false)
        verify("v999.0.0", true)
        Thread.sleep(6000)
        verify("v0.0.1", false)
        ins.finish(-1, Bundle().apply { putString("stream", "PASS: hidden, visible, hidden") })
    }
}
