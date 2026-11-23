package edu.sustech.mobile.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import edu.sustech.mobile.R
import edu.sustech.mobile.core.runIo
import edu.sustech.mobile.widget.WidgetData
import edu.sustech.mobile.widget.WidgetKind
import edu.sustech.mobile.widget.WidgetPrefs
import edu.sustech.mobile.widget.WidgetVariant
import edu.sustech.mobile.widget.QuickAccessWidgetPrefs

/** Selection describes a widget; only a validated launcher callback confirms placement. */
object DesktopPins {
    fun callback(context: Context, type: String, id: String, kind: String? = null): PendingIntent = PendingIntent.getBroadcast(context, 0,
        Intent(context, DesktopPinReceiver::class.java).setData(Uri.parse("sustech-mobile://desktop/$type/$id/${kind.orEmpty()}"))
            .putExtra("type", type).putExtra("target", id).putExtra("kind", kind), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    fun note(context: Context, message: Int) {
        val status = when (message) { R.string.desktop_pin_pending -> "pending"; R.string.desktop_pin_confirmed -> "confirmed"; else -> "rejected" }
        context.getSharedPreferences("desktop_pins", 0).edit().putString("status", status).apply()
    }

    fun status(context: Context): String = context.getString(when (context.getSharedPreferences("desktop_pins", 0).getString("status", "")) {
        "pending" -> R.string.desktop_pin_pending
        "confirmed" -> R.string.desktop_pin_confirmed
        "rejected" -> R.string.desktop_pin_rejected
        else -> R.string.desktop_pin_help
    })

    fun failed(fragment: Fragment, error: Throwable) {
        if (!fragment.isAdded) return
        val context = fragment.requireContext()
        Log.w("DesktopPins", "Pin request failed on ${android.os.Build.MANUFACTURER} / API ${android.os.Build.VERSION.SDK_INT}", error)
        note(context, R.string.desktop_pin_rejected)
        AlertDialog.Builder(context).setTitle(R.string.desktop_pin_failed_title).setMessage(R.string.desktop_pin_rejected)
            .setPositiveButton(R.string.desktop_pin_app_settings) { _, _ -> PermissionPrompts.appSettings(fragment) }
            .setNegativeButton(R.string.action_cancel, null).show()
    }

    fun widgets(fragment: Fragment) {
        val context = fragment.requireContext()
        AlertDialog.Builder(context).setTitle(R.string.desktop_widgets_title)
            .setItems(WidgetVariant.entries.map { context.getString(it.label) }.toTypedArray()) { _, index ->
                details(fragment, WidgetVariant.entries[index])
            }.setNegativeButton(R.string.action_cancel, null).show()
    }

    private fun details(fragment: Fragment, variant: WidgetVariant) {
        val context = fragment.requireContext()
        val dialog = AlertDialog.Builder(context).setTitle(variant.label)
            .setMessage(R.string.desktop_widget_catalog_help).setNegativeButton(R.string.action_cancel, null)
        if (AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported) {
            dialog.setPositiveButton(R.string.desktop_widget_request) { _, _ ->
                if (variant.info) {
                    val kinds = listOf(WidgetKind.CLASSES, WidgetKind.DEADLINES, WidgetKind.WEATHER, WidgetKind.BUS)
                    AlertDialog.Builder(context).setTitle(R.string.widget_config_title)
                        .setItems(kinds.map { WidgetData.titleOf(context, it) }.toTypedArray()) { _, index -> pinWidget(fragment, variant, kinds[index]) }
                        .setNegativeButton(R.string.action_cancel, null).show()
                } else pinWidget(fragment, variant, null)
            }
        }
        dialog.show()
    }

    /** Public integration point for Desktop settings; lists bound widgets, never guessed IDs. */
    fun manage(fragment: Fragment) {
        val context = fragment.requireContext()
        val manager = AppWidgetManager.getInstance(context)
        val bound = WidgetVariant.ids(context).mapNotNull { id ->
            val provider = manager.getAppWidgetInfo(id) ?: return@mapNotNull null
            val variant = WidgetVariant.fromComponent(context, provider.provider) ?: return@mapNotNull null
            id to variant
        }
        if (bound.isEmpty()) {
            AlertDialog.Builder(context).setTitle(R.string.desktop_widgets_manage).setMessage(R.string.desktop_widgets_none)
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        AlertDialog.Builder(context).setTitle(R.string.desktop_widgets_manage)
            .setItems(bound.mapIndexed { index, (id, variant) ->
                val content = if (variant.info) WidgetData.titleOf(context, WidgetPrefs.kind(context, id))
                    else context.getString(QuickAccessWidgetPrefs.actions(context, id).first().label)
                context.getString(R.string.desktop_widget_instance, context.getString(variant.label), content, index + 1)
            }.toTypedArray()) { _, index ->
                WidgetVariant.configurationIntent(context, bound[index].first)?.let(fragment::startActivity)
            }.setNegativeButton(R.string.action_cancel, null).show()
    }

    private fun pinWidget(fragment: Fragment, variant: WidgetVariant, kind: WidgetKind?) {
        val context = fragment.requireContext()
        note(context, R.string.desktop_pin_pending)
        fragment.viewLifecycleOwner.runIo(block = {
            check(AppWidgetManager.getInstance(context).requestPinAppWidget(variant.component(context), null,
                callback(context, "widget", variant.component(context).className, kind?.key))) { "Launcher rejected widget pin request" }
        }, onOk = {}, onErr = { failed(fragment, it) })
    }
}

class DesktopPinReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val target = intent.getStringExtra("target") ?: return
        when (intent.getStringExtra("type")) {
            "shortcut" -> {
                if (LauncherShortcuts.resolve(target) == null) return
                val manager = context.getSystemService(android.content.pm.ShortcutManager::class.java)
                if (manager.pinnedShortcuts.none { it.id == target }) return
            }
            "widget" -> {
                val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                val variant = WidgetVariant.forId(context, id) ?: return
                if (variant.component(context).className != target) return
                if (variant.info) {
                    val kind = WidgetKind.entries.firstOrNull { it.key == intent.getStringExtra("kind") && it != WidgetKind.CAMPUS_CARD_QR } ?: return
                    WidgetPrefs.write(context, id, kind, "")
                }
                WidgetVariant.refresh(context, id)
            }
            else -> return
        }
        DesktopPins.note(context, R.string.desktop_pin_confirmed)
    }
}
