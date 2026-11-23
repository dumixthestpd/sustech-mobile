package edu.sustech.mobile.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import edu.sustech.mobile.R
import edu.sustech.mobile.core.App
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Provider callbacks only repaint local state and schedule durable background requests. */
open class InfoWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        App.init(context.applicationContext)
        scheduleTicks(context)
        widgetIds.forEach { renderCached(context, manager, it) }
        WidgetRefreshJob.request(context, widgetIds.toList(), true)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        renderCached(context, manager, id)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val manager = AppWidgetManager.getInstance(context)
        when (intent.action) {
            ACTION_REFRESH -> {
                App.init(context.applicationContext)
                scheduleTicks(context)
                val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
                if (WidgetVariant.forId(context, id)?.info == true) {
                    renderCached(context, manager, id)
                    WidgetRefreshJob.request(context, listOf(id), true)
                }
                return
            }
            ACTION_TICK -> {
                App.init(context.applicationContext)
                val infoIds = WidgetVariant.ids(context, infoOnly = true)
                if (infoIds.isEmpty()) scheduleTicks(context) // Cancel a heartbeat left by an older build.
                infoIds.forEach { renderCached(context, manager, it) }
                WidgetRefreshJob.request(context, infoIds, false)
                return
            }
        }
        super.onReceive(context, intent)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { WidgetPrefs.clear(context, it) }
        scheduleTicks(context)
        super.onDeleted(context, appWidgetIds)
    }

    override fun onDisabled(context: Context) { scheduleTicks(context); super.onDisabled(context) }

    companion object {
        const val ACTION_REFRESH = "edu.sustech.mobile.WIDGET_REFRESH"
        const val ACTION_TICK = "edu.sustech.mobile.WIDGET_TICK"

        fun renderCached(context: Context, manager: AppWidgetManager, id: Int) = synchronized(WidgetPrefs.lock) {
            if (WidgetVariant.forId(context, id)?.info != true) return@synchronized
            val snapshot = WidgetStore.load(context, id)
            val reason = WidgetPrefs.lastReason(context, id).orEmpty()
            val stale = snapshot == null || reason.isNotBlank() || System.currentTimeMillis() - snapshot.at >= WidgetPrefs.kind(context, id).cadenceMillis
            val status = if (snapshot == null) context.getString(R.string.widget_waiting_data)
            else {
                val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(snapshot.at))
                if (stale) context.getString(R.string.widget_cached_at, time, reason.ifBlank { context.getString(R.string.widget_refresh_needed) })
                else context.getString(R.string.widget_updated_at, time)
            }
            manager.updateAppWidget(id, WidgetRenderer.info(context, id, snapshot, status, stale))
        }

        internal fun scheduleTicks(context: Context) {
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            val tick = PendingIntent.getBroadcast(context, 0,
                Intent(context, InfoWidgetProvider::class.java).setAction(ACTION_TICK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            if (WidgetVariant.ids(context, infoOnly = true).isEmpty()) alarm.cancel(tick)
            else alarm.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 60_000L, 60_000L, tick)
        }
    }
}

class InfoCompactWidgetProvider : InfoWidgetProvider()
class InfoWideWidgetProvider : InfoWidgetProvider()

/** One lock covers configuration, cache, failure reasons, deletion and refresh commits. */
object WidgetPrefs {
    internal val lock = Any()
    private fun store(context: Context) = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)
    internal fun revision(context: Context, widgetId: Int): Long = synchronized(lock) { store(context).getLong("revision$widgetId", 0) }
    internal fun hasConfiguration(context: Context, widgetId: Int): Boolean = synchronized(lock) { store(context).contains("kind$widgetId") }

    fun write(context: Context, widgetId: Int, kind: WidgetKind, stopId: String) {
        synchronized(lock) {
            val changed = !hasConfiguration(context, widgetId) || this.kind(context, widgetId) != kind || this.stopId(context, widgetId) != stopId
            val editor = store(context).edit().putString("kind$widgetId", kind.key).putString("stop$widgetId", stopId).remove("reason$widgetId")
            if (changed) editor.putLong("revision$widgetId", revision(context, widgetId) + 1)
            // Persist the new revision first; old snapshots are rejected even after a process restart.
            editor.commit()
            if (changed) WidgetStore.clear(context, widgetId)
            InfoWidgetProvider.renderCached(context, AppWidgetManager.getInstance(context), widgetId)
        }
    }

    fun kind(context: Context, widgetId: Int): WidgetKind = synchronized(lock) {
        store(context).getString("kind$widgetId", null)?.let { WidgetKind.of(it) } ?: WidgetKind.CLASSES
    }
    fun stopId(context: Context, widgetId: Int): String = synchronized(lock) { store(context).getString("stop$widgetId", "").orEmpty() }
    fun rememberReason(context: Context, widgetId: Int, reason: String) = synchronized(lock) {
        store(context).edit().putString("reason$widgetId", reason).commit()
    }
    fun lastReason(context: Context, widgetId: Int): String? = synchronized(lock) { store(context).getString("reason$widgetId", null) }

    fun clear(context: Context, widgetId: Int) = synchronized(lock) {
        // Keep a revision tombstone so deletion cannot make an old generation current again.
        store(context).edit().remove("kind$widgetId").remove("stop$widgetId").remove("reason$widgetId")
            .putLong("revision$widgetId", revision(context, widgetId) + 1).commit()
        WidgetStore.clear(context, widgetId)
        WidgetRefreshJob.forget(context, widgetId)
    }
}
