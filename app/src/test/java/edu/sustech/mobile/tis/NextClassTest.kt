package edu.sustech.mobile.tis

import edu.sustech.mobile.calendar.Compensatory
import edu.sustech.mobile.calendar.Holiday
import edu.sustech.mobile.calendar.Term
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class NextClassTest {
    private val monday = LocalDate.of(2026, 9, 7)
    private val term = Term(
        teachingStart = monday, signIn = monday.minusDays(2), finalEnd = monday.plusWeeks(6).minusDays(1),
        totalTeachingWeeks = 5, midtermWeeks = emptyList(), finalWeeks = listOf(6),
        compensatories = listOf(Compensatory(monday.plusDays(5), "odd", DayOfWeek.TUESDAY)),
        extraBreaks = setOf(monday.plusDays(2)),
        holidays = listOf(Holiday("Fixture holiday", monday.plusDays(1), monday.plusDays(1))),
    )
    private lateinit var previousTimes: Map<Int, Pair<String, String>>

    @Before fun setTimes() {
        previousTimes = (1..11).associateWith { period ->
            PeriodTimes.of(period).substringBefore('-') to PeriodTimes.of(period).substringAfter('-')
        }
        PeriodTimes.useFetched(mapOf(
            1 to ("08:00" to "08:50"), 2 to ("09:00" to "09:50"),
            3 to ("10:20" to "11:10"), 4 to ("11:20" to "12:10"),
        ))
    }

    @After fun restoreTimes() { PeriodTimes.useFetched(previousTimes) }

    private fun course(name: String, day: Int, from: Int, to: Int, weeks: List<Int> = listOf(1)) =
        ClassEntry(name, name, name, "", "", "Fixture room", day, from, to, weeks)

    @Test fun `before first start is upcoming but started and ongoing meetings are skipped in both paths`() {
        val first = course("First", 1, 1, 2)
        val later = course("Later", 1, 3, 4)
        val entries = listOf(later, first)
        val cases = listOf(
            "00:00" to first, "07:59:59" to first,
            "08:00" to later, "08:30" to later, "08:55" to later,
            "09:00" to later, "09:49:59" to later, "09:50" to later,
            "10:19:59" to later, "10:20" to null, "11:15" to null,
            "12:10" to null, "23:59" to null,
        )
        for ((clock, expected) in cases) {
            val time = LocalTime.parse(clock)
            assertEquals("calendar at $clock", expected, NextClass.find(entries, term, monday, time)?.entry)
            assertEquals("pattern at $clock", expected, NextClass.findInWeek(entries, 1, monday, time)?.entry)
        }
    }

    @Test fun `fetched start times rather than period number decide what is next`() {
        PeriodTimes.useFetched(mapOf(1 to ("09:30" to "10:20"), 2 to ("10:30" to "11:20")))
        val entry = course("Moved start", 1, 1, 2)
        for (clock in listOf("07:00", "08:00", "09:29:59")) {
            assertEquals(entry, NextClass.find(listOf(entry), term, monday, LocalTime.parse(clock))?.entry)
        }
        assertNull(NextClass.find(listOf(entry), term, monday, LocalTime.of(9, 30)))
        assertNull(NextClass.findInWeek(listOf(entry), 1, monday, LocalTime.of(9, 30)))
    }

    @Test fun `calendar keeps holiday relocation extra breaks and teaching week parity`() {
        val makeup = course("Tuesday lab", 2, 1, 2)
        val flushed = course("Extra break", 3, 1, 2)
        val nextMonday = course("Next week", 1, 1, 2, listOf(2))
        val entries = listOf(flushed, nextMonday, makeup)
        val onHoliday = NextClass.find(entries, term, monday.plusDays(1), LocalTime.MIDNIGHT)!!
        assertEquals(makeup, onHoliday.entry)
        assertEquals(monday.plusDays(5), onHoliday.date)
        assertEquals(makeup, NextClass.find(entries, term, monday.plusDays(5), LocalTime.of(7, 59))?.entry)
        val afterMakeupStart = NextClass.find(entries, term, monday.plusDays(5), LocalTime.of(8, 0))!!
        assertEquals(nextMonday, afterMakeupStart.entry)
        assertEquals(monday.plusWeeks(1), afterMakeupStart.date)
    }

    @Test fun `classes on the same date sort by fetched clock rather than period identifier`() {
        PeriodTimes.useFetched(mapOf(1 to ("14:00" to "14:50"), 3 to ("08:00" to "08:50")))
        val later = course("Afternoon", 1, 1, 1)
        val earlier = course("Morning", 1, 3, 3)
        val entries = listOf(later, earlier)
        assertEquals(earlier, NextClass.find(entries, term, monday, LocalTime.of(7, 0))?.entry)
        assertEquals(earlier, NextClass.findInWeek(entries, 1, monday, LocalTime.of(7, 0))?.entry)
    }

    @Test fun `calendar does not leak a finished term or a final week into next class`() {
        val entry = course("Final week pattern", 1, 1, 2, listOf(6, 7))
        assertNull(NextClass.find(listOf(entry), term, monday.plusWeeks(5), LocalTime.MIDNIGHT))
        assertNull(NextClass.find(listOf(entry), term, term.finalEnd.plusDays(1), LocalTime.MIDNIGHT))
    }

    @Test fun `pattern fallback keeps current week and null week behavior and advances the date`() {
        val absentThisWeek = course("Other week", 2, 1, 2, listOf(2))
        val later = course("Thursday", 4, 1, 2)
        val entries = listOf(absentThisWeek, later)
        val knownWeek = NextClass.findInWeek(entries, 1, monday, LocalTime.NOON)!!
        assertEquals(later, knownWeek.entry)
        assertEquals(monday.plusDays(3), knownWeek.date)
        assertEquals(absentThisWeek, NextClass.findInWeek(entries, null, monday, LocalTime.NOON)?.entry)
    }

    @Test fun `unknown start time cannot be promised later today`() {
        val unknown = course("Unknown period", 1, 99, 99)
        assertNull(NextClass.find(listOf(unknown), term, monday, LocalTime.MIDNIGHT))
        assertNull(NextClass.findInWeek(listOf(unknown), 1, monday, LocalTime.MIDNIGHT))
    }
}
