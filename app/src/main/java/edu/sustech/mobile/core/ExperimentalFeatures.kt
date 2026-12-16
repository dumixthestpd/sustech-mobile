package edu.sustech.mobile.core

import android.content.Context

object ExperimentalFeatures {
    private fun prefs(context: Context) = context.getSharedPreferences("experimental_features", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)
    fun setEnabled(context: Context, enabled: Boolean) { prefs(context).edit().putBoolean("enabled", enabled).apply() }
    fun allows(context: Context, serviceId: String) = allows(serviceId, enabled(context))
    internal fun allows(serviceId: String, enabled: Boolean) = enabled || serviceId.lowercase() !in setOf("emergency", "sestown")
}
