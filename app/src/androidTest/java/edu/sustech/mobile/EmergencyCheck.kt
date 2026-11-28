package edu.sustech.mobile

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipboardManager
import android.content.Intent
import android.content.IntentFilter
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
import edu.sustech.mobile.transit.LocationProbe
import edu.sustech.mobile.ui.ServiceActivity
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Native flows; external intents are intercepted so no emergency calls or messages are sent. */
class EmergencyCheck(private val instrument: Instrumentation) {
    private fun ui(block: () -> Unit) {
        var error: Throwable? = null
        instrument.runOnMainSync { try { block() } catch (caught: Throwable) { error = caught } }
        error?.let { throw it }
    }
    private fun await(check: () -> Boolean) {
        repeat(150) { var ok = false; ui { ok = check() }; if (ok) return; SystemClock.sleep(100) }
        error("Emergency UI did not settle")
    }
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()

    fun run() {
        val context = instrument.targetContext
        val result = Bundle()
        var host: AppCompatActivity? = null
        val dial = instrument.addMonitor(IntentFilter(Intent.ACTION_DIAL).apply { addDataScheme("tel") }, Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null), true)
        val share = instrument.addMonitor(IntentFilter(Intent.ACTION_CHOOSER), Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null), true)
        val map = instrument.addMonitor(IntentFilter(Intent.ACTION_VIEW).apply { addDataScheme("geo") }, Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null), true)
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        var previousClip: android.content.ClipData? = null
        var clipboardChanged = false
        try {
            val catalog = EmergencyCatalog.load(context)
            check(catalog.situations.size == 10)
            catalog.situations.forEach { guide ->
                check(EmergencyCatalog.steps(context, guide).size == 3)
                check(guide.getJSONArray("sources").length() > 0)
                guide.getJSONArray("contacts").strings().forEach { id ->
                    val phone = catalog.contact(id).getString("phone")
                    val intent = EmergencyActions.dial(phone)
                    check(intent.action == Intent.ACTION_DIAL && intent.data?.schemeSpecificPart == phone)
                }
            }
            catalog.resources.filter { it.has("asset") }.forEach {
                val bytes = context.assets.open("emergency/${it.getString("asset")}").use { stream -> stream.readBytes() }
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { b -> "%02x".format(b) }
                check(digest == it.getString("sha256"))
            }
            // An actionless explicit intent can also match an action-only ActivityMonitor.
            // Give the internal launch a distinct action so only actual external handoffs are blocked.
            val activity = instrument.startActivitySync(ServiceActivity.intent(context, Services.emergency)
                .setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            host = activity
            await { activity.findViewById<View>(R.id.emergency_call_120) != null }
            val model = ViewModelProvider(activity)[EmergencyLocationState::class.java]
            ui {
                check(model.locating || model.location.value != null || model.status.value in listOf(R.string.emergency_location_denied, R.string.emergency_location_off, R.string.emergency_location_missing)) { "Emergency entry did not start location or expose its unavailable state" }
                for (id in listOf(R.id.emergency_call_120, R.id.emergency_call_110, R.id.emergency_call_119)) {
                    check(activity.findViewById<View>(id).isShown)
                    activity.findViewById<View>(id).performClick()
                }
                check(dial.hits == 3) { "Dial buttons did not hand off all three numbers" }
            }
            for (category in catalog.categories) {
                val categoryId = category.getString("id")
                ui { activity.findViewById<ViewGroup>(R.id.service_container).findViewWithTag<View>("emergency_category_$categoryId").performClick() }
                await { activity.findViewById<TextView>(R.id.emergency_guide_title) != null }
                val related = catalog.situations.filter { it.getString("category") == categoryId }
                for (guide in related) {
                    val guideTitle = EmergencyCatalog.text(context, guide, "title")
                    if (related.size > 1) {
                        ui { activity.findViewById<ViewGroup>(R.id.service_container).findViewWithTag<View>("emergency_case_${guide.getString("id")}").performClick() }
                        await { activity.findViewById<TextView>(R.id.emergency_guide_title)?.text?.toString() == guideTitle }
                    }
                    ui {
                        val root = activity.findViewById<ViewGroup>(R.id.service_container)
                        check(descendants(root).count { it.tag?.toString()?.startsWith("emergency_step_") == true } == 3)
                        check(activity.supportFragmentManager.backStackEntryCount == 1) { "Case switching grew or broke the navigation history" }
                    }
                }
                ui { activity.supportFragmentManager.popBackStackImmediate() }
                await { activity.findViewById<ViewGroup>(R.id.service_container).findViewWithTag<View>("emergency_category_aid") != null && activity.findViewById<View>(R.id.emergency_guide_title) == null }
            }
            await { !model.locating }
            ui {
                previousClip = clipboard.primaryClip
                activity.findViewById<EditText>(R.id.emergency_place).setText("Test building A, floor 2, room 203")
                model.location.value = Location("emergency-fixture").apply {
                    latitude = 22.6; longitude = 113.994; accuracy = 25f
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                }
                activity.findViewById<View>(R.id.emergency_copy).performClick()
                clipboardChanged = true
                val text = clipboard.primaryClip!!.getItemAt(0).text.toString()
                check(text.contains("room 203") && text.contains("22.600000") && text.contains("WGS84"))
                activity.findViewById<View>(R.id.emergency_map).performClick()
                activity.findViewById<View>(R.id.emergency_share).performClick()
                check(map.hits == 1 && share.hits == 1)
                model.location.value = Location("expired-fixture").apply { latitude = 1.0; longitude = 2.0; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - 120_000_000_000L }
                activity.findViewById<View>(R.id.emergency_copy).performClick()
                check(!clipboard.primaryClip!!.getItemAt(0).text.contains("WGS84")) { "An expired coordinate escaped into a location handoff" }
                check(clipboard.primaryClip!!.getItemAt(0).text.contains("room 203"))
                model.location.value = null
                check(!LocationProbe.fresh(Location("old")))
                val manual = EmergencyActions.map("Building A", null, null)
                check(manual.data.toString().contains("Building%20A"))
                check(EmergencyActions.browserMap("A", 22.6, 113.994).data!!.host == "www.openstreetmap.org")
                activity.findViewById<ViewGroup>(R.id.service_container).findViewWithTag<View>("emergency_resource_aed").performClick()
            }
            await { activity.findViewById<WebView>(R.id.emergency_map_view)?.let { it.progress == 100 && it.contentHeight > 0 } == true }
            ui {
                val web = activity.findViewById<WebView>(R.id.emergency_map_view)
                check(!web.settings.javaScriptEnabled && web.settings.blockNetworkLoads && web.settings.builtInZoomControls)
                check(web.contentHeight > 0)
            }
            val visualReady = CountDownLatch(1)
            val mapBounds = android.graphics.Rect()
            ui {
                val web = activity.findViewById<WebView>(R.id.emergency_map_view)
                web.postVisualStateCallback(1, object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        web.postOnAnimation { web.postOnAnimation { visualReady.countDown() } }
                    }
                })
                val position = IntArray(2)
                web.getLocationOnScreen(position)
                mapBounds.set(position[0], position[1], position[0] + web.width, position[1] + web.height)
                check(web.isShown && !mapBounds.isEmpty)
            }
            check(visualReady.await(10, TimeUnit.SECONDS)) { "Offline map compositor did not finish" }
            val output = context.getExternalFilesDir("emergency-check")!!.apply { mkdirs() }
            val shot = instrument.uiAutomation.takeScreenshot()
            var coloredPixels = 0
            for (y in mapBounds.top.coerceAtLeast(0) until minOf(mapBounds.bottom, shot.height) step 8)
                for (x in mapBounds.left.coerceAtLeast(0) until minOf(mapBounds.right, shot.width) step 8) {
                    val pixel = shot.getPixel(x, y)
                    val channels = listOf(android.graphics.Color.red(pixel), android.graphics.Color.green(pixel), android.graphics.Color.blue(pixel))
                    if (channels.max() - channels.min() > 35) coloredPixels++
                }
            check(coloredPixels > 50) { "Map screenshot has no visible map pixels: $coloredPixels, screen=$mapBounds, capture=${shot.width}x${shot.height}" }
            File(output, "aed-map.png").outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            shot.recycle()
            result.putString("stream", "PASS: four categories and ten three-step guides; native navigation/back; location starts at entry; dial/map/share handoffs intercepted; manual position retained, expired GPS excluded; packaged map hashes and offline zoom viewer verified. No calls/messages sent.")
        } catch (error: Throwable) { result.putString("stream", "FAIL: ${error.stackTraceToString()}") }
        finally {
            if (clipboardChanged) ui { if (previousClip != null) clipboard.setPrimaryClip(previousClip!!) else if (android.os.Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip() }
            host?.let { ui { it.finish() } }
            instrument.removeMonitor(dial); instrument.removeMonitor(share); instrument.removeMonitor(map)
        }
        instrument.finish(if (result.getString("stream")!!.startsWith("PASS")) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }
}
