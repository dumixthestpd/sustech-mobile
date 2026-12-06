package edu.sustech.mobile.sso

import edu.sustech.mobile.core.ApiException
import edu.sustech.mobile.core.SignInIssue
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class CasPageTest {
    @Test fun normalLoginAndScriptsDoNotEstablishCredentialRejection() {
        val html = "<title>Login</title><script>resourceLoadedSuccessfully(); badPassword='Invalid credentials'</script>" +
            "<!-- Invalid credentials --><div hidden class=errors>Invalid credentials</div>" +
            "<div class=errors style='display:none'>Invalid credentials</div><form>Sign in</form>"
        assertEquals(SignInIssue.INCOMPLETE, CasPage.failure(html))
    }

    @Test fun explicitVisibleFailuresAndChallengesAreDistinct() {
        assertEquals(SignInIssue.CREDENTIALS, CasPage.failure("<div id=msg class=errors>Invalid credentials.</div>"))
        assertEquals(SignInIssue.CREDENTIALS, CasPage.failure("<div class=alert-danger>用户名或密码错误</div>"))
        assertEquals(SignInIssue.THROTTLED, CasPage.failure("<div role=alert>操作过于频繁</div>"))
        assertEquals(SignInIssue.THROTTLED, CasPage.failure("", 429))
        assertEquals(SignInIssue.INTERACTIVE, CasPage.failure("<input name=captcha><div class=errors>Invalid credentials</div>"))
        assertEquals(SignInIssue.INCOMPLETE, CasPage.failure("<div class=errors>The login session has expired.</div>"))
    }

    @Test fun stylesheetHiddenErrorsAndChallengesAreIncomplete() {
        for (html in listOf(
            "<style>.errors{display:none}</style><div class=errors>Invalid credentials</div>",
            "<style>/* hidden placeholder */ div.errors, #msg { visibility: hidden !important; }</style>" +
                "<div class=errors>Invalid credentials</div><div id=msg>Invalid credentials</div>",
            "<style>.placeholder { display:none }</style><div class=placeholder>" +
                "<div class=errors>Invalid credentials</div><input name=captcha></div>",
            "<div style='display:none'><div style='display:none' class=errors>Invalid credentials</div></div>",
        )) assertEquals(SignInIssue.INCOMPLETE, CasPage.failure(html))
    }

    @Test fun unknownStylesheetSelectorDoesNotHideVisibleRejection() {
        assertEquals(SignInIssue.CREDENTIALS, CasPage.failure(
            "<style>.errors:unknown { display:none }</style><div class=errors>Invalid credentials</div>",
        ))
    }

    @Test fun unrelatedMediaBlockDoesNotDiscardDeclaredHide() {
        assertEquals(SignInIssue.INCOMPLETE, CasPage.failure(
            "<style>.errors{display:none}@media screen{body{color:red}}</style>" +
                "<div class=errors>Invalid credentials</div>",
        ))
    }

    @Test fun adjacentSiblingHideMatchesBeforePlaceholderRemoval() {
        assertEquals(SignInIssue.INCOMPLETE, CasPage.failure(
            "<style>.placeholder{display:none}.placeholder + .errors{display:none}</style>" +
                "<div class=placeholder></div><div class=errors>Invalid credentials</div>",
        ))
    }

    @Test fun formParsingSupportsAttributeOrderQuotesAndHiddenFields() {
        val page = "https://cas.sustech.edu.cn/cas/login?service=https%3A%2F%2Ftis.sustech.edu.cn%2Fcas".toHttpUrl()
        val form = CasPage.form("""<form method='post' action='login?service=https%3A%2F%2Ftis.sustech.edu.cn%2Fcas'>
            <input name='username'><input name='password' type='password'>
            <input value='flow-1&amp;x' type='hidden' name='execution'>
            <input name='geolocation' type='hidden' value=''></form>""", page)
        assertEquals("flow-1&x", form.hidden["execution"])
        assertEquals("", form.hidden["geolocation"])
        assertEquals(page, form.action)
    }

    @Test fun untrustedActionCannotReceiveCredentials() {
        val html = "<form action='https://outside.example/login'><input name=username><input name=password>" +
            "<input type=hidden name=execution value=token></form>"
        val error = runCatching { CasPage.form(html, "https://cas.sustech.edu.cn/cas/login".toHttpUrl()) }.exceptionOrNull() as ApiException
        assertFalse(error.refused)
        assertEquals(SignInIssue.INCOMPLETE, error.signInIssue)
        assertFalse(error.message!!.contains("token"))
    }
}
