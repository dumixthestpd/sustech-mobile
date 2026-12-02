package edu.sustech.mobile.ui

import android.view.View
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import edu.sustech.mobile.sso.Session

/** Short, localized sign-in feedback; never renders the returned school page. */
internal object LoginFeedback {
    fun show(report: Session.SignInReport, status: TextView, schoolSignIn: MaterialButton) {
        status.text = report.userMessage(status.context)
        schoolSignIn.visibility = if (report.issue != null) View.VISIBLE else View.GONE
    }
}
