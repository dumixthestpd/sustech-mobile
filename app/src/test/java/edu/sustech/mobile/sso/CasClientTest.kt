package edu.sustech.mobile.sso

import edu.sustech.mobile.core.ApiException
import edu.sustech.mobile.core.SignInIssue
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class CasClientTest {
    private val form = """<form method='post' action='login'><input name='username'><input name='password' type='password'>
        <input type='hidden' name='execution' value='flow-one'><input type='hidden' name='geolocation' value=''></form>"""

    private fun client(cas: MockWebServer, relays: Set<HttpUrl> = emptySet(), followRedirects: Boolean = false): CasClient {
        val jar = object : CookieJar {
            private val cookies = mutableListOf<Cookie>()
            override fun saveFromResponse(url: HttpUrl, incoming: List<Cookie>) {
                incoming.forEach { c -> cookies.removeAll { it.name == c.name }; cookies.add(c) }
            }
            override fun loadForRequest(url: HttpUrl): List<Cookie> = cookies.filter { it.matches(url) }
        }
        val direct = OkHttpClient.Builder().cookieJar(jar).followRedirects(followRedirects)
            .callTimeout(2, TimeUnit.SECONDS).build()
        return CasClient(direct, direct.newBuilder().followRedirects(true).build(), cas.url("/cas/login"), relays)
    }

    @Test fun oneGetOnePostSameSessionAndTicketExchange() {
        MockWebServer().use { cas -> MockWebServer().use { service ->
            service.enqueue(MockResponse().setBody("signed in"))
            cas.enqueue(MockResponse().addHeader("Set-Cookie", "JSESSIONID=synthetic; Path=/cas").setBody(form))
            cas.enqueue(MockResponse().setResponseCode(302).addHeader("Location", service.url("/cas?ticket=ST-synthetic")))
            val ticket = client(cas).login(service.url("/cas").toString(), "synthetic-user", "synthetic-password", true, null)
            assertTrue(ticket.contains("ticket=ST-synthetic"))
            assertEquals(2, cas.requestCount)
            assertEquals("GET", cas.takeRequest().method)
            val post = cas.takeRequest()
            assertEquals("POST", post.method)
            assertEquals("JSESSIONID=synthetic", post.getHeader("Cookie"))
            assertTrue(post.body.readUtf8().contains("execution=flow-one"))
            assertEquals(1, service.requestCount)
        } }
    }

    @Test fun existingTgcSkipsCredentialPost() {
        MockWebServer().use { cas -> MockWebServer().use { service ->
            cas.enqueue(MockResponse().setResponseCode(302).addHeader("Location", service.url("/cas?ticket=ST-existing")))
            service.enqueue(MockResponse().setBody("signed in"))
            client(cas).login(service.url("/cas").toString(), "synthetic-user", "synthetic-password", false, null)
            assertEquals(1, cas.requestCount)
            assertEquals("GET", cas.takeRequest().method)
        } }
    }

    @Test fun aRerenderedPageIsNotRetriedOrCalledBadCredentials() {
        MockWebServer().use { cas -> MockWebServer().use { service ->
            cas.enqueue(MockResponse().setBody(form))
            cas.enqueue(MockResponse().setBody("<script>resourceLoadedSuccessfully()</script>$form"))
            val error = runCatching { client(cas).login(service.url("/cas").toString(), "u", "p", true, null) }.exceptionOrNull() as ApiException
            assertEquals(SignInIssue.INCOMPLETE, error.signInIssue)
            assertFalse(error.refused)
            assertFalse(error.message!!.contains("resourceLoaded"))
            assertEquals(2, cas.requestCount)
            assertEquals(0, service.requestCount)
        } }
    }

    @Test fun captchaStopsBeforeCredentialPost() {
        MockWebServer().use { cas -> MockWebServer().use { service ->
            cas.enqueue(MockResponse().setBody("<input name=captcha>$form"))
            val error = runCatching { client(cas).login(service.url("/cas").toString(), "u", "p", true, null) }.exceptionOrNull() as ApiException
            assertEquals(SignInIssue.INTERACTIVE, error.signInIssue)
            assertFalse(error.refused)
            assertEquals(1, cas.requestCount)
        } }
    }

    @Test fun malformedOrForeignTicketIsNotFollowed() {
        for (location in listOf("/cas/login", "https://outside.example/?ticket=ST-test")) {
            MockWebServer().use { cas -> MockWebServer().use { service ->
                cas.enqueue(MockResponse().setBody(form))
                cas.enqueue(MockResponse().setResponseCode(302).addHeader("Location", location))
                val error = runCatching { client(cas).login(service.url("/cas").toString(), "u", "p", true, null) }.exceptionOrNull() as ApiException
                assertEquals(SignInIssue.INCOMPLETE, error.signInIssue)
                assertFalse(error.refused)
                assertEquals(0, service.requestCount)
            } }
        }
    }

    @Test fun http408NeverReplaysCredentialPost() = assertCredentialPostIsNotRetried(408)

    @Test fun http503WithImmediateRetryNeverReplaysCredentialPost() = assertCredentialPostIsNotRetried(503)

    private fun assertCredentialPostIsNotRetried(status: Int) {
        MockWebServer().use { cas -> MockWebServer().use { service ->
            cas.enqueue(MockResponse().setBody(form))
            cas.enqueue(MockResponse().setResponseCode(status).addHeader("Retry-After", "0"))
            cas.enqueue(MockResponse().setResponseCode(302).addHeader("Location", service.url("/cas?ticket=ST-replayed")))
            service.enqueue(MockResponse().setBody("signed in"))
            val error = runCatching {
                client(cas).login(service.url("/cas").toString(), "u", "p", false, null)
            }.exceptionOrNull() as ApiException
            assertEquals(status, error.httpStatus)
            assertEquals(2, cas.requestCount)
            assertEquals("GET", cas.takeRequest().method)
            assertEquals("POST", cas.takeRequest().method)
            assertEquals(0, service.requestCount)
        } }
    }

    @Test fun trustedAuthcenterResolvesToCasBeforePostingAndExchangingTicket() {
        MockWebServer().use { relay -> MockWebServer().use { cas -> MockWebServer().use { service ->
            val page = cas.url("/cas/login").newBuilder().addQueryParameter("service", service.url("/cas").toString()).build()
            relay.enqueue(MockResponse().setResponseCode(302).addHeader("Location", page))
            cas.enqueue(MockResponse().setBody(form))
            cas.enqueue(MockResponse().setResponseCode(302).addHeader("Location", service.url("/cas?ticket=ST-relay")))
            service.enqueue(MockResponse().setBody("signed in"))
            client(cas, setOf(relay.url("/")), followRedirects = true)
                .loginAt(relay.url("/authcenter/toLoginPage"), "u", "p", false, null)
            val relayGet = relay.takeRequest()
            assertEquals("GET", relayGet.method)
            assertEquals(0L, relayGet.bodySize)
            assertEquals(1, relay.requestCount)
            assertEquals("GET", cas.takeRequest().method)
            assertEquals("POST", cas.takeRequest().method)
            assertEquals(2, cas.requestCount)
            assertEquals("GET", service.takeRequest().method)
        } } }
    }

    @Test fun arbitraryEntryIsRejectedBeforeAnyRequest() {
        MockWebServer().use { arbitrary -> MockWebServer().use { cas ->
            arbitrary.enqueue(MockResponse().setBody(form))
            val error = runCatching {
                client(cas).loginAt(arbitrary.url("/authcenter/toLoginPage"), "u", "p", false, null)
            }.exceptionOrNull() as ApiException
            assertEquals(SignInIssue.INCOMPLETE, error.signInIssue)
            assertEquals(0, arbitrary.requestCount)
            assertEquals(0, cas.requestCount)
        } }
    }

    @Test fun arbitraryRelayRedirectIsRejectedBeforeAnyRequest() {
        MockWebServer().use { relay -> MockWebServer().use { cas -> MockWebServer().use { arbitrary ->
            relay.enqueue(MockResponse().setResponseCode(302).addHeader("Location", arbitrary.url("/login")))
            arbitrary.enqueue(MockResponse().setBody(form))
            val error = runCatching {
                client(cas, setOf(relay.url("/")), followRedirects = true)
                    .loginAt(relay.url("/authcenter/toLoginPage"), "u", "p", false, null)
            }.exceptionOrNull() as ApiException
            assertEquals(SignInIssue.INCOMPLETE, error.signInIssue)
            assertEquals("GET", relay.takeRequest().method)
            assertEquals(1, relay.requestCount)
            assertEquals(0, arbitrary.requestCount)
            assertEquals(0, cas.requestCount)
        } } }
    }

    @Test fun insecureOrLookalikeUniversityEntryIsRejected() {
        MockWebServer().use { cas ->
            for (entry in listOf("http://auth.sustech.edu.cn/authcenter/toLoginPage",
                "https://sustech.edu.cn.example/authcenter/toLoginPage", "https://evilsustech.edu.cn/login")) {
                val error = runCatching { client(cas).loginAt(entry.toHttpUrl(), "u", "p", false, null) }
                    .exceptionOrNull() as ApiException
                assertEquals(SignInIssue.INCOMPLETE, error.signInIssue)
            }
            assertEquals(0, cas.requestCount)
        }
    }

    @Test fun alreadyAuthenticatedTrustedRelayCanCompleteWithoutCas() {
        MockWebServer().use { relay -> MockWebServer().use { cas ->
            relay.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/signed-in"))
            relay.enqueue(MockResponse().setBody("signed in"))
            assertEquals(relay.url("/signed-in").toString(), client(cas, setOf(relay.url("/")))
                .loginAt(relay.url("/authcenter/toLoginPage"), "u", "p", false, null))
            assertEquals(2, relay.requestCount)
            repeat(2) { assertEquals("GET", relay.takeRequest().method) }
            assertEquals(0, cas.requestCount)
        } }
    }

    @Test fun redirectAfterCredentialPostCannotReplayCredentials() {
        MockWebServer().use { cas -> MockWebServer().use { arbitrary -> MockWebServer().use { service ->
            cas.enqueue(MockResponse().setBody(form))
            cas.enqueue(MockResponse().setResponseCode(307).addHeader("Location", arbitrary.url("/login")))
            arbitrary.enqueue(MockResponse().setBody("unexpected"))
            val error = runCatching { client(cas, followRedirects = true)
                .login(service.url("/cas").toString(), "u", "p", false, null) }.exceptionOrNull() as ApiException
            assertEquals(SignInIssue.INCOMPLETE, error.signInIssue)
            assertEquals(2, cas.requestCount)
            assertEquals(0, arbitrary.requestCount)
        } } }
    }
}
