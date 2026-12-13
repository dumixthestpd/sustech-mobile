package edu.sustech.mobile.sso

import okhttp3.Cookie
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class WebLoginTest {
    @Test fun serviceBinding() {
        for (service in WebService.values()) {
            val target = service.endpoint
            assertEquals(target, service.login.queryParameter("service"))
            assertTrue(WebService.official(service.login))
            assertTrue(service.accepts("$target?ticket=ST-test".toHttpUrl()))
            for (bad in listOf(target, "$target?ticket=", "$target?ticket=x&ticket=y",
                "$target?ticket=x&x=1", "$target/other?ticket=x", "$target?ticket=x#frag",
                target.replace("https:", "http:") + "?ticket=x",
                target.replace(".edu.cn", ".edu.cn.invalid") + "?ticket=x")) {
                assertFalse(service.accepts(bad.toHttpUrl()))
            }
        }
        assertFalse(WebService.official("https://cas.sustech.edu.cn.invalid/cas/login".toHttpUrl()))
        assertFalse(WebService.official("http://cas.sustech.edu.cn/cas/login".toHttpUrl()))
    }

    @Test fun isolatedTrialDoesNotImportOldOrCrossDomainState() {
        val target = WebService.TIS.target
        val jar = TrialJar(target.host)
        val cookie = Cookie.Builder().name("session").value("fixture").hostOnlyDomain(target.host).secure().build()
        assertTrue(jar.snapshot().isEmpty())
        jar.saveFromResponse(target, listOf(cookie, cookie.newBuilderForTest()))
        assertEquals(listOf(cookie), jar.snapshot())
        assertTrue(jar.loadForRequest(WebService.BB.target).isEmpty())
        assertTrue(TrialJar(target.host).loadForRequest(target).isEmpty())
        jar.saveFromResponse(target, listOf(Cookie.Builder().name("session").value("").hostOnlyDomain(target.host).expiresAt(0).build()))
        assertTrue(jar.snapshot().isEmpty())
    }

    @Test fun callbackAloneDoesNotProveAuthentication() {
        for (service in WebService.values()) {
            val callback = (service.endpoint + "?ticket=ST-fixture").toHttpUrl()
            val valid = when (service) {
                WebService.TIS -> """{"XN":"2026","XQ":"1"}"""
                WebService.BB -> """{"id":"student"}"""
                WebService.WS -> "StudentExchange_2247/ProjectList2247.do?ts=123&userToken=abcd"
                WebService.CARD -> """<div class="weui-cell__bd"><p>学工号</p></div><div class="weui-cell__ft">fixture</div>"""
            }
            for (responseBody in listOf(valid, "<html>Sign in</html>")) {
                var calls = 0
                val trial = WebLogin { jar -> OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    assertEquals(callback.host, request.url.host)
                    if (calls++ == 0) {
                        assertEquals(callback, request.url)
                        assertTrue(jar.loadForRequest(callback).isEmpty())
                        val session = Cookie.Builder().name("session").value("fixture").hostOnlyDomain(callback.host).secure().build()
                        jar.saveFromResponse(callback, listOf(session))
                    } else {
                        assertNull(request.url.queryParameter("ticket"))
                        assertEquals(1, jar.loadForRequest(request.url).size)
                    }
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK").body(responseBody.toResponseBody()).build()
                }.build() }
                val result = runCatching { trial.verify(service, callback) }
                assertEquals(2, calls)
                assertEquals(service.name, responseBody == valid, result.isSuccess)
            }
        }
    }

    private fun Cookie.newBuilderForTest() = Cookie.Builder().name(name).value(value).domain("sustech.edu.cn").build()
}
