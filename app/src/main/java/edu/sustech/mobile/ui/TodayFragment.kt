package edu.sustech.mobile.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ImageView
import android.view.Gravity
import androidx.fragment.app.Fragment
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import edu.sustech.mobile.R
import edu.sustech.mobile.calendar.AcademicCalendar
import edu.sustech.mobile.calendar.Term
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.ApiException
import edu.sustech.mobile.core.Cache
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.core.RequestOwnership
import edu.sustech.mobile.core.runIo
import edu.sustech.mobile.tis.ClassEntry
import edu.sustech.mobile.tis.NextClass
import edu.sustech.mobile.tis.PeriodTimes
import edu.sustech.mobile.tis.Semester
import java.time.LocalDate
import java.util.Calendar
import edu.sustech.mobile.bb.BbApi
import edu.sustech.mobile.bb.DeadlineEntry
import edu.sustech.mobile.bb.DeadlineFeed
import edu.sustech.mobile.bb.DeadlineDisplay
import edu.sustech.mobile.ui.bb.BbAssessmentText
import edu.sustech.mobile.service.Services
import java.time.Instant
import java.time.Duration
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.lifecycle.lifecycleScope
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.ActivityResultLauncher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Today: the one screen worth opening between classes.
 *
 * Upcoming BB deadline, next class, service shortcuts, campus weather and air
 * quality, and the next exam. Academic records use the existing BB/TIS clients;
 * weather and air quality are public.
 *
 * Home embeds today's complete compact timetable and current-time marker.
 * The full day/week browser remains in Courses.
 */
