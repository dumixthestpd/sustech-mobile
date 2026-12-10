package edu.sustech.mobile.bb

import java.time.Instant

/** Presentation data only; reminder eligibility continues to use Pending.items. */
data class DeadlineEntry(val deadline: BbApi.Deadline, val assessment: BbAssessment? = null) {
    val submitted: Boolean get() = assessment?.state == SubmissionState.SUBMITTED
    val graded: Boolean get() = submitted && (assessment?.let {
        it.grade != null && it.gradeStatus in setOf("Graded", "Completed") ||
            it.attempts.lastOrNull { attempt -> attempt.status in setOf("Completed", "NeedsGrading", "NeedsGradingAgain") }
                ?.let { attempt -> !attempt.pendingGrade && attempt.score != null } == true
    } == true)
    val key: String get() = "${deadline.courseId.length}:${deadline.courseId}:${deadline.contentId.ifBlank { deadline.columnId }}"
}

data class DeadlineFeed(val items: List<DeadlineEntry>, val complete: Boolean)

object DeadlineDisplay {
    fun select(pending: List<BbApi.Deadline>, submitted: List<DeadlineEntry>, showSubmitted: Boolean, now: Instant): List<DeadlineEntry> {
        val completed = if (showSubmitted) submitted.filter { it.submitted }.distinctBy { it.key } else emptyList()
        val completedKeys = completed.mapTo(hashSetOf()) { it.key }
        val open = pending.filter { it.at == null || !it.at.isBefore(now) }.map { DeadlineEntry(it) }
            .filter { it.key !in completedKeys }.distinctBy { it.key }
            .sortedWith(compareBy({ it.deadline.at ?: Instant.MAX }, { it.key }))
        val future = completed.filter { it.deadline.at?.isBefore(now) != true }
            .sortedWith(compareBy({ it.deadline.at ?: Instant.MAX }, { it.key }))
        val past = completed.filter { it.deadline.at?.isBefore(now) == true }
            .sortedWith(compareByDescending<DeadlineEntry> { it.deadline.at }.thenBy { it.key })
        return open + future + past
    }
}
