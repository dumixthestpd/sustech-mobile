package edu.sustech.mobile

import android.app.*
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.location.Location
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.ChipGroup
import com.google.android.material.chip.Chip
import edu.sustech.mobile.core.*
import edu.sustech.mobile.transit.*
import edu.sustech.mobile.ui.*
import java.io.File

/** Real chooser/direction taps, saved state, location freshness and light/dark chip contrast. */
class BusAppearanceCheck(private val instrument: Instrumentation) {
    private fun ui(block: () -> Unit) = instrument.runOnMainSync(block)
    class BusFixture : Fragment(R.layout.home_bus_card) {
        lateinit var controller: HomeBusCard
        var permissionRequests = 0
        override fun onViewCreated(view: View, state: Bundle?) {
            controller=HomeBusCard(this,view,{permissionRequests++}) { HomeCardStyler.apply(view,true) }
            controller.refresh()
        }
    }
    private fun await(predicate: () -> Boolean) {
        val deadline=SystemClock.uptimeMillis()+15_000
        while (SystemClock.uptimeMillis()<deadline) {
            var passed=false;ui { passed=predicate() };if(passed)return
            SystemClock.sleep(100)
        }
        error("Timed out waiting for bus state")
    }
    private fun tapText(text: String) {
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if(node==null)return null
            if(node.text?.toString()==text || node.text?.toString()?.startsWith(text+" (")==true)return node
            for(i in 0 until node.childCount) find(node.getChild(i))?.let{return it}
            return null
        }
        val deadline=SystemClock.uptimeMillis()+5000
        var node: AccessibilityNodeInfo?=null
        while(node==null && SystemClock.uptimeMillis()<deadline) {node=find(instrument.uiAutomation.rootInActiveWindow);if(node==null)SystemClock.sleep(100)}
        val rect=Rect();checkNotNull(node){"Missing control: $text"}.getBoundsInScreen(rect)
        val now=SystemClock.uptimeMillis()
        for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
            val event=MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,rect.centerX().toFloat(),rect.centerY().toFloat(),0)
            instrument.uiAutomation.injectInputEvent(event,true);event.recycle()
        }
        instrument.waitForIdleSync();SystemClock.sleep(250)
    }
    private fun shot(name: String) {
        instrument.waitForIdleSync();SystemClock.sleep(700)
        val folder=instrument.targetContext.getExternalFilesDir("appearance-check")!!;folder.mkdirs()
        val bitmap=instrument.uiAutomation.takeScreenshot()!!
        File(folder,name).outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
    }
    private fun checkContrast(root: View) {
        val card=root as MaterialCardView
        val surface=card.cardBackgroundColor.defaultColor
        val group=root.findViewById<ChipGroup>(R.id.home_bus_directions)
        check(group.childCount==2)
        for(index in 0 until group.childCount) {
            val chip=group.getChildAt(index) as Chip
            val text=chip.textColors.getColorForState(chip.drawableState,chip.currentTextColor)
            val fill=chip.chipBackgroundColor!!.getColorForState(chip.drawableState,0)
            val background=ColorUtils.compositeColors(fill,surface)
            check(chip.text.isNotBlank() && ColorUtils.calculateContrast(text,background)>=4.5){"Unreadable chip ${chip.text}: ${text.toUInt().toString(16)} on ${background.toUInt().toString(16)}"}
        }
    }
    private fun checkPaintedContrast(root: View) {
        instrument.waitForIdleSync();SystemClock.sleep(700)
        val samples=mutableListOf<Triple<Int,Int,Int>>()
        ui {
            val group=root.findViewById<ChipGroup>(R.id.home_bus_directions)
            for(index in 0 until group.childCount) {
                val chip=group.getChildAt(index) as Chip;val position=IntArray(2)
                chip.getLocationOnScreen(position)
                samples.add(Triple(position[0]+(6*chip.resources.displayMetrics.density).toInt(),position[1]+chip.height/2,chip.currentTextColor))
            }
        }
        val screenshot=instrument.uiAutomation.takeScreenshot()!!
        try {
            for((x,y,text) in samples) {
                check(x in 0 until screenshot.width && y in 0 until screenshot.height){"Chip outside screen"}
                val background=screenshot.getPixel(x,y)
                check(ColorUtils.calculateContrast(text,background)>=4.5){"Unreadable painted chip: ${text.toUInt().toString(16)} on ${background.toUInt().toString(16)}"}
            }
        }finally{screenshot.recycle()}
    }
    private fun seed() {
        Cache.clear()
        val clockwise=BusApi.Serve("line","Line 1","cw","Clockwise","#076950")
        val counter=BusApi.Serve("line","Line 1","ccw","Counter-clockwise","#076950")
        val old=BusApi.Stop("old","Old stop","Old stop",22.590,113.980,listOf(clockwise,counter))
        val near=BusApi.Stop("near","Near stop","Near stop",22.604,113.998,listOf(clockwise,counter))
        for(lang in listOf("en","zh")) {
            Cache.get("bus.stops.$lang",600000){listOf(old,near)}
            Cache.get("bus.landmarks.$lang",600000){listOf(BusApi.Landmark("Old stop",listOf(old)),BusApi.Landmark("Near stop",listOf(near)))}
            Cache.get("bus.routes.$lang",600000){emptyList<BusApi.Route>()}
            for(stop in listOf("old","near"))Cache.get("bus.arrivals.$lang.$stop",600000){emptyList<BusApi.Arrival>()}
        }
    }
    fun run() {
        val context=instrument.targetContext;val originalTheme=ThemePreferences.read(context)
        val originalBus=HomePreferences.busSelection(context);val originalHome=HomePreferences.read(context);val originalPermissionPrompts=context.getSharedPreferences("permission_prompts",0).all;val result=Bundle();var host:AppCompatActivity?=null
        try {
            val stale=Location("fixture").apply{latitude=22.604;longitude=113.998;elapsedRealtimeNanos=SystemClock.elapsedRealtimeNanos()-600_000_000_000L}
            check(!LocationProbe.fresh(stale)){"Stale location accepted"}
            stale.elapsedRealtimeNanos=SystemClock.elapsedRealtimeNanos()-1_000_000_000L;check(LocationProbe.fresh(stale))
            for(theme in listOf(ThemePreferences.Mode.LIGHT,ThemePreferences.Mode.DARK)) {
                ui{ThemePreferences.write(context,theme)}
                seed();HomePreferences.busSelection(context,"old","cw")
                val activity=instrument.startActivitySync(Intent(context,HomeSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
                host=activity;instrument.waitForIdleSync()
                var fragment=BusFixture()
                ui{activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,fragment).commitNow()}
                await{activity.findViewById<TextView>(R.id.home_bus_place)?.text?.toString()=="Old stop"}
                ui{val night=activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK;check((night==Configuration.UI_MODE_NIGHT_YES)==(theme==ThemePreferences.Mode.DARK));checkContrast(fragment.requireView())}
                checkPaintedContrast(fragment.requireView())
                tapText(activity.getString(R.string.home_bus_choose));shot("${theme.name}-chooser.png");tapText("Near stop")
                await{activity.findViewById<TextView>(R.id.home_bus_place)?.text?.toString()=="Near stop"}
                check(HomePreferences.busSelection(context).first=="near"){"Manual stop not saved"}
                var second="";ui{second=(activity.findViewById<ChipGroup>(R.id.home_bus_directions).getChildAt(1) as Chip).text.toString()}
                tapText(second)
                await{HomePreferences.busSelection(context).second=="ccw"}
                fragment=BusFixture()
                ui{activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,fragment).commitNow()}
                await{activity.findViewById<TextView>(R.id.home_bus_place)?.text?.toString()=="Near stop" && HomePreferences.busSelection(context).second=="ccw"}
                ui{checkContrast(fragment.requireView())};checkPaintedContrast(fragment.requireView())
                if(theme==ThemePreferences.Mode.LIGHT) {
                    var unchecked:Chip?=null;var original:ColorStateList?=null
                    ui{val group=activity.findViewById<ChipGroup>(R.id.home_bus_directions);unchecked=(0 until group.childCount).map{group.getChildAt(it) as Chip}.first{!it.isChecked};original=unchecked!!.chipBackgroundColor;unchecked!!.chipBackgroundColor=ColorStateList.valueOf(0x22ffffff)}
                    try{check(runCatching{checkPaintedContrast(fragment.requireView())}.exceptionOrNull()?.message?.startsWith("Unreadable painted chip")==true){"Screen guard missed the translucent fill over white surface"}}
                    finally{ui{unchecked!!.chipBackgroundColor=original}}
                    checkPaintedContrast(fragment.requireView())
                }
                shot("${theme.name}-hero.png")
                ui{HomeCardStyler.apply(fragment.requireView(),false);checkContrast(fragment.requireView())};checkPaintedContrast(fragment.requireView());shot("${theme.name}-neutral.png")
                // Start at the old stop so the nearest-stage assertion must observe an actual change.
                tapText(activity.getString(R.string.home_bus_choose));tapText("Old stop")
                await{activity.findViewById<TextView>(R.id.home_bus_place)?.text?.toString()=="Old stop"}
                // The caller supplies a fresh platform test location at 22.604,113.998 for this stage.
                tapText(activity.getString(R.string.home_bus_choose));tapText(activity.getString(R.string.bus_locate_nearest))
                if(LocationProbe.granted(context)) {
                    await{activity.findViewById<TextView>(R.id.home_bus_place)?.text?.toString()=="Near stop" && HomePreferences.busSelection(context).first.isEmpty()}
                    shot("${theme.name}-nearest.png")
                } else {
                    ui{check(fragment.permissionRequests==1);fragment.controller.locationPermissionResult();check(activity.findViewById<TextView>(R.id.home_bus_arrival).text.toString()==activity.getString(R.string.bus_location_permission))}
                }
                ui{activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,BusFixture()).commitNow()}
                if(LocationProbe.granted(context)) await{activity.findViewById<TextView>(R.id.home_bus_place)?.text?.toString()=="Near stop"}
                ui{activity.finish()};host=null;instrument.waitForIdleSync()
            }
            if(!LocationProbe.granted(context)) {
                seed();Cache.get("bb.pending",600000){edu.sustech.mobile.bb.BbApi.Pending(emptyList(),0)}
                HomePreferences.write(context,HomeLayout(hero="bus",visible=setOf("bus")))
                HomePreferences.busSelection(context,"old","cw")
                val activity=instrument.startActivitySync(Intent(context,HomeSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
                host=activity;instrument.waitForIdleSync()
                val page=TodayFragment()
                ui{activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,page).commitNow()}
                instrument.waitForIdleSync()
                ui{activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,Fragment(R.layout.fragment_services)).commitNow()}
                instrument.waitForIdleSync()
                ui{activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,page).commitNow()}
                await{activity.findViewById<TextView>(R.id.home_bus_place)?.text?.toString()=="Old stop"}
                tapText(activity.getString(R.string.home_bus_choose));tapText(activity.getString(R.string.bus_locate_nearest))
                // An educational dialog is cancellable before any platform permission request.
                tapText(activity.getString(R.string.action_cancel))
                tapText(activity.getString(R.string.home_bus_choose));tapText("Old stop")
                await{activity.findViewById<TextView>(R.id.home_bus_place)?.text?.toString()=="Old stop"}
                tapText(activity.getString(R.string.home_bus_choose));tapText(activity.getString(R.string.bus_locate_nearest))
                tapText(activity.getString(R.string.permission_continue))
                SystemClock.sleep(700)
                val deny=instrument.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/permission_deny_button")?.firstOrNull()
                if(deny!=null)deny.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                await{activity.findViewById<TextView>(R.id.home_bus_arrival)?.text?.toString()==activity.getString(R.string.bus_location_permission)}
                tapText(activity.getString(R.string.home_bus_choose));tapText("Near stop")
                await{activity.findViewById<TextView>(R.id.home_bus_place)?.text?.toString()=="Near stop"}
                shot("denied-tab-return.png")
                ui{activity.finish()};host=null
            }
            result.putString("stream","PASS: light/dark chips readable in both checked states and neutral/emphasized cards; manual chooser updates/saves stop; direction tap saves selection; nearest-stop refresh replaces the old stop (with platform fixture) or requests permission; stale locations rejected.")
        }catch(error:Throwable){result.putString("stream","FAIL: ${error.stackTraceToString()}");runCatching{shot("failure.png")}}
        finally {
            host?.let{ui{it.finish()}}
            context.getSharedPreferences("permission_prompts",0).edit().clear().apply {
                originalPermissionPrompts.forEach { (key,value) -> if(value is Boolean)putBoolean(key,value) }
            }.commit()
            HomePreferences.write(context,originalHome)
            HomePreferences.busSelection(context,originalBus.first,originalBus.second)
            context.getSharedPreferences("home_layout",0).edit().commit()
            ui{ThemePreferences.write(context,originalTheme)};context.getSharedPreferences("theme_preferences",0).edit().commit()
        }
        instrument.finish(if(result.getString("stream")!!.startsWith("PASS"))Activity.RESULT_OK else Activity.RESULT_CANCELED,result)
    }
}
