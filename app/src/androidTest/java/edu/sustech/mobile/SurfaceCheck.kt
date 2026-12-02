package edu.sustech.mobile

import android.app.*
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.Rect
import android.os.*
import android.view.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import androidx.appcompat.widget.AppCompatButton
import edu.sustech.mobile.bb.BbApi
import edu.sustech.mobile.core.Cache
import edu.sustech.mobile.tis.AgendaEvent
import edu.sustech.mobile.ui.*
import edu.sustech.mobile.ui.tis.HomeDayPreview
import java.io.File
import java.time.*

/** Covers the defects missed by checking only an unscrolled service page. */
class SurfaceCheck(private val instrument: Instrumentation) {
    private fun ui(block: () -> Unit) {
        var failure:Throwable?=null
        instrument.runOnMainSync { try{block()}catch(error:Throwable){failure=error} }
        failure?.let{throw it}
    }
    private fun shot(name: String) {
        instrument.waitForIdleSync(); SystemClock.sleep(700)
        val folder = instrument.targetContext.getExternalFilesDir("surface-check")!!; folder.mkdirs()
        val bitmap = instrument.uiAutomation.takeScreenshot()!!
        File(folder,name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }; bitmap.recycle()
    }
    private fun checkButtonFill(button: View) {
        instrument.waitForIdleSync();SystemClock.sleep(700)
        val position=IntArray(2);val rect=Rect()
        ui { button.getLocationOnScreen(position);rect.set(position[0],position[1],position[0]+button.width,position[1]+button.height) }
        val bitmap=instrument.uiAutomation.takeScreenshot()!!
        try {
            check(rect.width()>0 && rect.height()>0 && rect.left>=0 && rect.top>=0 && rect.right<=bitmap.width && rect.bottom<=bitmap.height) { "Button is outside captured screen" }
            val density=button.resources.displayMetrics.density
            val x=rect.right-(32*density).toInt()
            val a=bitmap.getPixel(x,rect.centerY());val b=bitmap.getPixel(x,rect.centerY()-(10*density).toInt())
            fun channel(color: Int,shift: Int)=(color shr shift) and 255
            check(listOf(0,8,16).all { kotlin.math.abs(channel(a,it)-channel(b,it))<=4 }) { "Uneven resting button fill: ${a.toUInt().toString(16)}/${b.toUInt().toString(16)}" }
        } finally { bitmap.recycle() }
    }
    fun run() {
        val context = instrument.targetContext; val original = HomePreferences.read(context); val result = Bundle()
        var host: AppCompatActivity? = null
        fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()
        try {
            HomePreferences.write(context,HomeLayout(hero="ddl"))
            val activity = instrument.startActivitySync(Intent(context,HomeSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            host = activity
            Cache.get("bb.pending",600000) { BbApi.Pending(emptyList(),0) }
            ui { activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,TodayFragment()).commitNow() }
            instrument.waitForIdleSync(); SystemClock.sleep(500)
            val button = activity.findViewById<AppCompatButton>(R.id.today_deadline_open)
            ui { button.isPressed=false;button.clearFocus();button.jumpDrawablesToCurrentState() }
            checkButtonFill(button)
            shot("hero-rest.png")
            // Prove the screen-pixel check rejects the original kind of rectangular band.
            val originalForeground = button.foreground
            try {
                ui { button.foreground = object : Drawable() {
                    override fun draw(canvas: Canvas) { canvas.drawRect(0f,bounds.height()*.43f,bounds.width().toFloat(),bounds.height()*.7f,Paint().apply { color=0xff009980.toInt() }) }
                    override fun setAlpha(alpha: Int) {}
                    override fun setColorFilter(filter: ColorFilter?) {}
                    override fun getOpacity() = PixelFormat.TRANSLUCENT
                } }
                check(runCatching { checkButtonFill(button) }.exceptionOrNull()?.message?.startsWith("Uneven resting button fill") == true) { "Pixel check did not reject the injected band" }
            } finally { ui { button.foreground=originalForeground } }
            checkButtonFill(button)
            val preview=HomeDayPreview(activity)
            ui { activity.setContentView(FrameLayout(activity).apply { addView(preview,FrameLayout.LayoutParams(dp(350),-2)) }) }
            instrument.waitForIdleSync()
            val date=LocalDate.now(ZoneId.of("Asia/Shanghai"))
            ui { preview.show(date,emptyList(),false,LocalTime.NOON) }
            instrument.waitForIdleSync()
            ui { check(preview.childCount==1 && preview.height<dp(96));check(preview.findViewById<View>(R.id.home_now_pointer)==null) }
            shot("empty-day.png")
            ui { preview.show(date,listOf(AgendaEvent(date,480,600,"Morning","A"),AgendaEvent(date,1080,1200,"Evening","B")),false,LocalTime.NOON) }
            instrument.waitForIdleSync()
            ui { check(preview.findViewById<TextView>(R.id.home_now_pointer).text.toString().contains("12:00"));check(preview.height<=dp(180)) }
            shot("populated-day.png")
            ui { preview.show(date,listOf(AgendaEvent(date,480,600,"Morning","A"),AgendaEvent(date,1140,1215,"Evening","B")),false,LocalTime.of(19,1)) }
            instrument.waitForIdleSync()
            ui { val marker=preview.findViewById<TextView>(R.id.home_now_pointer);check(marker.text.toString()=="19:01");check(marker.background==null){"Current time still has an opaque masking rectangle"};check(preview.height<=dp(260)) }
            shot("evening-window.png")
            var resumed=false
            repeat(100){if(!resumed){ui{resumed=activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) && !activity.supportFragmentManager.isStateSaved};if(!resumed)SystemClock.sleep(100)}}
            check(resumed){"Fixture activity lost foreground before services check"}
            ui {
                activity.setContentView(FrameLayout(activity).apply { id=R.id.service_container })
                activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,ServicesFragment()).commitNow()
            }
            instrument.waitForIdleSync();SystemClock.sleep(500)
            ui {
                val list=activity.findViewById<RecyclerView>(R.id.list)
                check(list.adapter!!.itemCount==edu.sustech.mobile.service.Services.visible(activity).size+1)
                // Compact cards can fit entirely in a wide WSA window. Keep the scrolling
                // regression meaningful by exercising an actual constrained-height viewport.
                list.layoutParams=list.layoutParams.apply { height=minOf(list.height,dp(360)) }
            }
            instrument.waitForIdleSync()
            ui {
                val list=activity.findViewById<RecyclerView>(R.id.list)
                check(list.canScrollVertically(1)) { "Small catalog viewport must be scrollable" }
                list.scrollBy(0,dp(220))
            }
            instrument.waitForIdleSync()
            ui { check(activity.findViewById<RecyclerView>(R.id.list).findViewHolderForAdapterPosition(0)==null) }
            shot("services-middle.png")
            ui { activity.findViewById<RecyclerView>(R.id.list).scrollToPosition(edu.sustech.mobile.service.Services.visible(activity).size) }
            shot("services-bottom.png")
            result.putString("stream","PASS: uniform hero button pixels, compact empty/midday schedule, bounded evening window with pointer, service heading scrolls and last service remains reachable.")
        } catch (error: Throwable) { result.putString("stream","FAIL: ${error.stackTraceToString()}");runCatching { shot("failure.png") } }
        finally {
            host?.let { activity -> ui { activity.finish() } }
            HomePreferences.write(context,original);context.getSharedPreferences("home_layout",0).edit().commit()
        }
        instrument.finish(if(result.getString("stream")!!.startsWith("PASS")) Activity.RESULT_OK else Activity.RESULT_CANCELED,result)
    }
}
