package edu.sustech.mobile

import android.app.Instrumentation
import android.os.Bundle
import edu.sustech.mobile.core.ApiException
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.Cache
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.core.Hosts
import edu.sustech.mobile.sso.CasLogin
import edu.sustech.mobile.sso.Session

/** Authorized stored-account reads only. Never prints account, cookies or semester payloads. */
class LoginLiveCheck(private val instrument: Instrumentation) {
    fun run() {
        val result = Bundle()
        var resultCode = 0
        try {
            App.init(instrument.targetContext)
            check(Credentials.configured) { "No configured test-device account" }
            val attempt = checkNotNull(Credentials.snapshot())
            CasLogin.login(Hosts.TIS + "/cas", attempt.sid, attempt.password, xhr = true)
            check(Session.signIn(attempt).access == Session.Access.ACCEPTED)
            check(Credentials.isCurrent(attempt) && Credentials.validation == Credentials.Validation.VERIFIED)
            repeat(2) {
                Cache.invalidate("tis.semester")
                App.tis.currentSemester()
                Thread.sleep(600)
            }
            result.putString("stream", "PASS: native CAS and revision-bound sign-in, verified credentials and two authenticated TIS reads; no account replacement.\n")
            resultCode = -1
        } catch (e: Throwable) {
            val issue = (e as? ApiException)?.signInIssue?.name ?: e.javaClass.simpleName
            result.putString("stream", "FAIL: native sign-in verification ($issue).\n")
        }
        instrument.finish(resultCode, result)
    }
}
