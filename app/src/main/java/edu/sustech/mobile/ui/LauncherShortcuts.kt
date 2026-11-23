package edu.sustech.mobile.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import edu.sustech.mobile.R
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.service.Services

/** Stable public entry IDs; destinations reuse the service catalog and never accept URLs. */
object LauncherShortcuts {
    const val EXTRA_DESTINATION = "shortcut_destination"

    data class Destination(val id: String, val service: String, val label: Int, val icon: Int, val requiresAccount: Boolean = true) {
        fun target(context: Context): Intent = ServiceActivity.intent(context, requireNotNull(Services.byId(service)))
            .apply { if (id == "bb_deadlines") putExtra("bb_deadlines", true) }
    }

    // Keep IDs immutable across releases: pinned desktop icons outlive app updates.
    val destinations = listOf(
        Destination("ecard", "ecard", R.string.service_ecard, R.mipmap.shortcut_ecard),
        Destination("bb_deadlines", "blackboard", R.string.desktop_shortcut_deadlines, R.mipmap.shortcut_deadlines),
        Destination("transit", "transit", R.string.service_transit, R.mipmap.shortcut_bus, requiresAccount = false),
        Destination("timetable", "tis", R.string.desktop_shortcut_timetable, R.mipmap.shortcut_timetable),
    )

    fun resolve(id: String?): Destination? = destinations.firstOrNull { it.id == id }

    fun entryIntent(context: Context, destination: Destination): Intent =
        Intent(context, ShortcutActivity::class.java).setAction(Intent.ACTION_VIEW)
            .putExtra(EXTRA_DESTINATION, destination.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

    fun route(context: Context, destination: Destination, signedIn: Boolean = Credentials.configured): Intent =
        if (destination.requiresAccount && !signedIn) {
            Intent(context, LoginActivity::class.java).putExtra(EXTRA_DESTINATION, destination.id)
        } else destination.target(context)

    fun showPicker(fragment: Fragment) {
        val context = fragment.requireContext()
        val manager = context.getSystemService(ShortcutManager::class.java)
        if (manager?.isRequestPinShortcutSupported != true) {
            AlertDialog.Builder(context).setTitle(R.string.desktop_shortcuts_title)
                .setMessage(R.string.desktop_shortcuts_unsupported).setPositiveButton(android.R.string.ok, null).show()
            return
        }
        AlertDialog.Builder(context).setTitle(R.string.desktop_shortcuts_choose)
            .setItems(destinations.map { context.getString(it.label) }.toTypedArray()) { _, index ->
                val destination = destinations[index]
                val shortcut = ShortcutInfo.Builder(context, destination.id)
                    .setActivity(ComponentName(context, LoginActivity::class.java))
                    .setShortLabel(context.getString(destination.label))
                    .setIcon(Icon.createWithResource(context, destination.icon))
                    .setIntent(entryIntent(context, destination)).build()
                // A true return only means the launcher accepted the request, not that it was pinned.
                val requested = runCatching { manager.requestPinShortcut(shortcut, null) }.getOrDefault(false)
                if (!requested) Toast.makeText(context, R.string.desktop_shortcuts_failed, Toast.LENGTH_LONG).show()
            }.setNegativeButton(R.string.action_cancel, null).show()
    }
}
