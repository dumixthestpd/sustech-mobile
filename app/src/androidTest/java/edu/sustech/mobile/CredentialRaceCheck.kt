package edu.sustech.mobile

import android.app.Instrumentation
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.app.job.JobWorkItem
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Bundle
import edu.sustech.mobile.core.AppConfig
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.core.SignInIssue
import edu.sustech.mobile.sso.Session
import edu.sustech.mobile.reminders.ReminderSyncJob

/** Actual writes in fixture-prefixed preference files under the target UID; no authentication. */
class CredentialRaceCheck(private val instrument: Instrumentation) {
    private companion object {
        const val REMINDER_JOB = 0x424244
        const val PREFS_PREFIX = "credential_race_fixture_"
    }

    /** Instrumentation shares the target UID: never delegate scheduler mutations to Android. */
    private class FixtureScheduler : JobScheduler() {
        private val jobs = mutableMapOf<Int, JobInfo>()
        var cancellations = 0
            private set

        override fun schedule(job: JobInfo): Int {
            jobs[job.id] = job
            return RESULT_SUCCESS
        }
        override fun enqueue(job: JobInfo, work: JobWorkItem): Int =
            error("Fixture does not enqueue work")
        override fun cancel(jobId: Int) { cancellations++; jobs.remove(jobId) }
        override fun cancelAll() { cancellations++; jobs.clear() }
        override fun getAllPendingJobs(): List<JobInfo> = jobs.values.toList()
        override fun getPendingJob(jobId: Int): JobInfo? = jobs[jobId]
    }

