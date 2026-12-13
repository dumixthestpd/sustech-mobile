package edu.sustech.mobile.ui

import android.content.Intent
import android.os.Bundle
import android.util.Log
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
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.core.CredentialAttempt
import edu.sustech.mobile.core.friendly
import edu.sustech.mobile.core.runIo
import edu.sustech.mobile.sso.Session

/** Normal password login and an opt-in interactive CAS fallback. */
class LoginActivity : AppCompatActivity() {

    private var offerWeb = false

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
        if (ExperimentalFeatures.enabled(this) || savedInstanceState?.getBoolean("offer_web") == true ||
            Credentials.needsBrowser) {
            showWebLogin(schoolSignIn)
        }
        schoolSignIn.setOnClickListener {
            if (offerWeb) {
                startActivity(Intent(this, WebLoginActivity::class.java))
                return@setOnClickListener
            }
            startActivity(ServicePortalActivity.intent(this, "https://cas.sustech.edu.cn/cas/login"))
        }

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
        runIo(
            block = { Session.signIn(attempt) },
            onOk = { report ->
                progress.visibility = View.GONE
                button.isEnabled = true
                schoolSignIn.isEnabled = true
                if (!Credentials.rememberSignInNote(attempt, report.userMessage(this))) return@runIo
                // Show (and remember) the reason, not just the verdict.
                LoginFeedback.show(report, status, schoolSignIn)
                val needsBrowser = report.issue == SignInIssue.INTERACTIVE || report.issue == SignInIssue.INCOMPLETE
                if (needsBrowser) {
                    Credentials.discardInteractive(attempt)
                    findViewById<TextInputEditText>(R.id.input_password).text?.clear()
                }
                if (needsBrowser || ExperimentalFeatures.enabled(this)) showWebLogin(schoolSignIn)
                if (report.detail.isNotEmpty()) Log.w(TAG, "sign-in: $report.detail")
                when (report.access) {
                    Session.Access.ACCEPTED -> openMain()

                    // Only an explicit refusal means the account is wrong.
                    Session.Access.REFUSED -> {
                        Toast.makeText(this, R.string.login_rejected, Toast.LENGTH_LONG).show()
                    }

                    // Printing is campus-only, so "nothing answered" is a
                    // network fact, not a credential fact: let the user in and
                    // say what happened.
                    Session.Access.UNREACHABLE -> {
                        if (report.issue != null) return@runIo
                        Toast.makeText(this, R.string.login_unreachable, Toast.LENGTH_LONG).show()
                        openMain()
                    }
                }
            },
            onErr = { error ->
                progress.visibility = View.GONE
                button.isEnabled = true
                schoolSignIn.isEnabled = true
                if (!Credentials.isCurrent(attempt)) return@runIo
                Toast.makeText(this, error.friendly(this), Toast.LENGTH_LONG).show()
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
        private const val TAG = "SustechSignIn"
        const val EXTRA_FORCE_LOGIN = "force_login"
    }
}
