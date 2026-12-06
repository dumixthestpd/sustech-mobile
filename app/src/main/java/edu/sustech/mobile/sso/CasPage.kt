package edu.sustech.mobile.sso

import edu.sustech.mobile.core.ApiException
import edu.sustech.mobile.core.SignInIssue
import okhttp3.HttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.select.Selector.SelectorParseException
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale

/** Same visible-error classification as Survival's sso/providers/_cas_page.py. */
internal object CasPage {
    private val hiddenStyle = Regex(
        "(?:^|;)\\s*(?:display\\s*:\\s*none|visibility\\s*:\\s*hidden)\\s*(?:!important\\s*)?(?:;|$)",
        RegexOption.IGNORE_CASE,
    )

    fun failure(html: String, status: Int = 200): SignInIssue {
        if (status == 429) return SignInIssue.THROTTLED
        val doc = Jsoup.parse(html)
        // Conservative declared CSS hides: conditional rules may also hide content.
        // No computed CSS or media evaluation; match all selectors before DOM changes.
        val hiddenNodes = Collections.newSetFromMap(IdentityHashMap<Element, Boolean>())
        doc.select("style").forEach { sheet ->
            val css = sheet.data().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
            Regex("([^{}]+)\\{([^{}]*)\\}").findAll(css).forEach { rule ->
                if (hiddenStyle.containsMatchIn(rule.groupValues[2])) {
                    val selector = rule.groupValues[1].trim()
                    if (selector.isNotEmpty()) {
                        try {
                            hiddenNodes.addAll(doc.select(selector))
                        } catch (_: SelectorParseException) {
                            // Unsupported selectors do not establish a hide rule.
                        }
                    }
                }
            }
        }
        doc.getAllElements().toList().asReversed().filter { it in hiddenNodes }.forEach { it.remove() }
        doc.select("script,style,template,noscript,[hidden],[aria-hidden=true]").remove()
        doc.select("[style]").toList().filter {
            hiddenStyle.containsMatchIn(it.attr("style"))
        }.forEach { it.remove() }
        if (doc.select("input[name*=captcha],input[id*=captcha],.g-recaptcha,.h-captcha,iframe[src*=recaptcha],input[name=otp]").isNotEmpty())
            return SignInIssue.INTERACTIVE
        val message = doc.select("#msg,.errors,.alert-danger,.error-message,[role=alert]").text().lowercase(Locale.ROOT)
        if (listOf("验证码", "verification code", "one-time", "captcha", "二次验证").any { it in message })
            return SignInIssue.INTERACTIVE
        if (listOf("频繁", "频率", "too many", "rate limit", "temporarily locked", "账户锁定", "账号锁定").any { it in message })
            return SignInIssue.THROTTLED
        if (listOf("invalid credentials", "bad credentials", "incorrect password", "invalid username or password",
                "please check your credentials", "用户名或密码错误", "用户名或密码有误", "用户名或密码不正确").any { it in message })
            return SignInIssue.CREDENTIALS
        return SignInIssue.INCOMPLETE
    }

    data class Form(val action: HttpUrl, val hidden: Map<String, String>)

    fun form(html: String, page: HttpUrl): Form {
        val issue = failure(html)
        if (issue == SignInIssue.INTERACTIVE || issue == SignInIssue.THROTTLED) throw failureException(issue)
        val doc = Jsoup.parse(html, page.toString())
        doc.select("script,style,template,noscript").remove()
        val form = doc.select("form").firstOrNull {
            it.selectFirst("input[name=username]") != null && it.selectFirst("input[name=password]") != null
        } ?: throw failureException(SignInIssue.INCOMPLETE)
        val hidden = form.select("input[type=hidden][name]").associate { it.attr("name") to it.attr("value") }
        if (hidden["execution"].isNullOrBlank()) throw failureException(SignInIssue.INCOMPLETE)
        val action = page.resolve(form.attr("action").ifBlank { page.toString() })
            ?: throw failureException(SignInIssue.INCOMPLETE)
        if (action.scheme != page.scheme || action.host != page.host || action.port != page.port)
            throw failureException(SignInIssue.INCOMPLETE)
        return Form(action, hidden)
    }

    fun failureException(issue: SignInIssue) = ApiException(
        "CAS sign-in: ${issue.name}", refused = issue == SignInIssue.CREDENTIALS, signInIssue = issue,
    )
}