    fun run() {
        val result = Bundle()
        var code = -1
        val scheduler = FixtureScheduler()
        // Instrumentation runs as the target UID, which cannot write the test APK's files.
        // Use distinct target-owned preference names and intercept system reminder effects,
        // including calls reached through Credentials' applicationContext.
        val context = object : ContextWrapper(instrument.targetContext) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(PREFS_PREFIX + name, mode)
            override fun getSystemService(name: String): Any? = when (name) {
                Context.JOB_SCHEDULER_SERVICE -> scheduler
                Context.ALARM_SERVICE, Context.NOTIFICATION_SERVICE -> null
                else -> super.getSystemService(name)
            }
        }
        try {
            val productionReminderState = instrument.targetContext.getSharedPreferences("bb_reminder_state", 0)
            val reminderState = context.getSharedPreferences("bb_reminder_state", 0)
            check(reminderState !== productionReminderState)
            check(reminderState === instrument.targetContext.getSharedPreferences(PREFS_PREFIX + "bb_reminder_state", 0))
            fun productionMarker() = productionReminderState.contains("credential_race_marker") to
                productionReminderState.getBoolean("credential_race_marker", false)
            val originalProductionMarker = productionMarker()
            check(context.getSystemService(JobScheduler::class.java) === scheduler)
            check(context.applicationContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) === scheduler)
            check(context.getSystemService(Context.ALARM_SERVICE) == null)
            check(context.getSystemService(Context.NOTIFICATION_SERVICE) == null)
            // Test preferences must have no alarm keys (PendingIntent cancellation itself
            // does not go through AlarmManager). Only synthetic marker data is added below.
            check(reminderState.edit().clear().commit())
            check(productionMarker() == originalProductionMarker)
            val realScheduler = instrument.targetContext.getSystemService(JobScheduler::class.java)!!
            val productionJob = realScheduler.getPendingJob(REMINDER_JOB)
            val sentinel = JobInfo.Builder(REMINDER_JOB,
                ComponentName(instrument.targetContext, ReminderSyncJob::class.java))
                .setMinimumLatency(60_000L).build()
            check(scheduler.schedule(sentinel) == JobScheduler.RESULT_SUCCESS)
            check(scheduler.getPendingJob(REMINDER_JOB) === sentinel)
            check(scheduler.allPendingJobs.single() === sentinel)
            AppConfig.init(context)
            Credentials.init(context)
            for (accepted in listOf(false, true)) for (sid in listOf("fixture-a", "fixture-b")) {
                Credentials.save("fixture-a", "synthetic-old")
                val old = Credentials.snapshot()!!
                Credentials.save(sid, "synthetic-new")
                check(!Session.recordResult(old, Session.SignInReport(
                    if (accepted) Session.Access.ACCEPTED else Session.Access.REFUSED, "")))
                check(Credentials.sid == sid && Credentials.password == "synthetic-new")
                check(Credentials.validation == Credentials.Validation.UNVERIFIED)
                check(!Credentials.rememberSignInNote(old, "stale result"))
                check(AppConfig.lastSignInNote.isEmpty())
            }
            Credentials.save("fixture-a", "synthetic-old")
            val loggedOut = Credentials.snapshot()!!
            Credentials.clear()
            check(!Credentials.markVerified(loggedOut) && !Credentials.markRejected(loggedOut))
            check(!Credentials.configured && Credentials.snapshot() == null)
            check(!Credentials.rememberSignInNote(loggedOut, "stale result"))
            Credentials.save("fixture-a", "synthetic-old")
            val current = Credentials.snapshot()!!
            check(Session.recordResult(current, Session.SignInReport(Session.Access.ACCEPTED, "")))
            check(Credentials.validation == Credentials.Validation.VERIFIED)
            check(Session.recordResult(current, Session.SignInReport(Session.Access.REFUSED, "")))
            check(!Credentials.configured && Credentials.validation == Credentials.Validation.REJECTED)
            check(AppConfig.lastUsername == "fixture-a")
            check(Credentials.rememberSignInNote(current, "current refusal"))
            reminderState.edit().putBoolean("credential_race_marker", true).commit()
            check(productionMarker() == originalProductionMarker)
            // After refusal, switching accounts still detects the remembered username.
            Credentials.save("fixture-b", "synthetic-old")
            check(!reminderState.contains("credential_race_marker"))
            reminderState.edit().putBoolean("credential_race_marker", true).commit()
            Credentials.save("fixture-b", "synthetic-new")
            check(reminderState.getBoolean("credential_race_marker", false))
            Credentials.clear()
            check(!reminderState.contains("credential_race_marker"))
            for (issue in listOf(null, SignInIssue.INTERACTIVE, SignInIssue.THROTTLED, SignInIssue.INCOMPLETE)) {
                Credentials.save("fixture-a", "synthetic-new")
                val pending = Credentials.snapshot()!!
                check(Session.recordResult(pending, Session.SignInReport(Session.Access.UNREACHABLE, "", issue)))
                check(Credentials.configured && Credentials.validation == Credentials.Validation.UNVERIFIED)
            }
            // A real cleanup was exercised against the same job ID, entirely in the fake;
            // both an existing production job and an absent job must remain unchanged.
            check(scheduler.cancellations > 0 && scheduler.getPendingJob(REMINDER_JOB) == null)
            check(scheduler.allPendingJobs.isEmpty())
            check(realScheduler.getPendingJob(REMINDER_JOB) == productionJob)
            check(productionMarker() == originalProductionMarker)
            result.putString("stream", "PASS: synthetic credential revision races in prefixed preferences; fake scheduler cleanup and production reminder preservation.\n")
        } catch (failure: Throwable) {
            code = 0
            // Never include assertion values, credential objects, or exception messages.
            val frame = failure.stackTrace.firstOrNull { it.fileName == "CredentialRaceCheck.kt" }
            result.putString("stream", "FAIL: credential race check (${failure.javaClass.simpleName}, line ${frame?.lineNumber ?: -1}).\n")
        } finally {
            // The wrapper redirects every cleanup call to a prefixed fixture file.
            context.getSharedPreferences("sustech_mobile_creds", 0).edit().clear().commit()
            context.getSharedPreferences("sustech_mobile", 0).edit().clear().commit()
            context.getSharedPreferences("bb_reminder_state", 0).edit().clear().commit()
            context.getSharedPreferences("bb_deadline_reminders", 0).edit().clear().commit()
        }
        instrument.finish(code, result)
    }
}
