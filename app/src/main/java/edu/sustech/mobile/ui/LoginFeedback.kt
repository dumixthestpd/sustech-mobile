package edu.sustech.mobile.ui

import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import edu.sustech.mobile.R
import edu.sustech.mobile.core.SignInIssue
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import edu.sustech.mobile.sso.Session

/** Short, localized sign-in feedback; never renders the returned school page. */
internal object LoginFeedback {
    fun show(report: Session.SignInReport, status: TextView, schoolSignIn: MaterialButton) {
        status.text = when {
            report.issue != null -> report.userMessage(status.context)
            report.access == Session.Access.REFUSED -> status.context.getString(R.string.login_rejected)
            report.access == Session.Access.UNREACHABLE -> status.context.getString(R.string.login_unreachable)
            else -> ""
        }
        schoolSignIn.setText(R.string.web_login)
        schoolSignIn.visibility = if (report.access == Session.Access.ACCEPTED) View.GONE else View.VISIBLE
    }

    fun suggestWeb(host: AppCompatActivity, reason: CharSequence, issue: SignInIssue?, open: () -> Unit): AlertDialog {
        val wait = issue == SignInIssue.THROTTLED
        val message = host.getString(if (wait) R.string.web_wait else R.string.web_suggestion, reason)
        val dialog = AlertDialog.Builder(host).setTitle(R.string.web_failure_title).setMessage(message)
        if (wait) dialog.setPositiveButton(android.R.string.ok, null)
        else dialog.setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.web_try) { _, _ -> open() }
        return dialog.show()
    }
}
