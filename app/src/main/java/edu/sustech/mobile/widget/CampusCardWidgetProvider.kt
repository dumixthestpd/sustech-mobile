package edu.sustech.mobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import edu.sustech.mobile.R
import edu.sustech.mobile.ui.ServiceActivity
import edu.sustech.mobile.ui.ServicePortalActivity

/** The configurable 2×2 quick-access widget (keeps its original component id for upgrades). */
open class CampusCardWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        widgetIds.forEach { updateWidget(context, it) }
        InfoWidgetProvider.scheduleTicks(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { QuickAccessWidgetPrefs.clear(context, it) }
        super.onDeleted(context, appWidgetIds)
        InfoWidgetProvider.scheduleTicks(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        updateWidget(context, id)
    }

    override fun onDisabled(context: Context) { InfoWidgetProvider.scheduleTicks(context); super.onDisabled(context) }

    companion object {
        private val TILE_IDS = intArrayOf(
            R.id.widget_shortcut_tile_1, R.id.widget_shortcut_tile_2,
            R.id.widget_shortcut_tile_3, R.id.widget_shortcut_tile_4,
        )
        private val ICON_IDS = intArrayOf(
            R.id.widget_shortcut_icon_1, R.id.widget_shortcut_icon_2,
            R.id.widget_shortcut_icon_3, R.id.widget_shortcut_icon_4,
        )
        private val LABEL_IDS = intArrayOf(
            R.id.widget_shortcut_label_1, R.id.widget_shortcut_label_2,
            R.id.widget_shortcut_label_3, R.id.widget_shortcut_label_4,
        )

        fun updateWidget(context: Context, widgetId: Int) {
            val manager = AppWidgetManager.getInstance(context)
            val variant = WidgetVariant.forId(context, widgetId) ?: return
            if (variant.info) return
            val (width, height) = WidgetVariant.bounds(context, widgetId, variant)
            manager.updateAppWidget(widgetId, renderViews(context, widgetId, variant, width, height, QuickAccessWidgetPrefs.actions(context, widgetId)))
        }

        fun renderViews(context: Context, widgetId: Int, variant: WidgetVariant, width: Int, height: Int,
            selected: List<QuickShortcut>): RemoteViews {
            val single = variant == WidgetVariant.QUICK_SINGLE
            val bar = WidgetLayoutPolicy.quickBar(width, height, single)
            val actions = selected.take(variant.slots).mapIndexed { index, action ->
                if (action == QuickShortcut.EMERGENCY && !edu.sustech.mobile.core.ExperimentalFeatures.enabled(context))
                    QuickShortcut.defaults[index] else action
            }
            val views = RemoteViews(context.packageName, when {
                single -> R.layout.widget_quick_single
                bar -> R.layout.widget_quick_bar
                else -> R.layout.widget_ecard
            })
            views.setTextViewTextSize(R.id.widget_config, android.util.TypedValue.COMPLEX_UNIT_DIP, when { single -> 12f; bar -> 18f; else -> 16f })
            if (single && width < 65) {
                fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()
                views.setViewPadding(TILE_IDS[0], dp(2), dp(2), dp(18), dp(2))
            }
            val tint = ContextCompat.getColor(context, R.color.brand)
            actions.forEachIndexed { index, action ->
                views.setImageViewResource(ICON_IDS[index], action.icon)
                views.setInt(ICON_IDS[index], "setColorFilter", tint)
                views.setTextViewText(LABEL_IDS[index], context.getString(action.label))
                views.setViewVisibility(LABEL_IDS[index], if (single && height < 58 || height < 45) android.view.View.GONE else android.view.View.VISIBLE)
                views.setContentDescription(TILE_IDS[index], context.getString(action.label))
                views.setOnClickPendingIntent(
                    TILE_IDS[index], shortcutPendingIntent(context, widgetId, index, action),
                )
            }
            WidgetVariant.configurationPendingIntent(context, widgetId)?.let { views.setOnClickPendingIntent(R.id.widget_config, it) }
            return views
        }

        private fun shortcutPendingIntent(
            context: Context,
            widgetId: Int,
            slot: Int,
            action: QuickShortcut,
        ): PendingIntent {
            val intent = action.intent(context).apply {
                data = Uri.parse("sustech-shortcut://widget/$widgetId/$slot/${action.key}")
            }
            return PendingIntent.getActivity(
                context, widgetId * 4 + slot, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}

class QuickBarWidgetProvider : CampusCardWidgetProvider()
class QuickSingleWidgetProvider : CampusCardWidgetProvider()

/** Destinations users can assign to the four shortcut tiles. */
enum class QuickShortcut(
    val key: String,
    val label: Int,
    val icon: Int,
    val serviceId: String? = null,
    val portalUrl: String? = null,
) {
    ELECTRONIC_CARD(
        "ecard_face", R.string.shortcut_ecard_face, R.drawable.ic_card,
        portalUrl = "https://campuscard.sustech.edu.cn/epay/vcard/index",
    ),
    CAMPUS_QR("campus_qr", R.string.shortcut_campus_qr, R.drawable.ic_scan, "ecard"),
    PRINT("print", R.string.shortcut_print, R.drawable.ic_printer, "pms"),
    BUS("bus", R.string.shortcut_bus, R.drawable.ic_bus, "transit"),
    LIBRARY("library", R.string.shortcut_library, R.drawable.ic_history, "library"),
    BLACKBOARD("blackboard", R.string.shortcut_blackboard, R.drawable.ic_doc, "blackboard"),
    EXCHANGE("exchange", R.string.shortcut_exchange, R.drawable.ic_school, "exchange"),
    FACULTY("faculty", R.string.shortcut_faculty, R.drawable.ic_person, "faculty"),
    EMERGENCY("emergency", R.string.service_emergency, R.drawable.ic_emergency, "emergency"),
    ;

    fun intent(context: Context): Intent = if (portalUrl != null) {
        ServicePortalActivity.intent(context, portalUrl)
    } else {
        Intent(context, ServiceActivity::class.java).putExtra(
            ServiceActivity.EXTRA_SERVICE, requireNotNull(serviceId),
        )
    }

    companion object {
        val defaults = listOf(ELECTRONIC_CARD, CAMPUS_QR, PRINT, BUS)
    }
}

/** Per-widget shortcut choices. Empty preferences preserve the requested defaults. */
object QuickAccessWidgetPrefs {
    private const val FILE = "quick_access_widgets"

    fun actions(context: Context, widgetId: Int): List<QuickShortcut> {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return QuickShortcut.defaults.indices.map { slot ->
            val key = prefs.getString(key(widgetId, slot), null)
            QuickShortcut.entries.firstOrNull { it.key == key } ?: QuickShortcut.defaults[slot]
        }
    }

    fun save(context: Context, widgetId: Int, actions: List<QuickShortcut>) {
        require(actions.size == QuickShortcut.defaults.size)
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().apply {
            actions.forEachIndexed { slot, action -> putString(key(widgetId, slot), action.key) }
        }.apply()
    }

    fun clear(context: Context, widgetId: Int) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().apply {
            QuickShortcut.defaults.indices.forEach { remove(key(widgetId, it)) }
        }.apply()
    }

    private fun key(widgetId: Int, slot: Int) = "widget_${widgetId}_slot_$slot"
}
