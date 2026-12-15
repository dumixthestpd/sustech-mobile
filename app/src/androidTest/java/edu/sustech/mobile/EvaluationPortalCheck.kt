package edu.sustech.mobile

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.webkit.WebView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import edu.sustech.mobile.ui.ServicePortalActivity

class EvaluationPortalCheck(private val ins: Instrumentation) {
    fun run() {
        val target = "https://tis.sustech.edu.cn/studentAssess/studentEvaluationTaskPage"
        val activity = ins.startActivitySync(ServicePortalActivity.intent(ins.targetContext, target)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val rendered = CountDownLatch(1)
        val checkPage = """
            location.origin === 'https://tis.sustech.edu.cn' &&
            location.pathname === '/studentAssess/studentEvaluationTaskPage' &&
            !document.querySelector('#app[v-cloak]') &&
            document.body.innerText.trim().length > 30 &&
            !document.querySelector('input[type=password]')
        """.trimIndent()
        for (attempt in 1..30) {
            ins.runOnMainSync {
                activity.findViewById<WebView>(R.id.portal_web).evaluateJavascript(checkPage) {
                    if (it == "true") rendered.countDown()
                }
            }
            if (rendered.await(1, TimeUnit.SECONDS)) break
        }
        val success = rendered.count == 0L
        ins.finish(if (success) -1 else 0, Bundle().apply {
            putString("stream", if (success) "PASS: TIS task page rendered in WebView."
                else "FAIL: TIS task page did not render in 30 seconds.")
        })
    }
}
