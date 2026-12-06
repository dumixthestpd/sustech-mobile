package edu.sustech.mobile.reminders

import java.time.Duration
import java.time.Instant

data class ReminderTask(
    val courseId: String,
    val contentId: String,
    val title: String,
    val courseName: String,
    val due: Instant,
)

data class ReminderEvent(
    val task: ReminderTask,
    val leadMinutes: Int,
    val fireAt: Instant,
    val key: String,
)

object ReminderPlanner {
    /** Invalid offsets are discarded, with valid offsets returned in ascending order. */
    fun normalizeLeads(values: Set<Int>): Set<Int> =
        values.filter { it in 1..43200 }.toSortedSet()

    /** Length-prefixed IDs avoid separator collisions; nanos preserve due-time edits. */
    fun key(task: ReminderTask, leadMinutes: Int): String =
        "bb:${task.courseId.length}:${task.courseId}:${task.contentId.length}:${task.contentId}:" +
            "${task.due.epochSecond}:${task.due.nano}:$leadMinutes"

    /** Keep elapsed alarms already scheduled for current tasks; never create catch-up alarms. */
    fun retainPending(
        tasks: List<ReminderTask>,
        leadMinutes: Set<Int>,
        now: Instant,
        deliveredKeys: Set<String>,
        scheduledKeys: Set<String>,
    ): Set<String> {
        val leads = normalizeLeads(leadMinutes)
        return tasks.asSequence()
            .filter { it.courseId.isNotBlank() && it.contentId.isNotBlank() && it.due.isAfter(now) }
            .flatMap { task ->
                val untilDue = Duration.between(now, task.due)
                leads.asSequence()
                    // Equivalent to fireAt <= now, without subtracting outside Instant's range.
                    .filter { untilDue <= Duration.ofMinutes(it.toLong()) }
                    .map { key(task, it) }
            }
            .filter { it in scheduledKeys && it !in deliveredKeys }
            .toSet()
    }

    /** Only future notifications are planned; missed offsets are never caught up. */
    fun plan(
        tasks: List<ReminderTask>,
        leadMinutes: Set<Int>,
        now: Instant,
        deliveredKeys: Set<String> = emptySet(),
    ): List<ReminderEvent> {
        val leads = normalizeLeads(leadMinutes)
        return tasks.asSequence()
            .filter { it.courseId.isNotBlank() && it.contentId.isNotBlank() && it.due.isAfter(now) }
            .flatMap { task ->
                val untilDue = Duration.between(now, task.due)
                leads.asSequence()
                    // Compare first to avoid underflow near Instant.MIN as well as catch-up.
                    .filter { untilDue > Duration.ofMinutes(it.toLong()) }
                    .map { lead ->
                        ReminderEvent(task, lead, task.due.minusSeconds(lead.toLong() * 60), key(task, lead))
                    }
            }
            .filter { it.key !in deliveredKeys }
            .sortedWith(
                compareBy<ReminderEvent>({ it.fireAt }, { it.key })
                    // Choose consistent display metadata for duplicate task identities.
                    .thenBy { it.task.title }
                    .thenBy { it.task.courseName },
            )
            .distinctBy { it.key }
            .toList()
    }
}
