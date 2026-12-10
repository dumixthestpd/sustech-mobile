package edu.sustech.mobile.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import edu.sustech.mobile.R

/** RemoteViews for every size share the same data, preferences and actions. */
object WidgetRenderer {
    private val deadlineLine = Regex("""^(\d{2}-\d{2}) (\d{2}:\d{2})  (.+)$""", RegexOption.DOT_MATCHES_ALL)
    fun openIntent(context: Context, kind: WidgetKind): Intent {
        val service = when (kind) {
            WidgetKind.BUS -> "transit"
            WidgetKind.DEADLINES -> "blackboard"
            WidgetKind.CLASSES -> "tis"
            WidgetKind.CAMPUS_CARD_QR -> "ecard"
            WidgetKind.WEATHER -> null
        }
        return if (service == null) Intent().setClassName(context, "edu.sustech.mobile.ui.LoginActivity")
        else Intent().setClassName(context, "edu.sustech.mobile.ui.ServiceActivity").putExtra("service", service)
            .apply { if (kind == WidgetKind.DEADLINES) putExtra("bb_deadlines", true) }
    }

    fun info(context: Context, id: Int, snapshot: WidgetSnapshot?, status: String, stale: Boolean): RemoteViews {
        val variant = WidgetVariant.forId(context, id) ?: WidgetVariant.INFO
        val (width, height) = WidgetVariant.bounds(context, id, variant)
        return infoViews(context, id, WidgetPrefs.kind(context, id), snapshot, status, stale, width, height)
    }

