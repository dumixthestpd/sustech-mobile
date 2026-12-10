package edu.sustech.mobile.sso

import android.util.Log
import edu.sustech.mobile.core.ApiException
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.AppConfig
import edu.sustech.mobile.core.Cache
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.core.CredentialAttempt
import edu.sustech.mobile.core.Hosts
import edu.sustech.mobile.core.SignInIssue
import edu.sustech.mobile.core.message
import edu.sustech.mobile.pms.PmsAuth
import edu.sustech.mobile.tis.Semester
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Auto sign-in for every service, from the one stored school account.
 *
 * Nothing in the UI signs in per service: screens call `ensureX()`, which
 * reuses a live session or silently re-authenticates with the stored
 * credentials, so expiry is invisible — the behavior the Python client gets
 * from `Authorizer.ensure()`.
 *
 * [signIn] classifies the outcome instead of returning a bare boolean, because
 * one of the services is campus-only: printing answers 403 from anywhere else,
 * and that must never be presented as "your account is wrong".
 */
object Session {

    /** How a sign-in attempt ended. */
    enum class Access {
        /** At least one service accepted the account. */
        ACCEPTED,

        /** A service answered and rejected the account — the credentials are wrong. */
        REFUSED,

        /** Nothing answered: off campus, offline, or the service is down. */
        UNREACHABLE,
    }

    /** The verdict plus per-service reasons, so a failure is never a mystery. */
    data class SignInReport(val access: Access, val detail: String, val issue: SignInIssue? = null) {
        fun userMessage(context: android.content.Context = App.context): String = issue?.message(context) ?: detail
    }

    /** One probe's outcome, with how long it held the user up. */
    private data class Probe(val access: Access, val reason: String, val millis: Long, val issue: SignInIssue? = null)

    /** TIS's CAS entry point, the same value the Python `TISAuth` uses. */
    private const val TIS_SERVICE = Hosts.TIS + "/cas"

    /** 校园卡门户的 Spring Security CAS 入口（实际跳转确认过）。 */
    private const val CARD_SERVICE =
        Hosts.CAMPUS_CARD + "/epay/j_spring_cas_security_check"

    /**
     * Signs in and reports the strongest signal seen.
     *
     * The course probe goes first and normally settles the question on its own:
     * CAS answers from any network, so it is both the credential check and the
     * fast one. Printing is asked **only** when the course probe could not
     * answer at all — an unreachable CAS is the single case where a second
     * opinion changes the verdict, and printing is campus-only, so probing it
     * on every sign-in spent a CAS handshake plus an RSA password login on the
     * one service that can never answer off campus. `ensurePrint()` and the
     * per-screen re-login still run it lazily, where it is actually needed.
     *
     * One flat rule drives the whole classification: only an explicit refusal
     * counts as a bad account. Off-campus (printing), timeouts and 5xx replies
     * are unreachable, so a user off campus is never told their password is
     * wrong because printing could not be reached.
     */
    @Synchronized
    fun signIn(attempt: CredentialAttempt = Credentials.snapshot()
        ?: throw ApiException("No school account saved", signInRequired = true)): SignInReport {
        if (!Credentials.isCurrent(attempt)) return SignInReport(Access.UNREACHABLE, "")
        val startedAt = System.currentTimeMillis()
        val courses = probe("courses") { coursesAccess(attempt) }
        val print: Probe?
        val access: Access
        if (courses.access == Access.UNREACHABLE && courses.issue == null) {
            print = probe("printing") { printAccess(attempt) }
            access = when {
                print.access == Access.ACCEPTED -> Access.ACCEPTED
                print.access == Access.REFUSED -> Access.REFUSED
                else -> Access.UNREACHABLE
            }
        } else {
            // Nothing to ask printing: the course probe already returned a
            // verdict, and only a second *verdict* could change it.
            print = null
            access = courses.access
        }
        val detail = listOfNotNull(courses, print)
            .filter { it.reason.isNotEmpty() }
            .joinToString(" · ") { it.reason }
        val timing = "courses ${courses.millis}ms, printing " +
            (print?.let { "${it.millis}ms" } ?: "skipped")
        val elapsed = System.currentTimeMillis() - startedAt
        Log.i(
            TAG,
            "sign-in $access in ${elapsed}ms ($timing)${if (detail.isEmpty()) "" else " · $detail"}",
        )
        val report = SignInReport(access, detail, if (access == Access.ACCEPTED) null else courses.issue ?: print?.issue)
        recordResult(attempt, report)
        return report
    }

