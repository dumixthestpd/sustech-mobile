package edu.sustech.mobile.emergency

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Offline, byte-for-byte Survival bundle. No sessions or network are involved. */
class EmergencyCatalog private constructor(val data: JSONObject) {
    val categories = data.getJSONArray("categories").rows()
    val situations = data.getJSONArray("situations").rows()
    val contacts = data.getJSONArray("contacts").rows()
    val resources = data.getJSONArray("resources").rows()
    val sources = data.getJSONArray("sources").rows()

    init {
        require(data.getInt("schema") == 1)
        require(categories.map { it.getString("id") }.toSet().containsAll(setOf("aid", "fire", "police", "disaster", "campus")))
        require(data.getInt("flow_schema") == 1)
    }

    fun guide(id: String) = situations.first { it.getString("id") == id }
    fun contact(id: String) = contacts.first { it.getString("id") == id }
    fun resource(id: String) = resources.first { it.getString("id") == id }
    fun pages(id: String) = guide(id).getJSONArray("flow").rows()
    fun page(target: String): JSONObject {
        val (guide, page) = target.split('#', limit = 2)
        return pages(guide).first { it.getString("id") == page }
    }
    fun start(id: String) = "$id#${pages(id).first().getString("id")}"
    fun speech(context: Context, id: String, contact: String, place: String, details: String, incident: String = ""): String {
        val templates = data.getJSONObject("speech")
        val location = if (place.isBlank()) text(context, templates, "unknown_location")
            else text(context, templates, "known_location").replace("{place}", place.trim())
        return text(context, templates, contact)
            .replace("{location}", location)
            .replace("{incident}", incident.ifBlank { text(context, guide(id), "incident") })
            .replace("{details}", details.trim().ifEmpty { text(context, templates, "unknown_details") })
    }

    companion object {
        fun load(context: Context) = EmergencyCatalog(JSONObject(context.assets.open("emergency/catalog.json").bufferedReader().use { it.readText() }))
        fun text(context: Context, row: JSONObject, key: String): String {
            val translations = row.getJSONObject(key)
            val language = context.resources.configuration.locales[0].language
            return translations.optString(language).ifEmpty { translations.getString("en") }
        }
        fun steps(context: Context, guide: JSONObject): List<String> {
            val translations = guide.getJSONObject("steps")
            return (translations.optJSONArray(context.resources.configuration.locales[0].language)
                ?: translations.getJSONArray("en")).strings()
        }
    }
}

internal fun JSONArray.rows() = (0 until length()).map { getJSONObject(it) }
internal fun JSONArray.strings() = (0 until length()).map { getString(it) }
