package edu.sustech.mobile.reminders

import android.content.Context
import edu.sustech.mobile.R

data class ReminderSettings(
    val enabled: Boolean = false,
    val leadMinutes: Set<Int> = setOf(1440, 360, 120, 60),
)

object ReminderPreferences {
    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("bb_deadline_reminders", Context.MODE_PRIVATE)

    fun read(context: Context): ReminderSettings {
        val prefs = preferences(context)
        val leads = prefs.getStringSet("lead_minutes", null)
            ?.mapNotNull { it.toIntOrNull() } ?: ReminderSettings().leadMinutes
        return ReminderSettings(
            enabled = prefs.getBoolean("enabled", false),
            leadMinutes = ReminderPlanner.normalizeLeads(leads.toSet()).toSet(),
        )
    }

    fun write(context: Context, value: ReminderSettings) {
        preferences(context).edit()
            .putBoolean("enabled", value.enabled)
            .putStringSet("lead_minutes", ReminderPlanner.normalizeLeads(value.leadMinutes)
                .map { it.toString() }.toSet())
            .apply()
    }

    fun formatLead(context: Context, minutes: Int): String {
        val (resource, count) = when {
            minutes >= 2880 && minutes % 1440 == 0 -> R.plurals.reminder_lead_days to minutes / 1440
            minutes % 60 == 0 -> R.plurals.reminder_lead_hours to minutes / 60
            else -> R.plurals.reminder_lead_minutes to minutes
        }
        return context.resources.getQuantityString(resource, count, count)
    }
}
