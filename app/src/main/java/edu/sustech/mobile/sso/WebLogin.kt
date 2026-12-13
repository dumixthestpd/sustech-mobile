package edu.sustech.mobile.sso

import edu.sustech.mobile.core.Hosts
import edu.sustech.mobile.ecard.EcardApi
import edu.sustech.mobile.tis.TisApi
import edu.sustech.mobile.ws.WsApi
import edu.sustech.mobile.ws.WsText
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** No WebView cookies or passwords leave the browser. Each service owns a fresh HTTP jar. */
internal enum class WebService(val endpoint: String) {
    BB(Hosts.BLACKBOARD + "/webapps/bb-sso-BBLEARN/index.jsp"),
    TIS(Hosts.TIS + "/cas"),
    CARD(Hosts.CAMPUS_CARD + "/epay/j_spring_cas_security_check"),
    WS(WsApi.HOME);

    val target = endpoint.toHttpUrl()
    val login = "https://${Hosts.CAS}/cas/login".toHttpUrl().newBuilder()
        .addQueryParameter("service", endpoint).build()

    fun accepts(url: HttpUrl): Boolean =
        url.newBuilder().query(null).build() == target && url.querySize == 1 &&
            url.queryParameter("ticket")?.let { it.isNotBlank() && it.length <= 4096 && it.none(Char::isWhitespace) } == true

    companion object {
        fun official(url: HttpUrl) = url.isHttps && url.host == Hosts.CAS && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.encodedPath.startsWith("/cas/")
    }
}

internal class TrialJar(private val host: String) : CookieJar {
    private val values = mutableListOf<Cookie>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!url.isHttps || url.host != host || url.port != 443) return
        for (cookie in cookies) {
            if (cookie.domain != host) continue
            values.removeAll { it.name == cookie.name && it.path == cookie.path }
            if (cookie.expiresAt > System.currentTimeMillis()) values.add(cookie)
        }
    }

    override fun loadForRequest(url: HttpUrl) = snapshot().filter { it.matches(url) && url.isHttps && url.host == host && url.port == 443 }
    fun snapshot() = values.filter { it.expiresAt > System.currentTimeMillis() }
}

/** Never follow a service redirect into CAS or a different service. No application cache or relogin. */
internal class WebLogin(private val client: (CookieJar) -> OkHttpClient = { OkHttpClient() }) {
    private fun transport(jar: CookieJar) = client(jar).newBuilder().cookieJar(jar).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(12, TimeUnit.SECONDS).build()

    fun verify(service: WebService, callback: HttpUrl): List<Cookie> {
        require(service.accepts(callback))
        val jar = TrialJar(service.target.host)
        val http = transport(jar)
        fun request(url: HttpUrl) = Request.Builder().url(url).header("User-Agent", CasLogin.UA)
        var next = callback
        for (hop in 0..4) {
            val builder = request(next)
            if (service == WebService.TIS) builder.header("X-Requested-With", "XMLHttpRequest")
            val redirect = http.newCall(builder.build()).execute().use { response ->
                check(response.isSuccessful || response.isRedirect)
                response.header("Location")?.takeIf { response.isRedirect }?.let { next.resolve(it) }
            } ?: break
            if (!redirect.isHttps || redirect.host != service.target.host || redirect.port != 443 ||
                redirect.username.isNotEmpty() || redirect.password.isNotEmpty() || redirect.queryParameter("ticket") != null) break
            next = redirect
        }
        check(jar.snapshot().isNotEmpty())
        fun read(path: String): String {
            val url = requireNotNull(service.target.resolve(path))
            val builder = request(url).header("Accept", "application/json")
            if (service == WebService.WS) builder.header("X-Requested-With", "XMLHttpRequest").header("Referer", WsApi.HOME)
            return http.newCall(builder.build()).execute().use {
                check(it.isSuccessful)
                it.body?.string().orEmpty()
            }
        }
        val valid = when (service) {
            WebService.BB -> JSONObject(read("/learn/api/public/v1/users/me?_fields=id")).optString("id").let { it.isNotBlank() && it != "null" }
            WebService.TIS -> TisApi(http).probeSemester().let { it.year.isNotBlank() && it.term.isNotBlank() }
            WebService.CARD -> EcardApi(http).accountInfo().sid.isNotBlank()
            WebService.WS -> WsText.sessionToken(read("/Main/GetSmartLeftMenuTData.do")) != null
        }
        check(valid)
        return jar.snapshot().also { check(it.isNotEmpty()) }
    }
}
