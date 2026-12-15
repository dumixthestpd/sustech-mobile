package edu.sustech.mobile.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import edu.sustech.mobile.R
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.AppConfig
import edu.sustech.mobile.core.ApiException
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.core.Hosts
import edu.sustech.mobile.core.SessionProbe
import edu.sustech.mobile.core.ThemePreferences
import edu.sustech.mobile.core.friendly
import edu.sustech.mobile.core.runIo
import edu.sustech.mobile.core.sessionProbe
import edu.sustech.mobile.sso.Session
import edu.sustech.mobile.pms.PmsApi
import edu.sustech.mobile.transit.LocationProbe
import okhttp3.Request

/**
 * A single Account settings category. Only its controls are inflated, and session/network
 * probes run only in Account & sign-in; release checks run only in About.
 *
 * Sessions are per host, so "signed in" is answered per service — and each of
 * them re-authenticates on its own from the stored account.
 */
class AccountSettingsFragment : Fragment(R.layout.fragment_account_settings), Refreshable {

    private lateinit var locationPermission: ActivityResultLauncher<Array<String>>
    private lateinit var notificationPermission: ActivityResultLauncher<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // MainActivity can remove and later reuse this same tab instance.
        locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            renderPermissions()
        }
        notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            renderPermissions()
        }
    }

    private val section: AccountSettingsSection
        get() = AccountSettingsSection.from(arguments?.getString("section"))

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        layoutInflater.inflate(section.content, view.findViewById<android.view.ViewGroup>(R.id.account_settings_content), true)
        when (section) {
            AccountSettingsSection.EXPERIMENTAL -> {
                val toggle = view.findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.experimental_enabled)
                toggle.isChecked = edu.sustech.mobile.core.ExperimentalFeatures.enabled(requireContext())
                toggle.setOnCheckedChangeListener { _, enabled ->
                    edu.sustech.mobile.core.ExperimentalFeatures.setEnabled(requireContext(), enabled)
                    val manager = android.appwidget.AppWidgetManager.getInstance(requireContext())
                    manager.installedProviders.filter { it.provider.packageName == requireContext().packageName }.forEach { provider ->
                        manager.getAppWidgetIds(provider.provider).forEach { id ->
                            edu.sustech.mobile.widget.CampusCardWidgetProvider.updateWidget(requireContext(), id)
                        }
                    }
                }
                view.findViewById<View>(R.id.experimental_join_group).setOnClickListener { FeedbackGroup.open(requireActivity()) }
                view.findViewById<View>(R.id.experimental_copy_group).setOnClickListener { FeedbackGroup.copy(requireContext()) }
            }
            AccountSettingsSection.APPEARANCE -> bindAppearance(view)
            AccountSettingsSection.DESKTOP -> {
                view.findViewById<View>(R.id.account_desktop_shortcuts).setOnClickListener { LauncherShortcuts.showPicker(this) }
                view.findViewById<View>(R.id.account_desktop_widgets).setOnClickListener { DesktopPins.widgets(this) }
                view.findViewById<View>(R.id.account_desktop_manage).setOnClickListener { DesktopPins.manage(this) }
            }
            AccountSettingsSection.PERMISSIONS -> {
                view.findViewById<View>(R.id.btn_location_permission).setOnClickListener {
                    if (LocationProbe.granted(requireContext()) && LocationProbe.enabled(requireContext())) PermissionPrompts.appSettings(this)
                    else PermissionPrompts.location(this, locationPermission) { renderPermissions() }
                }
                view.findViewById<View>(R.id.btn_notification_permission).setOnClickListener {
                    if (PermissionPrompts.notificationsAllowed(requireContext())) PermissionPrompts.notificationSettings(this)
                    else PermissionPrompts.notifications(this, notificationPermission) { renderPermissions() }
                }
            }
            AccountSettingsSection.ACCOUNT -> bindAccount(view)
            AccountSettingsSection.ABOUT -> {
                view.findViewById<TextView>(R.id.account_version).text = getString(R.string.settings_version, edu.sustech.mobile.BuildConfig.VERSION_NAME)
                view.findViewById<View>(R.id.check_updates).setOnClickListener { checkForUpdate() }
                for (id in listOf(R.id.account_releases, R.id.btn_update)) view.findViewById<View>(id).setOnClickListener {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(edu.sustech.mobile.core.UpdateChecker.RELEASES_PAGE)))
                }
            }
        }
    }

    private fun bindAccount(view: View) {
        view.findViewById<View>(R.id.card_server).visibility = if (AppConfig.hasServerOverride) View.VISIBLE else View.GONE
        val server = view.findViewById<TextInputEditText>(R.id.input_server)
        server.setText(AppConfig.baseUrl)
        view.findViewById<TextView>(R.id.account_server).text = AppConfig.baseUrl
        view.findViewById<View>(R.id.btn_server_save).setOnClickListener {
            AppConfig.baseUrl = server.text?.toString().orEmpty()
            server.setText(AppConfig.baseUrl)
            view.findViewById<TextView>(R.id.account_server).text = AppConfig.baseUrl
            Toast.makeText(requireContext(), R.string.server_saved, Toast.LENGTH_SHORT).show()
            load()
        }
        view.findViewById<View>(R.id.btn_forget).setOnClickListener {
            if (!Credentials.signedIn) {
                startActivity(Intent(requireContext(), LoginActivity::class.java))
                return@setOnClickListener
            }
            edu.sustech.mobile.core.Cache.clear()
            Credentials.clear()
            App.resetSessions(emptyList())
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            Toast.makeText(requireContext(), R.string.account_forgotten, Toast.LENGTH_SHORT).show()
            startActivity(Intent(requireContext(), LoginActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
    }

    private fun bindAppearance(view: View) {
        view.findViewById<View>(R.id.btn_theme).setOnClickListener {
            val modes = ThemePreferences.Mode.values()
            AlertDialog.Builder(requireContext()).setTitle(R.string.theme_title)
                .setSingleChoiceItems(themeNames(), modes.indexOf(ThemePreferences.read(requireContext()))) { dialog, index ->
                    dialog.dismiss()
                    ThemePreferences.write(requireContext(), modes[index])
                    renderThemeSetting()
                }.setNegativeButton(R.string.action_cancel, null).show()
        }
        view.findViewById<View>(R.id.btn_language).setOnClickListener {
            AlertDialog.Builder(requireContext()).setTitle(R.string.language_title)
                .setSingleChoiceItems(languageNames(), selectedLanguageIndex()) { dialog, index ->
                    dialog.dismiss()
                    if (index != selectedLanguageIndex()) {
                        val tag = arrayOf("", "en", "zh-CN", "ru")[index]
                        AppCompatDelegate.setApplicationLocales(if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag))
                    }
                }.setNegativeButton(R.string.action_cancel, null).show()
        }
    }

    private fun languageNames(): Array<String> = arrayOf(
        getString(R.string.language_system),
        getString(R.string.language_english),
        getString(R.string.language_chinese),
        getString(R.string.language_russian),
    )

    private fun themeNames(): Array<String> = arrayOf(
        getString(R.string.theme_system),
        getString(R.string.theme_light),
        getString(R.string.theme_dark),
    )

    private fun renderThemeSetting() {
        view?.findViewById<TextView>(R.id.account_theme)?.text =
            themeNames()[ThemePreferences.Mode.values().indexOf(ThemePreferences.read(requireContext()))]
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun refresh() {
        if (view == null) return
        when (section) {
            AccountSettingsSection.APPEARANCE -> {
                renderThemeSetting()
                requireView().findViewById<TextView>(R.id.account_language).setText(languageNames()[selectedLanguageIndex()])
            }
            AccountSettingsSection.DESKTOP -> requireView().findViewById<TextView>(R.id.account_desktop_status).text = DesktopPins.status(requireContext())
            AccountSettingsSection.EXPERIMENTAL -> Unit
            AccountSettingsSection.PERMISSIONS -> renderPermissions()
            AccountSettingsSection.ACCOUNT -> load()
            AccountSettingsSection.ABOUT -> checkForUpdate()
        }
    }

    private fun renderPermissions() {
        val root = view ?: return
        val context = requireContext()
        val locationGranted = LocationProbe.granted(context)
        val locationEnabled = LocationProbe.enabled(context)
        root.findViewById<TextView>(R.id.account_location_permission).setText(when {
            !locationEnabled -> R.string.permission_location_system_disabled
            !locationGranted -> R.string.permission_not_allowed
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED -> R.string.permission_location_precise
            else -> R.string.permission_location_approximate
        })
        root.findViewById<MaterialButton>(R.id.btn_location_permission).setText(
            if (!locationEnabled && locationGranted) R.string.permission_open_location_settings
            else if (locationGranted) R.string.permission_location_settings
            else R.string.permission_allow_location,
        )
        val notificationsAllowed = PermissionPrompts.notificationsAllowed(context)
        root.findViewById<TextView>(R.id.account_notification_permission).setText(
            if (notificationsAllowed) R.string.permission_allowed else R.string.permission_notifications_disabled,
        )
        root.findViewById<MaterialButton>(R.id.btn_notification_permission).setText(
            if (notificationsAllowed) R.string.permission_notification_settings else R.string.permission_allow_notifications,
        )
    }

    private fun selectedLanguageIndex(): Int = when (
        AppCompatDelegate.getApplicationLocales().get(0)?.language
    ) {
        "en" -> 1
        "zh" -> 2
        "ru" -> 3
        else -> 0
    }

    private fun load() {
        val account = view?.findViewById<TextView>(R.id.account_identity)
        val accountState = view?.findViewById<TextView>(R.id.account_identity_state)
        val printSession = view?.findViewById<TextView>(R.id.account_print_session)
        val tisSession = view?.findViewById<TextView>(R.id.account_tis_session)
        val network = view?.findViewById<TextView>(R.id.account_network)
        val hasAccount = Credentials.signedIn
        view?.findViewById<MaterialButton>(R.id.web_renew)?.apply {
            // An adopted web-only account must be able to renew even after experiments are disabled.
            visibility = if (Credentials.webSession || edu.sustech.mobile.core.ExperimentalFeatures.enabled(requireContext()))
                View.VISIBLE else View.GONE
            setText(if (Credentials.webSession) R.string.web_renew else R.string.web_login)
            setOnClickListener { startActivity(Intent(requireContext(), WebLoginActivity::class.java)) }
        }

        account?.text = when {
            Credentials.webSession -> getString(R.string.web_login)
            hasAccount -> Credentials.sid
            Credentials.validation == Credentials.Validation.REJECTED ->
                AppConfig.lastUsername.ifEmpty { getString(R.string.account_unknown) }
            else -> getString(R.string.account_unknown)
        }
        accountState?.setText(
            if (Credentials.webSession) R.string.web_session_note else when (Credentials.validation) {
                Credentials.Validation.VERIFIED -> R.string.account_creds_verified
                Credentials.Validation.REJECTED -> R.string.account_verification_failed
                Credentials.Validation.UNVERIFIED ->
                    if (hasAccount) R.string.account_creds_saved else R.string.account_creds_missing
            },
        )
        view?.findViewById<View>(R.id.account_signed_out)?.visibility =
            if (hasAccount) View.GONE else View.VISIBLE
        view?.findViewById<View>(R.id.account_diagnostics)?.visibility =
            if (hasAccount) View.VISIBLE else View.GONE
        view?.findViewById<MaterialButton>(R.id.btn_forget)?.setText(
            if (hasAccount) R.string.account_forget else R.string.action_sign_in,
        )
        if (!hasAccount) return

        viewLifecycleOwner.runIo(
            block = { App.api.check() },
            onOk = { printSession?.setText(R.string.account_session_valid) },
            onErr = { error ->
                printSession?.text = when (sessionProbe(error)) {
                    // The print service is campus-only: not reaching it is a location
                    // fact, not a broken session — "网络错误" there reads as if printing
                    // were down while it works perfectly on campus.
                    SessionProbe.UNREACHABLE -> getString(R.string.account_print_campus_only)
                    SessionProbe.REFUSED -> getString(R.string.account_print_unavailable)
                    else -> error.friendly(requireContext())
                }
            },
        )
        viewLifecycleOwner.runIo(
            block = { Session.ensureCourses() },
            onOk = { semester ->
                tisSession?.text = if (semester == null) {
                    getString(R.string.account_session_invalid)
                } else {
                    getString(
                        R.string.tis_semester,
                        semester.labelEn.ifEmpty { semester.label },
                        getString(R.string.account_session_valid),
                    )
                }
            },
            onErr = { tisSession?.setText(R.string.account_session_invalid) },
        )
        viewLifecycleOwner.runIo(
            block = { networkClass() },
            onOk = { network?.text = it },
            onErr = { network?.setText(R.string.network_none) },
        )
    }

    /**
     * Update check against GitHub Releases. The card stays hidden when the
     * build is current — "you are up to date" is not worth a permanent card —
     * and a failed check is silent: updates must never nag louder than the
     * network deserves.
     */
    private fun checkForUpdate() {
        val button = view?.findViewById<TextView>(R.id.check_updates) ?: return
        if (!button.isEnabled) return
        button.isEnabled = false
        button.setText(R.string.update_running)
        val card = view?.findViewById<View>(R.id.card_update) ?: return
        val title = view?.findViewById<TextView>(R.id.account_update_title)
        val detail = view?.findViewById<TextView>(R.id.account_update_detail)
        viewLifecycleOwner.runIo(
            block = { edu.sustech.mobile.core.UpdateChecker.check(App.http.newBuilder().callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build()) },
            onOk = { update ->
                if (!isAdded) return@runIo
                button.isEnabled = true
                activity?.invalidateOptionsMenu()
                button.setText(if (update == null) R.string.update_current else R.string.update_manual)
                if (update == null) {
                    card.visibility = View.GONE
                    return@runIo
                }
                val size = update.apkSize?.let {
                    " · " + getString(R.string.update_size, it / 1024.0 / 1024.0)
                }.orEmpty()
                title?.text = getString(R.string.update_available, update.tag)
                detail?.text = update.name + size
                card.visibility = View.VISIBLE
            },
            onErr = { button.isEnabled = true; button.setText(R.string.update_retry) },
        )
    }

    /**
     * The host root can reply with HTTP 405 even when the printing API is
     * blocked. Only a valid response from the public PMS endpoint proves that
     * printing is usable. Any other PMS reply still proves the phone is online.
     */
    private fun networkClass(): String {
        return when (App.api.reachability()) {
            PmsApi.Reachability.AVAILABLE -> getString(R.string.network_campus)
            PmsApi.Reachability.REPLIED -> getString(R.string.network_off_campus)
            PmsApi.Reachability.UNREACHABLE -> {
                if (ping("https://" + Hosts.CAS + "/cas/login") != null)
                    getString(R.string.network_off_campus)
                else getString(R.string.network_none)
            }
        }
    }

    /** HTTP status of a GET to [url], or null when nothing answered at all. */
    private fun ping(url: String): Int? = try {
        App.http.newCall(
            Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", edu.sustech.mobile.sso.CasLogin.UA)
                .build(),
        ).execute().use { it.code }
    } catch (e: Exception) {
        // No connection at all is the answer; redirects do not throw because
        // API calls never follow them — the 30x code is the answer.
        null
    }
}
