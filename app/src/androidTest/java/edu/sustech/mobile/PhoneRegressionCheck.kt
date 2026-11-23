package edu.sustech.mobile

import android.app.Activity
import android.app.Instrumentation
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.TextView
import edu.sustech.mobile.widget.*
import java.io.File

/** Synthetic content only: apply the final RemoteViews, measure them, and save native render boards. */
class PhoneRegressionCheck(private val instrument: Instrumentation) {
    private fun ui(block: () -> Unit) {
        var failure: Throwable? = null
        instrument.runOnMainSync { try { block() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }

    private fun measure(context: Context, remote: RemoteViews, width: Int, height: Int): ViewGroup {
        val root = remote.apply(context, FrameLayout(context)) as ViewGroup
        val density = context.resources.displayMetrics.density
        val w = (width * density).toInt(); val h = (height * density).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        return root
    }

    private fun inside(root: ViewGroup, child: View): Rect {
        check(child.visibility == View.VISIBLE && child.width > 0 && child.height > 0) { "Expected a visible measured widget child" }
        val rect = Rect(0, 0, child.width, child.height)
        root.offsetDescendantRectToMyCoords(child, rect)
        check(rect.left >= 0 && rect.top >= 0 && rect.right <= root.width && rect.bottom <= root.height) { "Widget child escapes host bounds" }
        return rect
    }

    private fun textFits(text: TextView) {
        check(text.layout != null && text.layout.height <= text.height - text.compoundPaddingTop - text.compoundPaddingBottom) {
            "Widget text is vertically clipped: layout=${text.layout?.height}, height=${text.height}, padding=${text.compoundPaddingTop}+${text.compoundPaddingBottom}, lineHeight=${text.lineHeight}, textSize=${text.textSize}, fontScale=${text.resources.configuration.fontScale}"
        }
    }

    private fun checkInfo(context: Context, width: Int, height: Int): ViewGroup {
        val snapshot = WidgetSnapshot("BB deadlines", (1..5).map { "11-24 23:59  材料实验 Sample assignment $it with a long descriptive title" }, 1_800_000_000_000L, 8)
        val root = measure(context, WidgetRenderer.infoViews(context, -2001, WidgetKind.DEADLINES, snapshot,
            context.getString(R.string.widget_updated_at, "12:00"), false, width, height), width, height)
        val rows = root.findViewById<LinearLayout>(R.id.widget_rows)
        val plan = WidgetLayoutPolicy.info(width, height, context.resources.configuration.fontScale)
        check(rows.childCount == if (width == 110 && height == 110) 2 else plan.rows)
        check(if (height == 40) rows.childCount == 1 else rows.childCount >= if (width == 250) 3 else 2)
        val gear = inside(root, root.findViewById(R.id.widget_config))
        var previousBottom = 0
        repeat(rows.childCount) { index ->
            val row = rows.getChildAt(index)
            val rect = inside(root, row)
            check(rect.top >= previousBottom && !Rect.intersects(rect, gear)) { "Rows overlap each other or the configuration control" }
            previousBottom = rect.bottom
            if (row is TextView) textFits(row) else {
                val clock = row.findViewById<TextView>(R.id.widget_compact_time)
                val detail = row.findViewById<TextView>(R.id.widget_compact_detail)
                inside(root, clock); inside(root, detail); textFits(clock); textFits(detail)
                check(clock.text.toString() == "23:59" && clock.layout.getEllipsisCount(0) == 0) { "Compact deadline hides part of the clock" }
                check(detail.text.startsWith("11-24 "))
                check(detail.layout.getEllipsisCount(0) == 0 || detail.layout.getEllipsisStart(0) >= 5) { "Compact deadline hides part of its date" }
            }
        }
        if (!plan.header) {
            check(root.findViewById<View>(R.id.widget_title).visibility == View.GONE)
            check(root.findViewById<View>(R.id.widget_refresh).visibility == View.GONE)
        }
        val footer = root.findViewById<TextView>(R.id.widget_footer)
        val overflow = root.findViewById<TextView>(R.id.widget_overflow)
        check(if (footer.visibility == View.VISIBLE) footer.text.contains(context.getString(R.string.widget_more_rows, 8 - rows.childCount)) else overflow.text.toString() == "+${8 - rows.childCount}")
        if (footer.visibility == View.VISIBLE) { inside(root, footer); textFits(footer) } else { inside(root, overflow); textFits(overflow) }
        return root
    }

    private fun checkClasses(context: Context, width: Int, height: Int, legacy: Boolean = false): ViewGroup {
        val lines = if (legacy) listOf("周二 10:20-12:10  材料化学", "Lecture Hall 1-525")
            else listOf("材料化学", "周二 10:20-12:10", "Lecture Hall 1-525")
        val root = measure(context, WidgetRenderer.infoViews(context, -2003, WidgetKind.CLASSES,
            WidgetSnapshot("下节课", lines), "updated 12:00", false, width, height), width, height)
        val rows = root.findViewById<LinearLayout>(R.id.widget_rows)
        if (height == 40) {
            check(rows.childCount == 1)
            val name = rows.getChildAt(0).findViewById<TextView>(R.id.widget_compact_time)
            val room = rows.getChildAt(0).findViewById<TextView>(R.id.widget_compact_detail)
            check(name.text.toString() == "材料化学" && name.layout.getEllipsisCount(0) == 0)
            inside(root, name); inside(root, room); textFits(name); textFits(room)
            check(room.layout.getEllipsisCount(0) == 0 || room.layout.getEllipsisStart(0) == 0)
        } else {
            check(rows.childCount == 3)
            repeat(rows.childCount) { index -> val text = rows.getChildAt(index) as TextView; inside(root, text); textFits(text) }
            check((rows.getChildAt(0) as TextView).text.toString() == "材料化学")
            val room = rows.getChildAt(2) as TextView
            check(room.layout.getEllipsisCount(0) == 0 || room.layout.getEllipsisStart(0) == 0)
            check(room.layout.getEllipsisCount(0) <= room.text.length - 5)
        }
        check(root.findViewById<TextView>(R.id.widget_overflow).text.isBlank()) { "One next class was presented as extra classes" }
        return root
    }

    private fun checkQuick(context: Context, variant: WidgetVariant): ViewGroup {
        val remote = CampusCardWidgetProvider.renderViews(context, -2002, variant, variant.width, variant.height,
            listOf(QuickShortcut.ELECTRONIC_CARD, QuickShortcut.BLACKBOARD, QuickShortcut.PRINT, QuickShortcut.BUS))
        val root = measure(context, remote, variant.width, variant.height)
        inside(root, root.findViewById(R.id.widget_config))
        root.findViewById<TextView>(R.id.widget_quick_title)?.let { inside(root, it); textFits(it) }
        val iconIds = intArrayOf(R.id.widget_shortcut_icon_1, R.id.widget_shortcut_icon_2, R.id.widget_shortcut_icon_3, R.id.widget_shortcut_icon_4)
        val labelIds = intArrayOf(R.id.widget_shortcut_label_1, R.id.widget_shortcut_label_2, R.id.widget_shortcut_label_3, R.id.widget_shortcut_label_4)
        repeat(variant.slots) { index ->
            inside(root, root.findViewById(iconIds[index]))
            val label = root.findViewById<TextView>(labelIds[index])
            if (label.visibility == View.VISIBLE) { inside(root, label); textFits(label) }
        }
        if (variant == WidgetVariant.QUICK_SINGLE) check(root.findViewById<View>(labelIds[0]).visibility == View.GONE)
        return root
    }

    private fun board(context: Context, roots: List<Pair<String, ViewGroup>>, scale: Float) {
        val density = context.resources.displayMetrics.density
        val gap = (12 * density).toInt()
        val labelHeight = (24 * density).toInt()
        val width = roots.maxOf { it.second.width } + gap * 2
        val height = roots.sumOf { it.second.height + labelHeight + gap } + gap
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(232, 235, 233))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 12 * density }
        var y = gap
        roots.forEach { (label, root) ->
            canvas.drawText(label, gap.toFloat(), (y + labelHeight * .75f), paint)
            y += labelHeight
            canvas.save(); canvas.translate(gap.toFloat(), y.toFloat()); root.draw(canvas); canvas.restore()
            y += root.height + gap
        }
        val folder = File(context.getExternalFilesDir(null), "widget-check").apply { mkdirs() }
        File(folder, "variants-font-$scale.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun checkLegacyConfiguration(context: Context) {
        // Android widget IDs are positive; this fixture never touches a bound widget.
        val id = -2031
        val settings = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)
        val cache = context.getSharedPreferences("widget_cache", Context.MODE_PRIVATE)
        fun clear() {
            settings.edit().apply { for (key in listOf("kind", "stop", "reason", "revision")) remove("$key$id") }.commit()
            cache.edit().apply { for (key in listOf("title", "lines", "at", "total", "revision")) remove("$key$id") }.commit()
        }
        fun legacy(title: String) {
            cache.edit().putString("title$id", title).putString("lines$id", "Legacy row")
                .putLong("at$id", System.currentTimeMillis()).remove("revision$id").commit()
        }
        clear()
        try {
            legacy("Legacy bus")
            check(WidgetStore.load(context, id) == null)
            WidgetPrefs.write(context, id, WidgetKind.CLASSES, "")
            check(WidgetStore.load(context, id) == null) { "First explicit Classes choice resurrected a legacy Bus snapshot" }
            clear()
            settings.edit().putString("kind$id", WidgetKind.DEADLINES.key).commit()
            legacy("Legacy BB")
            check(WidgetStore.load(context, id)?.title == "Legacy BB") { "Existing configured BB snapshot was lost" }
            WidgetPrefs.write(context, id, WidgetKind.DEADLINES, "")
            check(WidgetStore.load(context, id)?.title == "Legacy BB")
        } finally { clear() }
    }

