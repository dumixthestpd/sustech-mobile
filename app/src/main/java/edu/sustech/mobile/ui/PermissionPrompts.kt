package edu.sustech.mobile.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import edu.sustech.mobile.R
import edu.sustech.mobile.transit.LocationProbe

/** Call only in response to a user action; permission alone never enables reminders. */
object PermissionPrompts {
    fun location(
        fragment: Fragment,
        launcher: ActivityResultLauncher<Array<String>>,
        onCancelled: () -> Unit = {},
    ) {
        val context = fragment.requireContext()
        if (LocationProbe.granted(context)) {
            if (!LocationProbe.enabled(context)) {
                explain(fragment, R.string.permission_location_title, R.string.permission_location_system_off,
                    R.string.permission_continue, onCancelled) {
                    openSettings(fragment, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
            } else {
                // Return through the caller's result handler without requesting a precision upgrade.
                val granted = LocationProbe.permissions.filter { allowed(context, it) }.toTypedArray()
                launcher.launch(granted)
            }
            return
        }
        val permission = Manifest.permission.ACCESS_COARSE_LOCATION
        val settings = needsSettings(fragment, permission)
        explain(fragment, R.string.permission_location_title,
            if (settings) R.string.permission_location_settings_body else R.string.permission_location_body,
            R.string.permission_continue, onCancelled,
            offerSettings = wasRequested(context, permission) && !settings,
            settingsAction = { appSettings(fragment) }) {
            if (settings) appSettings(fragment) else {
                markRequested(fragment, permission)
                launcher.launch(LocationProbe.permissions)
            }
        }
    }

    fun notifications(
        fragment: Fragment,
        launcher: ActivityResultLauncher<String>,
        onCancelled: () -> Unit = {},
    ) {
        val context = fragment.requireContext()
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val settings = Build.VERSION.SDK_INT < 33 || allowed(context, permission) || needsSettings(fragment, permission)
        explain(fragment, R.string.permission_notifications_title,
            if (settings && !notificationsAllowed(context)) R.string.permission_notifications_settings_body
            else R.string.permission_notifications_body,
            R.string.permission_continue, onCancelled,
            offerSettings = Build.VERSION.SDK_INT >= 33 && wasRequested(context, permission) && !settings,
            settingsAction = { notificationSettings(fragment) }) {
            if (settings) notificationSettings(fragment) else {
                markRequested(fragment, permission)
                launcher.launch(permission)
            }
        }
    }

    fun notificationsAllowed(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || allowed(context, Manifest.permission.POST_NOTIFICATIONS)) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun appSettings(fragment: Fragment) {
        fragment.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${fragment.requireContext().packageName}")))
    }

    fun notificationSettings(fragment: Fragment) {
        openSettings(fragment, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, fragment.requireContext().packageName))
    }

    private fun openSettings(fragment: Fragment, intent: Intent) {
        try {
            fragment.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            appSettings(fragment)
        }
    }

    private fun allowed(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun history(context: Context) = context.getSharedPreferences("permission_prompts", Context.MODE_PRIVATE)

    private fun wasRequested(context: Context, permission: String): Boolean =
        history(context).getBoolean("${permission}_requested", false)

    private fun markRequested(fragment: Fragment, permission: String) {
        history(fragment.requireContext()).edit().putBoolean("${permission}_requested", true).apply()
    }

    private fun needsSettings(fragment: Fragment, permission: String): Boolean {
        val prefs = history(fragment.requireContext())
        val rationale = fragment.shouldShowRequestPermissionRationale(permission)
        if (rationale) prefs.edit().putBoolean("${permission}_rationale_seen", true).apply()
        // A dismissed first runtime prompt also has requested=true and rationale=false.
        // Keep that case retryable. Only a previously observed denial supports a settings route.
        return wasRequested(fragment.requireContext(), permission) && !rationale &&
            prefs.getBoolean("${permission}_rationale_seen", false)
    }

    private fun explain(
        fragment: Fragment,
        @StringRes title: Int,
        @StringRes body: Int,
        @StringRes positive: Int,
        onCancelled: () -> Unit,
        offerSettings: Boolean = false,
        settingsAction: () -> Unit = {},
        onContinue: () -> Unit,
    ) {
        val owner = fragment.viewLifecycleOwner
        val builder = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(title)
            .setMessage(body)
            .setCancelable(true)
            .setPositiveButton(positive) { _, _ -> onContinue() }
            .setNegativeButton(R.string.action_cancel) { _, _ -> onCancelled() }
            .setOnCancelListener { onCancelled() }
        if (offerSettings) builder.setNeutralButton(R.string.permission_open_settings) { _, _ -> settingsAction() }
        val dialog = builder.create()
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { dialog.dismiss() }
        }
        owner.lifecycle.addObserver(observer)
        dialog.setOnDismissListener { owner.lifecycle.removeObserver(observer) }
        dialog.show()
    }
}