    fun infoViews(context: Context, id: Int, kind: WidgetKind, snapshot: WidgetSnapshot?, status: String,
        stale: Boolean, width: Int, height: Int): RemoteViews {
        val plan = WidgetLayoutPolicy.info(width, height, context.resources.configuration.fontScale)
        val originalLines = snapshot?.lines ?: listOf(context.getString(R.string.widget_waiting_data))
        val oldClass = if (kind == WidgetKind.CLASSES && originalLines.size <= 2)
            originalLines.firstOrNull()?.split("  ", limit = 2)?.takeIf { it.size == 2 && Regex("""\d{1,2}:\d{2}""").containsMatchIn(it[0]) } else null
        val lines = if (oldClass != null) listOf(oldClass[1], oldClass[0]) + originalLines.drop(1) else originalLines
        val total = snapshot?.totalLines ?: lines.size
        val stackedDeadlines = kind == WidgetKind.DEADLINES && width < 230 && height >= 40
        val compact = !plan.header && height in 40 until 85
        val classFields = if (compact && kind == WidgetKind.CLASSES) {
            if (lines.size >= 3) lines[0] to lines[2]
            else lines.firstOrNull()?.split("  ", limit = 2)?.let {
                if (it.size == 2) it[1] to lines.getOrElse(1) { "" }
                else lines[0] to lines.getOrElse(1) { "" }
            }
        } else null
        val hasCompactFields = compact && (classFields != null || stackedDeadlines && deadlineLine.matches(lines.firstOrNull().orEmpty()))
        val verticalPadding = if (hasCompactFields) 2 else 4
        val headerHeight = if (plan.header) 26 else 0
        val count = if (stackedDeadlines) ((height - verticalPadding * 2 - headerHeight) / 36).coerceIn(1, 5) else plan.rows
        val shown = lines.take(count)
        val footerVisible = if (stackedDeadlines) height - verticalPadding * 2 - headerHeight - count * 36 >= 18 else plan.footer
        fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()
        return RemoteViews(context.packageName, R.layout.widget_info).apply {
            val horizontalPadding = dp(if (hasCompactFields) 6 else 4)
            setViewPadding(R.id.widget_body, horizontalPadding, dp(verticalPadding), horizontalPadding, dp(verticalPadding))
            setTextViewTextSize(R.id.widget_config, TypedValue.COMPLEX_UNIT_DIP, 18f)
            setTextViewTextSize(R.id.widget_refresh, TypedValue.COMPLEX_UNIT_DIP, 18f)
            setTextViewText(R.id.widget_title, snapshot?.title ?: WidgetData.titleOf(context, kind))
            setViewVisibility(R.id.widget_header, if (plan.header) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_title, if (plan.header) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_refresh, if (plan.header) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_footer, if (footerVisible) View.VISIBLE else View.GONE)
            // Class/weather lines describe one subject, not additional classes or forecast days.
            val remaining = if (kind == WidgetKind.CLASSES || kind == WidgetKind.WEATHER) 0 else (total - shown.size).coerceAtLeast(0)
            val more = if (remaining > 0) context.getString(R.string.widget_more_rows, remaining) else ""
            setTextViewText(R.id.widget_footer, listOf(more, status).filter { it.isNotBlank() }.joinToString(" · "))
            setTextViewText(R.id.widget_overflow, if (stale) "!" else if (!footerVisible && remaining > 0) "+$remaining" else "")
            setContentDescription(R.id.widget_overflow, listOf(more, status).filter { it.isNotBlank() }.joinToString(". "))
            removeAllViews(R.id.widget_rows)
            shown.forEachIndexed { index, text ->
                val deadline = if (stackedDeadlines) deadlineLine.matchEntire(text) else null
                val row = if (deadline != null || classFields != null) {
                    val fontScale = context.resources.configuration.fontScale.coerceAtLeast(1f)
                    RemoteViews(context.packageName, if (classFields != null) R.layout.widget_info_compact_class else R.layout.widget_info_compact_deadline).apply {
                        setTextViewText(R.id.widget_compact_time, classFields?.first ?: deadline!!.groupValues[2])
                        setTextViewText(R.id.widget_compact_detail, classFields?.second ?: "${deadline!!.groupValues[1]} ${deadline.groupValues[3]}")
                        setTextViewTextSize(R.id.widget_compact_time, TypedValue.COMPLEX_UNIT_SP, if (classFields != null) minOf(11f, 13f / fontScale) else minOf(12f, 14f / fontScale))
                        setTextViewTextSize(R.id.widget_compact_detail, TypedValue.COMPLEX_UNIT_SP, minOf(8f, 10f / fontScale))
                    }
                } else {
                    val place = kind == WidgetKind.CLASSES && index == lines.lastIndex && (lines.size >= 3 || lines.firstOrNull()?.contains("  ") == true)
                    RemoteViews(context.packageName, if (place) R.layout.widget_info_place_row else R.layout.widget_info_row).apply {
                        setTextViewText(R.id.widget_row_text, text)
                        setContentDescription(R.id.widget_row_text, text)
                        setInt(R.id.widget_row_text, "setHeight", dp(plan.rowHeight))
                        setTextViewTextSize(R.id.widget_row_text, TypedValue.COMPLEX_UNIT_SP,
                            minOf(if (kind == WidgetKind.CLASSES && index == 1 && !place && width < 230) 10f else 13f, plan.rowHeight / context.resources.configuration.fontScale / 1.5f))
                    }
                }
                addView(R.id.widget_rows, row)
            }
            setViewPadding(R.id.widget_rows, 0, 0, if (!plan.header || !footerVisible && remaining > 0 || stale) dp(28) else 0, 0)
            setContentDescription(R.id.widget_root, (listOf(snapshot?.title.orEmpty()) + (if (classFields != null) lines else shown) + more + status).filter { it.isNotBlank() }.joinToString(". "))
            setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, id,
                openIntent(context, kind).setData(Uri.parse("sustech-widget://open/$id")), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            WidgetVariant.configurationPendingIntent(context, id)?.let { setOnClickPendingIntent(R.id.widget_config, it) }
            val provider = WidgetVariant.forId(context, id)?.component(context) ?: variantComponent(context)
            setOnClickPendingIntent(R.id.widget_refresh, PendingIntent.getBroadcast(context, id,
                Intent(InfoWidgetProvider.ACTION_REFRESH).setComponent(provider).setData(Uri.parse("sustech-widget://refresh/$id"))
                    .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
    }

    private fun variantComponent(context: Context) = WidgetVariant.INFO.component(context)
}
