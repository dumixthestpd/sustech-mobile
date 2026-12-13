package edu.sustech.mobile.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import edu.sustech.mobile.R
import edu.sustech.mobile.core.AppConfig
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.reminders.ReminderPreferences
import edu.sustech.mobile.ui.bb.DeadlineReminderActivity

/** Account is the settings directory. Controls and diagnostics live in their own pages. */
class AccountFragment : Fragment(R.layout.fragment_account), Refreshable {
    override fun onViewCreated(view: View, state: Bundle?) { super.onViewCreated(view, state); refresh() }
    override fun onResume() { super.onResume(); refresh() }
    override fun refresh() {
        val root = view ?: return
        fun row(id: Int, title: Int, summary: String, icon: Int, section: AccountSettingsSection) {
            root.findViewById<SettingsRow>(id).show(title, summary, icon) {
                startActivity(AccountSettingsActivity.intent(requireContext(), section))
            }
        }
        val accountSummary = when {
            Credentials.webSession -> getString(R.string.web_login)
            Credentials.configured -> Credentials.sid
            Credentials.validation == Credentials.Validation.REJECTED ->
                AppConfig.lastUsername.ifEmpty { getString(R.string.account_verification_failed) }
            else -> getString(R.string.account_creds_missing)
        }
        row(R.id.settings_account, R.string.settings_account_title, accountSummary,
            R.drawable.ic_person, AccountSettingsSection.ACCOUNT)
        row(R.id.settings_appearance, R.string.settings_appearance_title, getString(R.string.settings_appearance_summary),
            R.drawable.ic_settings_appearance, AccountSettingsSection.APPEARANCE)
        root.findViewById<SettingsRow>(R.id.settings_home).show(R.string.home_layout_title,
            getString(R.string.settings_home_summary), R.drawable.ic_grid) { startActivity(Intent(requireContext(), HomeSettingsActivity::class.java)) }
        row(R.id.settings_desktop, R.string.settings_desktop_title, getString(R.string.settings_desktop_summary),
            R.drawable.ic_settings_desktop, AccountSettingsSection.DESKTOP)
        root.findViewById<SettingsRow>(R.id.settings_reminders).show(R.string.settings_reminders_title,
            getString(if (ReminderPreferences.read(requireContext()).enabled) R.string.settings_reminders_on else R.string.settings_reminders_off),
            R.drawable.ic_settings_notifications) { startActivity(Intent(requireContext(), DeadlineReminderActivity::class.java)) }
        row(R.id.settings_permissions, R.string.settings_permissions_title, getString(R.string.settings_permissions_summary),
            R.drawable.ic_settings_shield, AccountSettingsSection.PERMISSIONS)
        row(R.id.settings_experimental, R.string.settings_experimental_title,
            getString(if (edu.sustech.mobile.core.ExperimentalFeatures.enabled(requireContext())) R.string.experimental_on else R.string.experimental_off),
            R.drawable.ic_settings_info, AccountSettingsSection.EXPERIMENTAL)
        row(R.id.settings_about, R.string.settings_about_title,
            getString(R.string.settings_version, edu.sustech.mobile.BuildConfig.VERSION_NAME), R.drawable.ic_settings_info, AccountSettingsSection.ABOUT)
    }
}
