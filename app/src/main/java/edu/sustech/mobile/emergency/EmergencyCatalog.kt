package edu.sustech.mobile.emergency

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Mobile-owned, offline emergency reading data. */
class EmergencyCatalog private constructor(val data: JSONObject) {
    val categories = data.getJSONArray("categories").rows()
    val situations = data.getJSONArray("situations").rows()
    val contacts = data.getJSONArray("contacts").rows()
    val resources = data.getJSONArray("resources").rows()
    val sources = data.getJSONArray("sources").rows()

    init {
        require(data.getInt("schema") == 1)
        require(categories.map { it.getString("id") }.toSet().containsAll(setOf("aid", "fire", "police", "disaster", "campus")))
        require(data.getInt("flow_schema") == 2 && data.getString("owner")=="sustech-mobile")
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

    companion object {
        fun load(context: Context) = EmergencyCatalog(JSONObject(context.assets.open("emergency/catalog.json").bufferedReader().use { it.readText() }))
        fun text(context: Context, row: JSONObject, key: String): String {
            val translations = row.getJSONObject(key)
            val language = context.resources.configuration.locales[0].language
            return translations.optString(language).ifEmpty { translations.getString("en") }
        }
    }
}

internal fun JSONArray.rows() = (0 until length()).map { getJSONObject(it) }
internal fun JSONArray.strings() = (0 until length()).map { getString(it) }
