package edu.sustech.mobile.core

import android.content.Context

/**
 * The one credential pair the app keeps: the school account.
 *
 * Entered once (there is no per-service sign-in any more) and reused for every
 * service afterwards — the same contract as `sustech_survival`'s
 * `credentials.txt`: one cred, and services re-authenticate themselves forever
 * after.
 *
 * Stored in the app's private SharedPreferences. `allowBackup=false` keeps it
 * out of cloud backups; nothing else can read it without root. It is never
 * logged, never returned in a UI string, and never leaves the device except as
 * a CAS/RSA login body to the university's own endpoints.
 */
object Credentials {

    private const val PREFS = "sustech_mobile_creds"
    private const val KEY_SID = "sid"
    private const val KEY_PASSWORD = "password"
    private const val KEY_WEB = "web_session"
    private const val KEY_VALIDATION = "validation"

    enum class Validation {
        UNVERIFIED,
        VERIFIED,
        REJECTED,
    }

    private lateinit var appContext: Context
    private val revisions = CredentialRevision()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private val prefs get() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** True once a student ID and password have been entered. */
    val configured: Boolean get() = sid.isNotEmpty() && password.isNotEmpty()

    val needsBrowser: Boolean get() = prefs.getBoolean("needs_browser", false)
    val webSession: Boolean get() = prefs.getBoolean(KEY_WEB, false)
    val signedIn: Boolean get() = configured || webSession

    /** Only invoked after the user explicitly accepts verified service sessions. */
    fun useWebSession(cookies: List<okhttp3.Cookie>) {
        require(cookies.isNotEmpty())
        clear()
        App.resetSessions(cookies)
        AppConfig.lastUsername = ""
        prefs.edit().putBoolean(KEY_WEB, true).apply()
    }

    fun discardInteractive(attempt: CredentialAttempt) = revisions.ifCurrent(attempt) {
        revisions.replace {
            prefs.edit().remove(KEY_PASSWORD).remove(KEY_SID).putBoolean("needs_browser", true).apply()
        }
    }

    val sid: String get() = prefs.getString(KEY_SID, "").orEmpty()

    /** Read-only here; the only writer is [save]. */
    val password: String get() = prefs.getString(KEY_PASSWORD, "").orEmpty()

    val validation: Validation
        get() = when (prefs.getString(KEY_VALIDATION, null)) {
            Validation.VERIFIED.name -> Validation.VERIFIED
            Validation.REJECTED.name -> Validation.REJECTED
            else -> Validation.UNVERIFIED
        }

    /** Capture both fields and their generation before scheduling authentication. */
    fun snapshot(): CredentialAttempt? = revisions.capture { sid to password }

    fun isCurrent(attempt: CredentialAttempt): Boolean = revisions.ifCurrent(attempt) {}

    fun save(sid: String, password: String): CredentialAttempt? {
        val cleanSid = sid.trim()
        if (cleanSid.isEmpty() || password.isEmpty()) return null
        return revisions.replace {
            // Rejection clears SID but keeps the username for account-switch detection.
            val previousSid = this.sid.ifBlank { AppConfig.lastUsername }
            if (previousSid.isNotBlank() && previousSid != cleanSid)
                edu.sustech.mobile.reminders.DeadlineReminderEngine.forgetAccount(appContext)
            if (webSession) App.resetSessions(emptyList())
            prefs.edit()
                .remove("needs_browser")
                .remove(KEY_WEB)
                .putString(KEY_SID, cleanSid)
                .putString(KEY_PASSWORD, password)
                .putString(KEY_VALIDATION, Validation.UNVERIFIED.name)
                .apply()
            AppConfig.lastUsername = cleanSid
            AppConfig.lastSignInNote = ""
            snapshot()
        }
    }

    fun markVerified(attempt: CredentialAttempt): Boolean = revisions.ifCurrent(attempt) {
        if (configured) prefs.edit().putString(KEY_VALIDATION, Validation.VERIFIED.name).apply()
    }

    fun markRejected(attempt: CredentialAttempt): Boolean = revisions.ifCurrent(attempt) {
        val rejectedSid = sid
        prefs.edit()
            .remove(KEY_SID)
            .remove(KEY_PASSWORD)
            .putString(KEY_VALIDATION, Validation.REJECTED.name)
            .apply()
        if (rejectedSid.isNotEmpty()) AppConfig.lastUsername = rejectedSid
    }

    /** A delayed UI/background callback must not replace a newer account's note. */
    fun rememberSignInNote(attempt: CredentialAttempt, note: String): Boolean = revisions.ifCurrent(attempt) {
        AppConfig.lastSignInNote = note
    }

    fun clear() = revisions.replace {
        edu.sustech.mobile.reminders.DeadlineReminderEngine.forgetAccount(appContext)
        prefs.edit().clear().apply()
        AppConfig.lastSignInNote = ""
    }
}
