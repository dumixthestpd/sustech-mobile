package edu.sustech.mobile.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import edu.sustech.mobile.R
import edu.sustech.mobile.core.App
import edu.sustech.mobile.service.ServiceModule
import edu.sustech.mobile.service.Services

/**
 * Hosts one service module, full screen.
 *
 * Services are reached from the catalog rather than the bottom bar; this
 * activity is the boundary between the generic shell and a module's own
 * navigation (the print tabs, the TIS tabs, …).
 *
 * The service id also travels as an intent extra so the UI harness (and adb)
 * can deep-link straight into a module:
 *
 *     adb shell am start -n edu.sustech.mobile/.ui.ServiceActivity --es service tis
 */
class ServiceActivity : AppCompatActivity() {
    private var pendingRoute = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.init(applicationContext)
        setContentView(R.layout.activity_service)
        @Suppress("DEPRECATION")
        savedInstanceState?.getParcelable<Intent>(STATE_INTENT)?.let(::setIntent)
        openService(replaceRoot = savedInstanceState == null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingRoute = true
    }

    override fun onResumeFragments() {
        super.onResumeFragments()
        if (pendingRoute) {
            pendingRoute = false
            openService(replaceRoot = true)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(STATE_INTENT, intent)
    }

    private fun openService(replaceRoot: Boolean) {

        val module = Services.byId(intent.getStringExtra(EXTRA_SERVICE))
        if (module == null || module.root == null) {
            finish()
            return
        }

        if (!edu.sustech.mobile.core.ExperimentalFeatures.allows(this, module.id)) {
            startActivity(AccountSettingsActivity.intent(this, AccountSettingsSection.EXPERIMENTAL))
            finish()
            return
        }
        setSupportActionBar(findViewById<MaterialToolbar>(R.id.toolbar))
        supportActionBar?.title = getString((Services.byId(module.parentId) ?: module).title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener {
            if (supportFragmentManager.backStackEntryCount > 0) {
                supportFragmentManager.popBackStack()
            } else {
                finish()
            }
        }

        if (replaceRoot) {
            supportFragmentManager.popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
            val course = intent.getStringExtra("bb_course")
            val content = intent.getStringExtra("bb_content")
            val root = if (module.id == Services.blackboard.id && !course.isNullOrBlank()) {
                if (!content.isNullOrBlank()) edu.sustech.mobile.ui.bb.BbItemFragment.newInstance(course, intent.getStringExtra("bb_course_name").orEmpty(), content)
                else edu.sustech.mobile.ui.bb.BbContentsFragment.newInstance(course, intent.getStringExtra("bb_course_name").orEmpty())
            } else if (module.id == Services.blackboard.id && intent.getBooleanExtra("bb_deadlines", false)) {
                edu.sustech.mobile.ui.bb.BbDeadlinesFragment()
            } else module.root.invoke()
            supportFragmentManager.beginTransaction()
                .replace(R.id.service_container, root)
                .commit()
        }
    }

    companion object {
        const val EXTRA_SERVICE = "service"
        private const val STATE_INTENT = "service_intent"

        fun intent(context: Context, module: ServiceModule): Intent =
            Intent(context, ServiceActivity::class.java).putExtra(EXTRA_SERVICE, module.id)
    }
}
