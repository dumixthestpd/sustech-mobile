package edu.sustech.mobile

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipboardManager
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
import edu.sustech.mobile.emergency.*
import edu.sustech.mobile.service.Services
import edu.sustech.mobile.ui.ServiceActivity
import java.io.File
import java.security.MessageDigest

/** Real native reading/decision/back controls. External calls and messages are intercepted. */
class EmergencyCheck(private val instrument: Instrumentation) {
    private fun ui(block: () -> Unit) {
        var error: Throwable?=null
        instrument.runOnMainSync { try { block() } catch(t:Throwable) { error=t } }
        error?.let { throw it }
    }
    private fun await(check:()->Boolean) {
        repeat(150) { var ok=false;ui { ok=check() };if(ok)return;SystemClock.sleep(100) }
        error("Emergency UI did not settle")
    }
    fun run() {
        val context=instrument.targetContext;val result=Bundle()
        var host:AppCompatActivity?=null
        var lastMap:Intent?=null;var lastShare:String?=null;val phones=mutableListOf<String>()
        val monitor=object:Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                when(intent.action) {
                    Intent.ACTION_DIAL -> phones += intent.data!!.schemeSpecificPart
                    Intent.ACTION_VIEW -> lastMap=intent
                    Intent.ACTION_CHOOSER -> lastShare=intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.getStringExtra(Intent.EXTRA_TEXT)
                    else -> return null
                }
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
            }
        }
        instrument.addMonitor(monitor)
        val clipboard=context.getSystemService(ClipboardManager::class.java)
        var previousClip:android.content.ClipData?=null;var changedClip=false
        try {
            val catalog=EmergencyCatalog.load(context)
            check(catalog.situations.size==29 && catalog.categories.size==5)
            catalog.resources.filter { it.has("asset") }.forEach { r ->
                val bytes=context.assets.open("emergency/${r.getString("asset")}").use { it.readBytes() }
                check(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }==r.getString("sha256"))
            }
            var activity=instrument.startActivitySync(ServiceActivity.intent(context,Services.emergency).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            host=activity;instrument.waitForIdleSync()
            fun model()=ViewModelProvider(activity)[EmergencyLocationState::class.java]
            fun tap(tag:String) {
                ui {
                    val root=activity.window.decorView as ViewGroup
                    val found=root.findViewWithTag<View>(tag) ?: error("Missing native control $tag")
                    check(found.performClick())
                }
                instrument.waitForIdleSync()
            }
            fun back() { ui { activity.onBackPressedDispatcher.onBackPressed() };instrument.waitForIdleSync() }
            fun route(expected:String) { await { model().route==expected } }
            val dialogMonitor=instrument.uiAutomation
            dialogMonitor.serviceInfo=dialogMonitor.serviceInfo.apply {
                flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            fun clickAccessibility(text:String) {
                val nodes=dialogMonitor.rootInActiveWindow.findAccessibilityNodeInfosByText(text)
                check(nodes.isNotEmpty()) { "Missing dialog action $text" }
                var node=nodes.first()
                while(!node.isClickable && node.parent!=null)node=node.parent
                check(node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
                instrument.waitForIdleSync()
            }
            fun closeDialog() { instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);instrument.waitForIdleSync() }
            ui { check(model().locating || model().location.value!=null || model().status.value in listOf(R.string.emergency_location_denied,R.string.emergency_location_off,R.string.emergency_location_missing)) }
            tap("emergency_quick_collapse");route("collapse#check")
            ui { activity.findViewById<View>(R.id.emergency_primary_call).performClick() }
            check(phones.last()=="120")
            route("collapse#check") // Opening/canceling a dialer must not advance the page.
            tap("emergency_choice_collapse#cpr");route("collapse#cpr");back();route("collapse#check");back();route("index")

            // The same destination can follow different observations. Back must undo the observation.
            tap("emergency_quick_collapse")
            ui {
                val content=activity.findViewById<ViewGroup>(R.id.emergency_content)
                (0 until content.childCount).map(content::getChildAt).filter { it.tag=="emergency_choice_collapse#cpr" }[1].performClick()
            }
            route("collapse#cpr")
            ui { check(model().incident.contains(EmergencyCatalog.text(context,catalog.pages("collapse")[0].getJSONArray("choices").getJSONObject(1),"incident"))) }
            back();route("collapse#check")
            tap("emergency_choice_collapse#breathing");route("collapse#breathing")
            ui { check(model().incident.contains(EmergencyCatalog.text(context,catalog.page("collapse#breathing"),"incident"))) }
            back();back();route("index")
            ui { activity.window.decorView.findViewWithTag<EditText>("emergency_search_field").setText("snake") }
            // Search uses the guide id as well as the translated title.
            tap("emergency_search_snake_bite");back();route("index")
            ui { check(activity.window.decorView.findViewWithTag<EditText>("emergency_search_field").text.toString()=="snake") }
            ui { activity.window.decorView.findViewWithTag<EditText>("emergency_search_field").setText("") }

            val visited=HashSet<String>()
            fun walk(target:String) {
                route(target)
                if(!visited.add(target))return
                val node=catalog.page(target)
                ui {
                    val body=activity.window.decorView.findViewWithTag<TextView>("emergency_current_body")
                    check(body.text.toString()==EmergencyCatalog.text(context,node,"body"))
                    check(activity.findViewById<View>(R.id.emergency_previous).isShown)
                    if(node.has("call")) {
                        val button=activity.findViewById<TextView>(R.id.emergency_primary_call)
                        check(button.text.contains(catalog.contact(node.getString("call")).getString("phone")))
                    }
                }
                node.optJSONArray("choices")?.rows()?.forEach { choice ->
                    val next=choice.getString("target");tap("emergency_choice_$next");walk(next);back();route(target)
                }
                node.optString("next").takeIf(String::isNotBlank)?.let { next ->
                    ui { activity.findViewById<View>(R.id.emergency_next).performClick() };walk(next);back();route(target)
                }
            }
            catalog.categories.forEach { category ->
                val id=category.getString("id");tap("emergency_category_$id");route("group:$id")
                catalog.situations.filter { it.getString("category")==id }.forEach { guide ->
                    val gid=guide.getString("id");tap("emergency_case_$gid");walk(catalog.start(gid));back();route("group:$id")
                }
                back();route("index")
            }
            check(visited.size==catalog.situations.sumOf { catalog.pages(it.getString("id")).size })
            tap("emergency_category_aid");tap("emergency_case_bleeding")
            ui { model().details="玻璃划伤右臂";activity.findViewById<View>(R.id.emergency_next).performClick() };route("bleeding#care")
            tap("emergency_choice_collapse#cpr");route("collapse#cpr")
            ui {
                val report=activity.findViewById<TextView>(R.id.emergency_speech).text.toString()
                check(report.contains("玻璃划伤右臂") && report.contains(EmergencyCatalog.text(context,catalog.guide("bleeding"),"incident")))
            }
            back();route("bleeding#care");ui { check(model().details=="玻璃划伤右臂") };back();back();back();route("index")
            tap("emergency_category_campus");tap("emergency_case_snake_sighting")
            ui { model().details="右脚，十分钟前";activity.findViewById<View>(R.id.emergency_next).performClick() };route("snake_sighting#report")
            tap("emergency_context_call_ambulance");route("snake_bite#safe")
            ui { check(model().incident==EmergencyCatalog.text(context,catalog.guide("snake_bite"),"incident") && model().details=="右脚，十分钟前") }
            closeDialog();back();back();back();back();route("index")
            tap("emergency_category_aid");tap("emergency_case_choking")
            tap("emergency_choice_collapse#check");route("collapse#check")
            tap("emergency_choice_collapse#cpr");route("collapse#cpr")
            ui { check(model().incident.contains(EmergencyCatalog.text(context,catalog.guide("choking"),"incident"))) }
            back();back();back();back();route("index")
            tap("emergency_quick_fire");tap("emergency_choice_fire#shelter")
            ui { activity.findViewById<View>(R.id.emergency_next).performClick() };route("fire#call")
            ui { check(model().incident==EmergencyCatalog.text(context,catalog.page("fire#shelter"),"incident")) }
            tap("emergency_large_speech");SystemClock.sleep(200)
            clickAccessibility("119");check(phones.last()=="119")
            ui { check(model().speechContact=="fire") };route("fire#call")
            closeDialog();back();back();back();route("index")
            tap("emergency_category_campus");tap("emergency_case_laboratory");route("laboratory#leave")
            tap("emergency_context_call_ambulance");SystemClock.sleep(200);clickAccessibility("120")
            check(phones.last()=="120");ui { check(model().speechContact=="ambulance") }
            closeDialog();back();back();route("index")
            tap("emergency_quick_snake_bite");route("snake_bite#safe")
            ui { activity.findViewById<View>(R.id.emergency_next).performClick() };route("snake_bite#call")
            ui { previousClip=clipboard.primaryClip }
            tap("emergency_copy_speech");changedClip=true
            tap("emergency_edit_scene")
            fun setText(id:String,value:String) {
                val nodes=dialogMonitor.rootInActiveWindow.findAccessibilityNodeInfosByViewId("${context.packageName}:id/$id")
                check(nodes.isNotEmpty()) { "Missing editor field $id" }
                check(nodes.first().performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT,
                    Bundle().apply { putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value) }))
            }
            SystemClock.sleep(250)
            setText("emergency_indoor","三楼")
            clickAccessibility(context.getString(R.string.emergency_copy_address));changedClip=true
            ui { check(clipboard.primaryClip!!.getItemAt(0).text.toString()==context.getString(R.string.emergency_building_unknown,"三楼")) }
            clickAccessibility(context.getString(R.string.emergency_share_helper))
            check(lastShare?.contains("三楼")==true && lastShare?.contains("uri.amap.com")==false)
            setText("emergency_place","测试楼A");setText("emergency_indoor","2楼203室");setText("emergency_details","右脚被咬，约十分钟前")
            clickAccessibility(context.getString(R.string.emergency_on_campus))
            ui { check(model().place.contains("测试楼A") && model().place.contains(context.getString(R.string.emergency_campus_address))) }
            setText("emergency_place","测试楼A")
            clickAccessibility(context.getString(R.string.emergency_copy_address));changedClip=true
            ui { check(clipboard.primaryClip!!.getItemAt(0).text.toString()=="测试楼A，2楼203室") }
            clickAccessibility(context.getString(R.string.emergency_share_helper));SystemClock.sleep(200)
            check(lastShare?.contains("测试楼A，2楼203室")==true && lastShare?.contains("https://uri.amap.com/search?")==true)
            check(lastShare?.contains("position=")==false)
            clickAccessibility(context.getString(R.string.emergency_open_map));check(lastMap?.data?.host=="uri.amap.com")
            instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);route("snake_bite#call")
            tap("emergency_copy_speech")
            ui { check(clipboard.primaryClip!!.getItemAt(0).text.contains("测试楼A") && clipboard.primaryClip!!.getItemAt(0).text.contains("右脚被咬")) }

            val createMonitor=instrument.addMonitor(ServiceActivity::class.java.name,null,false)
            tap("emergency_large_speech")
            ui { activity.recreate() }
            val recreated=instrument.waitForMonitorWithTimeout(createMonitor,7000) as? AppCompatActivity
                ?: error("Activity recreation did not return a screen")
            activity=recreated;host=activity;instrument.removeMonitor(createMonitor);route("snake_bite#call")
            ui { check(model().place=="测试楼A" && model().indoor=="2楼203室" && model().speechContact=="ambulance") }
            closeDialog()
            tap("emergency_change_situation");route("index");tap("emergency_sources");route("sources");tap("emergency_resource_aed")
            await { activity.findViewById<WebView>(R.id.emergency_map_view)?.let { it.progress==100 && it.contentHeight>0 }==true }
            ui { val web=activity.findViewById<WebView>(R.id.emergency_map_view);check(web.settings.blockNetworkLoads && !web.settings.javaScriptEnabled) }
            // Constrain the actual WebView to phone width, then inspect the painted old-phone block.
            ui { activity.findViewById<WebView>(R.id.emergency_map_view).apply { layoutParams=layoutParams.apply { width=(350*resources.displayMetrics.density).toInt() } } }
            instrument.waitForIdleSync();SystemClock.sleep(900)
            var origin=IntArray(2);var mapWidth=0
            ui { activity.findViewById<WebView>(R.id.emergency_map_view).apply { getLocationOnScreen(origin);mapWidth=width } }
            val region=catalog.resource("aed").getJSONArray("hidden_regions").getJSONArray(0)
            val ratio=mapWidth/1600.0
            val left=origin[0]+(region.getInt(0)*ratio).toInt()+3
            val top=origin[1]+(region.getInt(1)*ratio).toInt()+3
            val right=origin[0]+(region.getInt(2)*ratio).toInt()-3
            val bottom=origin[1]+(region.getInt(3)*ratio).toInt()-3
            val painted=instrument.uiAutomation.takeScreenshot()
            try {
                check(left>=0 && top>=0 && right<painted.width && bottom<painted.height) { "Historical phone block outside screenshot" }
                for(y in top until bottom step 2)for(x in left until right step 2) {
                    val pixel=painted.getPixel(x,y)
                    check(listOf(0,8,16).all { ((pixel shr it) and 255)>=248 }) { "Historical phone text remains visible" }
                }
            } finally { painted.recycle() }
            var beforeZoom=0f
            ui { @Suppress("DEPRECATION") val zoom=activity.findViewById<WebView>(R.id.emergency_map_view).scale;beforeZoom=zoom }
            tap("emergency_map_zoom_in")
            await { @Suppress("DEPRECATION") val zoom=activity.findViewById<WebView>(R.id.emergency_map_view).scale;zoom>beforeZoom }
            back();route("sources");back();route("index");back();route("snake_bite#call")
            val folder=context.getExternalFilesDir("emergency-check")!!.apply { mkdirs() }
            SystemClock.sleep(700)
            val bitmap=instrument.uiAutomation.takeScreenshot();File(folder,"reader.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
            result.putString("stream","PASS:29 situations/88 native pages and decisions; observation-aware speech and Back; lab inhalation120; trapped119; enlarged script survives dialing and recreation; floor-only sharing omits map; search restored; readable address/script copy; rotation retains place and step; offline map/source return; old-phone block hidden in painted pixels; one-thumb map zoom works. Calls/messages intercepted; none connected or sent.")
        } catch(t:Throwable) { result.putString("stream","FAIL: ${t.stackTraceToString()}") }
        finally {
            if(changedClip)ui { if(previousClip!=null)clipboard.setPrimaryClip(previousClip!!) else clipboard.clearPrimaryClip() }
            host?.let { ui { it.finish() } };instrument.removeMonitor(monitor)
        }
        instrument.finish(if(result.getString("stream")!!.startsWith("PASS"))Activity.RESULT_OK else Activity.RESULT_CANCELED,result)
    }
}
