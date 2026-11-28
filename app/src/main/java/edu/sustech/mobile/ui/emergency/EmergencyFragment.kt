package edu.sustech.mobile.ui.emergency

import android.Manifest
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.location.Geocoder
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import edu.sustech.mobile.R
import edu.sustech.mobile.emergency.*
import edu.sustech.mobile.transit.LocationProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.Locale

/** One action at a time, truthful spoken reports, and one reversible navigation history. */
class EmergencyFragment : Fragment(R.layout.fragment_emergency_reader) {
    private lateinit var catalog: EmergencyCatalog
    private lateinit var state: EmergencyLocationState
    private var editor: BottomSheetDialog? = null
    private var editorStatus: TextView? = null
    private var suggestionButton: MaterialButton? = null
    private var addressView: EditText? = null
    private var speechView: TextView? = null
    private var shownRoute = ""
    private var shownVisit = ""
    private var speechDialog: Dialog? = null
    private var callsDialog: AlertDialog? = null
    private var bindingAddress = false
    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (isAdded) locate(false)
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun text(row: JSONObject, field: String) = EmergencyCatalog.text(requireContext(), row, field)
    private fun root() = requireView().findViewById<LinearLayout>(R.id.emergency_content)
    private fun scroll() = requireView().findViewById<ScrollView>(R.id.emergency_scroll)
    private fun guideId() = state.route.takeIf { '#' in it }?.substringBefore('#')
    private fun selectedPage() = state.route.takeIf { '#' in it }?.let(catalog::page)
    private fun callId(): String? = selectedPage()?.optString("call")?.takeIf(String::isNotBlank)
        ?: guideId()?.let { catalog.guide(it).optString("urgent").takeIf(String::isNotBlank) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        catalog = EmergencyCatalog.load(requireContext())
        state = ViewModelProvider(requireActivity())[EmergencyLocationState::class.java]
        view.keepScreenOn = true
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                rememberScroll()
                if (state.back()) render() else {
                    isEnabled = false
                    requireActivity().onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        requireActivity().findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        view.findViewById<View>(R.id.emergency_previous).setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        state.status.observe(viewLifecycleOwner) { renderLocation() }
        state.location.observe(viewLifecycleOwner) { fix -> renderLocation(); if (fix != null) geocode(fix) }
        render()
        locate()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) { delay(30_000); locate(false); renderLocation() }
            }
        }
        if (state.editorOpen) view.post { showAddress() }
        if (state.speechContact.isNotBlank()) view.post { largeSpeech(state.speechContact) }
        if (state.callsOpen) view.post { directCalls() }
    }

    override fun onResume() {
        super.onResume()
        if (::state.isInitialized) { locate(false); renderLocation() }
    }

    override fun onDestroyView() {
        rememberScroll()
        editor?.setOnDismissListener(null)
        editor?.dismiss()
        speechDialog?.setOnDismissListener(null); speechDialog?.dismiss(); speechDialog=null
        callsDialog?.setOnDismissListener(null); callsDialog?.dismiss(); callsDialog=null
        editor = null; editorStatus = null; suggestionButton = null; addressView = null; speechView = null
        super.onDestroyView()
    }

    private fun rememberScroll() {
        if(shownVisit==state.visit)view?.findViewById<ScrollView>(R.id.emergency_scroll)?.let { state.scrollPosition = it.scrollY }
    }
    private fun go(route: String, observation: String = "", appendObservation: String = "", carryDetails: Boolean = false) {
        rememberScroll()
        val same=route.substringBefore('#')==guideId()
        val details=if(same || appendObservation.isNotBlank() || carryDetails)state.details else ""
        var event=""
        var currentObservation=""
        val incident=if('#' in route) {
            val id=route.substringBefore('#')
            val target=catalog.page(route)
            fun joined(vararg parts:String)=parts.filter(String::isNotBlank).joinToString("; ")
            val priorEvent=state.event.ifBlank { state.incident }
            event=if(same || appendObservation.isNotBlank() || (id=="collapse" && guideId()!=null))priorEvent else text(catalog.guide(id),"incident")
            if(appendObservation.isNotBlank() && id!="collapse" && !same)event=joined(priorEvent,appendObservation)
            val observed=observation.ifBlank { if(target.has("incident"))text(target,"incident") else "" }
            currentObservation=observed.ifBlank { appendObservation.ifBlank { if(same)state.observation else event } }
            when {
                observed.isNotBlank() -> if(id=="collapse" && event!=text(catalog.guide(id),"incident"))joined(event,observed) else observed
                appendObservation.isNotBlank() -> if(id=="collapse")joined(event,appendObservation) else event
                same -> state.incident
                else -> event
            }
        } else ""
        state.navigate(route,incident,details,event,currentObservation); render()
    }

    private fun label(value: String, size: Float = 16f, bold: Boolean = false): TextView = TextView(requireContext()).apply {
        text = value; textSize = size; setTextColor(requireContext().getColor(R.color.ink))
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(6), 0, dp(6)); setLineSpacing(dp(2).toFloat(), 1f)
        background = null
    }
    private fun button(value: String, tagValue: String = "", action: () -> Unit) = MaterialButton(requireContext()).apply {
        text = value; tag = tagValue; isAllCaps = false; minHeight = dp(48); textSize = 15f
        insetTop = dp(3); insetBottom = dp(3)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        backgroundTintList = ColorStateList.valueOf(requireContext().getColor(R.color.surface))
        setTextColor(requireContext().getColor(R.color.ink))
        strokeColor = ColorStateList.valueOf(requireContext().getColor(R.color.divider)); strokeWidth = dp(1)
        setOnClickListener { action() }
    }
    private fun LinearLayout.add(child: View) = addView(child, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })

    private fun render() {
        val content = root(); content.removeAllViews(); speechView = null
        shownRoute = state.route
        shownVisit = state.visit
        val footer = requireView().findViewById<View>(R.id.emergency_footer)
        footer.visibility = if ('#' in state.route) View.VISIBLE else View.GONE
        when {
            state.route == "index" -> index(content)
            state.route.startsWith("group:") -> group(content, state.route.substringAfter(':'))
            state.route == "sources" -> sources(content)
            else -> instruction(content)
        }
        val visit=shownVisit
        scroll().post { if (isAdded && view != null && shownVisit==visit) scroll().scrollTo(0, state.scrollPosition) }
    }

    private fun index(content: LinearLayout) {
        content.add(label(getString(R.string.emergency_choose_situation), 24f, true))
        val quick = catalog.data.getJSONArray("quick_starts").strings()
        quick.forEach { id -> content.add(button(text(catalog.guide(id), "title"), "emergency_quick_$id") { go(catalog.start(id)) }) }
        content.add(button(getString(R.string.emergency_direct_calls), "emergency_direct_calls") { directCalls() })
        val search = EditText(requireContext()).apply {
            tag="emergency_search_field"
            hint = getString(R.string.emergency_search); minHeight = dp(48); textSize = 16f
            isSingleLine = true; importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setTextColor(requireContext().getColor(R.color.ink)); setHintTextColor(requireContext().getColor(R.color.ink_muted))
        }
        content.add(search)
        val results = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        content.add(results)
        fun showResults(query: String) {
            results.removeAllViews()
            if (query.isBlank()) catalog.categories.chunked(2).forEach { pair ->
                val row=LinearLayout(requireContext()).apply { orientation=LinearLayout.HORIZONTAL }
                pair.forEachIndexed { index,category ->
                    row.addView(button(text(category,"title"),"emergency_category_${category.getString("id")}") { go("group:${category.getString("id")}") },
                        LinearLayout.LayoutParams(0,-2,1f).apply { if(index>0)marginStart=dp(6) })
                }
                if(pair.size==1)row.addView(View(requireContext()),LinearLayout.LayoutParams(0,1,1f))
                results.add(row)
            } else catalog.situations.filter {
                (text(it, "title") + " " + text(it, "summary") + " " + it.getString("id")).contains(query.trim(), true)
            }.forEach { item -> results.add(button(text(item, "title"), "emergency_search_${item.getString("id")}") { go(catalog.start(item.getString("id"))) }) }
        }
        search.setText(state.searchQuery); showResults(state.searchQuery)
        search.doAfterTextChanged { state.searchQuery=it?.toString().orEmpty(); showResults(state.searchQuery) }
        content.add(button(getString(R.string.emergency_sources), "emergency_sources") { go("sources") })
    }

    private fun group(content: LinearLayout, id: String) {
        val category = catalog.categories.first { it.getString("id") == id }
        content.add(label(text(category, "title"), 24f, true))
        catalog.situations.filter { it.getString("category") == id || id in (it.optJSONArray("also_in")?.strings() ?: emptyList()) }
            .forEach { item -> content.add(button(text(item, "title"), "emergency_case_${item.getString("id")}") { go(catalog.start(item.getString("id"))) }) }
        content.add(button(getString(R.string.emergency_direct_calls)) { directCalls() })
        content.add(button(getString(R.string.emergency_previous)) { requireActivity().onBackPressedDispatcher.onBackPressed() })
    }

    private fun instruction(content: LinearLayout) {
        val id = guideId()!!; val guide = catalog.guide(id); val page = selectedPage()!!
        content.add(label(text(guide, "title"), 14f).apply { setTextColor(requireContext().getColor(R.color.ink_muted)) })
        content.add(label(getString(R.string.emergency_step_number, state.history.takeLastWhile { it.startsWith("$id#") }.size), 12f))
        content.add(label(text(page, "title"), 25f, true).apply { this.id = R.id.emergency_guide_title })
        fun choices() {
            page.optJSONArray("choices")?.rows()?.forEach { choice ->
                content.add(button(text(choice, "label"), "emergency_choice_${choice.getString("target")}") {
                    go(choice.getString("target"),if(choice.has("incident"))text(choice,"incident") else "",
                        if(choice.has("append_incident"))text(choice,"append_incident") else "",choice.optBoolean("carry_details"))
                })
            }
        }
        if(page.optBoolean("choices_first"))choices()
        if(id=="collapse" && page.getString("id")=="cpr")
            content.add(label(getString(R.string.emergency_observation,state.observation.ifBlank { state.incident }),16f,true).apply { tag="emergency_current_observation" })
        content.add(label(text(page, "body"), 18f).apply { tag = "emergency_current_body" })
        if(!page.optBoolean("choices_first"))choices()
        page.optJSONArray("calls")?.rows()?.forEach { extra ->
            val recipient=extra.getString("contact")
            content.add(button(text(extra,"label"),"emergency_context_call_$recipient") {
                extra.optString("target").takeIf(String::isNotBlank)?.let { target ->
                    go(target,if(extra.has("incident"))text(extra,"incident") else "",
                        if(extra.has("append_incident"))text(extra,"append_incident") else "",extra.optBoolean("carry_details"))
                }
                largeSpeech(recipient)
            })
        }
        val contact = callId()
        if (contact != null) {
            content.add(label(getString(R.string.emergency_say_this), 14f, true))
            val callPage = page.getString("id") in listOf("call", "report", "consult", "rescue")
            speechView = label(speech(), 16f).apply {
                this.id = R.id.emergency_speech; setTextIsSelectable(true)
                if (!callPage) { maxLines=3;ellipsize=android.text.TextUtils.TruncateAt.END }
            }
            content.add(speechView!!)
            content.add(button(getString(R.string.emergency_edit_scene), "emergency_edit_scene") { showAddress() })
            val row = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
            if (callPage) row.addView(button(getString(R.string.emergency_copy_speech), "emergency_copy_speech") { copy(speech()) }, LinearLayout.LayoutParams(0,-2,1f))
            row.addView(button(getString(R.string.emergency_large_speech), "emergency_large_speech") { largeSpeech() }, LinearLayout.LayoutParams(0,-2,1f))
            content.add(row)
        } else content.add(button(getString(R.string.emergency_edit_scene)) { showAddress() })
        page.optJSONArray("resources")?.strings()?.forEach { map -> resourceButton(content, map) }
        content.add(button(getString(R.string.emergency_other_situation), "emergency_change_situation") { go("index") })
        // Source details remain available from the index; action pages carry only relevant aids.
        val call = requireView().findViewById<MaterialButton>(R.id.emergency_primary_call)
        call.visibility = if (contact == null) View.GONE else View.VISIBLE
        if (contact != null) {
            val who = catalog.contact(contact)
            call.text = getString(R.string.emergency_dial_named, text(who,"name"), who.getString("phone"))
            val urgent = contact in listOf("ambulance","fire","police")
            call.backgroundTintList = ColorStateList.valueOf(requireContext().getColor(if (urgent) R.color.bad else R.color.brand))
            call.setTextColor(requireContext().getColor(if (urgent) R.color.on_error else R.color.on_brand))
            call.setOnClickListener { dial(who.getString("phone")) }
        }
        val urgent=guide.optString("urgent")
        requireView().findViewById<MaterialButton>(R.id.emergency_urgent_again).apply {
            visibility=if(urgent.isNotBlank() && urgent!=contact)View.VISIBLE else View.GONE
            if(urgent.isNotBlank()) {
                val who=catalog.contact(urgent)
                this.text=getString(R.string.emergency_dial_named,text(who,"name"),who.getString("phone"))
                setOnClickListener { largeSpeech(urgent) }
            }
        }
        val next = requireView().findViewById<MaterialButton>(R.id.emergency_next)
        val target = page.optString("next")
        next.visibility = if (target.isBlank() && page.has("choices")) View.GONE else View.VISIBLE
        next.setText(if (target.isNotBlank()) R.string.emergency_next else R.string.emergency_other_situation)
        next.setOnClickListener { go(target.ifBlank { "index" }) }
    }

    private fun spokenPlace(): String {
        val clue=state.indoor.trim()
        if(state.place.isBlank() && clue.isNotBlank())return getString(R.string.emergency_building_unknown,clue)
        return listOf(state.place.trim(),clue).filter(String::isNotEmpty).joinToString("，")
    }
    private fun speech(contactOverride: String? = null): String {
        val id = guideId() ?: return ""
        val contact = contactOverride ?: callId() ?: return ""
        return catalog.speech(requireContext(), id, contact, spokenPlace(), state.details,state.incident)
    }
    private fun largeSpeech(contactOverride: String? = null) {
        if(speechDialog?.isShowing==true)return
        val contact=contactOverride ?: callId() ?: return
        state.speechContact=contact
        val savedScroll=state.speechScroll
        val area = LinearLayout(requireContext()).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),dp(12)) }
        area.add(label(speech(contact), 25f, true).apply { tag="emergency_large_report" })
        guideId()?.let { area.add(label(text(catalog.guide(it),"details_prompt"),15f)) }
        area.add(label(getString(R.string.emergency_call_return_note),14f))
        val scroll=ScrollView(requireContext()).apply { addView(area) }
        scroll.setOnScrollChangeListener { _,_,y,_,_->state.speechScroll=y }
        val who=catalog.contact(contact)
        val dialog=Dialog(requireContext())
        val panel=LinearLayout(requireContext()).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(12),dp(18),dp(12))
            setBackgroundColor(requireContext().getColor(R.color.background))
        }
        panel.add(label(getString(R.string.emergency_large_speech),22f,true))
        panel.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        panel.add(button(getString(R.string.emergency_dial_named,text(who,"name"),who.getString("phone"))) {
            dial(who.getString("phone"))
        }.apply {
            minHeight=dp(54)
            val urgent=contact in listOf("ambulance","fire","police")
            backgroundTintList=ColorStateList.valueOf(requireContext().getColor(if(urgent)R.color.bad else R.color.brand))
            setTextColor(requireContext().getColor(if(urgent)R.color.on_error else R.color.on_brand))
        })
        val actions=LinearLayout(requireContext()).apply { orientation=LinearLayout.HORIZONTAL }
        actions.addView(button(getString(R.string.emergency_return_reading)) { dialog.dismiss() },LinearLayout.LayoutParams(0,-2,1f))
        actions.addView(button(getString(R.string.emergency_copy_speech)) { copy(speech(contact)) },LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=dp(6) })
        panel.add(actions)
        dialog.setContentView(panel)
        speechDialog=dialog
        dialog.setOnDismissListener { state.speechContact="";state.speechScroll=0;speechDialog=null }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(requireContext().getColor(R.color.background)))
            decorView.setPadding(0,0,0,0)
            setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT,android.view.WindowManager.LayoutParams.MATCH_PARENT)
        }
        scroll.post { scroll.scrollTo(0,savedScroll) }
    }

    private fun showAddress() {
        if (editor?.isShowing == true) return
        state.editorOpen = true
        val dialog = BottomSheetDialog(requireContext()); editor = dialog
        val panel = LinearLayout(requireContext()).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(12),dp(18),dp(20)) }
        panel.add(label(getString(R.string.emergency_location_title),22f,true))
        editorStatus = label("",14f).apply { id=R.id.emergency_location_status }; panel.add(editorStatus!!)
        suggestionButton = button(getString(R.string.emergency_use_suggestion),"emergency_use_suggestion") {
            if (state.suggestion.isNotBlank() && currentFix()?.let(::pointKey)==state.suggestionPoint) {
                bindingAddress=true; addressView?.setText(state.suggestion); bindingAddress=false
                state.place=state.suggestion; state.acceptedPoint=state.suggestionPoint; renderLocation()
            }
        };panel.add(suggestionButton!!)
        addressView=EditText(requireContext()).apply {
            id=R.id.emergency_place;hint=getString(R.string.emergency_place_hint);setText(state.place)
            minHeight=dp(48);textSize=16f;setTextColor(requireContext().getColor(R.color.ink))
            setHintTextColor(requireContext().getColor(R.color.ink_muted));importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            doAfterTextChanged { state.place=it?.toString().orEmpty();if(!bindingAddress)state.acceptedPoint="";updateSpeech() }
        };panel.add(addressView!!)
        panel.add(button(getString(R.string.emergency_on_campus)) {
            val campus=getString(R.string.emergency_campus_address)
            val existing=state.place.trim()
            addressView?.setText(if(existing.contains(campus))existing else listOf(campus,existing).filter(String::isNotBlank).joinToString("，"))
            addressView?.requestFocus()
        })
        fun field(id: Int, hint: Int, value: String, update:(String)->Unit) = EditText(requireContext()).apply {
            this.id=id;setHint(hint);setText(value);minHeight=dp(48);textSize=16f
            setTextColor(requireContext().getColor(R.color.ink));setHintTextColor(requireContext().getColor(R.color.ink_muted))
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO;doAfterTextChanged { update(it?.toString().orEmpty());updateSpeech() }
        }
        panel.add(field(R.id.emergency_indoor,R.string.emergency_indoor_hint,state.indoor) { state.indoor=it })
        panel.add(field(R.id.emergency_details,R.string.emergency_details_hint,state.details) { state.details=it })
        panel.add(button(getString(R.string.emergency_copy_address),"emergency_copy_address") { readableAddress()?.let(::copy) })
        panel.add(button(getString(R.string.emergency_share_helper),"emergency_share_helper") { shareHelper() })
        panel.add(button(getString(R.string.emergency_open_map),"emergency_open_map") { openMap() })
        panel.add(button(getString(R.string.emergency_retry_location),"emergency_locate") {
            when {
                !LocationProbe.enabled(requireContext()) -> open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                needsPermissionSettings() -> open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${requireContext().packageName}")))
                else -> { state.permissionRequested=false; locate(force=true) }
            }
        })
        panel.add(button(getString(R.string.emergency_return_reading)) { dialog.dismiss() })
        dialog.setContentView(ScrollView(requireContext()).apply { addView(panel) })
        dialog.setOnDismissListener {
            if (activity?.isChangingConfigurations != true) state.editorOpen=false
            editor=null;editorStatus=null;suggestionButton=null;addressView=null;updateSpeech()
        }
        dialog.show();renderLocation()
    }

    private fun updateSpeech() { if (isAdded) speechView?.text=speech() }
    private fun readableAddress(): String? {
        val value=spokenPlace()
        if(value.isNotBlank())return value
        addressView?.apply { error=getString(R.string.emergency_enter_place);requestFocus() }
        return null
    }
    private fun usablePoint(): Location? = currentFix()?.takeIf { state.acceptedPoint.isNotBlank() && state.acceptedPoint==pointKey(it) }
    private fun shareHelper() {
        val place=readableAddress() ?: return
        val fix=usablePoint()
        val link=if(state.place.isNotBlank() || fix!=null)EmergencyActions.browserMap(state.place,fix?.latitude,fix?.longitude).data.toString() else ""
        val incident=state.incident
        val value=listOf(place,incident,state.details.trim(),if(link.isBlank())"" else getString(if(fix==null)R.string.emergency_map_search_label else R.string.emergency_map_pin_label),link).filter(String::isNotBlank).joinToString("\n")
        open(Intent.createChooser(EmergencyActions.share(value),getString(R.string.emergency_share_helper)))
    }
    private fun openMap() {
        val fix=if(state.place.isBlank())currentFix() else usablePoint()
        if(fix==null && state.place.isBlank()) {
            addressView?.apply { error=getString(R.string.emergency_map_needs_place);requestFocus() };return
        }
        // Explicit WGS84 on a map supporting this coordinate system; manual corrections use search.
        open(EmergencyActions.browserMap(state.place,fix?.latitude,fix?.longitude))
    }

    private fun pointKey(fix: Location) = "${fix.latitude},${fix.longitude},${fix.elapsedRealtimeNanos}"
    private fun currentFix() = state.location.value?.takeIf {
        LocationProbe.enabled(requireContext()) && LocationProbe.granted(requireContext()) && LocationProbe.fresh(it) &&
            it.latitude.isFinite() && it.longitude.isFinite() && it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0
    }
    private fun geocode(fix: Location) {
        val key=pointKey(fix)
        if (state.geocodingPoint==key || state.suggestionPoint==key || !Geocoder.isPresent())return
        state.geocodingPoint=key
        val context=requireContext().applicationContext;val locale=resources.configuration.locales[0]
        requireActivity().lifecycleScope.launch {
            val address=withContext(Dispatchers.IO) { withTimeoutOrNull(8_000) {
                runCatching { @Suppress("DEPRECATION") Geocoder(context,locale).getFromLocation(fix.latitude,fix.longitude,1)?.firstOrNull()?.getAddressLine(0) }.getOrNull()
            } }
            if (state.location.value?.let(::pointKey)==key && !address.isNullOrBlank()) {
                state.suggestion=address;state.suggestionPoint=key
            }
            state.geocodingPoint=""
            if(isAdded)renderLocation()
        }
    }
    private fun locate(allowPermission: Boolean=true,force:Boolean=false) {
        val context=requireContext().applicationContext
        if(!LocationProbe.enabled(context)) { state.location.value=null;state.status.value=R.string.emergency_location_off;return }
        if(!LocationProbe.granted(context)) {
            state.location.value=null;state.status.value=R.string.emergency_location_denied
            if(allowPermission && !state.permissionRequested) { state.permissionRequested=true;permission.launch(LocationProbe.permissions) }
            return
        }
        if(state.locating || !force && currentFix()!=null)return
        state.locating=true;state.status.value=R.string.emergency_locating
        requireActivity().lifecycleScope.launch {
            try { state.location.value=LocationProbe.current(context);state.status.value=if(state.location.value==null)R.string.emergency_location_missing else R.string.emergency_location_ready }
            finally { state.locating=false }
        }
    }
    private fun needsPermissionSettings() = !LocationProbe.granted(requireContext()) && state.permissionRequested &&
        !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION)
    private fun renderLocation() {
        if(!isAdded || !::state.isInitialized)return
        val fix=currentFix()
        val suggestion=state.suggestion.takeIf { fix?.let(::pointKey)==state.suggestionPoint }
        val status=when {
            !suggestion.isNullOrBlank() -> getString(R.string.emergency_suggested_address,suggestion)
            fix!=null -> getString(R.string.emergency_fix_without_address)
            else -> getString(state.status.value ?: R.string.emergency_location_missing)
        }
        editorStatus?.text=status+if(fix?.hasAccuracy()==true)"\n"+getString(R.string.emergency_location_accuracy,fix.accuracy.toInt()) else ""
        suggestionButton?.visibility=if(suggestion.isNullOrBlank())View.GONE else View.VISIBLE
        updateSpeech()
    }

    private fun directCalls() {
        if(callsDialog?.isShowing==true)return
        state.callsOpen=true
        val ids=listOf("ambulance","fire","police","campus_dispatch","security","campus_service","campus_medical")
        val panel=LinearLayout(requireContext()).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(16),0,dp(16),0) }
        ids.forEach { id -> val who=catalog.contact(id)
            panel.add(button("${text(who,"name")}  ${who.getString("phone")}") { dial(who.getString("phone")) })
        }
        callsDialog=AlertDialog.Builder(requireContext()).setTitle(R.string.emergency_direct_calls)
            .setView(ScrollView(requireContext()).apply { addView(panel) }).setNegativeButton(android.R.string.cancel,null).create().apply {
                setOnDismissListener { state.callsOpen=false;callsDialog=null };show()
            }
    }
    private fun resourceButton(content: LinearLayout,id:String) {
        val item=catalog.resource(id)
        content.add(button(text(item,"title"),"emergency_resource_$id") {
            rememberScroll()
            parentFragmentManager.beginTransaction().replace(R.id.service_container,EmergencyMapFragment().apply { arguments=Bundle().apply { putString("map",id) } })
                .addToBackStack("emergency/map/$id").commit()
        })
    }
    private fun sources(content:LinearLayout) {
        content.add(label(getString(R.string.emergency_sources),24f,true))
        content.add(label(getString(R.string.emergency_source_details,catalog.data.getString("checked_on")),14f))
        listOf("aed","first_aid").forEach { resourceButton(content,it) }
        catalog.sources.forEach { item ->
            content.add(button(item.getString("title")+item.optString("updated").let { if(it.isBlank())"" else " · $it" }) { open(Intent(Intent.ACTION_VIEW,Uri.parse(item.getString("url")))) })
        }
        content.add(button(getString(R.string.emergency_previous)) { requireActivity().onBackPressedDispatcher.onBackPressed() })
    }
    private fun dial(phone:String) {
        rememberScroll()
        if(!open(EmergencyActions.dial(phone),true))AlertDialog.Builder(requireContext()).setTitle(R.string.emergency_no_dialer)
            .setMessage(phone).setPositiveButton(R.string.emergency_copy_number) { _,_->copy(phone) }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun copy(value:String) {
        requireContext().getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.service_emergency),value))
        Toast.makeText(requireContext(),R.string.emergency_copied,Toast.LENGTH_SHORT).show()
    }
    private fun open(intent:Intent,quiet:Boolean=false):Boolean = try { startActivity(intent);true }
        catch (_:ActivityNotFoundException) { if(!quiet)Toast.makeText(requireContext(),R.string.emergency_no_handler,Toast.LENGTH_SHORT).show();false }
        catch (_:SecurityException) { if(!quiet)Toast.makeText(requireContext(),R.string.emergency_no_handler,Toast.LENGTH_SHORT).show();false }
}
