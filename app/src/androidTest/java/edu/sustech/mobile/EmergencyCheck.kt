package edu.sustech.mobile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.location.Location
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import edu.sustech.mobile.emergency.*
import edu.sustech.mobile.service.Services
import edu.sustech.mobile.ui.ServiceActivity

/** Real representative emergency journeys; external actions intercepted, never connected/sent. */
class EmergencyCheck(private val instrument:Instrumentation){
    private fun ui(block:()->Unit){var fail:Throwable?=null;instrument.runOnMainSync{try{block()}catch(t:Throwable){fail=t}};fail?.let{throw it}}
    private fun await(test:()->Boolean){repeat(170){var ok=false;ui{ok=test()};if(ok)return;SystemClock.sleep(100)};error("Native emergency did not settle")}
    private fun descendants(root:View):List<View> = listOf(root)+(if(root is ViewGroup)(0 until root.childCount).flatMap{descendants(root.getChildAt(it))}else emptyList())
    fun run(){
        val context=instrument.targetContext;val result=Bundle();var host:AppCompatActivity?=null
        val experimental = edu.sustech.mobile.core.ExperimentalFeatures.enabled(context)
        edu.sustech.mobile.core.ExperimentalFeatures.setEnabled(context, true)
        val phones=mutableListOf<String>();var viewed:Intent?=null;var shared=""
        val monitor=object:Instrumentation.ActivityMonitor(){override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult?{
            when(intent.action){Intent.ACTION_DIAL->phones+=intent.data!!.schemeSpecificPart;Intent.ACTION_VIEW->viewed=intent
                Intent.ACTION_CHOOSER->shared=intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.getStringExtra(Intent.EXTRA_TEXT).orEmpty();else->return null}
            return Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
        }}
        instrument.addMonitor(monitor)
        try{
            val catalog=EmergencyCatalog.load(context);val places=EmergencyPlaces(context)
            check(catalog.data.getString("owner")=="sustech-mobile" && catalog.data.getInt("flow_schema")==2)
            var activity=instrument.startActivitySync(ServiceActivity.intent(context,Services.emergency).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            host=activity;instrument.waitForIdleSync()
            fun model()=ViewModelProvider(activity)[EmergencyLocationState::class.java]
            fun route(expected:String){await{model().route==expected}}
            fun tap(tag:String){ui{check(activity.window.decorView.findViewWithTag<View>(tag)?.performClick()==true){"Missing $tag"}};instrument.waitForIdleSync()}
            fun click(id:Int){ui{check(activity.findViewById<View>(id).performClick())};instrument.waitForIdleSync()}
            fun back(){ui{activity.onBackPressedDispatcher.onBackPressed()};instrument.waitForIdleSync()}
            fun nativeBudget(){ui{
                val all=descendants(activity.window.decorView)
                check(all.none{it is EditText}){"Emergency unexpectedly opened text input"}
                check(all.filterIsInstance<MaterialButton>().count{it.isShown}<=8){"More than8 reader choices"}
            }}
            val automation=instrument.uiAutomation
            automation.serviceInfo=automation.serviceInfo.apply{flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS}
            fun a11yClick(value:String,contains:Boolean=false){
                instrument.waitForIdleSync();SystemClock.sleep(120)
                val nodes=automation.rootInActiveWindow.findAccessibilityNodeInfosByText(value)
                val n=nodes.firstOrNull{it.isClickable && if(contains)it.text?.contains(value)==true else it.text?.toString()==value}
                    ?:error("Missing dialog button $value")
                check(n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK));instrument.waitForIdleSync();SystemClock.sleep(150)
            }
            fun dialogBudget(){
                fun nodes(n:android.view.accessibility.AccessibilityNodeInfo):List<android.view.accessibility.AccessibilityNodeInfo> = listOf(n)+(0 until n.childCount).flatMap{n.getChild(it)?.let(::nodes)?:emptyList()}
                val ns=nodes(automation.rootInActiveWindow)
                check(ns.none{it.className?.toString()?.endsWith("EditText")==true})
                check(ns.count{it.className?.toString()?.endsWith("Button")==true && it.isClickable}<=8){"More than8 dialog options"}
            }
            fun report()=automation.rootInActiveWindow.findAccessibilityNodeInfosByViewId("${context.packageName}:id/emergency_speech").first().text.toString()
            fun choice(index:Int){val c=catalog.page(model().route).getJSONArray("choices").getJSONObject(index)
                val title=EmergencyCatalog.text(context,c,"label")
                ui{check(descendants(activity.window.decorView).filterIsInstance<MaterialButton>().first{it.text.toString()==title}.performClick())};instrument.waitForIdleSync()}
            fun closeDialog(){instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);instrument.waitForIdleSync()}

            nativeBudget();tap("emergency_quick_collapse");route("collapse#check");nativeBudget()
            click(R.id.emergency_primary_call);check(phones.last()=="120");route("collapse#check")
            choice(0);route("collapse#check_3");choice(1);route("collapse#cpr")
            ui{check(activity.window.decorView.findViewWithTag<TextView>("emergency_current_body").text.contains("100"))}
            nativeBudget();click(R.id.emergency_talk);SystemClock.sleep(250);dialogBudget()
            check(report().contains(EmergencyCatalog.text(context,catalog.data.getJSONObject("call_guides").getJSONObject("ambulance"),"fields")))
            // A missing location is not a barrier, and there are no invented spoken sentences.
            a11yClick(context.getString(R.string.emergency_call_short,"120"));check(phones.last()=="120");route("collapse#cpr")
            await{!model().locating}
            ui{model().location.value=null}
            a11yClick(context.getString(R.string.emergency_share_helper));dialogBudget()
            a11yClick(context.getString(R.string.emergency_other_places));a11yClick(context.getString(R.string.emergency_group_dorm))
            a11yClick("7—12栋");a11yClick("宿舍12栋");SystemClock.sleep(300)
            check(shared.contains("宿舍12栋") && report().contains("宿舍12栋")){"Tap-only share failed to refresh/resume"}
            closeDialog();ui{model().place="";model().placeId=""};click(R.id.emergency_talk)
            val dorm=places.find("building:宿舍12栋")!!
            ui{model().location.value=Location("emergency-fixture").apply{latitude=dorm.lat;longitude=dorm.lon;accuracy=5f;elapsedRealtimeNanos=SystemClock.elapsedRealtimeNanos();time=System.currentTimeMillis()}}
            a11yClick(context.getString(R.string.emergency_pick_place));dialogBudget()
            a11yClick(dorm.name(context.resources.configuration.locales[0].language=="zh"),true)
            await{!model().editorOpen};SystemClock.sleep(250);dialogBudget()
            check(report().contains(dorm.name(context.resources.configuration.locales[0].language=="zh")))
            a11yClick(context.getString(R.string.emergency_change_floor));dialogBudget()
            a11yClick(context.getString(R.string.emergency_floor,2));await{!model().editorOpen};SystemClock.sleep(250)
            check(report().contains(context.getString(R.string.emergency_floor,2)))
            a11yClick(context.getString(R.string.emergency_change_entrance));dialogBudget()
            a11yClick(context.getString(R.string.emergency_more));dialogBudget();a11yClick(context.getString(R.string.emergency_lift));await{!model().editorOpen};SystemClock.sleep(250)
            check(report().contains(context.getString(R.string.emergency_lift)))
            a11yClick(context.getString(R.string.emergency_call_guide_source));check(viewed?.data.toString()==catalog.data.getJSONObject("call_guides").getJSONObject("ambulance").getString("url"))
            a11yClick(context.getString(R.string.emergency_share_helper));check(shared.contains(dorm.name(context.resources.configuration.locales[0].language=="zh")) && shared.contains("uri.amap.com/search"))
            val recreation=instrument.addMonitor(ServiceActivity::class.java.name,null,false)
            ui{activity.recreate()};activity=instrument.waitForMonitorWithTimeout(recreation,7000) as? AppCompatActivity ?:error("Recreation failed");host=activity;instrument.removeMonitor(recreation)
            route("collapse#cpr");SystemClock.sleep(250);check(report().contains(context.getString(R.string.emergency_floor,2)))
            closeDialog();back();route("collapse#check_3");choice(1);route("collapse#cpr")
            click(R.id.emergency_next);route("collapse#aed");choice(1);route("collapse#bus");tap("emergency_show_driver")
            a11yClick(context.getString(R.string.emergency_return_reading));route("collapse#bus");back();route("collapse#aed");back();back();back();back();route("index")

            // Trapped fire caller:119 is immediate and the separate guide asks fire-specific facts.
            tap("emergency_quick_fire");click(R.id.emergency_primary_call);check(phones.last()=="119");route("fire#check")
            click(R.id.emergency_next);route("fire#check_2");choice(1);route("fire#shelter")
            click(R.id.emergency_talk);SystemClock.sleep(200)
            check(report().contains(EmergencyCatalog.text(context,catalog.data.getJSONObject("call_guides").getJSONObject("fire"),"fields")))
            dialogBudget();closeDialog();back();back();back();route("index")
            tap("emergency_quick_snake_bite");nativeBudget();click(R.id.emergency_primary_call);check(phones.last()=="120")
            ui{check(activity.window.decorView.findViewWithTag<TextView>("emergency_current_body").text.length<120)}
            back();route("index")

            fun enterCase(id:String){
                tap("emergency_categories");tap("emergency_category_${catalog.guide(id).getString("category")}")
                repeat(10){
                    var found=false;ui{found=activity.window.decorView.findViewWithTag<View>("emergency_case_$id")!=null}
                    if(found){tap("emergency_case_$id");return}
                    ui{check(descendants(activity.window.decorView).filterIsInstance<MaterialButton>().first{it.text.toString()==context.getString(R.string.emergency_more)}.performClick())}
                    instrument.waitForIdleSync()
                };error("Case not reachable: $id")
            }
            fun returnIndex(){while(model().route!="index")back()}
            enterCase("care");tap("emergency_context_call_ambulance");route("medical#first");check(phones.last()=="120")
            click(R.id.emergency_talk);check(!report().contains("轻微不适"));closeDialog();returnIndex()
            enterCase("drowning");tap("emergency_context_call_ambulance");check(phones.last()=="120")
            click(R.id.emergency_talk);check(model().speechContact=="ambulance")
            check(report().contains(EmergencyCatalog.text(context,catalog.data.getJSONObject("call_guides").getJSONObject("ambulance"),"fields")))
            closeDialog();click(R.id.emergency_next);click(R.id.emergency_next);choice(0);route("drowning#care")
            choice(0);route("drowning#care_2");click(R.id.emergency_talk);check(report().contains("没反应且没有正常呼吸"));closeDialog()
            back();choice(2);route("drowning#care_3");click(R.id.emergency_talk);check(report().contains("有正常呼吸"));closeDialog();returnIndex()
            enterCase("sports");click(R.id.emergency_next);route("sports#first_2")
            tap("emergency_context_call_ambulance");ui{check(activity.findViewById<View>(R.id.emergency_talk).isShown)}
            click(R.id.emergency_talk);check(model().speechContact=="ambulance");closeDialog();returnIndex()

            // Every shipped card and real decision/Back, including future flow changes.
            val visited=hashSetOf<String>()
            fun walk(target:String){
                route(target);nativeBudget();if(!visited.add(target))return
                val p=catalog.page(target)
                ui{check(EmergencyCatalog.text(context,p,"body").length<=1800)}
                p.optJSONArray("calls")?.rows()?.filter{it.optBoolean("delegated")}?.forEach{c->
                    val before=phones.size;tap("emergency_context_call_${c.getString("contact")}")
                    check(phones.size==before){"Delegated helper action opened this phone's dialer"}
                    check(automation.rootInActiveWindow.findAccessibilityNodeInfosByText(catalog.contact(c.getString("contact")).getString("phone")).isNotEmpty())
                    closeDialog();route(target)
                }
                p.optJSONArray("choices")?.rows()?.forEachIndexed{i,c->choice(i);walk(c.getString("target"));back();route(target)}
                p.optString("next").takeIf(String::isNotBlank)?.let{n->click(R.id.emergency_next);walk(n);back();route(target)}
            }
            catalog.categories.forEach{category->
                tap("emergency_categories");tap("emergency_category_${category.getString("id")}")
                val rows=catalog.situations.filter{it.getString("category")==category.getString("id") || category.getString("id") in (it.optJSONArray("also_in")?.strings()?:emptyList())}
                rows.chunked(6).forEachIndexed{n,part->
                    part.forEach{g->tap("emergency_case_${g.getString("id")}");walk(catalog.start(g.getString("id")));back()}
                    if((n+1)*6<rows.size){ui{descendants(activity.window.decorView).filterIsInstance<MaterialButton>().first{it.text.toString()==context.getString(R.string.emergency_more)}.performClick()};instrument.waitForIdleSync()}
                }
                repeat(rows.chunked(6).size){back()};route("categories");back();route("index")
            }
            check(visited.size==catalog.situations.sumOf{catalog.pages(it.getString("id")).size})
            tap("emergency_sources");tap("emergency_resource_aed")
            await{activity.findViewById<WebView>(R.id.emergency_map_view)?.let{it.progress==100 && it.contentHeight>0}==true}
            ui{check(activity.findViewById<WebView>(R.id.emergency_map_view).settings.blockNetworkLoads)}
            ui{activity.findViewById<WebView>(R.id.emergency_map_view).apply{layoutParams=layoutParams.apply{width=(350*resources.displayMetrics.density).toInt()}}}
            instrument.waitForIdleSync();SystemClock.sleep(800)
            val origin=IntArray(2);var width=0
            ui{activity.findViewById<WebView>(R.id.emergency_map_view).apply{getLocationOnScreen(origin);width=this.width}}
            val r=catalog.resource("aed").getJSONArray("hidden_regions").getJSONArray(0);val ratio=width/1600.0
            val image=automation.takeScreenshot()
            try{for(y in origin[1]+(r.getInt(1)*ratio).toInt()+3 until origin[1]+(r.getInt(3)*ratio).toInt()-3 step 2)
                for(x in origin[0]+(r.getInt(0)*ratio).toInt()+3 until origin[0]+(r.getInt(2)*ratio).toInt()-3 step 2)
                    check(listOf(0,8,16).all{((image.getPixel(x,y) shr it) and 255)>=248}){"Obsolete printed phone visible"}
            }finally{image.recycle()}
            var scale=0f;ui{@Suppress("DEPRECATION") val v=activity.findViewById<WebView>(R.id.emergency_map_view).scale;scale=v}
            tap("emergency_map_zoom_in");await{@Suppress("DEPRECATION") val v=activity.findViewById<WebView>(R.id.emergency_map_view).scale;v>scale}
            back();back();route("index")
            result.putString("stream","PASS: Mobile-only ${catalog.situations.size} situations/${visited.size} short cards; max8 actions and no text fields; lone caller immediate120→known-unresponsive→uncertain breathing→compressions; cancel/Back; offline nearest dorm→floor→entrance by taps; official call source; share/recreation; optional bus helper; all decisions and offline map return. Calls/messages intercepted, none connected/sent.")
        }catch(t:Throwable){result.putString("stream","FAIL: ${t.stackTraceToString()}")}
        finally{host?.let{ui{it.finish()}};instrument.removeMonitor(monitor)
            edu.sustech.mobile.core.ExperimentalFeatures.setEnabled(context,experimental)
            context.getSharedPreferences("experimental_features",0).edit().commit()}
        instrument.finish(if(result.getString("stream")!!.startsWith("PASS"))Activity.RESULT_OK else Activity.RESULT_CANCELED,result)
    }
}
