package edu.sustech.mobile.ui.tis

/** Three hours around now; distant morning/evening classes never stretch Home to a whole day. */
object HomeScheduleWindow {
    fun range(nowMinute: Int): IntRange {
        val start = (nowMinute.coerceIn(0, 1439) / 60 * 60 - 60).coerceIn(0, 1260)
        return start until start + 180
    }
}
