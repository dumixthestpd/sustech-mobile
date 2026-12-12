package edu.sustech.mobile.ui.bb

import android.content.Intent
import android.view.View
import android.widget.TextView
import edu.sustech.mobile.R
import edu.sustech.mobile.bb.BbApi
import edu.sustech.mobile.bb.DeadlineEntry
import edu.sustech.mobile.bb.DeadlineFeed
import edu.sustech.mobile.ui.HomePreferences
import edu.sustech.mobile.core.ApiException
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.runIo
import edu.sustech.mobile.ui.ListFragment
import edu.sustech.mobile.ui.LoginActivity
import edu.sustech.mobile.ui.ServicePage
import edu.sustech.mobile.ui.TabbedServiceFragment

/**
 * Blackboard: the course list and every dated assignment, from the same
 * public REST API the Python client reads.
 *
 * Two pages, no deeper navigation — the phone surface of BB is "what am I
 * enrolled in" and "what is due", everything else stays on the website.
 */
class BbFragment : TabbedServiceFragment(R.layout.fragment_tabs) {

    override fun pages(): List<ServicePage> = listOf(
        ServicePage(R.string.bb_courses) { BbCoursesFragment() },
        ServicePage(R.string.bb_deadlines) { BbDeadlinesFragment() },
        ServicePage(R.string.bb_submitted) { BbGradesFragment() },
    )

    override fun onServiceViewReady(view: View) = checkSession()

    private fun checkSession() {
        banner(null, null)
        runIo(
            block = { runCatching { App.bb.isSignedIn() }.getOrDefault(false) ||
                runCatching { edu.sustech.mobile.sso.Session.reloginBb() }.getOrDefault(false) },
            onOk = { ok ->
                if (!ok) {
                    banner(getString(R.string.bb_not_signed_in)) {
                        startActivity(Intent(requireContext(), LoginActivity::class.java))
                    }
                }
            },
        )
    }
}

/** Courses — one row per enrolled course, latest access first. */
class BbCoursesFragment : ListFragment<BbApi.Course>(R.layout.fragment_list) {

    override fun cachePrefix() = "bb.courses"

    override fun rowLayout() = R.layout.item_tis_course

    override fun emptyText() = getString(R.string.bb_courses_empty)

    override fun errorText(error: Throwable): String =
        if (error is ApiException && error.signInRequired)
            context?.getString(R.string.bb_not_signed_in) ?: error.message.orEmpty()
        else super.errorText(error)

    override suspend fun fetch(): List<BbApi.Course> = App.bb.courses()

    override fun bindRow(view: View, item: BbApi.Course, position: Int) {
        view.findViewById<TextView>(R.id.course_code).text = item.id
        view.findViewById<TextView>(R.id.course_name).text = item.name
        view.findViewById<TextView>(R.id.course_meta).text = listOf(
            item.term,
            item.lastAccessed,
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        view.setOnClickListener {
            requireActivity().supportFragmentManager.beginTransaction()
                .replace(
                    R.id.service_container,
                    BbContentsFragment.newInstance(item.id, item.name),
                )
                .addToBackStack("bb_course_${item.id}")
                .commit()
        }
    }
}

/** Deadlines — every assignment column with a due date, soonest first. */
class BbDeadlinesFragment : ListFragment<DeadlineEntry>(R.layout.fragment_bb_deadlines) {
    private class FeedRows(val feed: DeadlineFeed, val includeSubmitted: Boolean) : AbstractList<DeadlineEntry>() {
        override val size get()=feed.items.size
        override fun get(index:Int)=feed.items[index]
    }
    private var displayedMode: Boolean? = null
    override fun onResume() {
        super.onResume()
        val mode=HomePreferences.read(requireContext()).showSubmittedDeadlines
        if(displayedMode!=null && displayedMode!=mode)load(force=true)
    }
    override fun onLoaded(rows: List<DeadlineEntry>) {
        val report=rows as? FeedRows ?: return
        displayedMode=report.includeSubmitted
        val mode=getString(if(report.includeSubmitted)R.string.home_deadlines_all_mode else R.string.home_deadlines_pending_mode)
        view?.findViewById<TextView>(R.id.bb_deadline_status)?.text=mode+if(!report.feed.complete && rows.isNotEmpty()) "\n"+getString(R.string.home_deadline_partial) else ""
        if(rows.isEmpty() && !report.feed.complete)showEmpty(true,getString(R.string.home_deadline_partial))
    }


    override fun cachePrefix() = "bb."

    override fun rowLayout() = R.layout.item_tis_course

    override fun emptyText() = getString(if (HomePreferences.read(requireContext()).showSubmittedDeadlines) R.string.home_deadline_empty_all else R.string.bb_deadlines_empty)

    override fun errorText(error: Throwable): String =
        if (error is ApiException && error.signInRequired)
            context?.getString(R.string.bb_not_signed_in) ?: error.message.orEmpty()
        else super.errorText(error)

    override suspend fun fetch(): List<DeadlineEntry> {
        val mode=HomePreferences.read(requireContext()).showSubmittedDeadlines
        return FeedRows(App.bb.deadlineFeed(mode),mode)
    }

    override fun bindRow(view: View, entry: DeadlineEntry, position: Int) {
        val item=entry.deadline
        view.findViewById<TextView>(R.id.course_code).text = item.due.take(16).replace("T", " ")
        view.findViewById<TextView>(R.id.course_name).text = item.title
        view.findViewById<TextView>(R.id.course_meta).text = listOfNotNull(item.courseName,
            getString(when { entry.graded -> R.string.home_deadline_graded;entry.submitted -> R.string.home_deadline_submitted;else -> R.string.home_deadline_pending }),
            entry.assessment?.let { BbAssessmentText.summary(requireContext(),it) }).joinToString("\n")
        view.setOnClickListener {
            if (entry.submitted && item.contentId.isBlank() && entry.assessment != null) {
                androidx.appcompat.app.AlertDialog.Builder(requireContext()).setTitle(item.title)
                    .setMessage(BbAssessmentText.detail(requireContext(),entry.assessment)).setPositiveButton(android.R.string.ok,null).show()
                return@setOnClickListener
            }
            if (item.courseId.isEmpty()) return@setOnClickListener
            val target = if (item.contentId.isNotEmpty()) {
                BbItemFragment.newInstance(item.courseId, item.courseName, item.contentId)
            } else BbContentsFragment.newInstance(item.courseId, item.courseName)
            requireActivity().supportFragmentManager.beginTransaction().replace(R.id.service_container, target)
                .addToBackStack("bb_deadline").commit()
        }
    }
}
