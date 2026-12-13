package edu.sustech.mobile.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import edu.sustech.mobile.R
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.AppConfig
import edu.sustech.mobile.core.SignInIssue
import edu.sustech.mobile.core.ExperimentalFeatures
import edu.sustech.mobile.core.ApiException
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.core.CredentialAttempt
import edu.sustech.mobile.core.runIo
import edu.sustech.mobile.sso.Session

/** Normal password login and an opt-in interactive CAS fallback. */
class LoginActivity : AppCompatActivity() {

    private var offerWeb = false
    private var suggestion: androidx.appcompat.app.AlertDialog? = null

    private fun openWebLogin() {
        startActivity(Intent(this, WebLoginActivity::class.java))
    }

    override fun onDestroy() {
        suggestion?.dismiss()
        super.onDestroy()
    }

    private fun showWebLogin(button: MaterialButton) {
        offerWeb = true
        button.setText(R.string.web_login)
        button.visibility = View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        findViewById<View>(R.id.login_emergency).visibility =
            if (ExperimentalFeatures.enabled(this)) View.VISIBLE else View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.init(applicationContext)
        setContentView(R.layout.activity_login)
        findViewById<View>(R.id.login_emergency).visibility = if (ExperimentalFeatures.enabled(this)) View.VISIBLE else View.GONE
        findViewById<View>(R.id.login_emergency).setOnClickListener {
            startActivity(ServiceActivity.intent(this, edu.sustech.mobile.service.Services.emergency))
        }

        val inputSid = findViewById<TextInputEditText>(R.id.input_username)
        val inputPassword = findViewById<TextInputEditText>(R.id.input_password)
        val progress = findViewById<ProgressBar>(R.id.login_progress)
        val button = findViewById<MaterialButton>(R.id.btn_login)
        val status = findViewById<TextView>(R.id.login_status)
        val schoolSignIn = findViewById<MaterialButton>(R.id.login_school_sign_in)
        if (savedInstanceState?.getBoolean("offer_web") == true ||
            Credentials.needsBrowser) {
            showWebLogin(schoolSignIn)
        }
        schoolSignIn.setOnClickListener { openWebLogin() }

        inputSid.setText(Credentials.sid.ifEmpty { AppConfig.lastUsername })

        button.setOnClickListener {
            val sid = inputSid.text?.toString()?.trim().orEmpty()
            val password = inputPassword.text?.toString().orEmpty()
            if (sid.isEmpty() || password.isEmpty()) {
                Toast.makeText(this, R.string.login_missing_fields, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val attempt = Credentials.save(sid, password) ?: return@setOnClickListener
            signIn(attempt, progress, button, status)
        }

        // No account needed to look around: the catalog, the campus weather and
        // the service screens (which say what they need) all work without one.
        findViewById<MaterialButton>(R.id.btn_skip).setOnClickListener {
            openMain()
        }

        status.text = AppConfig.lastSignInNote
        if (Credentials.signedIn && !intent.getBooleanExtra(EXTRA_FORCE_LOGIN, false)) {
            // Nothing left to ask: the account is already saved, so open the
            // app and let the verification run alongside it. Waiting here is
            // what made "continue without credentials, then refresh" the fast
            // path — the verdict is the same a moment later, and the timeout
            // only ever bought a spinner.
            if (!Credentials.webSession) Session.verifyInBackground()
            openMain()
        }
    }

    private fun signIn(attempt: CredentialAttempt, progress: ProgressBar, button: MaterialButton, status: TextView) {
        val schoolSignIn = findViewById<MaterialButton>(R.id.login_school_sign_in)
        progress.visibility = View.VISIBLE
        button.isEnabled = false
        schoolSignIn.isEnabled = false
        fun finishAttempt(report: Session.SignInReport) {
            if (isFinishing || isDestroyed) return
            progress.visibility = View.GONE
            button.isEnabled = true
            schoolSignIn.isEnabled = true
            if (!Credentials.isCurrent(attempt)) return
            LoginFeedback.show(report, status, schoolSignIn)
            if (!Credentials.rememberSignInNote(attempt, status.text.toString())) return
            if (report.access == Session.Access.ACCEPTED) {
                openMain()
                return
            }
            if (report.issue == SignInIssue.INTERACTIVE || report.issue == SignInIssue.INCOMPLETE ||
                report.issue == SignInIssue.THROTTLED) {
                Credentials.discardInteractive(attempt)
                findViewById<TextInputEditText>(R.id.input_password).text?.clear()
            }
            showWebLogin(schoolSignIn)
            suggestion?.dismiss()
            suggestion = LoginFeedback.suggestWeb(this, status.text, report.issue, ::openWebLogin)
        }
        runIo(
            block = { Session.signIn(attempt) },
            onOk = ::finishAttempt,
            onErr = { error ->
                finishAttempt(Session.SignInReport(Session.Access.UNREACHABLE, "", (error as? ApiException)?.signInIssue))
            },
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("offer_web", offerWeb)
        super.onSaveInstanceState(outState)
    }

    private fun openMain() {
        val destination = LauncherShortcuts.resolve(intent.getStringExtra(LauncherShortcuts.EXTRA_DESTINATION))
        startActivity(destination?.target(this) ?: Intent(this, MainActivity::class.java))
        finish()
    }

    companion object {
        const val EXTRA_FORCE_LOGIN = "force_login"
    }
}
