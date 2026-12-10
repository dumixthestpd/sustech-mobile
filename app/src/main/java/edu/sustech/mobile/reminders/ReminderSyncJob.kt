package edu.sustech.mobile.reminders

import android.app.job.JobParameters
import android.app.job.JobService
import edu.sustech.mobile.core.App

class ReminderSyncJob : JobService() {
    private var active: JobParameters? = null
    override fun onStartJob(params: JobParameters): Boolean {
        App.init(this); active = params
        DeadlineReminderEngine.sync(this) {
            if (active === params) { active = null; jobFinished(params, DeadlineReminderEngine.shouldRetry(this)) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        if (active === params) { active = null; DeadlineReminderEngine.cancelSync() }
        return true
    }
}
