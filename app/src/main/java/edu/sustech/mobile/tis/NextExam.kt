package edu.sustech.mobile.tis

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** Selects an exam that has not started, using the caller's campus-local clock. */
object NextExam {
    private val clockFormat = DateTimeFormatter.ofPattern("H:mm").withResolverStyle(ResolverStyle.STRICT)
    private data class Candidate(val exam: ExamRecord, val date: LocalDate, val start: LocalTime?)

    /** Unknown times are eligible only on a later date, after known starts on that date. */
    fun find(exams: List<ExamRecord>, now: LocalDateTime): ExamRecord? {
        val today = now.toLocalDate()
        return exams.mapNotNull { exam ->
            val date = runCatching { LocalDate.parse(exam.date.take(10)) }.getOrNull() ?: return@mapNotNull null
            if (date.isBefore(today)) return@mapNotNull null
            val start = startOf(exam)
            if (date == today && (start == null || !start.isAfter(now.toLocalTime()))) return@mapNotNull null
            Candidate(exam, date, start)
        }.minWithOrNull(compareBy({ it.date }, { it.start ?: LocalTime.MAX }))?.exam
    }

    private fun startOf(exam: ExamRecord): LocalTime? {
        // KSJTSJ is the exam's published clock; teaching periods are only a fallback.
        Agenda.clockRange(exam.timeText)?.let { return LocalTime.ofSecondOfDay(it.first * 60L) }
        return runCatching { LocalTime.parse(exam.timeText.trim(), clockFormat) }.getOrNull()
            ?: PeriodTimes.startTime(exam.periodFrom)
    }
}
