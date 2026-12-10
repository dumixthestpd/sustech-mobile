package edu.sustech.mobile.emergency

import android.content.Intent
import android.net.Uri
import java.util.Locale

/** Explicit user handoffs only: the app never places calls or sends coordinates itself. */
object EmergencyActions {
    fun dial(phone: String): Intent {
        require(phone.matches(Regex("(?:\\d{3}|0755\\d{8}|1[3-9]\\d{9})")))
        return Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null))
    }

    fun share(text: String) = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)

    fun map(place: String, latitude: Double?, longitude: Double?): Intent {
        val coordinates = coordinates(latitude, longitude)
        val uri = if (coordinates != null) "geo:$coordinates?q=$coordinates"
            else "geo:0,0?q=${Uri.encode(place)}"
        require(coordinates != null || place.isNotBlank())
        return Intent(Intent.ACTION_VIEW, Uri.parse(uri))
    }

    fun browserMap(place: String, latitude: Double?, longitude: Double?): Intent {
        val coordinates = coordinates(latitude, longitude)
        val uri = if (coordinates != null) {
            val (lat, lon) = coordinates.split(",")
            "https://uri.amap.com/marker?position=$lon,$lat&name=${Uri.encode(place)}&coordinate=wgs84&src=SUSTechMobile&callnative=0"
        } else "https://uri.amap.com/search?keyword=${Uri.encode(place)}&src=SUSTechMobile"
        require(coordinates != null || place.isNotBlank())
        return Intent(Intent.ACTION_VIEW, Uri.parse(uri))
    }

    private fun coordinates(latitude: Double?, longitude: Double?): String? =
        if (latitude != null && longitude != null && latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0)
            String.format(Locale.US, "%.6f,%.6f", latitude, longitude) else null
}
