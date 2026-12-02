package edu.sustech.mobile.sso

import edu.sustech.mobile.core.ApiException
import edu.sustech.mobile.core.SignInIssue
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException

/** Injectable transport for one CAS transaction. Never retries a credential POST. */
internal class CasClient(
    direct: OkHttpClient,
    private val follow: OkHttpClient,
    private val casPage: HttpUrl = "https://cas.sustech.edu.cn/cas/login".toHttpUrl(),
    private val trustedRelayOrigins: Set<HttpUrl> = emptySet(),
) {
    private val direct = direct.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val credentials = this.direct.newBuilder().retryOnConnectionFailure(false).build()

    fun login(service: String, sid: String, password: String, xhr: Boolean, submit: String?): String =
        loginAt(casPage.newBuilder().addQueryParameter("service", service).build(), sid, password, xhr, submit)

    fun loginAt(page: HttpUrl, sid: String, password: String, xhr: Boolean, submit: String?): String {
        if (sid.isEmpty() || password.isEmpty()) throw ApiException("No credentials stored", signInRequired = true)
        if (!trustedGet(page)) throw CasPage.failureException(SignInIssue.INCOMPLETE)
        try {
            var cursor = page
            var service: HttpUrl? = null
            var form: CasPage.Form? = null
            for (hop in 0 until 6) {
                val atCas = sameOrigin(cursor, casPage)
                if (atCas && service == null) {
                    service = cursor.queryParameter("service")?.toHttpUrlOrNull()
                        ?: throw CasPage.failureException(SignInIssue.INCOMPLETE)
                }
                direct.newCall(request(cursor, xhr).get().build()).execute().use { response ->
                    if (response.isRedirect) {
                        val target = response.header("Location")?.let(cursor::resolve)
                            ?: throw CasPage.failureException(SignInIssue.INCOMPLETE)
                        val casService = service
                        if (atCas && casService != null && !target.queryParameter("ticket").isNullOrBlank())
                            return exchange(checkedTicket(target, casService), xhr)
                        if (!trustedGet(target) || (atCas && !sameOrigin(target, casPage)))
                            throw CasPage.failureException(SignInIssue.INCOMPLETE)
                        cursor = target
                    } else {
                        val html = response.body?.string().orEmpty()
                        if (response.code != 200) {
                            if (response.code == 429) throw CasPage.failureException(SignInIssue.THROTTLED)
                            throw ApiException("CAS answered HTTP ${response.code}", httpStatus = response.code)
                        }
                        // An existing service session may finish the trusted relay before CAS.
                        // The caller verifies its own service cookie.
                        if (!atCas) return cursor.toString()
                        form = CasPage.form(html, cursor)
                    }
                }
                if (form != null) break
            }
            val loginForm = form ?: throw CasPage.failureException(SignInIssue.INCOMPLETE)
            val casService = service ?: throw CasPage.failureException(SignInIssue.INCOMPLETE)
            val body = FormBody.Builder().apply {
                loginForm.hidden.filterKeys { it !in listOf("username", "password", "_eventId", "submit") }
                    .forEach { (key, value) -> add(key, value) }
                add("username", sid); add("password", password); add("_eventId", "submit")
                if (submit != null) add("submit", submit)
            }.build()
            val oneShotBody = object : RequestBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
            }
            credentials.newCall(request(loginForm.action, xhr).post(oneShotBody).build()).execute().use { response ->
                if (response.isRedirect) {
                    val target = response.header("Location")?.let(loginForm.action::resolve)
                        ?: throw CasPage.failureException(SignInIssue.INCOMPLETE)
                    return exchange(checkedTicket(target, casService), xhr)
                }
                val html = response.body?.string().orEmpty()
                if (response.code == 200 || response.code == 429)
                    throw CasPage.failureException(CasPage.failure(html, response.code))
                throw ApiException("CAS answered HTTP ${response.code}", httpStatus = response.code)
            }
        } catch (_: IOException) {
            throw ApiException("School sign-in connection failed")
        }
    }

    private fun checkedTicket(ticket: HttpUrl, service: HttpUrl): HttpUrl {
        if (ticket.queryParameter("ticket").isNullOrBlank() || !sameOrigin(ticket, service))
            throw CasPage.failureException(SignInIssue.INCOMPLETE)
        return ticket
    }

    private fun exchange(ticket: HttpUrl, xhr: Boolean): String {
        follow.newCall(request(ticket, xhr).get().build()).execute().use { response ->
            if (response.code >= 400) throw ApiException("Ticket exchange failed: HTTP ${response.code}", httpStatus = response.code)
            if (sameOrigin(response.request.url, casPage)) throw CasPage.failureException(SignInIssue.INCOMPLETE)
        }
        return ticket.toString()
    }

    private fun sameOrigin(a: HttpUrl, b: HttpUrl) = a.scheme == b.scheme && a.host == b.host && a.port == b.port
    private fun trustedGet(url: HttpUrl) = sameOrigin(url, casPage) ||
        (url.scheme == "https" && (url.host == "sustech.edu.cn" || url.host.endsWith(".sustech.edu.cn"))) ||
        trustedRelayOrigins.any { sameOrigin(url, it) }
    private fun request(url: HttpUrl, xhr: Boolean) = Request.Builder().url(url).header("User-Agent", CasLogin.UA)
        .apply { if (xhr) header("X-Requested-With", "XMLHttpRequest") }
}