    /** Also exercised by the synthetic native SharedPreferences check, without any network. */
    internal fun recordResult(attempt: CredentialAttempt, report: SignInReport): Boolean = when (report.access) {
        Access.ACCEPTED -> Credentials.markVerified(attempt)
        Access.REFUSED -> Credentials.markRejected(attempt)
        Access.UNREACHABLE -> Credentials.isCurrent(attempt)
    }

    /**
     * Verifies a saved account while the app is already open.
     *
     * With credentials stored there is nothing to ask and nothing worth gating
     * on: the verdict reads the same a second later, and holding the app shut
     * for it is what made "continue without credentials, then refresh" the
     * fast path. Runs on an app-level scope so the verdict still lands once the
     * sign-in screen is gone; a refusal ends up in the sign-in note the Account
     * tab shows.
     */
    fun verifyInBackground() {
        val attempt = Credentials.snapshot() ?: return
        scope.launch {
            val report = runCatching { signIn(attempt) }.getOrNull() ?: return@launch
            if (!Credentials.rememberSignInNote(attempt, report.userMessage())) return@launch
            if (report.detail.isNotEmpty()) Log.w(TAG, "sign-in: ${report.detail}")
        }
    }

    /** Outlives the sign-in screen — see [verifyInBackground]. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Runs one probe, turning any failure into a reason string, and times it. */
    private fun probe(name: String, block: () -> Access): Probe {
        val startedAt = System.currentTimeMillis()
        issues.remove(name)
        val (access, reason) = try {
            when (val result = block()) {
                Access.ACCEPTED -> result to ""
                else -> result to "$name: ${lastReason(name) ?: "no answer"}"
            }
        } catch (e: ApiException) {
            Access.UNREACHABLE to "$name: ${e.message}"
        } catch (e: Exception) {
            Access.UNREACHABLE to "$name: ${e::class.java.simpleName}: ${e.message}"
        }
        return Probe(access, reason, System.currentTimeMillis() - startedAt, issues[name])
    }

    /** Why the last probe for [name] failed, kept for the report. */
    private val reasons = HashMap<String, String>()
    private val issues = HashMap<String, SignInIssue>()

    private fun lastReason(name: String): String? = reasons[name]

    private fun note(name: String, reason: String) {
        reasons[name] = reason
    }

    /** Live print session, or a fresh one from the stored credentials. */
    fun ensurePrint(): Boolean = printAccess() == Access.ACCEPTED

    /** Live TIS session, or a fresh one from the stored credentials. */
    fun ensureCourses(): Semester? = runCatching { App.tis.currentSemester() }
        .getOrNull()
        ?: reloginCourses()

    /** True while a re-login is running, so the path cannot re-enter itself. */
    private var reloginInFlight = false

    fun reloginCourses(): Semester? {
        val attempt = Credentials.snapshot() ?: return null
        if (reloginInFlight) return null
        reloginInFlight = true
        return try {
            // A new session can belong to a different account; nothing cached
            // from the old one may survive it.
            Cache.invalidate("tis.")
            CasLogin.login(TIS_SERVICE, attempt.sid, attempt.password, xhr = true)
            App.tis.currentSemester()
        } catch (e: ApiException) {
            null
        } finally {
            reloginInFlight = false
        }
    }

    fun reloginPrint(): Boolean {
        if (reloginInFlight) {
            Log.w(TAG, "print re-login skipped: another re-login is running")
            return false
        }
        reloginInFlight = true
        return try {
            val access = printAccess()
            // The screen can only say "session expired"; the log has to say what
            // the server said, or a report of a dead print session is unreadable.
            Log.i(TAG, "print re-login $access${lastReason("printing")?.let { " · $it" } ?: ""}")
            access == Access.ACCEPTED
        } finally {
            reloginInFlight = false
        }
    }

    /**
     * Blackboard's CAS entry point — the same service URL the Python
     * `BBAuth` uses. Cookies land scoped to `bb.sustech.edu.cn`.
     */
    private const val BB_SERVICE =
        Hosts.BLACKBOARD + "/webapps/bb-sso-BBLEARN/index.jsp"

