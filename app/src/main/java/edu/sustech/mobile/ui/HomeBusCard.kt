package edu.sustech.mobile.ui

import android.location.Location
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import edu.sustech.mobile.R
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.runIo
import edu.sustech.mobile.service.Services
import edu.sustech.mobile.transit.BusApi
import edu.sustech.mobile.transit.LocationProbe
import edu.sustech.mobile.transit.TransitText
import edu.sustech.mobile.ui.transit.TransitSelection

/** Manual stops remain usable without permission or a location fix. */
class HomeBusCard(
    private val fragment: Fragment,
    private val root: View,
    private val requestPermission: () -> Unit,
    private val onContent: () -> Unit = {},
) {
    private val context get() = root.context
    private var places = emptyList<BusApi.Landmark>()
    private var selected: BusApi.Landmark? = null
    private var direction = ""
    private var generation = 0
    private var loading = false
    private var chooserLoading = false
    private var pinned = false
    private var here: Location? = null
    private val place get() = root.findViewById<TextView>(R.id.home_bus_place)
    private val arrival get() = root.findViewById<TextView>(R.id.home_bus_arrival)
    private val source get() = root.findViewById<TextView>(R.id.home_bus_source)
    private val mode get() = root.findViewById<TextView>(R.id.home_bus_selection)

    init {
        root.findViewById<View>(R.id.home_bus_choose).setOnClickListener { showChooser() }
        root.findViewById<View>(R.id.home_bus_open).setOnClickListener {
            selected?.let { TransitSelection.landmark = it; TransitSelection.directionId = direction }
            fragment.startActivity(ServiceActivity.intent(context, Services.transit).putExtra("transit_buses", selected != null))
        }
    }

    private fun showChooser() {
        if (places.isEmpty()) {
            if (chooserLoading) return
            chooserLoading = true
            fragment.viewLifecycleOwner.runIo(block = { App.bus.landmarks() }, onOk = {
                chooserLoading = false; places = it
                if (it.isNotEmpty()) showChooser() else arrival.setText(R.string.transit_no_stops)
            }, onErr = { chooserLoading = false; arrival.setText(R.string.transit_load_error) })
            return
        }
        val location = LocationProbe.lastKnown(context) ?: here?.takeIf { LocationProbe.fresh(it) }
        val sorted = if (location != null) places.sortedBy { it.nearestMetres(location.latitude, location.longitude) } else places
        val names = listOf(context.getString(R.string.bus_locate_nearest)) + sorted.map { landmark ->
            val metres = location?.let { landmark.nearestMetres(it.latitude, it.longitude) }
            if (metres == null) landmark.name else "${landmark.name} (${TransitText.distance(context, metres)})"
        }
        val current = if (!pinned) 0 else sorted.indexOfFirst { it.name == selected?.name }.takeIf { it >= 0 }?.plus(1) ?: -1
        AlertDialog.Builder(context).setTitle(R.string.home_bus_choose)
            .setSingleChoiceItems(names.toTypedArray(), current) { dialog, index ->
                dialog.dismiss()
                if (index == 0) locate() else choose(sorted[index - 1], "", true)
            }.setNegativeButton(R.string.action_cancel, null).show()
    }

    private fun locate() {
        generation++; loading = false; pinned = false; selected = null; here = null
        HomePreferences.busSelection(context, "", "")
        place.text = ""; mode.setText(R.string.bus_nearest_stop); source.text = ""
        root.findViewById<ChipGroup>(R.id.home_bus_directions).removeAllViews()
        if (!LocationProbe.granted(context) || !LocationProbe.enabled(context)) {
            arrival.setText(R.string.bus_location_permission)
            requestPermission()
        } else refresh(forceLocation = true)
    }

    fun locationPermissionResult() {
        if (LocationProbe.granted(context)) refresh(forceLocation = true)
        else arrival.setText(R.string.bus_location_permission)
    }

    fun refresh(forceLocation: Boolean = false) {
        if (loading && !forceLocation) return
        loading = true
        val request = ++generation
        val saved = HomePreferences.busSelection(context)
        arrival.setText(if (forceLocation) R.string.bus_location_loading else R.string.empty_loading)
        fragment.viewLifecycleOwner.runIo(block = {
            val all = App.bus.landmarks()
            val manual = all.firstOrNull { p -> p.berths.any { it.id == saved.first } }
            val location = if (manual != null) null else {
                if (forceLocation) LocationProbe.current(context)
                else LocationProbe.lastKnown(context) ?: here?.takeIf { LocationProbe.fresh(it) } ?: LocationProbe.current(context)
            }
            Triple(all, manual, location)
        }, onOk = { (all, manual, location) ->
            if (request != generation) return@runIo
            places = all; loading = false; here = location
            val picked = manual ?: location?.let { fix ->
                all.filter { p -> p.berths.any { it.latitude.isFinite() && it.longitude.isFinite() } }
                    .minByOrNull { p -> p.nearestMetres(fix.latitude, fix.longitude) }
            }
            if (picked == null) {
                selected = null; place.text = ""; source.text = ""; mode.text = ""
                arrival.setText(if (LocationProbe.granted(context)) R.string.bus_location_unavailable else R.string.home_bus_location_hint)
                root.findViewById<ChipGroup>(R.id.home_bus_directions).removeAllViews()
            } else choose(picked, saved.second, manual != null)
        }, onErr = { if (request == generation) { loading = false; arrival.setText(R.string.transit_load_error) } })
    }

    private fun choose(landmark: BusApi.Landmark, preferred: String, savedStop: Boolean) {
        loading = true; pinned = savedStop; selected = landmark
        direction = preferred.takeIf { key -> landmark.directions.any { it.directionId == key } }
            ?: landmark.directions.firstOrNull()?.directionId.orEmpty()
        HomePreferences.busSelection(context, if (pinned) landmark.berths.firstOrNull()?.id.orEmpty() else "", direction)
        place.text = landmark.name
        mode.text = if (pinned) context.getString(R.string.bus_manual_stop) else {
            val distance = here?.let { TransitText.distance(context, landmark.nearestMetres(it.latitude, it.longitude)) }
            listOfNotNull(context.getString(R.string.bus_nearest_stop), distance).joinToString(" · ")
        }
        val group = root.findViewById<ChipGroup>(R.id.home_bus_directions)
        group.removeAllViews()
        landmark.directions.forEach { serve ->
            group.addView(Chip(context).apply {
                text = TransitText.direction(context, serve.short); tag = serve.directionId
                isCheckable = true; isChecked = direction == serve.directionId
                setOnClickListener { choose(landmark, serve.directionId, pinned) }
            })
        }
        onContent()
        val request = ++generation
        arrival.setText(R.string.empty_loading); source.text = ""
        val berth = landmark.berthFor(direction)
        val requestedDirection = direction
        fragment.viewLifecycleOwner.runIo(block = {
            val stops = App.bus.stops().associateBy { it.id }
            val path = App.bus.routes().flatMap { it.directions }.firstOrNull { it.id == requestedDirection }?.stopIds.orEmpty()
            val index = path.indexOf(berth?.id)
            val next = if (index >= 0) path.getOrNull(index + 1)?.let { stops[it]?.display } else null
            val rows = berth?.let { App.bus.arrivals(it.id).filter { row -> row.directionId == requestedDirection } }.orEmpty()
            next to rows.firstOrNull()
        }, onOk = { (next, row) ->
            if (request != generation) return@runIo
            loading = false
            arrival.text = row?.let { TransitText.eta(context, it) } ?: context.getString(R.string.transit_no_arrivals)
            source.text = listOfNotNull(next?.let { context.getString(R.string.transit_direction_next, it) },
                row?.let { TransitText.source(context, it) }, context.getString(R.string.transit_credit)).filter { it.isNotBlank() }.joinToString("\n")
        }, onErr = { if (request == generation) { loading = false; arrival.setText(R.string.transit_load_error) } })
    }
}
