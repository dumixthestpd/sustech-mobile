package edu.sustech.mobile

import android.app.Instrumentation
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.tabs.TabLayout
import edu.sustech.mobile.service.Services
import edu.sustech.mobile.ui.ServiceActivity
import edu.sustech.mobile.ui.ServicesFragment
import edu.sustech.mobile.ui.TabbedServiceFragment
import edu.sustech.mobile.ui.bb.BbFragment
import edu.sustech.mobile.ui.bb.BbContentsFragment
import edu.sustech.mobile.ui.library.LibraryFragment
import edu.sustech.mobile.ui.library.LibraryLoansFragment
import edu.sustech.mobile.ui.library.LibrarySelection
import edu.sustech.mobile.ui.library.LibraryWhereFragment
import edu.sustech.mobile.ui.room.MyRoomsFragment
import edu.sustech.mobile.ui.room.RoomFragment
import edu.sustech.mobile.ui.tis.EvaluationEditorFragment
import edu.sustech.mobile.ui.tis.EvaluationsFragment
import edu.sustech.mobile.ui.tis.ExamsFragment
import edu.sustech.mobile.ui.tis.TisFragment
import java.io.File
import java.util.Locale

/** Navigation/read checks only. No draft save, submission, reservation, renewal or cancellation. */
class ServiceGroupingCheck(private val instrument: Instrumentation) {
    private fun ui(block: () -> Unit) {
        var failure: Throwable? = null
        instrument.runOnMainSync { try { block() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    private fun await(label: String, test: () -> Boolean) {
        repeat(600) {
            var ready = false
            ui { ready = test() }
            if (ready) return
            SystemClock.sleep(100)
        }
        error("Timed out: $label")
    }
    private fun shell(host: AppCompatActivity) = host.supportFragmentManager.findFragmentById(R.id.service_container) as TabbedServiceFragment
    private fun page(host: AppCompatActivity) = shell(host).childFragmentManager.findFragmentById(R.id.tabs_container)

    fun run() {
        val context = instrument.targetContext
        val result = Bundle()
        var status = 0
        val hosts = mutableListOf<AppCompatActivity>()
        val configs = mutableMapOf<AppCompatActivity, Configuration>()
        val selectedBook = LibrarySelection.book
        var renders = 0
        fun open(id: String): AppCompatActivity {
            val host = instrument.startActivitySync(ServiceActivity.intent(context, Services.byId(id)!!)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            hosts += host
            instrument.waitForIdleSync()
            return host
        }
        fun capture(host: AppCompatActivity, name: String, dark: Boolean = false) {
            ui {
                configs.putIfAbsent(host, Configuration(host.resources.configuration))
                val config = Configuration(configs.getValue(host)).apply {
                    screenWidthDp = 360
                    fontScale = if (dark) 1.3f else 1f
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    setLocale(Locale.SIMPLIFIED_CHINESE)
                }
                @Suppress("DEPRECATION")
                host.resources.updateConfiguration(config, host.resources.displayMetrics)
                host.theme.applyStyle(R.style.Theme_SustechMobile, true)
            }
            // Recreate the view in its configured theme while retaining the selected tab.
            ui {
                val root = host.supportFragmentManager.findFragmentById(R.id.service_container)!!
                host.supportFragmentManager.beginTransaction().detach(root).commitNow()
                host.supportFragmentManager.beginTransaction().attach(root).commitNow()
            }
            instrument.waitForIdleSync()
            await("rendered page data") {
                val page = (host.supportFragmentManager.findFragmentById(R.id.service_container) as? TabbedServiceFragment)
                    ?.childFragmentManager?.findFragmentById(R.id.tabs_container)
                when (page) {
                    is EvaluationsFragment -> (host.findViewById<RecyclerView>(R.id.list)?.adapter?.itemCount ?: 0) > 0
                    is RoomFragment -> host.findViewById<View>(R.id.rooms_mine)?.visibility == View.VISIBLE
                    else -> true
                }
            }
            ui {
                // Render the service content. The Activity toolbar was inflated before the test
                // theme override; it is not valid evidence for the alternate theme.
                val root = host.findViewById<View>(R.id.service_container)
                val w = (360 * host.resources.displayMetrics.density).toInt()
                val h = (744 * host.resources.displayMetrics.density).toInt()
                root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, w, h)
                root.findViewById<TabLayout>(R.id.tabs)?.let { tabs ->
                    // Offscreen measurement does not run the usual deferred selected-tab scroll.
                    tabs.setScrollPosition(tabs.selectedTabPosition, 0f, true)
                }
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(host.getColor(R.color.background))
                root.draw(canvas)
                val dir = context.getExternalFilesDir("service-grouping")!!.apply { mkdirs() }
                File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
                renders++
            }
        }
        try {
            val tis = open("evaluations")
            await("TIS evaluation tab") { page(tis) is EvaluationsFragment }
            ui {
                check(tis.supportActionBar?.title == tis.getString(R.string.service_tis))
                check(tis.findViewById<TabLayout>(R.id.tabs).selectedTabPosition == 4)
            }
            await("signed-in evaluation rows") { (tis.findViewById<RecyclerView>(R.id.list)?.adapter?.itemCount ?: 0) > 0 }
            capture(tis, "tis-evaluations-light")
            await("evaluation rows after view recreation") { (tis.findViewById<RecyclerView>(R.id.list)?.adapter?.itemCount ?: 0) > 0 }
            ui {
                val list = tis.findViewById<RecyclerView>(R.id.list)
                list.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
            }
            await("editor") { tis.supportFragmentManager.findFragmentById(R.id.service_container) is EvaluationEditorFragment }
            ui { check(tis.supportFragmentManager.popBackStackImmediate()) }
            await("return to evaluations") { page(tis) is EvaluationsFragment && tis.findViewById<TabLayout>(R.id.tabs).selectedTabPosition == 4 }
            // A saved-state recreation must retain another selected page, rather than the deep-link default.
            ui { shell(tis).selectTab(3) }
            await("exam tab") { page(tis) is ExamsFragment }
            val monitor = instrument.addMonitor(ServiceActivity::class.java.name, null, false)
            ui { tis.recreate() }
            val restored = instrument.waitForMonitorWithTimeout(monitor, 15000) as? AppCompatActivity
                ?: error("Recreated TIS activity missing")
            instrument.removeMonitor(monitor)
            hosts += restored
            await("restored selected tab") { page(restored) is ExamsFragment && restored.findViewById<TabLayout>(R.id.tabs).selectedTabPosition == 3 }
            ui { restored.finish() }

            val library = open("rooms")
            await("library room tab") { page(library) is RoomFragment }
            ui {
                check(shell(library) is LibraryFragment)
                check(library.supportActionBar?.title == library.getString(R.string.service_library))
                check(library.findViewById<TabLayout>(R.id.tabs).selectedTabPosition == 4)
            }
            await("rooms loaded") { library.findViewById<View>(R.id.rooms_mine)?.visibility == View.VISIBLE }
            capture(library, "library-rooms-light")
            await("rooms recreated") { library.findViewById<View>(R.id.rooms_mine)?.visibility == View.VISIBLE }
            ui { library.findViewById<View>(R.id.rooms_mine).performClick() }
            await("my reservations") { library.supportFragmentManager.findFragmentById(R.id.service_container) is MyRoomsFragment }
            ui { check(library.supportFragmentManager.popBackStackImmediate()) }
            await("return to room tab") { page(library) is RoomFragment && library.findViewById<TabLayout>(R.id.tabs).selectedTabPosition == 4 }
            capture(library, "library-rooms-dark-large", true)
            // A book hit opens holdings, not the Books tab displaced by Loans.
            ui { (shell(library) as LibraryFragment).open(edu.sustech.mobile.library.LibraryApi.Book("L", "fixture", "Preview book", "", "", "")) }
            await("book holdings") { page(library) is LibraryWhereFragment && library.findViewById<TabLayout>(R.id.tabs).selectedTabPosition == 3 }
            ui { library.finish() }

            val normal = open("library")
            await("normal library entry") { page(normal) is LibraryLoansFragment }
            ui { normal.finish() }
            val courses = open("tis")
            await("normal TIS entry") { shell(courses) is TisFragment && courses.findViewById<TabLayout>(R.id.tabs).selectedTabPosition == 0 }
            ui { courses.finish() }

            // The shared shell also hosts BB and printing: verify its page ownership after the migration.
            val bb = open("blackboard")
            await("BB shell") { shell(bb) is BbFragment && page(bb)?.parentFragment === shell(bb) }
            await("BB course list") { (bb.findViewById<RecyclerView>(R.id.list)?.adapter?.itemCount ?: 0) > 0 }
            ui { bb.findViewById<RecyclerView>(R.id.list).findViewHolderForAdapterPosition(0)!!.itemView.performClick() }
            await("BB course detail") { bb.supportFragmentManager.findFragmentById(R.id.service_container) is BbContentsFragment }
            ui { check(bb.supportFragmentManager.popBackStackImmediate()) }
            await("BB detail Back") { shell(bb) is BbFragment && bb.findViewById<TabLayout>(R.id.tabs).selectedTabPosition == 0 }
            ui { bb.finish() }
            val pms = open("pms")
            await("print shell") { page(pms)?.parentFragment === shell(pms) }
            ui { pms.finish() }

            val reuse = open("evaluations")
            await("entry before shortcut reuse") { page(reuse) is EvaluationsFragment }
            instrument.context.startActivity(ServiceActivity.intent(context, Services.rooms)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            await("reused service shortcut") {
                (reuse.supportFragmentManager.findFragmentById(R.id.service_container) as? LibraryFragment)
                    ?.childFragmentManager?.findFragmentById(R.id.tabs_container) is RoomFragment
            }
            ui { check(reuse.supportFragmentManager.backStackEntryCount == 0) }
            val reuseMonitor = instrument.addMonitor(ServiceActivity::class.java.name, null, false)
            ui { reuse.recreate() }
            val reuseRestored = instrument.waitForMonitorWithTimeout(reuseMonitor, 15000) as? AppCompatActivity
                ?: error("Recreated shortcut activity missing")
            instrument.removeMonitor(reuseMonitor)
            hosts += reuseRestored
            await("recreated shortcut route") {
                (reuseRestored.supportFragmentManager.findFragmentById(R.id.service_container) as? LibraryFragment)
                    ?.childFragmentManager?.findFragmentById(R.id.tabs_container) is RoomFragment
            }
            ui {
                check(reuseRestored.supportActionBar?.title == reuseRestored.getString(R.string.service_library))
                reuseRestored.finish()
            }

            val catalog = open("tis")
            ui { catalog.supportFragmentManager.beginTransaction().replace(R.id.service_container, ServicesFragment()).commitNow() }
            capture(catalog, "services-light")
            ui { check(catalog.findViewById<RecyclerView>(R.id.list).adapter!!.itemCount == Services.visible(context).size + 1) }
            check(Services.visible(context).none { it.id in listOf("evaluations", "rooms") })
            result.putString("stream", "PASS: grouped TIS/library entries, legacy/reused links, evaluation/reservation/BB detail Back, saved-state tab/route restore, book holdings, BB/print child ownership, catalog deduplication; $renders native 360dp content renders. Read-only; gesture acceptance is separate.\n")
            status = -1
        } catch (error: Throwable) {
            result.putString("stream", "FAIL: service grouping ${error.javaClass.simpleName}: ${error.message?.take(180)}\n${error.stackTrace.take(5).joinToString("\n")}\n")
        } finally {
            LibrarySelection.book = selectedBook
            hosts.forEach { host -> ui {
                configs[host]?.let { @Suppress("DEPRECATION") host.resources.updateConfiguration(it, host.resources.displayMetrics) }
                if (!host.isDestroyed) host.finish()
            } }
        }
        instrument.finish(status, result)
    }
}
