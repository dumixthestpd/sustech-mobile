package edu.sustech.mobile.tis

import edu.sustech.mobile.core.ApiException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TisSessionProbeTest {
    @Test fun `sign-in probe never launches an implicit login with mutable credentials`() {
        var requests = 0
        val api = TisApi(OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(302).message("Found").body("".toResponseBody()).build()
        }.build())
        repeat(2) {
            try {
                api.probeSemester()
                fail("Expired session must be reported to the attempt's own authentication flow")
            } catch (error: ApiException) {
                assertTrue(error.signInRequired)
            }
        }
        assertEquals(2, requests)
    }
}
