package edu.sustech.mobile.ui.emergency

import android.Manifest
import android.app.Dialog
import android.content.*
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.KeyEvent
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.*
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import edu.sustech.mobile.R
import edu.sustech.mobile.emergency.*
import edu.sustech.mobile.transit.LocationProbe
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Short native action cards, and a separate tap-only incident-location picker. */
class EmergencyFragment : Fragment(R.layout.fragment_emergency_reader) {
    private lateinit var catalog:EmergencyCatalog
    private lateinit var places:EmergencyPlaces
    private lateinit var state:EmergencyLocationState
    private var picker:ComponentDialog?=null
    private var pickerContent:LinearLayout?=null
    private var talk:Dialog?=null
    private var calls:AlertDialog?=null
    private var shownVisit=""
    private val permission=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if(isAdded)locate(false) }
    private val chinese get()=resources.configuration.locales[0].language=="zh"
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun tr(row:JSONObject,key:String)=EmergencyCatalog.text(requireContext(),row,key)
    private fun column()=LinearLayout(requireContext()).apply { orientation=LinearLayout.VERTICAL }
    private fun label(value:String,size:Float=19f,bold:Boolean=false)=TextView(requireContext()).apply {
        text=value;textSize=size;setTextColor(requireContext().getColor(R.color.ink));background=null
        setPadding(0,dp(7),0,dp(7));setLineSpacing(dp(3).toFloat(),1f)
        if(bold)setTypeface(typeface,Typeface.BOLD)
    }
    private fun button(value:String,tagValue:String="",action:()->Unit)=MaterialButton(requireContext()).apply {
        text=value;tag=tagValue;isAllCaps=false;minHeight=dp(52);textSize=17f;insetTop=dp(3);insetBottom=dp(3)
        setPadding(dp(12),dp(10),dp(12),dp(10))
        backgroundTintList=ColorStateList.valueOf(requireContext().getColor(R.color.surface))
        setTextColor(requireContext().getColor(R.color.ink));strokeWidth=dp(1)
        strokeColor=ColorStateList.valueOf(requireContext().getColor(R.color.divider));setOnClickListener { action() }
    }
    private fun LinearLayout.add(child:View)=addView(child,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(6) })
    private fun callButton(contact:String,tagValue:String="")=button(getString(R.string.emergency_call_short,catalog.contact(contact).getString("phone")),tagValue){
        state.selectedContact=contact;dial(catalog.contact(contact).getString("phone"))
    }.apply{
        backgroundTintList=ColorStateList.valueOf(requireContext().getColor(R.color.bad))
        setTextColor(requireContext().getColor(R.color.on_error))
    }
    private fun LinearLayout.grid(items:List<Pair<String,()->Unit>>,cols:Int=2) {
        items.chunked(cols).forEach { cells ->
            val row=LinearLayout(requireContext())
            cells.forEachIndexed { i,(name,action) ->row.addView(button(name,action=action),LinearLayout.LayoutParams(0,-2,1f).apply { if(i>0)marginStart=dp(6) }) }
            repeat(cols-cells.size){row.addView(View(requireContext()),LinearLayout.LayoutParams(0,1,1f))};add(row)
        }
    }
    private fun guideId()=state.route.takeIf { '#' in it }?.substringBefore('#')
    private fun page()=guideId()?.let { catalog.page(state.route) }
    private fun callId()=page()?.optString("call")?.takeIf(String::isNotBlank)
        ?:guideId()?.let { catalog.guide(it).optString("urgent").takeIf(String::isNotBlank) }
    private fun rememberScroll() { if(view!=null && shownVisit==state.visit)state.scrollPosition=requireView().findViewById<ScrollView>(R.id.emergency_scroll).scrollY }
    override fun onViewCreated(view:View,savedInstanceState:Bundle?) {
        catalog=EmergencyCatalog.load(requireContext());places=EmergencyPlaces(requireContext())
        state=ViewModelProvider(requireActivity())[EmergencyLocationState::class.java];view.keepScreenOn=true
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner,object:OnBackPressedCallback(true){
            override fun handleOnBackPressed(){rememberScroll();if(state.back())render() else {isEnabled=false;requireActivity().onBackPressedDispatcher.onBackPressed()}}
        })
        requireActivity().findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        view.findViewById<View>(R.id.emergency_previous).setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        state.location.observe(viewLifecycleOwner){if(picker?.isShowing==true && state.pickerRoute=="nearby")renderPicker()}
        render();locate()
        viewLifecycleOwner.lifecycleScope.launch {viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED){while(true){delay(30_000);locate(false)}}}
        if(state.editorOpen)view.post { showAddress() } else if(state.speechContact.isNotBlank())view.post { largeSpeech(state.speechContact) }
    }
    override fun onResume(){super.onResume();if(::state.isInitialized)locate(false)}
    override fun onDestroyView(){
        rememberScroll();picker?.setOnDismissListener(null);picker?.dismiss();picker=null;pickerContent=null
        talk?.setOnDismissListener(null);talk?.dismiss();talk=null;calls?.dismiss();calls=null
        super.onDestroyView()
    }
    private fun go(target:String,decision:JSONObject?=null) {
        rememberScroll();val id=target.substringBefore('#');val same=id==guideId()
        val appended=decision?.takeIf{it.has("append_incident")}?.let{tr(it,"append_incident")}.orEmpty()
        val details=if(same || appended.isNotBlank() || decision?.optBoolean("carry_details")==true)state.details else ""
        var event="";var observed="";var report=""
        if('#' in target){
            val p=catalog.page(target);val base=tr(catalog.guide(id),"incident");val prior=state.event.ifBlank{state.incident}
            fun join(a:String,b:String)=listOf(a,b).filter(String::isNotBlank).joinToString("; ")
            event=if(same || appended.isNotBlank() || id=="collapse" && guideId()!=null)prior else base
            if(appended.isNotBlank() && id!="collapse" && !same)event=join(prior,appended)
            observed=decision?.takeIf{it.has("incident")}?.let{tr(it,"incident")}
                ?:p.takeIf{it.has("incident")}?.let{tr(it,"incident")}.orEmpty()
            report=when{observed.isNotBlank()->if(id=="collapse" && event!=base)join(event,observed) else observed
                appended.isNotBlank()->if(id=="collapse")join(event,appended) else event
                same->state.incident;else->event}
            observed=observed.ifBlank{appended.ifBlank{if(same)state.observation else event}}
        }
        state.navigate(target,report,details,event,observed);render()
    }
    private fun render(){
        val content=requireView().findViewById<LinearLayout>(R.id.emergency_content);content.removeAllViews();shownVisit=state.visit
        val footer=requireView().findViewById<View>(R.id.emergency_footer);footer.visibility=if(guideId()!=null)View.VISIBLE else View.GONE
        when{state.route=="index"->index(content);state.route=="categories"->categories(content);state.route.startsWith("group:")->group(content);state.route=="sources"->sources(content);else->instruction(content)}
        val visit=state.visit;requireView().findViewById<ScrollView>(R.id.emergency_scroll).post {
            if(isAdded && view!=null && state.visit==visit)requireView().findViewById<ScrollView>(R.id.emergency_scroll).scrollTo(0,state.scrollPosition)
        }
    }
    private fun index(content:LinearLayout){
        content.add(label(getString(R.string.emergency_choose_situation),25f,true))
        catalog.data.getJSONArray("quick_starts").strings().forEach { id->content.add(button(tr(catalog.guide(id),"title"),"emergency_quick_$id"){go(catalog.start(id))}) }
        content.add(button(getString(R.string.emergency_other_situation),"emergency_categories"){go("categories")})
        content.add(button(getString(R.string.emergency_direct_calls),"emergency_direct_calls"){directCalls()})
        content.add(button(getString(R.string.emergency_sources),"emergency_sources"){go("sources")})
    }
    private fun categories(content:LinearLayout){
        catalog.categories.forEach{c->content.add(button(tr(c,"title"),"emergency_category_${c.getString("id")}"){go("group:${c.getString("id")}:0")})}
        content.add(button(getString(R.string.emergency_previous)){requireActivity().onBackPressedDispatcher.onBackPressed()})
    }
    private fun group(content:LinearLayout){
        val parts=state.route.split(':');val id=parts[1];val n=parts.getOrNull(2)?.toIntOrNull()?:0
        content.add(label(tr(catalog.categories.first{it.getString("id")==id},"title"),25f,true))
        val rows=catalog.situations.filter{it.getString("category")==id || id in (it.optJSONArray("also_in")?.strings()?:emptyList())}
        rows.drop(n*6).take(6).forEach { g->content.add(button(tr(g,"title"),"emergency_case_${g.getString("id")}"){go(catalog.start(g.getString("id")))}) }
        if((n+1)*6<rows.size)content.add(button(getString(R.string.emergency_more)){go("group:$id:${n+1}")})
        content.add(button(getString(R.string.emergency_previous)){requireActivity().onBackPressedDispatcher.onBackPressed()})
    }
    private fun instruction(content:LinearLayout){
        val g=guideId()!!;val p=page()!!
        content.add(label(getString(R.string.emergency_step_number,state.history.takeLastWhile{it.startsWith("$g#")}.size),13f))
        content.add(label(tr(p,"title"),27f,true).apply{id=R.id.emergency_guide_title})
        fun choices(){p.optJSONArray("choices")?.rows()?.forEach { c->content.add(button(tr(c,"label"),"emergency_choice_${c.getString("target")}"){go(c.getString("target"),c)}) }}
        if(p.optBoolean("choices_first"))choices()
        if(tr(p,"body").isNotBlank())content.add(label(tr(p,"body"),21f).apply{tag="emergency_current_body"})
        if(!p.optBoolean("choices_first"))choices()
        p.optJSONArray("calls")?.rows()?.forEach { c->val contact=c.getString("contact")
            content.add(button(tr(c,"label"),"emergency_context_call_$contact"){
                if(c.optBoolean("delegated"))helperContact(c,contact) else {
                    c.optString("target").takeIf(String::isNotBlank)?.let{go(it,c)}
                    state.selectedContact=contact;render();dial(catalog.contact(contact).getString("phone"))
                }
            })
        }
        if(p.optBoolean("driver_message"))content.add(button(getString(R.string.emergency_show_driver),"emergency_show_driver"){driverMessage()})
        p.optJSONArray("resources")?.strings()?.forEach { resourceButton(content,it) }
        val contact=callId()
        requireView().findViewById<MaterialButton>(R.id.emergency_primary_call).apply {
            visibility=if(contact==null)View.GONE else View.VISIBLE
            if(contact!=null){val c=catalog.contact(contact);text=getString(R.string.emergency_call_short,c.getString("phone"));setOnClickListener{state.selectedContact=contact;dial(c.getString("phone"))}}
        }
        requireView().findViewById<MaterialButton>(R.id.emergency_talk).apply {
            visibility=if(contact==null && state.selectedContact.isBlank())View.GONE else View.VISIBLE;setOnClickListener{largeSpeech()}
        }
        val next=p.optString("next")
        requireView().findViewById<MaterialButton>(R.id.emergency_next).apply {
            visibility=if(next.isBlank())View.GONE else View.VISIBLE;setOnClickListener{go(next)}
        }
        requireView().findViewById<View>(R.id.emergency_urgent_again).visibility=View.GONE
    }
    private fun spokenPlace():String=if(state.place.isBlank())"" else listOf(getString(R.string.emergency_campus_short),state.place,state.floor,state.entrance).filter(String::isNotBlank).joinToString(if(chinese)"，" else ", ")
    private fun speech(contact:String):String {
        val guide=catalog.data.getJSONObject("call_guides").getJSONObject(contact)
        return listOf(
            spokenPlace().takeIf{it.isNotBlank()}?.let{getString(R.string.emergency_call_location)+"\n"+it},
            getString(R.string.emergency_call_incident)+"\n"+state.incident,
            getString(R.string.emergency_call_others)+"\n"+tr(guide,if(contact=="fire" && guideId()=="drowning")"rescue_fields" else "fields")
        ).filterNotNull().joinToString("\n\n")
    }
    private fun fullDialog(title:String):Pair<Dialog,LinearLayout>{
        val dialog=Dialog(requireContext());val panel=column().apply{setPadding(dp(18),dp(12),dp(18),dp(12));keepScreenOn=true;setBackgroundColor(requireContext().getColor(R.color.background))}
        panel.add(label(title,23f,true));dialog.setContentView(panel);return dialog to panel
    }
    private fun showFull(dialog:Dialog){dialog.show();dialog.window?.apply{
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(requireContext().getColor(R.color.background)));decorView.setPadding(0,0,0,0)
        setLayout(-1,-1)
    }}
    private fun largeSpeech(contactOverride:String?=null){
        if(talk?.isShowing==true)return
        val contact=contactOverride?:state.selectedContact.takeIf(String::isNotBlank)?:callId()?:return;state.speechContact=contact
        val (dialog,panel)=fullDialog(getString(R.string.emergency_large_speech));talk=dialog
        panel.add(button(getString(if(state.place.isBlank())R.string.emergency_pick_place else R.string.emergency_change_place),"emergency_edit_scene"){
            dialog.setOnDismissListener(null);dialog.dismiss();talk=null;showAddress()
        })
        if(state.place.isNotBlank())panel.grid(listOf(
            getString(R.string.emergency_change_floor) to {dialog.setOnDismissListener(null);dialog.dismiss();talk=null;showAddress("floor:0")},
            getString(R.string.emergency_change_entrance) to {dialog.setOnDismissListener(null);dialog.dismiss();talk=null;showAddress("entrance:0")}
        ))
        val report=label(speech(contact),24f,true).apply{tag="emergency_large_report";id=R.id.emergency_speech}
        val reading=ScrollView(requireContext()).apply{addView(report)}
        val saved=state.speechScroll;reading.setOnScrollChangeListener{_,_,y,_,_->state.speechScroll=y}
        panel.addView(reading,LinearLayout.LayoutParams(-1,0,1f))
        panel.add(button(getString(R.string.emergency_call_guide_source),"emergency_call_guide_source"){
            open(Intent(Intent.ACTION_VIEW,Uri.parse(catalog.data.getJSONObject("call_guides").getJSONObject(contact).getString("url"))))
        })
        panel.add(callButton(contact,"emergency_script_call"))
        val actions=column();actions.grid(listOf(getString(R.string.emergency_return_reading) to {dialog.dismiss()},getString(R.string.emergency_share_helper) to {shareHelper()}))
        panel.add(actions);dialog.setOnDismissListener{state.speechContact="";state.speechScroll=0;talk=null}
        showFull(dialog);reading.post{reading.scrollTo(0,saved)}
    }
    private fun showAddress(startRoute:String?=null){
        if(picker?.isShowing==true)return
        if(!state.editorOpen){state.pickerRoute="nearby";state.pickerHistory=arrayListOf()}
        if(startRoute!=null)state.pickerRoute=startRoute
        state.editorOpen=true
        val dialog=ComponentDialog(requireContext());picker=dialog
        val outer=column().apply{setPadding(dp(18),dp(10),dp(18),dp(12));setBackgroundColor(requireContext().getColor(R.color.background));keepScreenOn=true}
        val scroll=ScrollView(requireContext());pickerContent=column();scroll.addView(pickerContent)
        outer.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        outer.add(button(getString(R.string.emergency_use_place),"emergency_use_place"){dialog.dismiss()})
        val contact=state.speechContact.ifBlank{callId().orEmpty()}
        if(contact.isNotBlank())outer.add(callButton(contact))
        outer.add(button(getString(R.string.emergency_previous),"emergency_picker_back"){pickerBack()})
        dialog.setContentView(outer)
        dialog.onBackPressedDispatcher.addCallback(object:OnBackPressedCallback(true){override fun handleOnBackPressed(){pickerBack()}})
        dialog.setOnDismissListener{state.editorOpen=false;picker=null;pickerContent=null;if(state.speechContact.isNotBlank() && isAdded)view?.post{
            largeSpeech(state.speechContact)
            if(state.shareAfterPlace && state.place.isNotBlank()){state.shareAfterPlace=false;shareHelper()} else state.shareAfterPlace=false
        }}
        showFull(dialog);renderPicker()
    }
    private fun pickRoute(route:String){state.pickerHistory=ArrayList(state.pickerHistory+state.pickerRoute);state.pickerRoute=route;renderPicker()}
    private fun pickerBack(){if(state.pickerHistory.isEmpty())picker?.dismiss() else {state.pickerRoute=state.pickerHistory.last();state.pickerHistory=ArrayList(state.pickerHistory.dropLast(1));renderPicker()}}
    private fun choosePlace(p:EmergencyPlaces.Place){
        if(state.placeId!=p.id){state.floor="";state.entrance=""}
        state.placeId=p.id;state.place=p.name(chinese);picker?.dismiss()
    }
    private fun renderPicker(){
        val content=pickerContent?:return;content.removeAllViews()
        content.add(label(getString(R.string.emergency_incident_place),25f,true))
        if(state.place.isNotBlank())content.add(label(spokenPlace(),17f,true).apply{tag="emergency_selected_place"})
        val route=state.pickerRoute
        picker?.findViewById<View>(android.R.id.content)?.findViewWithTag<View>("emergency_use_place")?.visibility=
            if(route=="nearby" && state.place.isNotBlank())View.VISIBLE else View.GONE
        when{
            route=="nearby"->{
                val nearby=places.nearby(currentFix()).take(3)
                if(nearby.isNotEmpty()){
                    content.add(label(getString(R.string.emergency_nearby_places),16f))
                    nearby.forEach{p->val metres=p.metres(currentFix()!!.latitude,currentFix()!!.longitude)
                        content.add(button("${p.name(chinese)}  ${metres}m","emergency_place_${p.id}"){choosePlace(p)})}
                }
                content.add(button(getString(R.string.emergency_other_places),"emergency_place_groups"){pickRoute("groups:0")})
                if(nearby.isEmpty()){
                content.add(button(getString(R.string.emergency_campus_outdoors),"emergency_place_outdoors"){
                    state.place=getString(R.string.emergency_outdoors);state.placeId="outdoors";state.floor="";state.entrance="";picker?.dismiss()
                })
                }
                if(currentFix()!=null)content.add(button(getString(R.string.emergency_share_phone_point),"emergency_share_point"){sharePhonePoint()})
                if(nearby.isEmpty()){
                content.add(button(getString(R.string.emergency_retry_location),"emergency_locate"){
                    if(!LocationProbe.enabled(requireContext()))open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    else if(!LocationProbe.granted(requireContext()) && state.permissionRequested && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION))
                        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${requireContext().packageName}")))
                    else {state.permissionRequested=false;locate(true,true)}
                })
                }
            }
            route.startsWith("groups:")->{
                val groups=listOf("dorm" to R.string.emergency_group_dorm,"lychee" to R.string.emergency_group_lychee,"hui" to R.string.emergency_group_hui,"joy" to R.string.emergency_group_joy,"study" to R.string.emergency_group_study,"gates" to R.string.emergency_group_gates,"housing" to R.string.emergency_group_housing)
                val n=route.substringAfter(':').toInt()
                groups.drop(n*5).take(5).forEach{(id,title)->content.add(button(getString(title),"emergency_place_group_$id"){
                    pickRoute(if(places.group(id).size>10 && id=="dorm")"ranges:$id" else "places:$id:0")
                })}
                if((n+1)*5<groups.size)content.add(button(getString(R.string.emergency_more)){pickRoute("groups:${n+1}")})
            }
            route.startsWith("ranges:")->{
                val group=route.substringAfter(':');val rows=places.group(group)
                rows.chunked(6).forEachIndexed { n,chunk->
                    val first=Regex("\\d+").find(chunk.first().zh)?.value.orEmpty()
                    val last=Regex("\\d+").find(chunk.last().zh)?.value.orEmpty()
                    content.add(button(if(chinese)"${first}—${last}栋" else "Blocks $first–$last"){pickRoute("range:$group:$n")})
                }
            }
            route.startsWith("range:")->{
                val bits=route.split(':');places.group(bits[1]).drop(bits[2].toInt()*6).take(6).forEach{p->
                    content.add(button(p.name(chinese),"emergency_place_${p.id}"){choosePlace(p)})
                }
            }
            route.startsWith("places:")->{
                val bits=route.split(':');val group=bits[1];val page=bits[2].toInt();val rows=places.group(group)
                rows.drop(page*5).take(5).forEach{p->content.add(button(p.name(chinese),"emergency_place_${p.id}"){choosePlace(p)})}
                if((page+1)*5<rows.size)content.add(button(getString(R.string.emergency_more),"emergency_more_places"){pickRoute("places:$group:${page+1}")})
            }
            route.startsWith("floor:")->{
                content.add(label(getString(R.string.emergency_which_floor),22f,true));val n=route.substringAfter(':').toInt()
                content.grid((n*5+1..n*5+5).map{f->getString(R.string.emergency_floor,f) to {state.floor=getString(R.string.emergency_floor,f);picker?.dismiss()}},3)
                content.add(button(getString(R.string.emergency_more_floors)){pickRoute("floor:${n+1}")})
            }
            route.startsWith("entrance:")->{
                content.add(label(getString(R.string.emergency_choose_landmark),22f,true))
                val all=listOf(R.string.emergency_entrance_main,R.string.emergency_entrance_east,R.string.emergency_entrance_west,R.string.emergency_entrance_south,R.string.emergency_entrance_north,R.string.emergency_lift,R.string.emergency_stairs,R.string.emergency_corridor)
                val n=route.substringAfter(':').toInt()
                content.grid(all.drop(n*5).take(5).map { id->getString(id) to {state.entrance=getString(id);picker?.dismiss()} })
                if((n+1)*5<all.size)content.add(button(getString(R.string.emergency_more)){pickRoute("entrance:${n+1}")})
            }
        }
    }
    private fun shareHelper(){
        val p=places.find(state.placeId);val fix=currentFix()
        if(state.place.isBlank() && fix==null){
            state.shareAfterPlace=true;talk?.setOnDismissListener(null);talk?.dismiss();talk=null;showAddress();return
        }
        val description=spokenPlace().ifBlank{getString(R.string.emergency_phone_point)}
        val location=if(p!=null)EmergencyActions.browserMap(getString(R.string.emergency_campus_address)+state.place,null,null)
            else EmergencyActions.browserMap(description,fix?.latitude,fix?.longitude)
        open(Intent.createChooser(EmergencyActions.share(listOf(description,state.incident,location.data.toString()).filter(String::isNotBlank).joinToString("\n")),getString(R.string.emergency_share_helper)))
    }
    private fun sharePhonePoint(){
        val fix=currentFix();if(fix==null){Toast.makeText(requireContext(),R.string.emergency_locating,Toast.LENGTH_SHORT).show();locate(true,true);return}
        val link=EmergencyActions.browserMap(getString(R.string.emergency_phone_point),fix.latitude,fix.longitude).data.toString()
        open(Intent.createChooser(EmergencyActions.share(getString(R.string.emergency_phone_point)+"\n"+link),getString(R.string.emergency_share_helper)))
    }
    private fun driverMessage(){
        val(dialog,panel)=fullDialog(getString(R.string.emergency_show_driver));panel.addView(label(getString(R.string.emergency_driver_message),29f,true),LinearLayout.LayoutParams(-1,0,1f))
        panel.add(button(getString(R.string.emergency_return_reading)){dialog.dismiss()});showFull(dialog)
    }
    private fun helperContact(action:JSONObject,contact:String){
        val(dialog,panel)=fullDialog(tr(action,"label"));val c=catalog.contact(contact)
        panel.addView(label(tr(c,"name")+"\n"+c.getString("phone"),32f,true),LinearLayout.LayoutParams(-1,0,1f))
        panel.add(button(getString(R.string.emergency_return_reading)){dialog.dismiss()});showFull(dialog)
    }
    private fun currentFix()=state.location.value?.takeIf{LocationProbe.granted(requireContext()) && LocationProbe.enabled(requireContext()) && LocationProbe.fresh(it) && it.latitude.isFinite() && it.longitude.isFinite()}
    private fun locate(allowPermission:Boolean=true,force:Boolean=false){
        val context=requireContext().applicationContext
        if(!LocationProbe.enabled(context)){state.location.value=null;state.status.value=R.string.emergency_location_off;return}
        if(!LocationProbe.granted(context)){state.location.value=null;state.status.value=R.string.emergency_location_denied
            if(allowPermission && !state.permissionRequested){state.permissionRequested=true;permission.launch(LocationProbe.permissions)};return}
        if(state.locating || !force && currentFix()!=null)return
        state.locating=true;state.status.value=R.string.emergency_locating
        requireActivity().lifecycleScope.launch{try{state.location.value=LocationProbe.current(context);state.status.value=if(state.location.value==null)R.string.emergency_location_missing else R.string.emergency_location_ready}finally{state.locating=false}}
    }
    private fun directCalls(){
        val panel=column();catalog.contacts.forEach{c->panel.add(button("${tr(c,"name")}  ${c.getString("phone")}"){dial(c.getString("phone"))})}
        calls=AlertDialog.Builder(requireContext()).setTitle(R.string.emergency_direct_calls).setView(ScrollView(requireContext()).apply{addView(panel)}).setNegativeButton(android.R.string.cancel,null).create().apply{show()}
    }
    private fun resourceButton(content:LinearLayout,id:String){val r=catalog.resource(id)
        content.add(button(tr(r,"title"),"emergency_resource_$id"){
            rememberScroll();parentFragmentManager.beginTransaction().replace(R.id.service_container,EmergencyMapFragment().apply{arguments=Bundle().apply{putString("map",id)}}).addToBackStack("emergency/map/$id").commit()
        })
    }
    private fun sources(content:LinearLayout){
        content.add(label(getString(R.string.emergency_sources),24f,true));content.add(label(getString(R.string.emergency_source_details,catalog.data.getString("checked_on")),15f))
        listOf("aed","first_aid").forEach{resourceButton(content,it)}
        catalog.sources.forEach{r->content.add(button(r.getString("title")){open(Intent(Intent.ACTION_VIEW,Uri.parse(r.getString("url"))))})}
        content.add(button(getString(R.string.emergency_previous)){requireActivity().onBackPressedDispatcher.onBackPressed()})
    }
    private fun dial(phone:String){rememberScroll();if(!open(EmergencyActions.dial(phone),true))AlertDialog.Builder(requireContext()).setTitle(R.string.emergency_no_dialer).setMessage(phone).setPositiveButton(android.R.string.ok,null).show()}
    private fun open(intent:Intent,quiet:Boolean=false):Boolean=try{startActivity(intent);true}catch(_:ActivityNotFoundException){if(!quiet)Toast.makeText(requireContext(),R.string.emergency_no_handler,Toast.LENGTH_SHORT).show();false}catch(_:SecurityException){false}
}
