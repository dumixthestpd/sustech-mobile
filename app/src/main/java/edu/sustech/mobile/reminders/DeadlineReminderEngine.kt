package edu.sustech.mobile.reminders

import android.app.*
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import edu.sustech.mobile.R
import edu.sustech.mobile.bb.BbApi
import edu.sustech.mobile.bb.SubmissionState
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.Cache
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.service.Services
import edu.sustech.mobile.ui.PermissionPrompts
import edu.sustech.mobile.ui.ServiceActivity
import edu.sustech.mobile.ui.bb.DeadlineReminderActivity
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class ReminderState(
    val lastSyncMillis: Long, val taskCount: Int, val alarmCount: Int,
    val syncing: Boolean, val error: Boolean, val exact: Boolean, val notifyAllowed: Boolean,
)

/** Local alarms over the last successfully confirmed pending-work snapshot. No campus writes. */
object DeadlineReminderEngine {
    const val CHANNEL = "bb_deadline_reminders"
    private const val JOB = 0x424244
    private const val MAX_ALARMS = 200
    private val lock = Any()
    private val io = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "BbReminderSync") }
    private val syncing = AtomicBoolean(false)
    private val syncGeneration = AtomicLong()
    private var syncFuture: Future<*>? = null
    private fun prefs(context: Context) = context.getSharedPreferences("bb_reminder_state", Context.MODE_PRIVATE)
    private fun owner(): String = if (!Credentials.configured) "" else MessageDigest.getInstance("SHA-256")
        .digest(Credentials.sid.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun channel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.reminder_channel_name), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.reminder_channel_description)
            },
        )
    }

    fun notificationsAllowed(context: Context): Boolean {
        channel(context)
        return PermissionPrompts.notificationsAllowed(context) &&
            context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun exactAllowed(context: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    fun exactSettings(context: Context): Intent? = if (Build.VERSION.SDK_INT < 31) null else
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))

    fun configure(context: Context) = synchronized(lock) {
        channel(context)
        val p = prefs(context)
        val user = owner()
        if (!ReminderPreferences.read(context).enabled || user.isBlank()) {
            cancelScheduled(context)
            pruneNotifications(context, emptySet())
            context.getSystemService(JobScheduler::class.java)?.cancel(JOB)
            return@synchronized
        }
        if (p.getString("owner", "") != user) {
            cancelScheduled(context)
            p.edit().clear().putString("owner", user).commit()
        }
        arm(context)
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler?.getPendingJob(JOB) == null) scheduler?.schedule(
            JobInfo.Builder(JOB, ComponentName(context, ReminderSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(60 * 60_000L)
                .setPersisted(true).setBackoffCriteria(30 * 60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build(),
        )
    }

    fun ownerToken(): String = owner()

    /** Missing rows may be cancelled only when the producer explicitly confirms a complete read. */
    fun update(context: Context, rows: List<BbApi.Deadline>, expectedOwner: String = owner(), complete: Boolean = false) = synchronized(lock) {
        val incomingIds = rows.map { it.courseId to it.contentId }.toSet()
        val missing = !complete && tasks(context).any { (it.courseId to it.contentId) !in incomingIds && it.due.isAfter(Instant.now()) }
        applySnapshot(context, rows, expectedOwner, complete)
        if (missing && expectedOwner == owner()) sync(context)
    }

    private fun applySnapshot(context: Context, rows: List<BbApi.Deadline>, expectedOwner: String,
        complete: Boolean, confirmedRemoved: Set<Pair<String,String>> = emptySet(), retry: Boolean = false) {
        if (!ReminderPreferences.read(context).enabled || expectedOwner.isBlank() || owner() != expectedOwner) return
        val p = prefs(context)
        if (p.getString("owner", "") != expectedOwner) {
            cancelScheduled(context); p.edit().clear().putString("owner", expectedOwner).commit()
        }
        val now = Instant.now()
        val incoming = rows.mapNotNull { row -> row.at?.let { at ->
            ReminderTask(row.courseId, row.contentId, row.title, row.courseName, at)
        } }.filter { it.courseId.isNotBlank() && it.contentId.isNotBlank() }
        val merged = linkedMapOf<Pair<String,String>,ReminderTask>()
        if (!complete) tasks(context).forEach { merged[it.courseId to it.contentId] = it }
        incoming.forEach { merged[it.courseId to it.contentId] = it }
        val kept = merged.filter { (id,task) -> id !in confirmedRemoved && task.due.isAfter(now) }.values.toList()
        val json = JSONArray()
        kept.forEach { task -> json.put(JSONObject().put("course", task.courseId).put("content", task.contentId)
            .put("title", task.title).put("name", task.courseName).put("due", task.due.toString())) }
        val editor = p.edit().putString("tasks", json.toString()).putBoolean("error", !complete).putBoolean("retry", retry)
        if (complete) editor.putLong("synced", System.currentTimeMillis())
        editor.commit()
        pruneNotifications(context, kept.flatMap { task -> ReminderPreferences.read(context).leadMinutes.map { ReminderPlanner.key(task, it) } }.toSet())
        arm(context)
    }

    fun sync(context: Context, onComplete: (() -> Unit)? = null): Future<*>? = synchronized(lock) {
        val app = context.applicationContext
        if (!ReminderPreferences.read(app).enabled || !Credentials.configured || !syncing.compareAndSet(false, true)) {
            onComplete?.let { Handler(Looper.getMainLooper()).post(it) }; return@synchronized null
        }
        val user = owner()
        val previous = tasks(app)
        val generation = syncGeneration.incrementAndGet()
        val future = io.submit {
            try {
                Cache.invalidate("bb.")
                val pending = App.bb.pendingDeadlines()
                val incomingIds = pending.items.map { it.courseId to it.contentId }.toSet()
                val removed = mutableSetOf<Pair<String,String>>()
                var retry = !pending.complete && pending.unknown == 0
                if (!pending.complete) previous.filter { (it.courseId to it.contentId) !in incomingIds && it.due.isAfter(Instant.now()) }.forEach { task ->
                    try {
                        if (App.bb.assessment(task.courseId,task.contentId).state == SubmissionState.SUBMITTED)
                            removed.add(task.courseId to task.contentId)
                    } catch (_: Exception) { retry = true }
                }
                synchronized(lock) {
                    if (!Thread.currentThread().isInterrupted && generation == syncGeneration.get() && owner() == user)
                        applySnapshot(app, pending.items, user, pending.complete, removed, retry)
                }
            } catch (_: Exception) {
                synchronized(lock) {
                    if (generation == syncGeneration.get() && owner() == user)
                        prefs(app).edit().putBoolean("error", true).putBoolean("retry", true).apply()
                }
            } finally {
                synchronized(lock) { if (generation == syncGeneration.get()) syncing.set(false) }
                onComplete?.let { Handler(Looper.getMainLooper()).post(it) }
            }
        }
        syncFuture = future
        future
    }

    fun shouldRetry(context: Context): Boolean = prefs(context).getBoolean("retry", false)

    fun cancelSync() = synchronized(lock) {
        syncGeneration.incrementAndGet(); syncFuture?.cancel(true); syncing.set(false)
    }

    /** Sign-out/account changes must not leave another account's alarms or notices on screen. */
    fun forgetAccount(context: Context) = synchronized(lock) {
        cancelSync(); cancelScheduled(context)
        context.getSystemService(JobScheduler::class.java)?.cancel(JOB)
        context.getSystemService(NotificationManager::class.java)?.activeNotifications?.filter { it.notification.channelId == CHANNEL }
            ?.forEach { context.getSystemService(NotificationManager::class.java)?.cancel(it.tag, it.id) }
        prefs(context).edit().clear().commit()
        ReminderPreferences.write(context, ReminderPreferences.read(context).copy(enabled = false))
    }

    fun state(context: Context): ReminderState = synchronized(lock) {
        val p = prefs(context)
        ReminderState(p.getLong("synced", 0), tasks(context).count { it.due.isAfter(Instant.now()) },
            p.getStringSet("scheduled", emptySet()).orEmpty().size, syncing.get(), p.getBoolean("error", false),
            exactAllowed(context), notificationsAllowed(context))
    }

    private fun tasks(context: Context): List<ReminderTask> {
        val array = runCatching { JSONArray(prefs(context).getString("tasks", "[]")) }.getOrDefault(JSONArray())
        return (0 until array.length()).mapNotNull { i -> runCatching {
            val row = array.getJSONObject(i)
            ReminderTask(row.getString("course"), row.getString("content"), row.getString("title"), row.getString("name"), Instant.parse(row.getString("due")))
        }.getOrNull() }
    }

    private fun pending(context: Context, key: String, flags: Int): PendingIntent? = PendingIntent.getBroadcast(
        context, 0, Intent(context, ReminderAlarmReceiver::class.java).setAction("edu.sustech.mobile.BB_DEADLINE")
            .setData(Uri.parse("sustech-mobile://bb-reminder/${Uri.encode(key)}")).putExtra("event_key", key),
        flags or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun cancelScheduled(context: Context) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        prefs(context).getStringSet("scheduled", emptySet()).orEmpty().forEach { key ->
            pending(context, key, PendingIntent.FLAG_NO_CREATE)?.let { alarm?.cancel(it); it.cancel() }
        }
        prefs(context).edit().putStringSet("scheduled", emptySet()).commit()
    }

    private fun arm(context: Context) {
        val p = prefs(context)
        val now = Instant.now()
        val currentTasks = tasks(context)
        val leads = ReminderPreferences.read(context).leadMinutes
        val delivered = p.getStringSet("delivered", emptySet()).orEmpty()
        val retained = ReminderPlanner.retainPending(currentTasks, leads, now, delivered,
            p.getStringSet("scheduled", emptySet()).orEmpty()).filterTo(linkedSetOf()) {
                pending(context, it, PendingIntent.FLAG_NO_CREATE) != null
            }
        val events = ReminderPlanner.plan(currentTasks, leads, now, delivered).take((MAX_ALARMS-retained.size).coerceAtLeast(0))
        val keys = events.mapTo(linkedSetOf()) { it.key }.apply { addAll(retained) }
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        p.getStringSet("scheduled", emptySet()).orEmpty().filter { it !in keys }.forEach { key ->
            pending(context, key, PendingIntent.FLAG_NO_CREATE)?.let { alarm.cancel(it); it.cancel() }
        }
        // Keep already-scheduled delayed alarms untouched; re-setting them in the past would cause a burst.
        val armed = linkedSetOf<String>().apply { addAll(retained) }
        events.forEach { event ->
            val target = pending(context, event.key, PendingIntent.FLAG_UPDATE_CURRENT) ?: return@forEach
            val trigger = event.fireAt.toEpochMilli() + if (event.fireAt.nano % 1_000_000 == 0) 0 else 1
            try {
                if (exactAllowed(context)) alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, target)
                else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, target)
                armed.add(event.key)
            } catch (_: SecurityException) {
                runCatching { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, target) }.onSuccess { armed.add(event.key) }
            }
        }
        p.edit().putStringSet("scheduled", armed).commit()
    }

    private fun pruneNotifications(context: Context, validKeys: Set<String>) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.activeNotifications.filter { it.notification.channelId == CHANNEL && it.tag != "bb-reminder-test" && it.tag !in validKeys }
            .forEach { manager.cancel(it.tag, it.id) }
    }

    /** Validate against current snapshot and selections; a cancelled/changed task cannot notify. */
    fun receive(context: Context, key: String, now: Instant = Instant.now()): Boolean = synchronized(lock) {
        val settings = ReminderPreferences.read(context)
        val p = prefs(context)
        if (!settings.enabled || owner().isBlank() || p.getString("owner", "") != owner()) return@synchronized false
        val delivered = p.getStringSet("delivered", emptySet()).orEmpty().toMutableSet()
        if (key in delivered) return@synchronized false
        val event = tasks(context).asSequence().flatMap { task -> settings.leadMinutes.asSequence().map { lead ->
            ReminderEvent(task, lead, task.due.minusSeconds(lead.toLong() * 60), ReminderPlanner.key(task, lead))
        } }.firstOrNull { it.key == key } ?: return@synchronized false
        if (!event.task.due.isAfter(now) || event.fireAt.isAfter(now)) return@synchronized false
        // On a delayed wake, only the most recent elapsed offset is useful; avoid a burst.
        val latest = settings.leadMinutes.map { event.task.due.minusSeconds(it.toLong() * 60) }.filter { !it.isAfter(now) }.maxOrNull()
        if (event.fireAt != latest) { delivered.add(key); p.edit().putStringSet("delivered", delivered.takeLastBounded()).commit(); return@synchronized false }
        if (!notificationsAllowed(context)) return@synchronized false
        val intent = ServiceActivity.intent(context, Services.blackboard)
            .putExtra("bb_course", event.task.courseId).putExtra("bb_content", event.task.contentId)
            .putExtra("bb_course_name", event.task.courseName).setData(Uri.parse("sustech-mobile://bb-task/${Uri.encode(key)}"))
        val tap = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val due = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai")).format(event.task.due)
        val body = context.getString(R.string.reminder_notification_body, event.task.courseName, due, ReminderPreferences.formatLead(context, event.leadMinutes))
        val notification = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_doc)
            .setContentTitle(event.task.title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(tap).setAutoCancel(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_REMINDER).build()
        try {
            NotificationManagerCompat.from(context).notify(key, 0, notification)
            delivered.add(key); p.edit().putStringSet("delivered", delivered.takeLastBounded()).commit()
            arm(context)
            true
        } catch (_: SecurityException) { false }
    }

    private fun Set<String>.takeLastBounded(): Set<String> = toList().takeLast(2000).toSet()

    fun test(context: Context): Boolean {
        if (!notificationsAllowed(context)) return false
        val intent = PendingIntent.getActivity(context, 0, Intent(context, DeadlineReminderActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return try {
            NotificationManagerCompat.from(context).notify("bb-reminder-test", 0, NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_doc).setContentTitle(context.getString(R.string.reminder_test_title))
                .setContentText(context.getString(R.string.reminder_test_body)).setContentIntent(intent).setAutoCancel(true).build())
            true
        } catch (_: SecurityException) { false }
    }
}
