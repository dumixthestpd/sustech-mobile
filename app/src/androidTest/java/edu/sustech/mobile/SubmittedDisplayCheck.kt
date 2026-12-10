package edu.sustech.mobile

import android.app.*
import android.content.Intent
import android.graphics.Bitmap
import android.os.*
import android.view.*
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.switchmaterial.SwitchMaterial
import edu.sustech.mobile.bb.*
import edu.sustech.mobile.core.Cache
import edu.sustech.mobile.ui.*
import edu.sustech.mobile.ui.bb.BbDeadlinesFragment
import java.io.File
import java.time.Instant

class SubmittedDisplayCheck(private val instrument: Instrumentation) {
    private fun ui(block:()->Unit)=instrument.runOnMainSync(block)
    private fun await(test:()->Boolean) {
        val end=SystemClock.uptimeMillis()+10000
        while(SystemClock.uptimeMillis()<end){var ok=false;ui{ok=test()};if(ok)return;SystemClock.sleep(100)}
        error("Submitted-display state did not update")
    }
    private fun shot(name:String) {
        instrument.waitForIdleSync();SystemClock.sleep(700)
        val folder=instrument.targetContext.getExternalFilesDir("submitted-display-check")!!;folder.mkdirs()
        val bitmap=instrument.uiAutomation.takeScreenshot()!!
        File(folder,name).outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
    }
    fun run() {
        val context=instrument.targetContext;val original=HomePreferences.read(context);val result=Bundle()
        var host:AppCompatActivity?=null
        try {
            Cache.clear()
            val pending=BbApi.Deadline("Fixture course","Pending fixture","12-01 23:59",Instant.now().plusSeconds(86400),"1","1")
            val graded=pending.copy(title="Graded fixture",contentId="2")
            val previous=pending.copy(title="Submitted fixture",contentId="3",at=Instant.now().minusSeconds(86400))
            val assessment=BbAssessment("1","2","2","Graded fixture",SubmissionState.SUBMITTED,
                listOf(BbAttempt("a","Completed","0","Teacher feedback","2026-11-22")),"100","0","Graded")
            val awaiting=assessment.copy(contentId="3",title="Submitted fixture",grade=null,gradeStatus="",attempts=listOf(BbAttempt("b","NeedsGrading",null,"","2026-11-23")))
            Cache.get("bb.pending",600000){BbApi.Pending(listOf(pending),0)}
            Cache.get("bb.deadlineFeed.submitted",600000){DeadlineFeed(listOf(DeadlineEntry(pending),DeadlineEntry(graded,assessment),DeadlineEntry(previous,awaiting)),true)}
            HomePreferences.write(context,HomeLayout(showSubmittedDeadlines=false))
            val activity=instrument.startActivitySync(Intent(context,HomeSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            host=activity;instrument.waitForIdleSync()
            fun home(){ui{activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,TodayFragment()).commitNow()}}
            fun editor(){ui{activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,HomeSettingsFragment()).commitNow()};instrument.waitForIdleSync()}
            fun toggle() {
                val pos=IntArray(2)
                ui{val switch=activity.findViewById<SwitchMaterial>(R.id.home_show_submitted);switch.getLocationOnScreen(pos);pos[0]+=switch.width/2;pos[1]+=switch.height/2}
                val now=SystemClock.uptimeMillis()
                for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){val event=MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,pos[0].toFloat(),pos[1].toFloat(),0);instrument.uiAutomation.injectInputEvent(event,true);event.recycle()}
                instrument.waitForIdleSync()
            }
            home();await{activity.findViewById<TextView>(R.id.today_deadline_name)?.text?.toString()==pending.title}
            ui{check(activity.findViewById<TextView>(R.id.today_deadline_clock).textSize>=24*activity.resources.displayMetrics.scaledDensity);check(activity.findViewById<TextView>(R.id.today_deadline_due_hint).text.contains(pending.due))}
            val rawDue=pending.copy(at=null)
            Cache.get("bb.pending",600000,force=true){BbApi.Pending(listOf(rawDue),0)}
            home();await{activity.findViewById<TextView>(R.id.today_deadline_due_hint)?.let{it.visibility==View.VISIBLE && it.text.contains(rawDue.due)}==true}
            Cache.get("bb.pending",600000,force=true){BbApi.Pending(listOf(pending),0)}
            home();await{activity.findViewById<TextView>(R.id.today_deadline_name)?.text?.toString()==pending.title}
            editor();toggle();check(HomePreferences.read(context).showSubmittedDeadlines)
            context.getSharedPreferences("home_layout",0).edit().commit()
            shot("setting-on.png")
            home();await{activity.findViewById<TextView>(R.id.today_deadline_filter)?.text?.toString()==activity.getString(R.string.home_deadlines_all_mode) && activity.findViewById<TextView>(R.id.today_deadline_notice)?.visibility==View.GONE}
            ui{activity.findViewById<View>(R.id.today_deadline_next).performClick()}
            await{activity.findViewById<TextView>(R.id.today_deadline_name)?.text?.toString()==graded.title}
            ui{check(activity.findViewById<TextView>(R.id.today_deadline_clock).text.toString()==activity.getString(R.string.home_deadline_graded));check(activity.findViewById<TextView>(R.id.today_deadline_meta).text.contains("0 / 100"));check(activity.findViewById<View>(R.id.today_deadline_due_hint).visibility==View.GONE);check(activity.findViewById<TextView>(R.id.today_deadline_feedback).text.contains("Teacher feedback"))}
            shot("graded-zero.png")
            val current=activity.supportFragmentManager.findFragmentById(R.id.service_container)!!
            ui{activity.supportFragmentManager.beginTransaction().setMaxLifecycle(current,androidx.lifecycle.Lifecycle.State.STARTED).commitNow()}
            ui{activity.supportFragmentManager.beginTransaction().setMaxLifecycle(current,androidx.lifecycle.Lifecycle.State.RESUMED).commitNow()}
            await{activity.findViewById<TextView>(R.id.today_deadline_name)?.text?.toString()==graded.title && activity.findViewById<View>(R.id.today_deadline_notice).visibility==View.GONE}
            ui{activity.findViewById<View>(R.id.today_deadline_next).performClick()}
            await{activity.findViewById<TextView>(R.id.today_deadline_name)?.text?.toString()==previous.title}
            ui{check(activity.findViewById<TextView>(R.id.today_deadline_clock).text.toString()==activity.getString(R.string.home_deadline_submitted));check(activity.findViewById<TextView>(R.id.today_deadline_meta).text.contains(activity.getString(R.string.bb_awaiting_grade)))}
            shot("submitted-awaiting.png")
            ui{activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,BbDeadlinesFragment()).commitNow()}
            await{activity.findViewById<RecyclerView>(R.id.list)?.adapter?.itemCount==3};shot("bb-list.png")
            Cache.get("bb.pending",600000,force=true){BbApi.Pending(emptyList(),1,false)}
            Cache.get("bb.deadlineFeed.submitted",600000,force=true){DeadlineFeed(emptyList(),false)}
            ui{activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,BbDeadlinesFragment()).commitNow()}
            await{activity.findViewById<TextView>(R.id.empty)?.text?.toString()==activity.getString(R.string.home_deadline_partial)}
            Cache.get("bb.pending",600000,force=true){BbApi.Pending(listOf(pending),0)}
            editor();toggle();check(!HomePreferences.read(context).showSubmittedDeadlines)
            home();await{activity.findViewById<TextView>(R.id.today_deadline_name)?.text?.toString()==pending.title}
            ui{check(!activity.findViewById<View>(R.id.today_deadline_next).isEnabled)}
            shot("pending-only.png")
            result.putString("stream","PASS: actual settings switch persists, submitted inclusion applies to Home and BB list, published zero/feedback shown, submitted countdown hidden, awaiting-grade preserved, switching off returns to pending-only.")
        }catch(error:Throwable){result.putString("stream","FAIL: ${error.stackTraceToString()}");runCatching{shot("failure.png")}}
        finally{host?.let{ui{it.finish()}};HomePreferences.write(context,original);context.getSharedPreferences("home_layout",0).edit().commit()}
        instrument.finish(if(result.getString("stream")!!.startsWith("PASS"))Activity.RESULT_OK else Activity.RESULT_CANCELED,result)
    }
}