class TodayFragment : Fragment(R.layout.fragment_today), Refreshable {
    private var activeDeadline: BbApi.Deadline? = null
    private var deadlineRows = emptyList<DeadlineEntry>()
    private var activeEntry: DeadlineEntry? = null
    private var selectedDeadlineKey: String? = null
    private var deadlineComplete = true
    private var loadingSubmitted = false
    private var deadlineIndex = 0
    private var deadlineUnknown = 0
    private var deadlineGeneration = 0
    private var deadlineSelectionGeneration = 0
    private var cards = emptyMap<String, View>()
    private var busCard: HomeBusCard? = null
    private var applied: HomeLayout? = null
    private var appliedExperimental: Boolean? = null
    private var busTicker: Job? = null
    private val timetableRequests = RequestOwnership()
    private lateinit var busLocationPermission: ActivityResultLauncher<Array<String>>

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // MainActivity removes and reattaches its cached tabs. Register again for each lifecycle.
        busLocationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            busCard?.locationPermissionResult()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        cards = mapOf("ddl" to R.id.today_card_ddl, "schedule" to R.id.today_card_schedule,
            "bus" to R.id.today_card_bus, "services" to R.id.today_card_services,
            "weather" to R.id.today_card_weather, "exams" to R.id.today_card_exams).mapValues { view.findViewById(it.value) }
        busCard = HomeBusCard(this, cards.getValue("bus"), { PermissionPrompts.location(this, busLocationPermission) { busCard?.locationPermissionResult() } }) { styleCards() }
        view.findViewById<AssignmentPagerCard>(R.id.today_card_ddl).onPage = { step -> moveDeadline(step) }
        view.findViewById<View>(R.id.today_deadline_prev).setOnClickListener { moveDeadline(-1) }
        view.findViewById<View>(R.id.today_deadline_next).setOnClickListener { moveDeadline(1) }
        view.findViewById<MaterialButton>(R.id.today_sign_in).setOnClickListener {
            startActivity(
                Intent(requireContext(), LoginActivity::class.java)
                    .putExtra(LoginActivity.EXTRA_FORCE_LOGIN, true),
            )
        }
        view.findViewById<SwipeRefreshLayout>(R.id.today_swipe).setOnRefreshListener {
            Cache.invalidate("tis.")
            refresh()
        }
        view.findViewById<View>(R.id.today_timetable).setOnClickListener {
            startActivity(ServiceActivity.intent(requireContext(), Services.courses))
        }
        view.findViewById<View>(R.id.today_deadline_open).setOnClickListener {
            val intent = ServiceActivity.intent(requireContext(), Services.blackboard)
            val deadline = activeDeadline
            val entry = activeEntry
            if (entry?.submitted == true && deadline?.contentId.isNullOrBlank() && entry.assessment != null) {
                androidx.appcompat.app.AlertDialog.Builder(requireContext()).setTitle(entry.deadline.title)
                    .setMessage(BbAssessmentText.detail(requireContext(), entry.assessment)).setPositiveButton(android.R.string.ok, null).show()
                return@setOnClickListener
            }
            if (deadline != null && deadline.courseId.isNotBlank()) {
                intent.putExtra("bb_course", deadline.courseId).putExtra("bb_content", deadline.contentId)
                    .putExtra("bb_course_name", deadline.courseName)
            } else intent.putExtra("bb_deadlines", true)
            startActivity(intent)
        }
        applyHomeLayout()
        load()
    }

    override fun onResume() {
        super.onResume()
        applyHomeLayout()
        view?.let { loadDeadline(it) }
        busTicker?.cancel()
        busTicker = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive) {
                if ("bus" in HomePreferences.read(requireContext()).visible) busCard?.refresh()
                delay(15_000)
            }
        }
    }

    override fun onPause() {
        busTicker?.cancel(); busTicker = null
        super.onPause()
    }

    override fun onDestroyView() {
        timetableRequests.invalidate()
        cards = emptyMap(); busCard = null; applied = null
        super.onDestroyView()
    }

    override fun refresh() {
        Cache.invalidate("bb.pending"); Cache.invalidate("bb.assessment."); Cache.invalidate("bb.deadlines"); Cache.invalidate("bb.deadlineFeed."); load()
        (childFragmentManager.findFragmentById(R.id.today_schedule_preview) as? Refreshable)?.refresh()
        view?.let { loadDeadline(it) }
        if ("bus" in HomePreferences.read(requireContext()).visible) busCard?.refresh()
    }

    private fun applyHomeLayout() {
        val root = view ?: return
        val layout = HomePreferences.read(requireContext())
        val experimental = edu.sustech.mobile.core.ExperimentalFeatures.enabled(requireContext())
        if (layout == applied && experimental == appliedExperimental) return
        applied = layout
        appliedExperimental = experimental
        val column = root.findViewById<LinearLayout>(R.id.today_cards)
        cards.values.forEach { column.removeView(it) }
        (layout.displayed() + layout.order).distinct().forEach { id ->
            cards[id]?.let { card -> card.visibility = if (id in layout.visible) View.VISIBLE else View.GONE; column.addView(card) }
        }
        buildShortcuts(root.findViewById(R.id.today_shortcuts))
        root.findViewById<View>(R.id.today_classes_list).visibility = View.GONE
        root.findViewById<View>(R.id.today_schedule_preview).visibility = View.VISIBLE
        val existing = childFragmentManager.findFragmentById(R.id.today_schedule_preview)
        if (existing !is edu.sustech.mobile.ui.tis.HomeDayFragment) childFragmentManager.beginTransaction()
            .replace(R.id.today_schedule_preview, edu.sustech.mobile.ui.tis.HomeDayFragment(), "home-day").commit()
        styleCards()
    }

    private fun styleCards() {
        if (view == null) return
        val layout = HomePreferences.read(requireContext())
        val first = layout.displayed().firstOrNull()
        cards.forEach { (id, card) -> HomeCardStyler.apply(card, layout.emphasis && id == first) }
    }

    private fun buildShortcuts(grid: GridLayout) {
        fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
        grid.removeAllViews()
        val modules = HomePreferences.read(requireContext()).services.mapNotNull { Services.byId(it) }.filter { edu.sustech.mobile.core.ExperimentalFeatures.allows(requireContext(), it.id) }
        view?.findViewById<View>(R.id.today_shortcuts_empty)?.visibility = if (modules.isEmpty()) View.VISIBLE else View.GONE
        modules.forEachIndexed { index, module ->
            val tile = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; minimumHeight = dp(88)
                isClickable = true; isFocusable = true; contentDescription = getString(module.title)
                addView(ImageView(context).apply {
                    setImageResource(module.icon); setPadding(dp(10), dp(10), dp(10), dp(10))
                    setBackgroundResource(R.drawable.paper_input)
                    imageTintList = android.content.res.ColorStateList.valueOf(requireContext().getColor(R.color.brand))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(44), dp(44)))
                addView(TextView(context).apply {
                    text = getString(module.title); textSize = 11f; gravity = Gravity.CENTER
                    maxLines = 2; setTextColor(requireContext().getColor(R.color.ink)); setPadding(0, dp(5), 0, 0)
                }, LinearLayout.LayoutParams(-1, -2))
                setOnClickListener { startActivity(ServiceActivity.intent(requireContext(), module)) }
            }
            grid.addView(tile, GridLayout.LayoutParams(GridLayout.spec(index / 4), GridLayout.spec(index % 4, 1f)).apply { width = 0 })
        }
    }

    private fun loadDeadline(view: View) {
        val request = ++deadlineGeneration
        val selectionAtRequest = selectedDeadlineKey
        val selectionGeneration = deadlineSelectionGeneration
        val showSubmitted = HomePreferences.read(requireContext()).showSubmittedDeadlines
        activeDeadline = null; activeEntry = null; loadingSubmitted = false
        view.findViewById<TextView>(R.id.today_deadline_filter).setText(if (showSubmitted) R.string.home_deadlines_all_mode else R.string.home_deadlines_pending_mode)
        view.findViewById<TextView>(R.id.today_deadline_clock).setText(R.string.empty_loading)
        view.findViewById<TextView>(R.id.today_deadline_name).setText(R.string.empty_loading)
        view.findViewById<TextView>(R.id.today_deadline_meta).text = ""
        view.findViewById<View>(R.id.today_deadline_due_hint).visibility = View.GONE
        view.findViewById<View>(R.id.today_deadline_feedback).visibility = View.GONE
        view.findViewById<View>(R.id.today_deadline_open).isEnabled = false
        val reminderOwner = edu.sustech.mobile.reminders.DeadlineReminderEngine.ownerToken()
        viewLifecycleOwner.runIo(block = { App.bb.pendingDeadlines() }, onOk = { result ->
            if (request != deadlineGeneration) return@runIo
            edu.sustech.mobile.reminders.DeadlineReminderEngine.update(requireContext(), result.items, reminderOwner, result.complete)
            loadingSubmitted = showSubmitted
            acceptDeadlines(DeadlineFeed(DeadlineDisplay.select(result.items,emptyList(),false,Instant.now()),result.complete))
            if (showSubmitted) viewLifecycleOwner.runIo(block = { App.bb.deadlineFeed(true) }, onOk = { feed ->
                if (request == deadlineGeneration) { loadingSubmitted = false; acceptDeadlines(feed, if (selectionGeneration == deadlineSelectionGeneration) selectionAtRequest else selectedDeadlineKey) }
            }, onErr = { if (request == deadlineGeneration) { loadingSubmitted=false;deadlineComplete=false;renderDeadline() } })
        }, onErr = { if (request == deadlineGeneration) {
            deadlineRows=emptyList();deadlineComplete=false;loadingSubmitted=false;renderDeadline()
        } })
    }

    private fun acceptDeadlines(feed: DeadlineFeed, preferredKey: String? = selectedDeadlineKey) {
        deadlineRows=feed.items;deadlineComplete=feed.complete
        deadlineIndex=deadlineRows.indexOfFirst { it.key==preferredKey }.takeIf { it>=0 } ?: 0
        renderDeadline()
    }

    private fun moveDeadline(step: Int) {
        if (deadlineRows.isNotEmpty()) { deadlineSelectionGeneration++; deadlineIndex = (deadlineIndex + step + deadlineRows.size) % deadlineRows.size; renderDeadline() }
    }

    private fun renderDeadline() {
        val root = view ?: return
        val entry = deadlineRows.getOrNull(deadlineIndex);activeEntry=entry
        val next = entry?.deadline;activeDeadline=next;selectedDeadlineKey=entry?.key
        val showSubmitted=HomePreferences.read(requireContext()).showSubmittedDeadlines
        root.findViewById<TextView>(R.id.today_deadline_name).text=next?.title ?: getString(when {
            loadingSubmitted -> R.string.home_deadline_loading_submitted
            !deadlineComplete -> R.string.ui_deadline_unavailable
            showSubmitted -> R.string.home_deadline_empty_all
            else -> R.string.bb_pending_empty
        })
        root.findViewById<TextView>(R.id.today_deadline_clock).apply {
            visibility=if(entry==null)View.GONE else View.VISIBLE
            setText(when { entry?.graded==true -> R.string.home_deadline_graded;entry?.submitted==true -> R.string.home_deadline_submitted;else -> R.string.home_deadline_pending })
            textSize=if(entry?.submitted==true)12f else 26f
            if(entry!=null && !entry.submitted)next?.at?.let { due ->
                val remaining=Duration.between(Instant.now(),due).seconds
                text=when { remaining<=0 -> getString(R.string.home_deadline_past)
                    remaining>=86400 -> getString(R.string.home_deadline_days_hours,remaining/86400,(remaining%86400)/3600)
                    remaining>=3600 -> getString(R.string.ui_hours_left,remaining/3600)
                    else -> getString(R.string.ui_minutes_left,(remaining+59)/60) }
            }
        }
        root.findViewById<TextView>(R.id.today_deadline_meta).text=listOfNotNull(next?.courseName,
            next?.due?.takeIf{entry?.submitted==true && it.isNotBlank()}?.let { getString(R.string.home_deadline_at,it) },
            entry?.takeIf { it.submitted }?.assessment?.let { BbAssessmentText.summary(requireContext(),it) }
        ).joinToString("\n")
        root.findViewById<TextView>(R.id.today_deadline_due_hint).apply {
            visibility=if(entry!=null && !entry.submitted && !next?.due.isNullOrBlank())View.VISIBLE else View.GONE
            text=next?.due?.takeIf { it.isNotBlank() }?.let { getString(R.string.home_deadline_at,it) }.orEmpty()
            textSize=14f
        }
        root.findViewById<TextView>(R.id.today_deadline_feedback).apply {
            val feedback=entry?.assessment?.attempts?.lastOrNull { it.status in setOf("Completed","NeedsGrading","NeedsGradingAgain") }
                ?.feedback?.let(BbAssessmentText::plain).orEmpty()
            text=if(feedback.isBlank()) "" else getString(R.string.bb_teacher_feedback)+"\n"+feedback
            visibility=if(entry?.submitted==true && feedback.isNotBlank())View.VISIBLE else View.GONE
        }
        root.findViewById<TextView>(R.id.today_deadline_notice).apply {
            text=when { loadingSubmitted -> getString(R.string.home_deadline_loading_submitted);!deadlineComplete -> getString(R.string.home_deadline_partial);else -> "" }
            visibility=if(text.isBlank())View.GONE else View.VISIBLE
        }
        root.findViewById<TextView>(R.id.today_deadline_open).apply {
            setText(when { entry==null -> R.string.ui_open_deadlines;entry.submitted -> R.string.home_deadline_view_grade;else -> R.string.home_deadline_view })
            isEnabled=!loadingSubmitted || entry!=null
        }
        root.findViewById<TextView>(R.id.today_deadline_page).text=if(deadlineRows.isEmpty())"" else getString(R.string.home_assignment_page,deadlineIndex+1,deadlineRows.size)
        listOf(R.id.today_deadline_prev,R.id.today_deadline_next).forEach { root.findViewById<View>(it).isEnabled=deadlineRows.size>1 }
    }

    private fun load() {
        if (view == null) return
        view?.let {
            it.findViewById<TextView>(R.id.today_date).text = LocalDate.now(ZoneId.of("Asia/Shanghai"))
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd EEEE", resources.configuration.locales[0]))
        }
        val swipe = view?.findViewById<SwipeRefreshLayout>(R.id.today_swipe)
        val week = view?.findViewById<TextView>(R.id.today_week)
        val weekday = view?.findViewById<TextView>(R.id.today_weekday)
        val classes = view?.findViewById<TextView>(R.id.today_classes_list)
        val hint = view?.findViewById<TextView>(R.id.today_hint)
        val signIn = view?.findViewById<MaterialButton>(R.id.today_sign_in)
        val weather = view?.findViewById<TextView>(R.id.today_weather_value)
        val aqi = view?.findViewById<TextView>(R.id.today_aqi_value)
        val exam = view?.findViewById<TextView>(R.id.today_exam_value)

        val today = Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Shanghai"))
        val todayDate = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
        swipe?.isRefreshing = true
        weekday?.text = requireContext().localizedWeekday(isoWeekday(today))
        week?.setText(R.string.today_week_unknown)
        classes?.setText(R.string.empty_loading)
        hint?.visibility = View.GONE
        signIn?.visibility = View.GONE

        // Public data first — it works with no session at all.
        runIo(
            block = { App.weather.weather() },
            onOk = { w ->
                weather?.text = listOfNotNull(
                    w.tempC?.let { "$it°C" },
                    w.feelsLike?.let { getString(R.string.weather_feels_like, it) },
                    getString(if (w.rainExpected) R.string.weather_rain_expected else R.string.weather_no_rain),
                ).joinToString(" · ")
            },
            onErr = { weather?.setText(R.string.today_none) },
        )

        aqi?.setText(R.string.empty_loading)
        viewLifecycleOwner.runIo(block = { App.weather.airQuality() }, onOk = { air ->
            aqi?.text = air.aqi?.let { getString(R.string.air_model, it, air.observedAt.replace('T', ' ')) } ?: getString(R.string.air_unavailable)
        }, onErr = { aqi?.setText(R.string.air_unavailable) })

        val credentialAttempt = Credentials.snapshot()
        val request = timetableRequests.begin {
            if (credentialAttempt != null) Credentials.isCurrent(credentialAttempt) else !Credentials.configured
        }
        viewLifecycleOwner.runIo(
            block = {
                val semester = App.tis.currentSemester()
                val currentWeek = App.tis.currentWeek()
                runCatching { App.tis.loadSlotTimes(semester, currentWeek) }
                val entries = App.tis.semesterSchedule(semester)
                Timetable(semester, currentWeek, entries, AcademicCalendar.termAt(App.context, todayDate))
            },
            onOk = { timetable ->
                if (!request.complete { swipe?.isRefreshing = false }) return@runIo
                // TIS owns the period times; ask once and the card shows the
                // clock hours the rooms actually use.
                week?.text = if (timetable.week == null) getString(R.string.today_week_unknown)
                else getString(R.string.today_week, timetable.week)
                weekday?.text = weekLine(timetable, today, todayDate)
                classes?.text = nextUpText(timetable, today, todayDate)
                hint?.visibility = View.GONE

                viewLifecycleOwner.runIo(
                    block = { App.tis.exams() },
                    onOk = examsReady@{ exams ->
                        if (!request.accepts()) return@examsReady
                        val next = exams.filter { record -> runCatching { !LocalDate.parse(record.date.take(10)).isBefore(todayDate) }.getOrDefault(false) }
                            .minWithOrNull(compareBy({ it.date }, { it.timeText }))
                        exam?.text = next?.let { "${it.date} · ${it.course} · ${it.room}" }
                            ?: getString(R.string.today_none)
                    },
                    onErr = { if (request.accepts()) exam?.setText(R.string.today_none) },
                )
            },
            onErr = { error ->
                // A TIS request can finish after the account editor saved a new password.
                if (!request.complete { swipe?.isRefreshing = false }) return@runIo
                if (credentialAttempt != null) {
                    if ((error as? ApiException)?.refused == true && !Credentials.markRejected(credentialAttempt))
                        return@runIo
                }
                week?.setText(R.string.today_week_unknown)
                val rejected = Credentials.validation == Credentials.Validation.REJECTED
                classes?.setText(
                    if (rejected) R.string.today_sign_in_rejected_hint else R.string.today_sign_in_hint,
                )
                hint?.visibility = View.VISIBLE
                hint?.setText(
                    if (rejected) R.string.today_sign_in_rejected_hint else R.string.today_sign_in_hint,
                )
                signIn?.visibility = View.VISIBLE
                exam?.setText(R.string.today_none)
            },
        )
    }

    /** One term's timetable, plus the calendar that says which dates are real. */
    private class Timetable(
        val semester: Semester,
        val week: Int?,
        val entries: List<ClassEntry>,
        val term: Term?,
    )

    /**
     * The muted line under the week: weekday, term, and the holiday when today
     * is one — the reason the "Next up" line skipped today.
     */
    private fun weekLine(timetable: Timetable, now: Calendar, today: LocalDate): String {
        val parts = mutableListOf(requireContext().localizedWeekday(isoWeekday(now)))
        val term = timetable.semester.labelEn.ifEmpty { timetable.semester.label }
        if (term.isNotEmpty()) parts.add(term)
        timetable.term?.holiday(today)?.let { parts.add(it.name) }
        return parts.joinToString(" · ")
    }

    /**
     * The next meeting, on the real calendar.
     *
     * Without a calendar for this date the pattern-only reading is used — what
     * the card did before the calendar existed. It is wrong on a holiday, but it
     * beats declaring no classes at all for a term the app has no data for.
     */
    private fun nextUpText(timetable: Timetable, now: Calendar, today: LocalDate): String {
        val currentPeriod = PeriodTimes.currentPeriod(now)
        val term = timetable.term
        val next = if (term != null) {
            NextClass.find(timetable.entries, term, today, currentPeriod)
        } else {
            NextClass.findInWeek(timetable.entries, timetable.week, today, currentPeriod)
        }
        if (next != null) {
            val prefix = if (next.date == today) "" else "${requireContext().localizedWeekday(next.date.dayOfWeek.value)} "
            return describe(next.entry, prefix)
        }
        // Nothing ahead in the pattern at all, versus nothing left of today's.
        return if (term == null && NextClass.hadClassToday(timetable.entries, timetable.week, today)) {
            getString(R.string.today_none_left)
        } else {
            getString(R.string.today_no_classes)
        }
    }

    private fun describe(entry: ClassEntry, prefix: String): String {
        val time = entry.timeText.ifEmpty { PeriodTimes.range(entry.periodFrom, entry.periodTo) }
        val head = "$prefix$time  ${entry.name}"
        val detail = listOfNotNull(
            entry.teacher.ifEmpty { null },
            entry.room.ifEmpty { null },
            entry.weekRangeText.ifEmpty { null }?.let { getString(R.string.tis_weeks_range, it) },
        )
        return if (detail.isEmpty()) head else head + "\n" + detail.joinToString(" · ")
    }

    /** TIS uses 1 = Monday … 7 = Sunday; Calendar uses 1 = Sunday. */
    private fun isoWeekday(calendar: Calendar): Int = calendar.get(Calendar.DAY_OF_WEEK).let {
        if (it == Calendar.SUNDAY) 7 else it - 1
    }
}