    fun run() {
        val context = instrument.targetContext
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val job = WidgetRefreshJob.jobInfo(context)
            val network = checkNotNull(job.requiredNetwork)
            check(job.isPersisted && network.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET))
            check(!network.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) { "Campus widget refresh must work without connectivity validation" }
            check(!network.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) { "Campus widget refresh must permit VPN networks" }
        }
        val result = Bundle()
        try {
            val providers = AppWidgetManager.getInstance(context).installedProviders.filter { it.provider.packageName == context.packageName }
            check(providers.map { it.provider }.toSet() == WidgetVariant.entries.map { it.component(context) }.toSet()) { "Expected all six widget providers" }
            ui {
                providers.forEach { provider ->
                    check(provider.loadLabel(context.packageManager).startsWith("SUSTech Mobile"))
                    check(provider.previewImage != 0 && provider.previewLayout == 0 && provider.loadPreviewImage(context, 0) != null)
                    check(android.graphics.BitmapFactory.decodeResource(context.resources, provider.previewImage) != null)
                    check(provider.configure != null && provider.widgetFeatures and android.appwidget.AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0)
                    RemoteViews(context.packageName, provider.initialLayout).apply(context, FrameLayout(context))
                    val variant = WidgetVariant.fromComponent(context, provider.provider)!!
                    val density = context.resources.displayMetrics.density
                    check(kotlin.math.abs(provider.minWidth / density - variant.width) < 1.1f)
                    check(kotlin.math.abs(provider.minHeight / density - variant.height) < 1.1f)
                }
                for (scale in listOf(1f, 1.3f)) {
                    val configured = context.createConfigurationContext(Configuration(context.resources.configuration).apply { fontScale = scale })
                    val roots = mutableListOf<Pair<String, ViewGroup>>()
                    roots += "Info 2x1" to checkInfo(configured, 110, 40)
                    roots += "Info 2x2" to checkInfo(configured, 110, 110)
                    roots += "Info 4x2" to checkInfo(configured, 250, 110)
                    roots += "Next class 2x1" to checkClasses(configured, 110, 40)
                    roots += "Next class 2x2" to checkClasses(configured, 110, 110)
                    checkClasses(configured, 110, 40, legacy = true)
                    checkClasses(configured, 110, 110, legacy = true)
                    listOf(WidgetVariant.QUICK, WidgetVariant.QUICK_BAR, WidgetVariant.QUICK_SINGLE).forEach { variant ->
                        roots += (when (variant) { WidgetVariant.QUICK -> "Shortcuts 2x2"; WidgetVariant.QUICK_BAR -> "Shortcuts 4x1"; else -> "Shortcut 1x1" }) to checkQuick(configured, variant)
                    }
                    board(configured, roots, scale)
                }
                check(WidgetRenderer.openIntent(context, WidgetKind.DEADLINES).getBooleanExtra("bb_deadlines", false))
                checkLegacyConfiguration(context)
            }
            result.putString("stream", "PASS: six providers, bitmap previews, final rendered rows and controls within bounds at font scales 1.0/1.3; native boards saved under widget-check.")
        } catch (error: Throwable) { result.putString("stream", "FAIL: ${error.stackTraceToString()}") }
        instrument.finish(if (result.getString("stream")!!.startsWith("PASS")) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }
}
