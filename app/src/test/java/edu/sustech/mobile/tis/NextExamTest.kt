package edu.sustech.mobile.tis

import java.time.LocalDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class NextExamTest {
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

    private fun exam(name: String, clock: String, date: String = "2026-12-10", from: Int = 0, to: Int = from) =
        ExamRecord(name, name, date, "Fixture session", clock, from, to, "", "Fixture room", "", "")

    private fun at(clock: String) = LocalDateTime.parse("2026-12-10T$clock")

    @Test fun `at start during exam and at end all skip the exam while before start retains it`() {
        val first = exam("Morning", "09:00-11:00")
        val later = exam("Afternoon", "14:00-16:00")
        for (clock in listOf("00:00", "08:59:59")) {
            assertEquals(first, NextExam.find(listOf(later, first), at(clock)))
        }
        for (clock in listOf("09:00", "10:00", "11:00", "13:59:59")) {
            assertEquals(later, NextExam.find(listOf(first, later), at(clock)))
        }
        for (clock in listOf("14:00", "15:00", "16:00", "23:59")) {
            assertNull(NextExam.find(listOf(first, later), at(clock)))
        }
    }

    @Test fun `published clock wins over teaching periods and sorts by actual start instead of text`() {
        val published = exam("Published", "14:00-16:00", from = 1, to = 2)
        val beforePublished = exam("Before published", "13:00-14:00")
        assertEquals(published, NextExam.find(listOf(published), at("10:00")))
        assertEquals(beforePublished, NextExam.find(listOf(published, beforePublished), at("10:00")))
        val earlier = exam("Earlier", "9:30~11:30")
        val later = exam("Later", "10:00-12:00")
        assertEquals(earlier, NextExam.find(listOf(later, earlier), at("08:00")))
    }

    @Test fun `period fallback uses fetched start and respects its exact boundary`() {
        PeriodTimes.useFetched(mapOf(3 to ("10:45" to "11:35"), 4 to ("11:45" to "12:35")))
        val fallback = exam("Periods only", "", from = 3, to = 4)
        assertEquals(fallback, NextExam.find(listOf(fallback), at("10:44:59")))
        assertNull(NextExam.find(listOf(fallback), at("10:45")))
        assertNull(NextExam.find(listOf(fallback), at("12:35")))
    }

    @Test fun `unknown and invalid times are not assumed to be future today`() {
        val unknowns = listOf(
            exam("Unpublished", ""), exam("Session only", "Morning"),
            exam("Invalid", "25:00-26:00"), exam("Reversed", "11:00-09:00"),
            exam("Unknown period", "", from = 99, to = 100),
        )
        assertNull(NextExam.find(unknowns, at("00:00")))
        val tomorrow = exam("Tomorrow unknown time", "", "2026-12-11")
        assertEquals(tomorrow, NextExam.find(unknowns + tomorrow, at("23:59")))
    }

    @Test fun `dates are parsed and sorted before starts and invalid or past dates are skipped`() {
        val tomorrow = exam("Tomorrow", "10:00-12:00", "2026-12-11 00:00:00")
        val dayAfter = exam("Day after", "08:00-10:00", "2026-12-12")
        val invalid = exam("Invalid", "23:00-23:50", "unpublished")
        val past = exam("Past", "23:00-23:50", "2026-12-09")
        assertEquals(tomorrow, NextExam.find(listOf(dayAfter, invalid, past, tomorrow), at("23:59")))
    }

    @Test fun `known future date clocks sort before unknown clocks on the same date`() {
        val unknown = exam("Unknown", "", "2026-12-11")
        val known = exam("Known", "18:00-20:00", "2026-12-11")
        assertEquals(known, NextExam.find(listOf(unknown, known), at("23:59")))
    }

    @Test fun `an explicit single start still wins over a conflicting period fallback`() {
        val entry = exam("Published start", "09:30", from = 1, to = 2)
        assertEquals(entry, NextExam.find(listOf(entry), at("09:00")))
        assertNull(NextExam.find(listOf(entry), at("09:30")))
    }

    @Test fun `the caller date controls selection across midnight`() {
        val entry = exam("Dated exam", "09:00-11:00")
        assertEquals(entry, NextExam.find(listOf(entry), LocalDateTime.parse("2026-12-09T23:59:59")))
        assertNull(NextExam.find(listOf(entry), LocalDateTime.parse("2026-12-11T00:00")))
    }
}
