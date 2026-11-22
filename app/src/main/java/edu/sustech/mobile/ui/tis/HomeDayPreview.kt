package edu.sustech.mobile.ui.tis

import android.content.Context
import android.widget.LinearLayout
import android.widget.TextView
import edu.sustech.mobile.R
import edu.sustech.mobile.tis.AgendaEvent
import java.time.LocalDate
import java.time.LocalTime

/** An empty day is a status line; only a populated day needs a clock grid. */
class HomeDayPreview(context: Context) : LinearLayout(context) {
    init { orientation = VERTICAL; setBackgroundResource(R.drawable.paper_panel); tag = "palette_exempt" }
    fun show(date: LocalDate, events: List<AgendaEvent>, examsFailed: Boolean, now: LocalTime) {
        removeAllViews()
        if (events.isEmpty()) addView(TextView(context).apply {
            setText(R.string.today_no_classes)
            val padding = (12 * resources.displayMetrics.density).toInt(); setPadding(padding, padding, padding, padding)
            setTextColor(context.getColor(R.color.ink_muted))
        }) else addView(TimetableGrid(context).apply { show(listOf(date), events, true, this@HomeDayPreview.width, true, now) })
        if (examsFailed) addView(TextView(context).apply { setText(R.string.agenda_exam_error) })
    }
}
