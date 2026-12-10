package edu.sustech.mobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import edu.sustech.mobile.R

/** Provider names are public identities: the two original names must survive upgrades. */
enum class WidgetVariant(val provider: String, val label: Int, val width: Int, val height: Int, val info: Boolean) {
    INFO("InfoWidgetProvider", R.string.widget_info_standard_label, 110, 110, true),
    INFO_COMPACT("InfoCompactWidgetProvider", R.string.widget_info_compact_label, 110, 40, true),
    INFO_WIDE("InfoWideWidgetProvider", R.string.widget_info_wide_label, 250, 110, true),
    QUICK("CampusCardWidgetProvider", R.string.widget_quick_standard_label, 110, 110, false),
    QUICK_BAR("QuickBarWidgetProvider", R.string.widget_quick_bar_label, 250, 40, false),
    QUICK_SINGLE("QuickSingleWidgetProvider", R.string.widget_quick_single_label, 40, 40, false);

    fun component(context: Context) = ComponentName(context, "edu.sustech.mobile.widget.$provider")
    val slots: Int get() = if (this == QUICK_SINGLE) 1 else 4

    companion object {
        fun fromComponent(context: Context, component: ComponentName?): WidgetVariant? =
            entries.firstOrNull { it.component(context) == component }

        fun forId(context: Context, id: Int): WidgetVariant? =
            fromComponent(context, AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider)

        fun ids(context: Context, infoOnly: Boolean = false): List<Int> = entries
            .filter { !infoOnly || it.info }
            .flatMap { AppWidgetManager.getInstance(context).getAppWidgetIds(it.component(context)).toList() }

        fun bounds(context: Context, id: Int, variant: WidgetVariant): Pair<Int, Int> {
            val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(id)
            val portrait = context.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
            val width = options.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
            val height = options.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            return (width.takeIf { it > 0 } ?: variant.width) to (height.takeIf { it > 0 } ?: variant.height)
        }

        fun configurationIntent(context: Context, id: Int): Intent? {
            val variant = forId(context, id) ?: return null
            return Intent(context, if (variant.info) WidgetConfigActivity::class.java else QuickAccessWidgetConfigActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .setData(Uri.parse("sustech-widget://configure/$id"))
        }

        fun configurationPendingIntent(context: Context, id: Int): PendingIntent? = configurationIntent(context, id)?.let {
            PendingIntent.getActivity(context, id, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        fun refresh(context: Context, id: Int) {
            val variant = forId(context, id) ?: return
            if (variant.info) context.sendBroadcast(Intent(InfoWidgetProvider.ACTION_REFRESH).setComponent(variant.component(context))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            else CampusCardWidgetProvider.updateWidget(context, id)
        }
    }
}
