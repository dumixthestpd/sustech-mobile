package edu.sustech.mobile.sso

import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.SignInIssue
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** One serialized CAS flow and shared cookie jar for all native campus services. */
object CasLogin {
    const val UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    @Synchronized
    fun login(serviceUrl: String, sid: String, password: String, xhr: Boolean = true, submitValue: String? = null): Boolean {
        loginForTicket(serviceUrl, sid, password, xhr, submitValue)
        return true
    }

    @Synchronized
    fun loginForTicket(serviceUrl: String, sid: String, password: String, xhr: Boolean = true, submitValue: String? = null): String =
        CasClient(App.httpNoRedirect, App.httpFollow).login(serviceUrl, sid, password, xhr, submitValue)

    @Synchronized
    fun loginAtCasUrl(casUrl: String, sid: String, password: String): Boolean {
        val page = casUrl.toHttpUrlOrNull() ?: throw CasPage.failureException(SignInIssue.INCOMPLETE)
        CasClient(App.httpNoRedirect, App.httpFollow).loginAt(page, sid, password, xhr = false, submit = null)
        return true
    }
}
