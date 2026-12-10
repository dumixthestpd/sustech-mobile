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
    private data class State(val date:LocalDate,val events:List<AgendaEvent>,val failed:Boolean,val now:LocalTime)
    private var state:State?=null
    private var hero=false
    init {
        orientation = VERTICAL; tag = "palette_exempt"
        clipToOutline=true
        outlineProvider=object:android.view.ViewOutlineProvider(){override fun getOutline(view:android.view.View,outline:android.graphics.Outline){outline.setRoundRect(0,0,view.width,view.height,8*resources.displayMetrics.density)}}
    }
    fun emphasize(value:Boolean) { if(hero!=value){hero=value;state?.let { show(it.date,it.events,it.failed,it.now) }} }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){super.onSizeChanged(w,h,oldw,oldh);if(w>0 && w!=oldw)post { state?.let{show(it.date,it.events,it.failed,it.now)} }}
    private fun line(value:String,large:Boolean=false)=TextView(context).apply {
        text=value;textSize=if(large)14f else 12f;setPadding(0,(6*resources.displayMetrics.density).toInt(),0,(6*resources.displayMetrics.density).toInt())
        setTextColor(context.getColor(if(hero) R.color.white else R.color.ink_muted))
    }
    fun show(date: LocalDate, events: List<AgendaEvent>, examsFailed: Boolean, now: LocalTime) {
        state=State(date,events,examsFailed,now)
        generateSequence(parent as? android.view.View){it.parent as? android.view.View}.filterIsInstance<com.google.android.material.card.MaterialCardView>().firstOrNull()?.let { hero=it.cardBackgroundColor.defaultColor==context.getColor(R.color.hero_background) }
        removeAllViews()
        if (events.isEmpty()) addView(TextView(context).apply {
            setText(R.string.today_no_classes)
            val padding = (12 * resources.displayMetrics.density).toInt(); setPadding(padding, padding, padding, padding)
            setTextColor(context.getColor(if(hero) R.color.white else R.color.ink_muted))
        }) else {
            val range=HomeScheduleWindow.range(now.hour*60+now.minute)
            val visible=events.filter { it.date==date && it.end>range.first && it.start<=range.last }
            if(visible.isNotEmpty()) {
                addView(line(context.getString(R.string.home_schedule_window,"%02d:00–%02d:00".format(range.first/60,(range.last+1)/60))))
                addView(TimetableGrid(context).apply { show(listOf(date),visible,true,this@HomeDayPreview.width,true,now,range,hero) })
            } else {
                addView(line(context.getString(R.string.home_current_time,"%02d:%02d".format(now.hour,now.minute)),true).apply { id=R.id.home_now_pointer })
                val next=events.filter { it.date==date && it.start>now.hour*60+now.minute }.minByOrNull { it.start }
                addView(line(next?.let { context.getString(R.string.home_schedule_next_period,"%02d:%02d".format(it.start/60,it.start%60),it.name,it.room) } ?: context.getString(R.string.home_schedule_finished),true))
            }
            if(visible.size<events.size)addView(line(context.getString(R.string.home_schedule_more,events.size)))
        }
        if (examsFailed) addView(TextView(context).apply { setText(R.string.agenda_exam_error) })
    }
}
