package edu.sustech.mobile.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import edu.sustech.mobile.R
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.UpdateChecker
import edu.sustech.mobile.core.ExperimentalFeatures
import edu.sustech.mobile.core.runIo

/**
 * The shell: three fixed destinations (Today, Services, Account).
 *
 * Individual services are NOT tabs — a new service would push the bottom bar
 * past its limit and reshuffle everything. They open in
 * [ServiceActivity] instead, so the shell never changes when the catalog
 * grows.
 */
class MainActivity : AppCompatActivity() {

    private val tabs = LinkedHashMap<Int, Fragment>()
    private var update: UpdateChecker.Update? = null
    private var checkingUpdate = false
    private var lastCheck = 0L

    override fun onResume() {
        super.onResume()
        update = UpdateChecker.latest
        invalidateOptionsMenu()
        if (!checkingUpdate && (lastCheck == 0L || android.os.SystemClock.elapsedRealtime() - lastCheck > 300_000)) checkUpdate()
    }

    private fun checkUpdate() {
        if (checkingUpdate) return
        checkingUpdate = true
        lastCheck = android.os.SystemClock.elapsedRealtime()
        runIo(block = { UpdateChecker.check(App.http.newBuilder().callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build()) },
            onOk = { update = it; checkingUpdate = false; invalidateOptionsMenu() },
            onErr = { checkingUpdate = false })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.init(applicationContext)
        edu.sustech.mobile.reminders.DeadlineReminderEngine.configure(this)
        setContentView(R.layout.activity_main)

        setSupportActionBar(findViewById<MaterialToolbar>(R.id.toolbar))

        findViewById<BottomNavigationView>(R.id.bottom_nav).setOnItemSelectedListener { item ->
            show(fragmentFor(item.itemId))
            true
        }
        if (savedInstanceState == null) {
            show(fragmentFor(R.id.nav_today))
            when (HomePreferences.read(this).landing) {
                "bb" -> startActivity(ServiceActivity.intent(this, edu.sustech.mobile.service.Services.blackboard).putExtra("bb_deadlines", true))
                "bus" -> startActivity(ServiceActivity.intent(this, edu.sustech.mobile.service.Services.transit))
            }
        }
    }

    private fun fragmentFor(id: Int): Fragment = tabs.getOrPut(id) {
        when (id) {
            R.id.nav_services -> ServicesFragment()
            R.id.nav_account -> AccountFragment()
            else -> TodayFragment()
        }
    }

    private fun show(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.container, fragment)
            .commit()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        for (i in 0 until menu.size()) menu.getItem(i).icon?.setTint(getColor(R.color.brand))
        menu.findItem(R.id.action_emergency).icon?.setTint(getColor(R.color.bad))
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_update -> {
            update?.let { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it.pageUrl))) }
            true
        }
        R.id.action_emergency -> {
            startActivity(ServiceActivity.intent(this, edu.sustech.mobile.service.Services.emergency))
            true
        }
        R.id.action_refresh -> {
            checkUpdate()
            (supportFragmentManager.findFragmentById(R.id.container) as? Refreshable)?.refresh()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.action_emergency)?.isVisible = ExperimentalFeatures.enabled(this)
        update = UpdateChecker.latest
        menu.findItem(R.id.action_update)?.apply {
            isVisible = update != null
            title = getString(R.string.action_update_available, update?.tag.orEmpty())
        }
        return super.onPrepareOptionsMenu(menu)
    }
}
