package edu.sustech.mobile

import android.app.*
import android.app.job.JobScheduler
import android.os.*
import edu.sustech.mobile.bb.BbApi
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.reminders.*
import java.time.Instant

/** Local synthetic deadlines: tests OS alarms/notifications, never submits or uploads anything. */
class ReminderCheck(private val instrument: Instrumentation) {
    fun run() {
        val context=instrument.targetContext
        val prefs=context.getSharedPreferences("bb_reminder_state",0)
        val original=prefs.all
        val settings=ReminderPreferences.read(context)
        val result=Bundle()
        fun stopFixtureSync() { context.getSystemService(JobScheduler::class.java)?.allPendingJobs
            ?.filter { it.service.className==ReminderSyncJob::class.java.name }?.forEach { context.getSystemService(JobScheduler::class.java)?.cancel(it.id) } }
        fun row(task:ReminderTask)=BbApi.Deadline(task.courseName,task.title,"fixture",task.due,task.courseId,task.contentId)
        try {
            check(Credentials.configured){"Device test needs an existing signed-in account; it never changes credentials"}
            check(DeadlineReminderEngine.notificationsAllowed(context)){"Allow app and deadline-channel notifications before this test"}
            check(DeadlineReminderEngine.exactAllowed(context)){"Allow Alarms & reminders access before the timed alarm test"}
            ReminderPreferences.write(context,ReminderSettings(true,setOf(1440,360,120,60)))
            val task=ReminderTask("fixture-course","fixture-content","Reminder device fixture","Fixture",Instant.now().plusSeconds(25*3600))
            DeadlineReminderEngine.update(context,listOf(row(task)),complete=true)
            DeadlineReminderEngine.configure(context);stopFixtureSync()
            check(DeadlineReminderEngine.state(context).alarmCount==4){"Multiple offsets were not armed simultaneously"}
            check(prefs.getStringSet("scheduled",emptySet())!!.size==4)
            DeadlineReminderEngine.configure(context);stopFixtureSync()
            check(DeadlineReminderEngine.state(context).alarmCount==4){"Reconfigure duplicated or dropped future alarms"}

            // Exercise a real AlarmManager wake -> private receiver -> NotificationManager.
            ReminderPreferences.write(context,ReminderSettings(true,setOf(1)))
            val soon=task.copy(due=Instant.ofEpochMilli(System.currentTimeMillis()+61_000))
            DeadlineReminderEngine.update(context,listOf(row(soon)),complete=true)
            val key=ReminderPlanner.key(soon,1)
            val manager=context.getSystemService(NotificationManager::class.java)
            val limit=SystemClock.uptimeMillis()+20_000
            while(SystemClock.uptimeMillis()<limit && manager.activeNotifications.none{it.tag==key})SystemClock.sleep(100)
            check(manager.activeNotifications.any{it.tag==key && it.notification.extras.getString(Notification.EXTRA_TITLE)==soon.title}){"Timed alarm did not produce the actual notification"}
            check(!DeadlineReminderEngine.receive(context,key)){"Delivered event notified twice"}
            DeadlineReminderEngine.update(context,emptyList(),complete=true)
            check(DeadlineReminderEngine.state(context).alarmCount==0)
            check(manager.activeNotifications.none{it.tag==key}){"Confirmed removal left the old notification visible"}

            val changed=soon.copy(due=soon.due.plusSeconds(3600))
            DeadlineReminderEngine.update(context,listOf(row(changed)),complete=true)
            check(!DeadlineReminderEngine.receive(context,key,soon.due.minusSeconds(59))){"Old due-time key survived a due edit"}
            ReminderPreferences.write(context,ReminderSettings(false,setOf(1)))
            DeadlineReminderEngine.configure(context)
            check(DeadlineReminderEngine.state(context).alarmCount==0){"Disabling did not cancel alarms"}
            result.putString("stream","PASS: four simultaneous offsets, stable reconfiguration, actual timed OS notification, duplicate suppression, confirmed-removal cleanup, due edit and disable cancellation.")
        }catch(error:Throwable){result.putString("stream","FAIL: ${error.stackTraceToString()}")}
        finally {
            ReminderPreferences.write(context,ReminderSettings(false,settings.leadMinutes));DeadlineReminderEngine.configure(context)
            prefs.edit().clear().apply {
                original.forEach{(key,value)->when(value){is String->putString(key,value);is Long->putLong(key,value);is Boolean->putBoolean(key,value);is Int->putInt(key,value);is Set<*>->putStringSet(key,value.filterIsInstance<String>().toSet())}}
            }.commit()
            ReminderPreferences.write(context,settings)
        }
        instrument.finish(if(result.getString("stream")!!.startsWith("PASS"))Activity.RESULT_OK else Activity.RESULT_CANCELED,result)
    }
}
