package edu.sustech.mobile.ui.emergency

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.pm.PackageManager
import android.Manifest
import android.location.Location
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import edu.sustech.mobile.R
import edu.sustech.mobile.emergency.*
import edu.sustech.mobile.transit.LocationProbe
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.Locale

/** Instructions and calls render before location starts. The sole automatic prompt is Android's. */
class EmergencyFragment : Fragment(R.layout.fragment_emergency) {
    private lateinit var catalog: EmergencyCatalog
    private lateinit var state: EmergencyLocationState
    private var resumedOnce = false
    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (isAdded) locate(allowPermission = false)
    }
    private val guideId get() = arguments?.getString("guide")
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun label(row: JSONObject, field: String) = EmergencyCatalog.text(requireContext(), row, field)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        catalog = EmergencyCatalog.load(requireContext())
        state = ViewModelProvider(requireActivity())[EmergencyLocationState::class.java]
        view.keepScreenOn = true
        val calls = view.findViewById<LinearLayout>(R.id.emergency_calls)
        listOf("ambulance", "police", "fire").forEachIndexed { index, id ->
            val contact = catalog.contact(id)
            calls.addView(button("${label(contact, "name")}\n${contact.getString("phone")}") {
                dial(contact.getString("phone"))
            }.apply {
                tag = "emergency_call_$id"
                this.id = listOf(R.id.emergency_call_120, R.id.emergency_call_110, R.id.emergency_call_119)[index]
                backgroundTintList = ColorStateList.valueOf(requireContext().getColor(R.color.bad))
                setTextColor(requireContext().getColor(R.color.on_error))
                minHeight = dp(60)
                textSize = 15f
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(6) })
        }
        val content = view.findViewById<LinearLayout>(R.id.emergency_content)
        if (guideId == null) renderIndex(content) else renderGuide(content, catalog.guide(guideId!!))
        view.findViewById<EditText>(R.id.emergency_place).apply {
            setText(state.place)
            doAfterTextChanged { state.place = it?.toString().orEmpty() }
        }
        view.findViewById<View>(R.id.emergency_locate).setOnClickListener {
            if (!LocationProbe.enabled(requireContext())) open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            else if (needsPermissionSettings()) open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${requireContext().packageName}")))
            else { state.permissionRequested = false; locate(force = true) }
        }
        view.findViewById<View>(R.id.emergency_map).setOnClickListener { mapLocation() }
        view.findViewById<View>(R.id.emergency_share).setOnClickListener {
            locationText()?.let { open(Intent.createChooser(EmergencyActions.share(it), getString(R.string.emergency_share_location))) }
        }
        view.findViewById<View>(R.id.emergency_copy).setOnClickListener { locationText()?.let(::copy) }
        view.findViewById<View>(R.id.emergency_sources).setOnClickListener { sources() }
        state.status.observe(viewLifecycleOwner) { renderLocation() }
        state.location.observe(viewLifecycleOwner) { renderLocation() }
        locate()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) { delay(30_000); locate(allowPermission = false); renderLocation() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (resumedOnce && ::state.isInitialized) locate(allowPermission = false)
        resumedOnce = true
    }

    private fun button(text: String, action: () -> Unit) = MaterialButton(requireContext()).apply {
        this.text = text
        isAllCaps = false
        minHeight = dp(48)
        textSize = 14f
        setPadding(dp(8), dp(8), dp(8), dp(8))
        setOnClickListener { action() }
    }

    private fun heading(text: String) = TextView(requireContext()).apply {
        this.text = text
        textSize = 21f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(requireContext().getColor(R.color.ink))
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun renderIndex(container: LinearLayout) {
        catalog.categories.chunked(2).forEach { categories ->
            val row = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
            categories.forEachIndexed { index, category ->
                row.addView(button("${label(category, "title")}\n${label(category, "summary")}") {
                    navigate(category.getString("default"))
                }.apply {
                    tag = "emergency_category_${category.getString("id")}"
                    minHeight = dp(86)
                    backgroundTintList = ColorStateList.valueOf(requireContext().getColor(R.color.surface))
                    strokeColor = ColorStateList.valueOf(requireContext().getColor(R.color.divider))
                    strokeWidth = dp(1)
                    setTextColor(requireContext().getColor(R.color.ink))
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(8) })
            }
            container.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        }
        resourceButtons(container, listOf("aed", "first_aid"))
    }

    private fun navigate(id: String, replaceCurrent: Boolean = false) {
        val manager = parentFragmentManager
        if (replaceCurrent) manager.popBackStackImmediate()
        manager.beginTransaction().replace(R.id.service_container,
            EmergencyFragment().apply { arguments = Bundle().apply { putString("guide", id) } })
            .addToBackStack("emergency/$id").commit()
    }

    private fun renderGuide(container: LinearLayout, guide: JSONObject) {
        val related = catalog.situations.filter { it.getString("category") == guide.getString("category") }
        if (related.size > 1) {
            val chips = ChipGroup(requireContext()).apply { isSingleLine = true; isSingleSelection = true }
            related.forEach { item ->
                chips.addView(Chip(requireContext()).apply {
                    text = label(item, "title")
                    tag = "emergency_case_${item.getString("id")}"
                    isCheckable = true
                    isChecked = item.getString("id") == guide.getString("id")
                    setOnClickListener {
                        if (item.getString("id") != guideId) {
                            // Swap between related cases without an unbounded history of selection taps.
                            navigate(item.getString("id"), replaceCurrent = true)
                        } else isChecked = true
                    }
                })
            }
            container.addView(HorizontalScrollView(requireContext()).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
        }
        container.addView(heading(label(guide, "title")).apply { id = R.id.emergency_guide_title })
        EmergencyCatalog.steps(requireContext(), guide).forEachIndexed { index, step ->
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(0, dp(7), 0, dp(7))
                tag = "emergency_step_${index + 1}"
            }
            row.addView(TextView(requireContext()).apply {
                text = "${index + 1}"
                textSize = 21f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(requireContext().getColor(R.color.bad))
            }, LinearLayout.LayoutParams(dp(30), -2))
            row.addView(TextView(requireContext()).apply {
                text = step
                textSize = 16f
                setTextColor(requireContext().getColor(R.color.ink))
                setLineSpacing(dp(2).toFloat(), 1f)
                setTextIsSelectable(true)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            container.addView(row)
        }
        guide.getJSONArray("contacts").strings().filter { it !in listOf("ambulance", "police", "fire") }.forEach { id ->
            val contact = catalog.contact(id)
            container.addView(button("${label(contact, "name")}  ${contact.getString("phone")}") { dial(contact.getString("phone")) }
                .apply { tag = "emergency_contact_$id" }, LinearLayout.LayoutParams(-1, -2))
        }
        resourceButtons(container, guide.getJSONArray("resources").strings())
    }

    private fun resourceButtons(container: LinearLayout, ids: List<String>) {
        ids.forEach { id ->
            val resource = catalog.resource(id)
            container.addView(button(label(resource, "title")) {
                if (resource.has("asset")) parentFragmentManager.beginTransaction().replace(R.id.service_container,
                    EmergencyMapFragment().apply { arguments = Bundle().apply { putString("map", id) } })
                    .addToBackStack("emergency/map/$id").commit()
                else open(Intent(Intent.ACTION_VIEW, Uri.parse(resource.getString("url"))))
            }.apply { tag = "emergency_resource_$id"; backgroundTintList = ColorStateList.valueOf(requireContext().getColor(R.color.brand_light)); setTextColor(requireContext().getColor(R.color.brand)) },
                LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun locate(force: Boolean = false, allowPermission: Boolean = true) {
        val context = requireContext().applicationContext
        if (!LocationProbe.enabled(context)) { state.location.value = null; state.status.value = R.string.emergency_location_off; return }
        if (!LocationProbe.granted(context)) {
            state.location.value = null
            state.status.value = R.string.emergency_location_denied
            if (allowPermission && !state.permissionRequested) {
                state.permissionRequested = true
                permission.launch(LocationProbe.permissions)
            }
            return
        }
        if (state.locating || !force && state.location.value?.let(LocationProbe::fresh) == true) return
        state.locating = true
        state.status.value = R.string.emergency_locating
        requireActivity().lifecycleScope.launch {
            try {
                state.location.value = LocationProbe.current(context)
                state.status.value = if (state.location.value == null) R.string.emergency_location_missing else R.string.emergency_location_ready
            } finally { state.locating = false }
        }
    }

    private fun renderLocation() {
        val root = view ?: return
        val fix = currentFix()
        val status = state.status.value?.takeIf { it != R.string.emergency_location_ready } ?: R.string.emergency_location_missing
        root.findViewById<TextView>(R.id.emergency_location_status).text = if (fix == null) getString(status) else describeFix(fix)
        root.findViewById<MaterialButton>(R.id.emergency_locate).setText(when {
            !LocationProbe.enabled(requireContext()) -> R.string.emergency_enable_location
            needsPermissionSettings() -> R.string.emergency_permission_settings
            !LocationProbe.granted(requireContext()) -> R.string.emergency_allow_location
            else -> R.string.emergency_retry_location
        })
    }

    private fun needsPermissionSettings() = !LocationProbe.granted(requireContext()) && state.permissionRequested &&
        !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun currentFix() = state.location.value?.takeIf {
        LocationProbe.fresh(it) && it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0
    }

    private fun describeFix(fix: Location) = getString(R.string.emergency_coordinates,
        String.format(Locale.US, "%.6f, %.6f", fix.latitude, fix.longitude),
        if (fix.hasAccuracy() && fix.accuracy.isFinite() && fix.accuracy >= 0) kotlin.math.ceil(fix.accuracy.toDouble()).toInt().toString() else "—")

    /** Manual building/floor details remain first; GPS is never described as an indoor room. */
    private fun locationText(): String? {
        val fix = currentFix()
        if (state.place.isBlank() && fix == null) {
            view?.findViewById<EditText>(R.id.emergency_place)?.apply { error = getString(R.string.emergency_enter_place); requestFocus() }
            return null
        }
        val parts = mutableListOf(getString(R.string.emergency_share_prefix))
        if (state.place.isNotBlank()) parts += state.place.trim()
        if (fix != null) parts += describeFix(fix)
        parts += getString(R.string.emergency_report_prompt)
        return parts.joinToString("\n")
    }

    private fun mapLocation() {
        if (locationText() == null) return
        val fix = currentFix()
        val place = state.place.trim()
        if (!open(EmergencyActions.map(place, fix?.latitude, fix?.longitude), quiet = true))
            open(EmergencyActions.browserMap(place, fix?.latitude, fix?.longitude))
    }

    private fun dial(phone: String) {
        if (!open(EmergencyActions.dial(phone), quiet = true)) AlertDialog.Builder(requireContext())
            .setTitle(R.string.emergency_no_dialer).setMessage(phone)
            .setPositiveButton(R.string.emergency_copy_number) { _, _ -> copy(phone) }
            .setNegativeButton(R.string.action_cancel, null).show()
    }

    private fun copy(text: String) {
        requireContext().getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.service_emergency), text))
        Toast.makeText(requireContext(), R.string.emergency_copied, Toast.LENGTH_SHORT).show()
    }

    private fun open(intent: Intent, quiet: Boolean = false): Boolean = try {
        startActivity(intent); true
    } catch (_: ActivityNotFoundException) {
        if (!quiet) Toast.makeText(requireContext(), R.string.emergency_no_handler, Toast.LENGTH_SHORT).show()
        false
    } catch (_: SecurityException) {
        if (!quiet) Toast.makeText(requireContext(), R.string.emergency_no_handler, Toast.LENGTH_SHORT).show()
        false
    }

    private fun sources() {
        val details = getString(R.string.emergency_source_details, catalog.data.getString("checked_on"))
        val titles = catalog.sources.map { source ->
            source.getString("title") + source.optString("updated").let { date -> if (date.isEmpty()) "" else " · $date" } +
                (if (source.getString("kind") == "community") " · ${getString(R.string.emergency_community)}" else "")
        }
        AlertDialog.Builder(requireContext()).setTitle(R.string.emergency_sources)
            .setItems((listOf(details) + titles).toTypedArray()) { _, index ->
                if (index == 0) AlertDialog.Builder(requireContext()).setMessage(details + "\n\n" + catalog.data.getString("attribution"))
                    .setPositiveButton(android.R.string.ok, null).show()
                else open(Intent(Intent.ACTION_VIEW, Uri.parse(catalog.sources[index - 1].getString("url"))))
            }.setNegativeButton(R.string.action_cancel, null).show()
    }
}
