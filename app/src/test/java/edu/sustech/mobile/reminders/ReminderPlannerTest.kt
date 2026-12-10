package edu.sustech.mobile.reminders

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderPlannerTest {
    private val now = Instant.parse("2026-11-22T00:00:00Z")

    private fun task(
        courseId: String = "course-1",
        contentId: String = "content-1",
        due: Instant = now.plusSeconds(2 * 86400),
    ) = ReminderTask(courseId, contentId, "Assignment", "Course", due)

    @Test fun `multiple offsets remain scheduled simultaneously`() {
        val task = task()
        val events = ReminderPlanner.plan(listOf(task), setOf(10, 60, 1440), now)

        assertEquals(listOf(1440, 60, 10), events.map { it.leadMinutes })
        assertEquals(
            listOf(task.due.minusSeconds(86400), task.due.minusSeconds(3600), task.due.minusSeconds(600)),
            events.map { it.fireAt },
        )
        assertEquals(3, events.map { it.key }.toSet().size)
        assertTrue(events.all { it.task == task && it.key == ReminderPlanner.key(task, it.leadMinutes) })
    }

    @Test fun `normalization discards invalid offsets and includes both range boundaries`() {
        val values = setOf(Int.MIN_VALUE, -1, 0, 1, 60, 43200, 43201, Int.MAX_VALUE)
        assertEquals(setOf(1, 60, 43200), ReminderPlanner.normalizeLeads(values))

        val events = ReminderPlanner.plan(listOf(task(due = now.plusSeconds(31 * 86400))), values, now)
        assertEquals(listOf(43200, 60, 1), events.map { it.leadMinutes })
        assertTrue(ReminderPlanner.plan(listOf(task()), setOf(0, -1, 43201), now).isEmpty())
        assertTrue(ReminderPlanner.plan(listOf(task()), emptySet(), now).isEmpty())
        assertTrue(ReminderPlanner.plan(emptyList(), setOf(60), now).isEmpty())
    }

    @Test fun `overdue tasks and elapsed or exact-now offsets never trigger catch-up`() {
        val future = task(contentId = "future", due = now.plusSeconds(3600))
        val events = ReminderPlanner.plan(
            listOf(task(due = now.minusSeconds(1)), task(due = now), future),
            setOf(120, 60, 30),
            now,
        )

        assertEquals(listOf(ReminderEvent(future, 30, now.plusSeconds(1800), ReminderPlanner.key(future, 30))), events)
        assertTrue(ReminderPlanner.plan(listOf(future), setOf(30), now.plusSeconds(1800)).isEmpty())
        assertEquals(1, ReminderPlanner.plan(listOf(future), setOf(30), now.plusSeconds(1799)).size)
    }

    @Test fun `missing and whitespace-only identities are rejected`() {
        val valid = task()
        val tasks = listOf(valid, task(courseId = ""), task(courseId = " \t"), task(contentId = ""), task(contentId = "\n"))
        assertEquals(listOf(valid), ReminderPlanner.plan(tasks, setOf(60), now).map { it.task })
    }

    @Test fun `due edits including subsecond edits change keys while display edits do not`() {
        val original = task()
        val later = original.copy(due = original.due.plusSeconds(3600))
        val subsecond = original.copy(due = original.due.plusNanos(1))
        val originalKey = ReminderPlanner.key(original, 60)

        assertNotEquals(originalKey, ReminderPlanner.key(later, 60))
        assertNotEquals(originalKey, ReminderPlanner.key(subsecond, 60))
        assertNotEquals(originalKey, ReminderPlanner.key(original, 30))
        assertEquals(originalKey, ReminderPlanner.key(original.copy(title = "Renamed", courseName = "Renamed course"), 60))
        val events = ReminderPlanner.plan(listOf(later, subsecond), setOf(60), now, setOf(originalKey))
        assertEquals(listOf(subsecond, later), events.map { it.task })
    }

    @Test fun `delivered keys suppress only the corresponding task due and offset`() {
        val first = task()
        val other = task(contentId = "other")
        val events = ReminderPlanner.plan(
            listOf(first, other), setOf(30, 60), now,
            setOf(ReminderPlanner.key(first, 60), "unrelated"),
        )

        assertEquals(3, events.size)
        assertEquals(setOf(30), events.filter { it.task == first }.map { it.leadMinutes }.toSet())
        assertEquals(setOf(30, 60), events.filter { it.task == other }.map { it.leadMinutes }.toSet())
        assertTrue(ReminderPlanner.plan(listOf(first, other), setOf(30, 60), now,
            events.map { it.key }.toSet() + ReminderPlanner.key(first, 60)).isEmpty())
    }

    @Test fun `duplicate tasks and offsets produce one event per identity with deterministic ordering`() {
        val first = task(courseId = "a")
        val second = task(courseId = "b")
        val earlier = task(courseId = "z", due = first.due.minusSeconds(60))
        val renamedDuplicate = first.copy(title = "Z renamed", courseName = "Z course")
        val tasks = listOf(second, first, earlier, first, renamedDuplicate, second)
        val events = ReminderPlanner.plan(tasks, listOf(30, 60, 30, 60).toSet(), now)

        assertEquals(6, events.size)
        assertEquals(6, events.map { it.key }.toSet().size)
        assertEquals(events, ReminderPlanner.plan(tasks.reversed(), linkedSetOf(60, 30), now))
        assertEquals(listOf(earlier, first, second, earlier, first, second), events.map { it.task })
        assertEquals(listOf(60, 60, 60, 30, 30, 30), events.map { it.leadMinutes })
        assertEquals(events, events.sortedWith(compareBy<ReminderEvent>({ it.fireAt }, { it.key })))
    }

    @Test fun `same content IDs in different courses and separator-bearing IDs stay distinct`() {
        val first = task(courseId = "course-a", contentId = "shared")
        val second = first.copy(courseId = "course-b")
        val separatorA = task(courseId = "a:b", contentId = "c")
        val separatorB = task(courseId = "a", contentId = "b:c")
        val tasks = listOf(first, second, separatorA, separatorB)

        assertEquals(4, tasks.map { ReminderPlanner.key(it, 60) }.toSet().size)
        assertEquals(tasks.toSet(), ReminderPlanner.plan(tasks, setOf(60), now).map { it.task }.toSet())
        assertEquals(listOf(second), ReminderPlanner.plan(listOf(first, second), setOf(60), now,
            setOf(ReminderPlanner.key(first, 60))).map { it.task })
    }

    @Test fun `equivalent UTC and zoned instants produce identical plans in every default zone`() {
        val utcDue = Instant.parse("2026-11-23T00:30:00Z")
        val shanghaiDue = OffsetDateTime.parse("2026-11-23T08:30:00+08:00").toInstant()
        val losAngelesDue = utcDue.atZone(ZoneId.of("America/Los_Angeles")).toInstant()
        val expected = ReminderPlanner.plan(listOf(task(due = utcDue)), setOf(30, 60), now)
        val previous = TimeZone.getDefault()
        try {
            for (zone in listOf("UTC", "Asia/Shanghai", "America/Los_Angeles")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                for (due in listOf(shanghaiDue, losAngelesDue)) {
                    assertEquals(expected, ReminderPlanner.plan(listOf(task(due = due)), setOf(60, 30), now))
                }
            }
        } finally {
            TimeZone.setDefault(previous)
        }
        assertEquals(listOf(utcDue.minusSeconds(3600), utcDue.minusSeconds(1800)), expected.map { it.fireAt })
    }

    @Test fun `offsets before Instant MIN are skipped without arithmetic overflow`() {
        val task = task(due = Instant.MIN.plusSeconds(61))
        val events = ReminderPlanner.plan(listOf(task), setOf(1, 43200), Instant.MIN)
        assertEquals(listOf(Instant.MIN.plusSeconds(1)), events.map { it.fireAt })
    }

    @Test fun `scheduled ten oclock alarm is retained when delivery is delayed until ten oh one`() {
        val task = task(due = Instant.parse("2026-11-22T11:00:00Z"))
        val scheduled = setOf(ReminderPlanner.key(task, 60))
        val fireAt = Instant.parse("2026-11-22T10:00:00Z")
        val delayedNow = Instant.parse("2026-11-22T10:01:00Z")

        assertEquals(scheduled, ReminderPlanner.retainPending(listOf(task), setOf(60), delayedNow, emptySet(), scheduled))
        assertEquals(scheduled, ReminderPlanner.retainPending(listOf(task), setOf(60), fireAt, emptySet(), scheduled))
        assertTrue(ReminderPlanner.retainPending(listOf(task), setOf(60), fireAt.minusNanos(1), emptySet(), scheduled).isEmpty())
        assertTrue(ReminderPlanner.plan(listOf(task), setOf(60), delayedNow).isEmpty())
    }

    @Test fun `changed due removed task unchecked offset and delivered key are not retained`() {
        val task = task(due = now.plusSeconds(1800))
        val scheduled = setOf(ReminderPlanner.key(task, 60))

        assertTrue(ReminderPlanner.retainPending(listOf(task.copy(due = task.due.plusNanos(1))),
            setOf(60), now, emptySet(), scheduled).isEmpty())
        assertTrue(ReminderPlanner.retainPending(emptyList(), setOf(60), now, emptySet(), scheduled).isEmpty())
        assertTrue(ReminderPlanner.retainPending(listOf(task), setOf(30), now, emptySet(), scheduled).isEmpty())
        assertTrue(ReminderPlanner.retainPending(listOf(task), setOf(60), now, scheduled, scheduled).isEmpty())
    }

    @Test fun `expired tasks including due exactly now are not retained`() {
        val tasks = listOf(task(contentId = "overdue", due = now.minusNanos(1)), task(contentId = "due-now", due = now))
        val scheduled = tasks.map { ReminderPlanner.key(it, 60) }.toSet()

        assertTrue(ReminderPlanner.retainPending(tasks, setOf(60), now, emptySet(), scheduled).isEmpty())
    }

    @Test fun `unscheduled elapsed offsets are never added and future scheduled offsets stay excluded`() {
        val task = task(due = now.plusSeconds(1800))
        val elapsed = ReminderPlanner.key(task, 60)
        val unscheduled = ReminderPlanner.key(task, 120)
        val future = ReminderPlanner.key(task, 10)
        val scheduled = setOf(elapsed, future, "unrelated")

        assertEquals(setOf(elapsed), ReminderPlanner.retainPending(listOf(task), setOf(10, 60, 120), now, emptySet(), scheduled))
        assertTrue(ReminderPlanner.retainPending(listOf(task), setOf(120), now, emptySet(), scheduled).isEmpty())
        assertTrue(ReminderPlanner.retainPending(listOf(task), setOf(60, 120), now, emptySet(), emptySet()).isEmpty())
        assertEquals(setOf(elapsed, unscheduled), ReminderPlanner.retainPending(listOf(task), setOf(60, 120), now,
            emptySet(), scheduled + unscheduled))
    }

    @Test fun `retention rejects invalid identities and offsets and deduplicates current keys`() {
        val valid = task(due = now.plusSeconds(30))
        val tasks = listOf(valid, valid.copy(title = "Renamed"), valid.copy(courseId = ""), valid.copy(contentId = " \t"))
        val leads = setOf(Int.MIN_VALUE, 0, 1, 43200, 43201, Int.MAX_VALUE)
        val scheduled = tasks.flatMap { task -> leads.map { ReminderPlanner.key(task, it) } }.toSet()
        val expected = setOf(ReminderPlanner.key(valid, 1), ReminderPlanner.key(valid, 43200))

        assertEquals(expected, ReminderPlanner.retainPending(tasks, leads, now, emptySet(), scheduled))
        assertEquals(expected, ReminderPlanner.retainPending(tasks.reversed(), leads, now, emptySet(), scheduled))
        assertTrue(ReminderPlanner.retainPending(tasks, emptySet(), now, emptySet(), scheduled).isEmpty())
    }
}