    /** Live Blackboard session, or a fresh one from the stored credentials. */
    fun ensureBb(): Boolean = runCatching { App.bb.isSignedIn() }
        .getOrNull() == true
        ?: reloginBb()

    /** 校园卡是否已被 CAS 接受（Account 页的会话探针）。 */
    fun ensureCard(): Boolean = runCatching { App.ecard.isSignedIn() }.getOrDefault(false)

    /**
     * 校园卡会话失效后静默重登。
     *
     * 与 [reloginBb] 同一套契约：复用已存凭据走一次 CAS，成功即返回 true。
     * 节流位 [reloginInFlight] 是共享的，避免多个服务同时打 CAS 被限流。
     */
    fun reloginCard(): Boolean {
        val attempt = Credentials.snapshot() ?: return false
        if (reloginInFlight) return false
        reloginInFlight = true
        return try {
            Cache.invalidate("ecard.")
            CasLogin.login(CARD_SERVICE, attempt.sid, attempt.password, xhr = false)
            App.ecard.isSignedIn()
        } catch (e: ApiException) {
            false
        } finally {
            reloginInFlight = false
        }
    }

    fun reloginBb(): Boolean {
        val attempt = Credentials.snapshot() ?: return false
        if (reloginInFlight) return false
        reloginInFlight = true
        return try {
            Cache.invalidate("bb.")
            CasLogin.login(BB_SERVICE, attempt.sid, attempt.password,
                xhr = false, submitValue = "提交")
            App.bb.isSignedIn()
        } catch (e: ApiException) {
            Log.w(TAG, "bb re-login failed: ${e.message}")
            false
        } finally {
            reloginInFlight = false
        }
    }

    // -- Per-service classification -------------------------------------------

    private fun printAccess(attempt: CredentialAttempt? = Credentials.snapshot()): Access {
        if (printSessionAlive()) return Access.ACCEPTED
        if (attempt == null) {
            Log.w(TAG, "print re-login skipped: no stored credentials")
            return Access.REFUSED
        }

        var refused = false
        // 1) SSO — the path the site's own client takes (its authcenter, then
        //    CAS), and the one the back end links to the print account. Skipped
        //    for a local test server, which has no authcenter in front of it.
        if (!AppConfig.isLocalHost(Hosts.host(AppConfig.baseUrl))) {
            try {
                PmsAuth.ssoLogin(
                    attempt.sid,
                    attempt.password,
                    Hosts.PMS + PmsAuth.MOBILE_PAGE,
                )
                Cache.invalidate("pms.")
                if (printSessionAlive()) return Access.ACCEPTED
                note("printing", "SSO sign-in did not produce a print session")
            } catch (e: ApiException) {
                if (e.refused) refused = true
                note("printing", e.message.orEmpty())
                Log.w(TAG, "printing: SSO sign-in failed — ${e.message}")
            }
        }
        // 2) The print system's own RSA password login.
        try {
            PmsAuth.login(attempt.sid, attempt.password)
            if (printSessionAlive()) return Access.ACCEPTED
            note("printing", "print login did not produce a session")
        } catch (e: ApiException) {
            if (e.refused) refused = true
            note("printing", e.message.orEmpty())
        }
        return if (refused) Access.REFUSED else Access.UNREACHABLE
    }

    /**
     * Session probe for the sign-in logic. Uses the un-wrapped check on purpose:
     * the wrapped one re-enters [reloginPrint] and would recurse.
     */
    private fun printSessionAlive(): Boolean = try {
        App.api.checkSession()
        true
    } catch (e: ApiException) {
        // The server's own words, kept: "无效会话，未登录" from code 4 means the
        // session is really gone; anything else here is a different fault.
        Log.w(TAG, "print session probe: ${e.message}")
        false
    }

    private fun coursesAccess(attempt: CredentialAttempt): Access {
        runCatching { App.tis.probeSemester() }.onSuccess { return Access.ACCEPTED }
        return try {
            CasLogin.login(TIS_SERVICE, attempt.sid, attempt.password, xhr = true)
            App.tis.probeSemester()
            Access.ACCEPTED
        } catch (e: ApiException) {
            note("courses", e.message.orEmpty())
            e.signInIssue?.let { issues["courses"] = it }
            if (e.refused) Access.REFUSED else Access.UNREACHABLE
        }
    }

    private const val TAG = "SustechSignIn"
}
