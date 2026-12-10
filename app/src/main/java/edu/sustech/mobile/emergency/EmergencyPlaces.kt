package edu.sustech.mobile.emergency

import android.content.Context
import android.location.Location
import org.json.JSONObject
import kotlin.math.*

/** Offline campus names/points; the caller selects the incident location, never a geocoder country. */
class EmergencyPlaces(context: Context) {
    data class Place(val id:String,val zh:String,val en:String,val kind:String,val lat:Double,val lon:Double) {
        fun name(chinese:Boolean)=if(chinese)zh else en.ifBlank { zh }
        fun metres(latitude:Double,longitude:Double):Int {
            val a=Math.toRadians(lat-latitude);val b=Math.toRadians(lon-longitude)
            val h=sin(a/2).pow(2)+cos(Math.toRadians(lat))*cos(Math.toRadians(latitude))*sin(b/2).pow(2)
            return (6371000*2*asin(sqrt(h.coerceIn(0.0,1.0)))).toInt()
        }
    }
    val all=JSONObject(context.assets.open("emergency/places.json").bufferedReader().use { it.readText() })
        .getJSONArray("places").rows().map {
            Place(it.getString("id"),it.getString("name"),it.optString("nameEn"),it.getString("kind"),it.getDouble("lat"),it.getDouble("lng"))
        }
    fun find(id:String)=all.firstOrNull { it.id==id }
    fun nearby(fix:Location?):List<Place> = if(fix==null || all.minOf { it.metres(fix.latitude,fix.longitude) }>1500)emptyList()
        else all.sortedBy { it.metres(fix.latitude,fix.longitude) }.take(5)
    fun group(id:String)=all.filter { p -> when(id) {
        "dorm" -> p.zh.startsWith("宿舍")
        "lychee" -> p.zh.startsWith("荔园")
        "hui" -> p.zh.startsWith("慧园")
        "joy" -> p.zh.startsWith("欣园")
        "gates" -> p.kind=="gate" || p.kind=="bus_stop"
        "study" -> p.kind=="building" && !listOf("宿舍","荔园","慧园","欣园","教师公寓","专家公寓").any { p.zh.startsWith(it) }
        else -> p.zh.contains("公寓")
    }}.sortedWith(compareBy<Place> { Regex("\\d+").find(it.zh)?.value?.toInt() ?: 0 }.thenBy { it.zh })
}
