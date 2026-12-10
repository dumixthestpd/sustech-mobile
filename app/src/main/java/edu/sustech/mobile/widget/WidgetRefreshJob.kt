package edu.sustech.mobile.widget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import edu.sustech.mobile.core.App

/** One durable, coalesced refresh job. Providers never wait for its network work. */
class WidgetRefreshJob : JobService() {
    private var parameters: JobParameters? = null
    private var run: WidgetRefreshRun? = null

    override fun onStartJob(params: JobParameters): Boolean {
        App.init(applicationContext)
        val started = synchronized(WidgetPrefs.lock) {
            val queue = readQueue(this)
            prune(this, queue)
            saveQueue(this, queue)
            if (queue.rows().isEmpty()) return false
            active?.stop()
            WidgetRefreshRun(WidgetPrefs.lock).also { active = it; run = it; parameters = params }
        }
        // A stopped run may still be in an existing synchronous HTTP call. Do not queue a new run
        // behind it, interrupt unrelated app calls, or let it publish after onStopJob.
        Thread({
            try { drain(applicationContext, started) }
            catch (error: Exception) { Log.w(TAG, "Widget refresh deferred for retry", error) }
            finally {
                Handler(Looper.getMainLooper()).post {
                    synchronized(WidgetPrefs.lock) {
                        if (run === started && active === started && started.active()) {
                            val queue = readQueue(this)
                            prune(this, queue)
                            saveQueue(this, queue)
                            started.stop()
                            run = null; parameters = null; active = null
                            jobFinished(params, queue.rows().isNotEmpty())
                        }
                    }
                }
            }
        }, "WidgetRefresh").apply { isDaemon = true; start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = synchronized(WidgetPrefs.lock) {
        if (parameters !== params) return@synchronized false
        val stopped = run
        stopped?.stop()
        if (active === stopped) active = null
        run = null; parameters = null
        val queue = readQueue(this)
        prune(this, queue)
        saveQueue(this, queue)
        // Nothing was removed merely because the worker started a request.
        queue.rows().isNotEmpty()
    }

    override fun onDestroy() {
        synchronized(WidgetPrefs.lock) {
            val stopped = run
            stopped?.stop()
            if (active === stopped) active = null
            run = null; parameters = null
        }
        super.onDestroy()
    }

    private data class Ticket(val request: WidgetRefreshQueue.Request, val variant: WidgetVariant,
        val revision: Long, val kind: WidgetKind, val stop: String, val due: Boolean)

    private fun drain(context: Context, started: WidgetRefreshRun) {
        val attempted = hashSetOf<WidgetRefreshQueue.Request>()
        while (started.active()) {
            val ticket = synchronized(WidgetPrefs.lock) {
                if (!started.active()) return
                val queue = readQueue(context)
                prune(context, queue)
                saveQueue(context, queue)
                val request = queue.rows().firstOrNull { it !in attempted } ?: return
                val variant = WidgetVariant.forId(context, request.id) ?: return
                val kind = WidgetPrefs.kind(context, request.id)
                val stored = WidgetStore.load(context, request.id)
                Ticket(request, variant, WidgetPrefs.revision(context, request.id), kind, WidgetPrefs.stopId(context, request.id),
                    request.force || stored == null || System.currentTimeMillis() - stored.at >= kind.cadenceMillis)
            }
            attempted += ticket.request
            // All campus reads happen here, outside the shared state lock and receiver lifecycle.
            val result = if (ticket.due) runCatching { WidgetData.snapshot(context, ticket.kind, ticket.stop) } else null
            val committed = started.commit(ticket.revision, {
                if (WidgetVariant.forId(context, ticket.request.id) == ticket.variant)
                    WidgetPrefs.revision(context, ticket.request.id) else Long.MIN_VALUE
            }) {
                var saved = false
                if (result?.isSuccess == true) {
                    saved = WidgetStore.save(context, ticket.request.id, result.getOrThrow())
                    if (saved) WidgetPrefs.rememberReason(context, ticket.request.id, "")
                    else Log.w(TAG, "Widget snapshot could not be saved; retaining refresh request")
                } else result?.exceptionOrNull()?.let {
                    WidgetPrefs.rememberReason(context, ticket.request.id, WidgetData.shortReason(context, it))
                }
                if (result == null || saved) {
                    val queue = readQueue(context)
                    queue.acknowledge(ticket.request)
                    saveQueue(context, queue)
                }
                InfoWidgetProvider.renderCached(context, AppWidgetManager.getInstance(context), ticket.request.id)
            }
            if (!committed) synchronized(WidgetPrefs.lock) {
                if (started.active()) {
                    val queue = readQueue(context)
                    // Discard this obsolete configuration only; preserve any newer explicit request.
                    queue.acknowledge(ticket.request)
                    prune(context, queue)
                    saveQueue(context, queue)
                }
            }
        }
    }

    companion object {
        internal const val JOB_ID = 0x574944 // Distinct from BB reminders (0x424244).
        private const val TAG = "WidgetRefresh"
        private var active: WidgetRefreshRun? = null // Accessed only under WidgetPrefs.lock.
        private fun prefs(context: Context) = context.getSharedPreferences("widget_refresh_queue", Context.MODE_PRIVATE)
        private fun readQueue(context: Context): WidgetRefreshQueue {
            val prefs = prefs(context)
            return WidgetRefreshQueue(prefs.getStringSet("pending", emptySet()).orEmpty().toSet(), prefs.getLong("sequence", 0))
        }
        private fun saveQueue(context: Context, queue: WidgetRefreshQueue) {
            if (!prefs(context).edit().putStringSet("pending", queue.encode()).putLong("sequence", queue.sequence).commit())
                Log.w(TAG, "Could not persist widget refresh requests")
        }
        private fun prune(context: Context, queue: WidgetRefreshQueue) {
            queue.retain { WidgetVariant.forId(context, it)?.info == true }
        }

        internal fun jobInfo(context: Context): JobInfo {
            val builder = JobInfo.Builder(JOB_ID, ComponentName(context, WidgetRefreshJob::class.java))
                .setPersisted(true).setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            if (Build.VERSION.SDK_INT >= 28) {
                // NETWORK_TYPE_ANY also requires Google's connectivity validation. Campus APIs
                // remain usable on partial-connectivity networks and VPNs; let the actual read
                // decide success and retain failed requests for backoff.
                builder.setRequiredNetwork(NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED).build())
            } else builder.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            return builder.build()
        }

        fun request(context: Context, ids: List<Int>, force: Boolean) = synchronized(WidgetPrefs.lock) {
            val queue = readQueue(context)
            prune(context, queue)
            ids.filter { WidgetVariant.forId(context, it)?.info == true }.forEach { queue.enqueue(it, force) }
            saveQueue(context, queue)
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return@synchronized
            if (queue.rows().isEmpty()) {
                if (active == null) scheduler.cancel(JOB_ID)
            } else if (active == null) {
                val pending = scheduler.getPendingJob(JOB_ID)
                val needsMigration = Build.VERSION.SDK_INT >= 28 &&
                    pending?.requiredNetwork?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                if (pending == null || needsMigration) {
                    if (scheduler.schedule(jobInfo(context)) != JobScheduler.RESULT_SUCCESS)
                        Log.w(TAG, "Widget refresh scheduling was not accepted")
                }
            }
        }

        internal fun forget(context: Context, id: Int) = synchronized(WidgetPrefs.lock) {
            val queue = readQueue(context)
            queue.remove(id)
            prune(context, queue)
            saveQueue(context, queue)
            if (queue.rows().isEmpty() && active == null) context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
        }
    }
}
